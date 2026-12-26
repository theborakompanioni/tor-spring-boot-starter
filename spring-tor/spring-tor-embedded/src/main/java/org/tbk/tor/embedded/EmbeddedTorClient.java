package org.tbk.tor.embedded;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.matthewnelson.kmp.tor.resource.exec.tor.ResourceLoaderTorExec;
import io.matthewnelson.kmp.tor.runtime.Action;
import io.matthewnelson.kmp.tor.runtime.RuntimeEvent;
import io.matthewnelson.kmp.tor.runtime.TorRuntime;
import io.matthewnelson.kmp.tor.runtime.core.EnqueuedJob;
import io.matthewnelson.kmp.tor.runtime.core.OnEvent;
import io.matthewnelson.kmp.tor.runtime.core.TorEvent;
import io.matthewnelson.kmp.tor.runtime.core.config.TorConfig;
import io.matthewnelson.kmp.tor.runtime.core.config.TorOption;
import io.matthewnelson.kmp.tor.runtime.core.config.builder.BuilderScopePort;
import io.matthewnelson.kmp.tor.runtime.core.ctrl.TorCmd;
import io.matthewnelson.kmp.tor.runtime.core.net.IPSocketAddress;
import io.matthewnelson.kmp.tor.runtime.core.net.Port;
import lombok.extern.slf4j.Slf4j;
import org.tbk.tor.TorClient;
import org.tbk.tor.hs.HiddenServiceDefinition;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

import static java.util.Objects.requireNonNull;

/**
 * A {@link TorClient} that runs Tor as a child process of the application, managed by
 * <a href="https://github.com/05nelsonm/kmp-tor">kmp-tor</a>.
 *
 * <p>The Tor executable is provided by kmp-tor's resource artifacts and extracted into the working directory.
 * Onion services are configured when Tor starts and forward traffic to a port on {@code 127.0.0.1}.
 *
 * <p>kmp-tor keeps a single Tor runtime per working directory for the lifetime of the JVM, and its configuration
 * is fixed when it is first created. Hence, a working directory can only be used by one running client at a time,
 * also across processes, and only ever with the same onion services within a JVM.
 */
@Slf4j
public final class EmbeddedTorClient implements TorClient, Closeable {

    private static final int ONION_SERVICE_VERSION = 3;

    private static final Duration READY_POLL_INTERVAL = Duration.ofMillis(100);

    // a healthy start can make no progress for several seconds, e.g. while it connects to its first relay
    private static final Duration SHORTEST_SENSIBLE_STALL_TIMEOUT = Duration.ofSeconds(10);

    // tor's bootstrap progress once it has connected to a relay (phase "conn_done")
    private static final int BOOTSTRAP_CONNECTED_TO_RELAY = 10;

    private static final String LOCK_FILE_NAME = ".tor-client.lock";

    private static final String ONION_SUFFIX = ".onion";

    // a v3 onion address without ".onion": 56 base32 characters
    private static final Pattern ONION_ADDRESS_V3 = Pattern.compile("[a-z2-7]{56}");

    // guarded by "EmbeddedTorClient.class"
    private static final Map<File, List<String>> CONFIGURATION_BY_WORKING_DIRECTORY = new HashMap<>();

    // the lock file of each working directory in use; guarded by "EmbeddedTorClient.class"
    private static final Map<File, FileChannel> RUNNING_WORKING_DIRECTORIES = new HashMap<>();

    private final File workingDirectory;

    private final TorRuntime runtime;

    private final AtomicBoolean closed = new AtomicBoolean();

    // onion addresses (without ".onion") of which tor has uploaded the descriptor to a directory
    private final Set<String> publishedOnionAddresses = ConcurrentHashMap.newKeySet();

    private final TorEvent.Observer publicationObserver;

    private EmbeddedTorClient(File workingDirectory, TorRuntime runtime) {
        this.workingDirectory = requireNonNull(workingDirectory);
        this.runtime = requireNonNull(runtime);
        // kmp-tor reuses the runtime of a working directory: observe per client, before tor is started
        this.publicationObserver = new TorEvent.Observer(TorEvent.HS_DESC.INSTANCE, null,
                OnEvent.Executor.Immediate.INSTANCE, event -> uploadedOnionAddress(event).ifPresent(this::published));
        runtime.subscribe(publicationObserver);
    }

    @SuppressFBWarnings(value = "SECCRLFLOG", justification = "a validated onion address, see uploadedOnionAddress")
    private void published(String onionAddress) {
        if (publishedOnionAddresses.add(onionAddress)) {
            log.info("Published onion service {}.onion", onionAddress);
        }
    }

    /**
     * Starts Tor and waits until it has bootstrapped and is ready to route traffic.
     *
     * <p>If Tor's bootstrap makes no progress for {@link BootstrapStallPolicy#DEFAULT_STALL_TIMEOUT}, e.g. because
     * relays do not answer, Tor is restarted to try again on new connections, as long as the startup timeout allows
     * (see {@link BootstrapStallPolicy#restartAfterNoProgress(Duration)}). To decide otherwise, use
     * {@link #start(File, List, Duration, BootstrapStallPolicy)}.
     *
     * @param workingDirectory directory for Tor's executable, data and cache
     * @param hiddenServices   onion services to publish; they must target {@code 127.0.0.1} or a wildcard address
     * @param startupTimeout   how long to wait for Tor to become ready
     * @return a running client; close it to stop Tor
     * @throws IllegalArgumentException if a hidden service targets another address
     * @throws IllegalStateException    if Tor cannot be started or does not become ready in time, if the calling
     *                                  thread is interrupted (its interrupt status is preserved), or if the working
     *                                  directory is in use or was used with other onion services before
     */
    public static EmbeddedTorClient start(File workingDirectory,
                                          List<HiddenServiceDefinition> hiddenServices,
                                          Duration startupTimeout) {
        return start(workingDirectory, hiddenServices, startupTimeout,
                BootstrapStallPolicy.restartAfterNoProgress(BootstrapStallPolicy.DEFAULT_STALL_TIMEOUT));
    }

    /**
     * Starts Tor and waits until it has bootstrapped and is ready to route traffic.
     *
     * <p>While Tor is not ready, the given policy decides whether to keep waiting or to restart Tor, e.g. if its
     * bootstrap is stuck, as long as the startup timeout allows.
     *
     * @param workingDirectory directory for Tor's executable, data and cache
     * @param hiddenServices   onion services to publish; they must target {@code 127.0.0.1} or a wildcard address
     * @param startupTimeout   how long to wait for Tor to become ready
     * @param stallPolicy      decides when a Tor that is not ready yet is restarted; asked on the calling thread
     * @return a running client; close it to stop Tor
     * @throws NullPointerException     if the startup timeout or the policy is null
     * @throws IllegalArgumentException if a hidden service targets another address
     * @throws IllegalStateException    if Tor cannot be started or does not become ready in time, if the policy
     *                                  throws or returns no action (the policy's exception is the cause), if the
     *                                  calling thread is interrupted (its interrupt status is preserved), or if
     *                                  the working directory is in use or was used with other onion services before
     */
    public static EmbeddedTorClient start(File workingDirectory,
                                          List<HiddenServiceDefinition> hiddenServices,
                                          Duration startupTimeout,
                                          BootstrapStallPolicy stallPolicy) {
        requireNonNull(startupTimeout);
        requireNonNull(stallPolicy, "stallPolicy");
        hiddenServices.forEach(EmbeddedTorClient::requireLocalTarget);
        if (leavesNoTimeForRestart(startupTimeout, stallPolicy)) {
            log.warn("The startup timeout of {}s leaves no time to restart Tor if it gets stuck: it is restarted if its "
                    + "bootstrap makes no progress for {}s. Consider a longer startup timeout or a shorter stall timeout.",
                    seconds(startupTimeout), seconds(((RestartAfterNoProgress) stallPolicy).timeout()));
        }
        if (restartsHealthyTor(stallPolicy)) {
            log.warn("The stall timeout of {} is very short: a Tor that starts normally can make no progress for longer, "
                    + "so it may be restarted again and again and never become ready. Consider at least {}s.",
                    seconds(((RestartAfterNoProgress) stallPolicy).timeout()), seconds(SHORTEST_SENSIBLE_STALL_TIMEOUT));
        }

        File directory = workingDirectory.getAbsoluteFile().toPath().normalize().toFile();
        acquire(directory, hiddenServices);

        EmbeddedTorClient client = null;
        try {
            client = new EmbeddedTorClient(directory, createRuntime(directory, hiddenServices));
            client.bootstrap(startupTimeout, stallPolicy);
            return client;
        } catch (InterruptedException e) {
            stopOrRelease(client, directory);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while starting Tor", e);
        } catch (Throwable e) {
            stopOrRelease(client, directory);
            throw e instanceof IllegalStateException illegalState ? illegalState : new IllegalStateException("Could not start Tor", e);
        }
    }

    private static void stopOrRelease(EmbeddedTorClient clientOrNull, File workingDirectory) {
        if (clientOrNull != null) {
            clientOrNull.close();
        } else {
            release(workingDirectory);
        }
    }

    @Override
    public InetSocketAddress getSocksAddress() {
        if (closed.get()) {
            throw new IllegalStateException("Tor SOCKS proxy is not available: the client has been closed");
        }
        IPSocketAddress socks = runtime.listeners().socks.stream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Tor SOCKS proxy is not available"));
        try {
            return new InetSocketAddress(InetAddress.getByAddress(socks.address.address()), socks.port.value);
        } catch (UnknownHostException e) {
            throw new IllegalStateException("Tor SOCKS proxy has an invalid address: " + socks, e);
        }
    }

    /**
     * Asks Tor to use new circuits for new connections (Tor's {@code SIGNAL NEWNYM}), so that they cannot be linked
     * to earlier connections by their circuits.
     *
     * <p>Existing connections, e.g. pooled keep-alive connections of an HTTP client, keep their circuits:
     * close them (or the client) to make use of the new circuits. Tor rate-limits this signal to once every
     * 10 seconds; a request within that time is delayed by Tor.
     *
     * <p>For identities that are independent of each other, prefer stream isolation via SOCKS credentials,
     * see {@link org.tbk.tor.socks.Socks5Socket#isolated(InetSocketAddress, String)}: it does not affect other
     * connections of the application and is not rate-limited.
     *
     * @throws IllegalStateException if the client has been closed, the signal could not be sent, or the calling
     *                               thread is interrupted (its interrupt status is preserved)
     */
    public void newIdentity() {
        if (closed.get()) {
            throw new IllegalStateException("Could not request a new identity from Tor: the client has been closed");
        }
        CompletableFuture<Void> done = new CompletableFuture<>();
        EnqueuedJob job = runtime.enqueue(TorCmd.Signal.NewNym.INSTANCE, done::completeExceptionally, _ -> done.complete(null));
        try {
            done.get();
        } catch (InterruptedException e) {
            job.cancel(new CancellationException("Interrupted"));
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while requesting a new identity from Tor", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Could not request a new identity from Tor", e.getCause());
        }
    }

    /**
     * Returns whether Tor has published the given onion service of this client, i.e. uploaded its descriptor to
     * a directory of the Tor network. Clients can reach it shortly after: other directories may receive the
     * descriptor a moment later.
     *
     * <p>Publishing takes a few seconds up to minutes after Tor has started. Note that a Tor client that tries to
     * reach an onion service before it is published asks each directory responsible for it only once within
     * 15 minutes: afterwards, the service seems unreachable to that client for the rest of this time.
     *
     * @param hiddenService an onion service of this client
     * @return true if it has been published, false if not yet, if it is not an onion service of this client or if
     *         the client has been closed
     */
    public boolean isPublished(HiddenServiceDefinition hiddenService) {
        if (closed.get()) {
            return false;
        }
        return hiddenService.getVirtualHost()
                .map(host -> host.endsWith(ONION_SUFFIX) ? host.substring(0, host.length() - ONION_SUFFIX.length()) : host)
                .filter(publishedOnionAddresses::contains)
                .isPresent();
    }

    /**
     * Returns the onion address (without ".onion") of a Tor {@code HS_DESC} event that reports an uploaded descriptor,
     * e.g. {@code "UPLOADED <address> <auth type> <directory> <descriptor id>"} (Tor control protocol).
     */
    static Optional<String> uploadedOnionAddress(String event) {
        String[] parts = event.trim().split("\\s+");
        int action = parts.length > 0 && "HS_DESC".equals(parts[0]) ? 1 : 0;
        if (parts.length > action + 1 && "UPLOADED".equals(parts[action])
                && ONION_ADDRESS_V3.matcher(parts[action + 1]).matches()) {
            return Optional.of(parts[action + 1]);
        }
        return Optional.empty();
    }

    /**
     * Stops Tor. Does nothing if the client has been closed before. Waits for Tor to stop even if the calling thread
     * is interrupted, and preserves its interrupt status.
     */
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        try {
            // join() is not interruptible: an interrupt must not leave tor running. It preserves the interrupt status.
            enqueue(Action.StopDaemon).join();
        } catch (CompletionException | CancellationException e) {
            log.warn("Error while stopping Tor", e.getCause() != null ? e.getCause() : e);
        } finally {
            runtime.unsubscribe(publicationObserver);
            release(workingDirectory);
        }
    }

    // whether the startup timeout is too short for the built-in policy to ever restart a stuck Tor;
    // what other policies intend is unknown
    static boolean leavesNoTimeForRestart(Duration startupTimeout, BootstrapStallPolicy policy) {
        return policy instanceof RestartAfterNoProgress restart && startupTimeout.compareTo(restart.timeout()) <= 0;
    }

    // a duration in seconds for log messages, e.g. "60", "1.5" or "0.1"
    static String seconds(Duration duration) {
        return BigDecimal.valueOf(duration.toMillis(), 3).stripTrailingZeros().toPlainString();
    }

    // whether the built-in policy restarts Tor so soon that a Tor that starts normally is restarted, too;
    // what other policies intend is unknown
    static boolean restartsHealthyTor(BootstrapStallPolicy policy) {
        return policy instanceof RestartAfterNoProgress restart
                && restart.timeout().compareTo(SHORTEST_SENSIBLE_STALL_TIMEOUT) < 0;
    }

    private void bootstrap(Duration timeout, BootstrapStallPolicy stallPolicy) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        try {
            execute(Action.StartDaemon, deadline);
            awaitReady(runtimeBootstrap(), stallPolicy, deadline, Clock.SYSTEM);
        } catch (BootstrapTimeoutException e) {
            throw new IllegalStateException(notReadyMessage(timeout, runtime.state().daemon.bootstrap, e.restarts()), e);
        } catch (TimeoutException e) {
            // Tor did not even start in time
            throw new IllegalStateException(notReadyMessage(timeout, runtime.state().daemon.bootstrap, 0), e);
        }
    }

    // package-private for tests
    Bootstrap runtimeBootstrap() {
        return new RuntimeBootstrap();
    }

    private final class RuntimeBootstrap implements Bootstrap {
        @Override
        public boolean isReady() {
            return runtime.isReady();
        }

        @Override
        public int progress() {
            return runtime.state().daemon.bootstrap;
        }

        @Override
        public void restart(long deadline) throws InterruptedException, TimeoutException {
            execute(Action.RestartDaemon, deadline);
        }
    }

    private void execute(Action action, long deadline) throws InterruptedException, TimeoutException {
        try {
            enqueue(action).get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (ExecutionException e) {
            String verb = action == Action.RestartDaemon ? "restart" : "start";
            throw new IllegalStateException("Could not " + verb + " Tor", e.getCause());
        }
    }

    // kmp-tor's blocking variants consume the interrupt status of the calling thread: wait on an own future instead
    private CompletableFuture<Void> enqueue(Action action) {
        CompletableFuture<Void> done = new CompletableFuture<>();
        runtime.enqueue(action, done::completeExceptionally, _ -> done.complete(null));
        return done;
    }

    /**
     * The view of a starting Tor that {@link #awaitReady(Bootstrap, BootstrapStallPolicy, long, Clock)} needs.
     */
    interface Bootstrap {
        boolean isReady();

        /**
         * Returns Tor's bootstrap progress in percent.
         */
        int progress();

        void restart(long deadline) throws InterruptedException, TimeoutException;
    }

    /**
     * A source of time, replaceable in tests.
     */
    interface Clock {
        Clock SYSTEM = new Clock() {
            @Override
            public long nanoTime() {
                return System.nanoTime();
            }

            @Override
            public void sleep(Duration duration) throws InterruptedException {
                Thread.sleep(duration);
            }
        };

        long nanoTime();

        void sleep(Duration duration) throws InterruptedException;
    }

    /**
     * Tells that Tor was not ready by the deadline, and how often it has been restarted until then.
     */
    static final class BootstrapTimeoutException extends TimeoutException {
        private static final long serialVersionUID = 1L;

        private final int restarts;

        BootstrapTimeoutException(int restarts, Throwable causeOrNull) {
            this.restarts = restarts;
            initCause(causeOrNull);
        }

        int restarts() {
            return restarts;
        }
    }

    /**
     * Waits until Tor is ready, and restarts it whenever the policy decides so.
     *
     * @throws BootstrapTimeoutException if Tor is not ready by the deadline
     */
    static void awaitReady(Bootstrap tor, BootstrapStallPolicy policy, long deadline, Clock clock)
            throws InterruptedException, BootstrapTimeoutException {
        long startedAt = clock.nanoTime();
        int progress = tor.progress();
        long progressedAt = startedAt;
        int restarts = 0;
        while (!tor.isReady()) {
            long now = clock.nanoTime();
            if (now - deadline >= 0) {
                throw new BootstrapTimeoutException(restarts, null);
            }
            int currentProgress = tor.progress();
            if (currentProgress != progress) {
                progress = currentProgress;
                progressedAt = now;
            }
            BootstrapStatus status = new BootstrapStatus(progress, Duration.ofNanos(now - progressedAt),
                    Duration.ofNanos(now - startedAt), restarts, Duration.ofNanos(deadline - now));
            if (decide(policy, status) == BootstrapStallPolicy.Action.RESTART) {
                restarts++;
                log.warn("Restarting Tor as decided by the stall policy (bootstrapped {}%, no progress for {}, restart {})",
                        progress, status.sinceLastProgress(), restarts);
                try {
                    tor.restart(deadline);
                } catch (TimeoutException e) {
                    throw new BootstrapTimeoutException(restarts, e);
                }
                progress = tor.progress();
                progressedAt = clock.nanoTime();
            }
            clock.sleep(READY_POLL_INTERVAL);
        }
    }

    private static BootstrapStallPolicy.Action decide(BootstrapStallPolicy policy, BootstrapStatus status) {
        BootstrapStallPolicy.Action action;
        try {
            action = policy.decide(status);
        } catch (RuntimeException e) {
            throw new IllegalStateException("Could not start Tor: the stall policy failed", e);
        }
        if (action == null) {
            throw new IllegalStateException("Could not start Tor: the stall policy returned no action");
        }
        return action;
    }

    static String notReadyMessage(Duration timeout, int bootstrapProgress, int restarts) {
        String message = "Tor did not become ready within " + timeout + ": bootstrapped " + bootstrapProgress + "%";
        if (restarts > 0) {
            // the progress is the one of the restarted Tor: an earlier run may have got further
            message += " after " + restarts + (restarts == 1 ? " restart" : " restarts");
        }
        if (bootstrapProgress < BOOTSTRAP_CONNECTED_TO_RELAY) {
            return message + ", could not connect to any relay (is the network unavailable or is Tor blocked?)";
        }
        return message;
    }

    private static TorRuntime createRuntime(File workingDirectory, List<HiddenServiceDefinition> hiddenServices) {
        TorRuntime.Environment environment = TorRuntime.Environment.Builder(
                workingDirectory,
                new File(workingDirectory, "cache"),
                ResourceLoaderTorExec::getOrCreate,
                // completes the futures of enqueued jobs right away, on kmp-tor's thread
                env -> env.defaultEventExecutor = OnEvent.Executor.Immediate.INSTANCE
        );

        // returns the existing runtime (and ignores this configuration) if one was created for the environment before
        return TorRuntime.Builder(environment, builder -> builder
                .config((config, env) -> configure(config, hiddenServices))
                // tor only reports events that have been requested: publication of onion services (see isPublished)
                .required(TorEvent.HS_DESC.INSTANCE)
                .observerStatic(RuntimeEvent.ERROR.INSTANCE, it -> log.warn("Tor runtime error", it))
                .observerStatic(RuntimeEvent.LOG.WARN.INSTANCE, EmbeddedTorClient::logWarn)
                .observerStatic(RuntimeEvent.LOG.INFO.INSTANCE, EmbeddedTorClient::logInfo));
    }

    static void configure(TorConfig.BuilderScope config, List<HiddenServiceDefinition> hiddenServices) {
        // let tor choose a free port: kmp-tor would use 9050 if it seems to be free, but another tor starting at the same
        // time can bind it first, and starting fails with "Failed to bind one of the listener ports".
        // __SocksPort is tor's variant of SocksPort that SAVECONF does not write to the torrc; kmp-tor uses it, too.
        config.configure(TorOption.__SocksPort.INSTANCE, BuilderScopePort.Socks::auto);
        hiddenServices.forEach(it -> configureHiddenService(config, it));
    }

    private static void configureHiddenService(TorConfig.BuilderScope config, HiddenServiceDefinition hiddenService) {
        // kmp-tor configures the target port only: tor forwards to 127.0.0.1, see requireLocalTarget
        config.tryConfigure(TorOption.HiddenServiceDir.INSTANCE, hs -> hs
                .directory(hiddenService.getDirectory().getAbsoluteFile())
                .version(ONION_SERVICE_VERSION)
                .port(Port.get(hiddenService.getVirtualPort()), port -> port.target(Port.get(hiddenService.getPort()))));
    }

    private static synchronized void acquire(File workingDirectory, List<HiddenServiceDefinition> hiddenServices) {
        if (RUNNING_WORKING_DIRECTORIES.containsKey(workingDirectory)) {
            throw new IllegalStateException("Tor is already running in working directory " + workingDirectory);
        }

        List<String> configuration = hiddenServices.stream()
                .map(it -> String.format("%s %d %d", it.getDirectory().getAbsolutePath(), it.getVirtualPort(), it.getPort()))
                .toList();
        List<String> existingConfiguration = CONFIGURATION_BY_WORKING_DIRECTORY.get(workingDirectory);
        if (existingConfiguration != null && !existingConfiguration.equals(configuration)) {
            throw new IllegalStateException(String.format(
                    "Working directory %s has been used with other onion services before in this JVM: "
                            + "use another working directory to start Tor with different onion services", workingDirectory));
        }

        FileChannel lock = lockAgainstOtherProcesses(workingDirectory);
        // only now tor's runtime is created, which fixes the configuration of the working directory
        CONFIGURATION_BY_WORKING_DIRECTORY.putIfAbsent(workingDirectory, configuration);
        RUNNING_WORKING_DIRECTORIES.put(workingDirectory, lock);
    }

    /**
     * Two tor processes cannot share a working directory: the second one would fail with an obscure error.
     */
    private static FileChannel lockAgainstOtherProcesses(File workingDirectory) {
        Path lockFile = workingDirectory.toPath().resolve(LOCK_FILE_NAME);
        FileChannel channel = null;
        boolean locked = false;
        try {
            createDirectories(workingDirectory.toPath());
            channel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            if (channel.tryLock() == null) {
                throw new IllegalStateException("Tor is already running in working directory " + workingDirectory
                        + " in another process");
            }
            locked = true;
            return channel;
        } catch (OverlappingFileLockException e) {
            throw new IllegalStateException("Working directory " + workingDirectory + " is locked by this JVM", e);
        } catch (IOException e) {
            throw new IllegalStateException("Could not lock working directory " + workingDirectory, e);
        } finally {
            if (!locked) {
                closeQuietly(channel);
            }
        }
    }

    private static void createDirectories(Path directory) throws IOException {
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            // tor's data must only be accessible by the owner
            Files.createDirectories(directory, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        } else {
            Files.createDirectories(directory);
        }
    }

    private static synchronized void release(File workingDirectory) {
        closeQuietly(RUNNING_WORKING_DIRECTORIES.remove(workingDirectory));
    }

    private static void closeQuietly(FileChannel channelOrNull) {
        if (channelOrNull == null) {
            return;
        }
        try {
            channelOrNull.close(); // releases the lock
        } catch (IOException e) {
            log.warn("Could not release lock of Tor working directory", e);
        }
    }

    /**
     * kmp-tor lets onion services forward traffic to {@code 127.0.0.1} only. The service must listen there, either
     * directly or on all interfaces (a wildcard address).
     */
    static void requireLocalTarget(HiddenServiceDefinition hiddenService) {
        InetAddress host;
        try {
            host = InetAddress.getByName(hiddenService.getHost());
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("Cannot resolve host of hidden service " + hiddenService.getName(), e);
        }
        if (!host.isAnyLocalAddress() && !"127.0.0.1".equals(host.getHostAddress())) {
            throw new IllegalArgumentException(String.format(
                    "Hidden service '%s' targets host '%s': embedded Tor forwards onion service traffic to 127.0.0.1, "
                            + "hence the service must listen on 127.0.0.1 or on all interfaces",
                    hiddenService.getName(), hiddenService.getHost()));
        }
    }

    @SuppressFBWarnings(value = "SECCRLFLOG", justification = "Log messages are emitted by the Tor process itself.")
    private static void logWarn(String message) {
        log.warn("{}", message);
    }

    @SuppressFBWarnings(value = "SECCRLFLOG", justification = "Log messages are emitted by the Tor process itself.")
    private static void logInfo(String message) {
        log.debug("{}", message);
    }
}
