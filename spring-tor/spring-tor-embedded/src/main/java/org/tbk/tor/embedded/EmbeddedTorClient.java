package org.tbk.tor.embedded;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.matthewnelson.kmp.tor.resource.exec.tor.ResourceLoaderTorExec;
import io.matthewnelson.kmp.tor.runtime.Action;
import io.matthewnelson.kmp.tor.runtime.RuntimeEvent;
import io.matthewnelson.kmp.tor.runtime.TorRuntime;
import io.matthewnelson.kmp.tor.runtime.core.config.TorConfig;
import io.matthewnelson.kmp.tor.runtime.core.config.TorOption;
import io.matthewnelson.kmp.tor.runtime.core.config.builder.BuilderScopePort;
import io.matthewnelson.kmp.tor.runtime.core.ctrl.TorCmd;
import io.matthewnelson.kmp.tor.runtime.core.net.IPSocketAddress;
import io.matthewnelson.kmp.tor.runtime.core.net.Port;
import io.matthewnelson.kmp.tor.runtime.core.util.TorCmdUtil;
import lombok.extern.slf4j.Slf4j;
import org.tbk.tor.TorClient;
import org.tbk.tor.hs.HiddenServiceDefinition;

import java.io.Closeable;
import java.io.File;
import java.io.InterruptedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static java.util.Objects.requireNonNull;

/**
 * A {@link TorClient} that runs Tor as a child process of the application, managed by
 * <a href="https://github.com/05nelsonm/kmp-tor">kmp-tor</a>.
 *
 * <p>The Tor executable is provided by kmp-tor's resource artifacts and extracted into the working directory.
 * Onion services are configured when Tor starts and point at a port on the loopback interface.
 *
 * <p>kmp-tor keeps a single Tor runtime per working directory for the lifetime of the JVM, and its configuration
 * is fixed when it is first created. Hence, a working directory can only be used by one running client at a time,
 * and only ever with the same onion services.
 */
@Slf4j
public final class EmbeddedTorClient implements TorClient, Closeable {

    private static final int ONION_SERVICE_VERSION = 3;

    private static final Duration READY_POLL_INTERVAL = Duration.ofMillis(100);

    // guarded by "EmbeddedTorClient.class"
    private static final Map<File, List<String>> CONFIGURATION_BY_WORKING_DIRECTORY = new HashMap<>();

    // guarded by "EmbeddedTorClient.class"
    private static final Set<File> RUNNING_WORKING_DIRECTORIES = new HashSet<>();

    private final File workingDirectory;

    private final TorRuntime runtime;

    private EmbeddedTorClient(File workingDirectory, TorRuntime runtime) {
        this.workingDirectory = requireNonNull(workingDirectory);
        this.runtime = requireNonNull(runtime);
    }

    /**
     * Starts Tor and waits until it has bootstrapped and is ready to route traffic.
     *
     * @param workingDirectory directory for Tor's executable, data and cache
     * @param hiddenServices   onion services to publish; they must target a loopback (or wildcard) address
     * @param startupTimeout   how long to wait for Tor to become ready
     * @return a running client; close it to stop Tor
     * @throws IllegalArgumentException if a hidden service targets a non-loopback address
     * @throws IllegalStateException    if Tor cannot be started or does not become ready in time, or if the
     *                                  working directory is in use or was used with other onion services before
     */
    public static EmbeddedTorClient start(File workingDirectory,
                                          List<HiddenServiceDefinition> hiddenServices,
                                          Duration startupTimeout) {
        requireNonNull(startupTimeout);
        hiddenServices.forEach(EmbeddedTorClient::requireLocalTarget);

        File directory = workingDirectory.getAbsoluteFile().toPath().normalize().toFile();
        acquire(directory, hiddenServices);

        EmbeddedTorClient client = null;
        try {
            client = new EmbeddedTorClient(directory, createRuntime(directory, hiddenServices));
            Action.startDaemonSync(client.runtime);
            client.awaitReady(startupTimeout);
            return client;
        } catch (Throwable e) {
            throw abort(client, directory, e);
        }
    }

    /**
     * Stops tor (if started) and releases the working directory after a failed start.
     *
     * @return the exception to throw
     */
    private static IllegalStateException abort(EmbeddedTorClient clientOrNull, File workingDirectory, Throwable cause) {
        // kmp-tor might have consumed the interrupt flag already, hence the causal chain is inspected as well
        boolean interrupted = Thread.interrupted() || isInterruption(cause);
        try {
            if (clientOrNull != null) {
                clientOrNull.close();
            } else {
                release(workingDirectory);
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        if (interrupted) {
            return new IllegalStateException("Interrupted while starting Tor", cause);
        }
        if (cause instanceof IllegalStateException e) {
            return e;
        }
        return new IllegalStateException("Could not start Tor", cause);
    }

    private static boolean isInterruption(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof InterruptedException || cause instanceof InterruptedIOException) {
                return true;
            }
        }
        return false;
    }

    @Override
    public InetSocketAddress getSocksAddress() {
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
     * @throws IllegalStateException if Tor is not running or the signal could not be sent
     */
    public void newIdentity() {
        try {
            TorCmdUtil.executeSync(runtime, TorCmd.Signal.NewNym.INSTANCE);
        } catch (Throwable e) {
            if (isInterruption(e)) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("Could not request a new identity from Tor", e);
        }
    }

    /**
     * Stops Tor. Does nothing if it is not running. Preserves the interrupt status of the calling thread.
     */
    @Override
    public void close() {
        // an interrupt would abort stopping tor and leave it running: stop it and restore the flag afterwards
        boolean interrupted = Thread.interrupted();
        try {
            Action.stopDaemonSync(runtime);
        } catch (Throwable e) {
            log.warn("Error while stopping Tor", e);
        } finally {
            release(workingDirectory);
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void awaitReady(Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (!runtime.isReady()) {
            if (System.nanoTime() - deadline > 0) {
                throw new IllegalStateException("Tor did not become ready within " + timeout);
            }
            Thread.sleep(READY_POLL_INTERVAL.toMillis());
        }
    }

    private static TorRuntime createRuntime(File workingDirectory, List<HiddenServiceDefinition> hiddenServices) {
        TorRuntime.Environment environment = TorRuntime.Environment.Builder(
                workingDirectory,
                new File(workingDirectory, "cache"),
                ResourceLoaderTorExec::getOrCreate
        );

        // returns the existing runtime (and ignores this configuration) if one was created for the environment before
        return TorRuntime.Builder(environment, builder -> builder
                .config((config, env) -> configure(config, hiddenServices))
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
        config.tryConfigure(TorOption.HiddenServiceDir.INSTANCE, hs -> hs
                .directory(hiddenService.getDirectory().getAbsoluteFile())
                .version(ONION_SERVICE_VERSION)
                .port(Port.get(hiddenService.getVirtualPort()), port -> port.target(Port.get(hiddenService.getPort()))));
    }

    private static synchronized void acquire(File workingDirectory, List<HiddenServiceDefinition> hiddenServices) {
        if (RUNNING_WORKING_DIRECTORIES.contains(workingDirectory)) {
            throw new IllegalStateException("Tor is already running in working directory " + workingDirectory);
        }

        List<String> configuration = hiddenServices.stream()
                .map(it -> String.format("%s %d %d", it.getDirectory().getAbsolutePath(), it.getVirtualPort(), it.getPort()))
                .toList();
        List<String> existingConfiguration = CONFIGURATION_BY_WORKING_DIRECTORY.putIfAbsent(workingDirectory, configuration);
        if (existingConfiguration != null && !existingConfiguration.equals(configuration)) {
            throw new IllegalStateException(String.format(
                    "Working directory %s has been used with other onion services before in this JVM: "
                            + "use another working directory to start Tor with different onion services", workingDirectory));
        }

        RUNNING_WORKING_DIRECTORIES.add(workingDirectory);
    }

    private static synchronized void release(File workingDirectory) {
        RUNNING_WORKING_DIRECTORIES.remove(workingDirectory);
    }

    /**
     * kmp-tor lets onion services target a port on the loopback interface only.
     */
    static void requireLocalTarget(HiddenServiceDefinition hiddenService) {
        InetAddress host;
        try {
            host = InetAddress.getByName(hiddenService.getHost());
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("Cannot resolve host of hidden service " + hiddenService.getName(), e);
        }
        if (!host.isLoopbackAddress() && !host.isAnyLocalAddress()) {
            throw new IllegalArgumentException(String.format(
                    "Hidden service '%s' targets host '%s': embedded Tor only supports targets on the loopback interface",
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
