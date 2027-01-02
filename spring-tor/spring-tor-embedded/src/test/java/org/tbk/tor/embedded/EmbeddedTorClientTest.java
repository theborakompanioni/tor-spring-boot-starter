package org.tbk.tor.embedded;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.matthewnelson.kmp.tor.runtime.core.config.TorConfig;
import io.matthewnelson.kmp.tor.runtime.core.ctrl.Reply;
import io.matthewnelson.kmp.tor.runtime.core.net.Port;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.TorStartException;
import org.tbk.tor.embedded.BootstrapStallPolicy.Action;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongUnaryOperator;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EmbeddedTorClientTest {

    private static final long SECOND = Duration.ofSeconds(1).toNanos();

    private static final BootstrapStallPolicy RESTART_AFTER_A_MINUTE = BootstrapStallPolicy.restartAfterNoProgress(Duration.ofSeconds(60));

    private static OnionServiceDefinition onionServiceTargeting(String host) {
        return OnionServiceDefinition.builder()
                .name("test")
                .directory(new File("build/tmp/embedded-tor-client-test/test"))
                .virtualPort(80)
                .host(host)
                .port(8080)
                .build();
    }

    @Test
    void itShouldLetTorChooseTheSocksPort() {
        TorConfig config = TorConfig.Builder(builder -> EmbeddedTorClient.configure(builder, List.of(), null));

        // kmp-tor would default to 9050 if that port seems free, which races with other tor processes starting
        // at the same time (e.g. tests running in parallel): only one of them can bind the port
        assertThat(config.toString(), containsString("__SocksPort auto"));
    }

    @Test
    void itShouldKeepTheSocksPortOfARestartedTor() {
        TorConfig config = TorConfig.Builder(builder -> EmbeddedTorClient.configure(builder, List.of(), Port.Ephemeral.get(21080)));

        assertThat(config.toString(), containsString("__SocksPort 21080"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1", "0.0.0.0", "::"})
    void itShouldAcceptTargetsTorCanForwardTo(String host) {
        assertDoesNotThrow(() -> EmbeddedTorClient.requireLocalTarget(onionServiceTargeting(host)));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "127.0.0.2", // loopback, but tor forwards to 127.0.0.1 only
            "::1",
            "192.0.2.1", // TEST-NET-1
            "2001:db8::1" // IPv6 documentation prefix
    })
    void itShouldRejectTargetsTorDoesNotForwardTo(String host) {
        OnionServiceDefinition onionService = onionServiceTargeting(host);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> EmbeddedTorClient.requireLocalTarget(onionService));

        assertThat(e.getMessage(), allOf(
                startsWith("Onion service 'test' targets host"),
                containsString("forwards onion service traffic to 127.0.0.1")));
    }

    @Test
    void itShouldRejectUnresolvableTargets() {
        // the ".invalid" top level domain is guaranteed to never resolve (RFC 2606)
        OnionServiceDefinition onionService = onionServiceTargeting("tor-spring-boot-starter.invalid");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> EmbeddedTorClient.requireLocalTarget(onionService));

        assertThat(e.getMessage(), containsString("Cannot resolve host of onion service test"));
    }

    @Test
    void itShouldRejectInvalidTargetBeforeStartingTor() {
        File workingDirectory = new File("build/tmp/embedded-tor-client-test");
        List<OnionServiceDefinition> onionServices = List.of(onionServiceTargeting("192.0.2.1"));
        Duration timeout = Duration.ofSeconds(1);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> EmbeddedTorClient.start(workingDirectory, onionServices, timeout));

        assertThat(e.getMessage(), containsString("127.0.0.1"));
    }

    @Test
    void itShouldRefuseWorkingDirectoryLockedInThisJvm() throws IOException {
        File workingDirectory = new File("build/tmp/embedded-tor-client-test/locked-in-jvm");
        Path lockFile = lockFile(workingDirectory);
        Duration timeout = Duration.ofSeconds(1);

        try (FileChannel channel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var _ = channel.lock()) {
            TorStartException e = assertThrows(TorStartException.class,
                    () -> EmbeddedTorClient.start(workingDirectory, List.of(), timeout));

            assertThat(e.getMessage(), containsString("is locked by this JVM"));
            assertThat(e.getAction(), containsString("use another one"));
        }
    }

    @Test
    void itShouldTellWhyTheWorkingDirectoryCannotBeUsed(@TempDir Path directory) throws IOException {
        File notADirectory = Files.createFile(directory.resolve("file")).toFile();
        Duration timeout = Duration.ofSeconds(1);

        TorStartException e = assertThrows(TorStartException.class,
                () -> EmbeddedTorClient.start(notADirectory, List.of(), timeout));

        assertThat(e.getMessage(), is("Could not lock working directory " + notADirectory
                + ": java.nio.file.FileAlreadyExistsException: " + notADirectory));
        assertThat(e.getCause(), is(instanceOf(IOException.class)));
    }

    @Test
    void itShouldTellTheReasonOfFailuresInOneLine() {
        // the message of kmp-tor: "jobName: LOADCONF\nreplies: [\n    552 Invalid config file\n]"
        Throwable rejectedByTor = Reply.Error.get(List.of(Reply.of("552", "Invalid config file")), "LOADCONF");

        assertThat(EmbeddedTorClient.reason(rejectedByTor), is("Invalid config file"));
        assertThat(EmbeddedTorClient.reason(new IOException("Tor exited early...")), is("java.io.IOException: Tor exited early..."));
    }

    @Test
    void itShouldNotHideAFailureWithoutReason() {
        Throwable rejectedWithoutReason = Reply.Error.get(List.of(Reply.of("552", ""), Reply.of("552", " ")), "LOADCONF");

        assertThat(EmbeddedTorClient.reason(rejectedWithoutReason), is(rejectedWithoutReason.toString()));
    }

    @Test
    void itShouldTellTheRootCauseOfUnexpectedFailures() {
        IOException failure = new IOException("boom");

        assertThat(EmbeddedTorClient.reasonWithRootCause(failure), is("java.io.IOException: boom"));
        assertThat(EmbeddedTorClient.reasonWithRootCause(new IllegalStateException("outer", new IllegalArgumentException("inner", failure))),
                is("java.lang.IllegalStateException: outer (root cause: java.io.IOException: boom)"));
    }

    @Test
    void itShouldNotFixOnionServicesOfWorkingDirectoryIfStartIsRefused() throws IOException {
        File workingDirectory = new File("build/tmp/embedded-tor-client-test/locked-then-other-services");
        Path lockFile = lockFile(workingDirectory);
        Duration timeout = Duration.ofSeconds(1);
        List<OnionServiceDefinition> servicesA = List.of(onionServiceTargeting("127.0.0.1"));
        List<OnionServiceDefinition> servicesB = List.of();

        try (FileChannel channel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var _ = channel.lock()) {
            assertThrows(TorStartException.class, () -> EmbeddedTorClient.start(workingDirectory, servicesA, timeout));

            // tor has not run in this working directory, hence it may still be used with other onion services
            TorStartException e = assertThrows(TorStartException.class,
                    () -> EmbeddedTorClient.start(workingDirectory, servicesB, timeout));
            assertThat(e.getMessage(), containsString("is locked by this JVM"));
        }
    }

    @Test
    @SuppressFBWarnings(value = "COMMAND_INJECTION", justification = "starts this JVM's java executable")
    void itShouldRefuseWorkingDirectoryInUseByAnotherProcess() throws IOException, InterruptedException {
        File workingDirectory = new File("build/tmp/embedded-tor-client-test/locked-by-other-process");
        Path lockFile = lockFile(workingDirectory);
        Duration timeout = Duration.ofSeconds(1);

        Process other = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"),
                LockHolder.class.getName(),
                lockFile.toString()
        ).redirectErrorStream(true).start();
        try (BufferedReader output = new BufferedReader(new InputStreamReader(other.getInputStream(), StandardCharsets.UTF_8))) {
            assertThat("other process holds the lock", output.readLine(), is(LockHolder.LOCKED));

            TorStartException e = assertThrows(TorStartException.class,
                    () -> EmbeddedTorClient.start(workingDirectory, List.of(), timeout));

            assertThat(e.getMessage(), containsString("in another process"));
        } finally {
            other.getOutputStream().close(); // lets the other process exit
            assertThat(other.waitFor(10, TimeUnit.SECONDS), is(true));
        }
    }

    private static Path lockFile(File workingDirectory) throws IOException {
        Path directory = workingDirectory.getAbsoluteFile().toPath();
        Files.createDirectories(directory);
        return directory.resolve(".tor-client.lock");
    }

    /**
     * Holds the lock on the given file until its standard input is closed.
     */
    public static final class LockHolder {
        static final String LOCKED = "locked";

        public static void main(String[] args) throws IOException {
            try (FileChannel channel = FileChannel.open(Path.of(args[0]), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 var _ = channel.lock();
                 OutputStream signal = new FileOutputStream(FileDescriptor.out)) {
                signal.write((LOCKED + "\n").getBytes(StandardCharsets.UTF_8));
                signal.flush();
                System.in.readAllBytes();
            }
        }
    }

    @Test
    void itShouldNotRestartTorThatIsReady() throws InterruptedException, TimeoutException {
        FakeTor tor = new FakeTor(_ -> 100).readyAt(0);

        EmbeddedTorClient.awaitReady(tor, RESTART_AFTER_A_MINUTE, 60 * SECOND, tor);

        assertThat(tor.restarts, is(empty()));
    }

    @ParameterizedTest
    @ValueSource(ints = {
            0, // starting
            5, // connecting to a relay
            14, // handshaking with a relay
            29, // last progress before downloading the consensus
            40, // downloading the certificates of the directory authorities
            45, // asking for relay descriptors
            56, // downloading relay descriptors
            80, // connecting to a relay to build circuits
            95 // building a circuit
    })
    void itShouldRestartTorThatMakesNoProgress(int stuckAt) throws InterruptedException, TimeoutException {
        // gets there within seconds, then stuck until restarted, then ready within seconds
        FakeTor tor = new FakeTor(now -> now < 10 * SECOND ? 0 : stuckAt);
        tor.onRestart = () -> tor.progressing(_ -> 100).readyAt(tor.now + 5 * SECOND);

        EmbeddedTorClient.awaitReady(tor, RESTART_AFTER_A_MINUTE, 120 * SECOND, tor);

        // a minute after the last progress
        assertThat(tor.restarts, contains(stuckAt == 0 ? 60 * SECOND : 70 * SECOND));
    }

    @Test
    void itShouldNotRestartTorThatMakesProgressSlowly() throws InterruptedException, TimeoutException {
        // e.g. on a slow network: a step every 50 seconds
        FakeTor tor = new FakeTor(now -> 5 * (now / (50 * SECOND))).readyAt(900 * SECOND);

        EmbeddedTorClient.awaitReady(tor, RESTART_AFTER_A_MINUTE, 1000 * SECOND, tor);

        assertThat(tor.restarts, is(empty()));
    }

    @ParameterizedTest
    @ValueSource(ints = {30, 39})
    void itShouldNotRestartTorThatIsDownloadingTheConsensus(int progress)
            throws InterruptedException, TimeoutException {
        // tor reports no progress while it downloads the consensus: that takes longer than a minute on a slow network,
        // and a restart would start the download from scratch
        FakeTor tor = new FakeTor(now -> now < 3 * SECOND ? 5 : progress).readyAt(300 * SECOND);

        EmbeddedTorClient.awaitReady(tor, RESTART_AFTER_A_MINUTE, 400 * SECOND, tor);

        assertThat(tor.restarts, is(empty()));
    }

    @Test
    void itShouldRestartTorThatMakesNoProgressAfterDownloadingTheConsensus() throws InterruptedException, TimeoutException {
        // the time it takes to download the consensus does not count
        FakeTor tor = new FakeTor(now -> now < 100 * SECOND ? 30 : 56);
        tor.onRestart = () -> tor.progressing(_ -> 100).readyAt(tor.now + 5 * SECOND);

        EmbeddedTorClient.awaitReady(tor, RESTART_AFTER_A_MINUTE, 200 * SECOND, tor);

        assertThat(tor.restarts, contains(160 * SECOND));
    }

    @Test
    void itShouldRestartRepeatedlyUntilTheDeadline() {
        FakeTor tor = new FakeTor(_ -> 5);

        assertThrows(TimeoutException.class, () -> EmbeddedTorClient.awaitReady(tor, RESTART_AFTER_A_MINUTE, 200 * SECOND, tor));

        assertThat(tor.restarts, contains(60 * SECOND, 120 * SECOND, 180 * SECOND));
    }

    @Test
    void itShouldTimeOutWithoutRestartIfDeadlineHasPassed() {
        FakeTor tor = new FakeTor(_ -> 0);

        assertThrows(TimeoutException.class, () -> EmbeddedTorClient.awaitReady(tor, RESTART_AFTER_A_MINUTE, 0, tor));

        assertThat(tor.restarts, is(empty()));
    }

    @Test
    void itShouldTellThePolicyTheBootstrapStatus() {
        FakeTor tor = new FakeTor(now -> now < 10 * SECOND ? 0 : 56);
        List<BootstrapStatus> asked = new ArrayList<>();

        assertThrows(TimeoutException.class, () -> EmbeddedTorClient.awaitReady(tor, status -> {
            asked.add(status);
            return Action.WAIT;
        }, 30 * SECOND, tor));

        assertThat(asked.getFirst(), is(new BootstrapStatus(0, Duration.ZERO, Duration.ZERO, 0, Duration.ofSeconds(30))));
        // the last poll before the deadline: 29.9s
        assertThat(asked.getLast(), is(new BootstrapStatus(56, Duration.ofMillis(19_900), Duration.ofMillis(29_900), 0, Duration.ofMillis(100))));
        assertThat(asked, hasSize(300));
    }

    @Test
    void itShouldCountRestartsAndMeasureProgressAnewAfterARestart() {
        FakeTor tor = new FakeTor(_ -> 5);
        List<BootstrapStatus> asked = new ArrayList<>();

        assertThrows(TimeoutException.class, () -> EmbeddedTorClient.awaitReady(tor, status -> {
            asked.add(status);
            return status.sinceLastProgress().compareTo(Duration.ofSeconds(10)) >= 0 ? Action.RESTART : Action.WAIT;
        }, 35 * SECOND, tor));

        assertThat(tor.restarts, contains(10 * SECOND, 20 * SECOND, 30 * SECOND));
        assertThat(asked.getLast().restarts(), is(3));
        // the poll after the first restart: 10.1s
        BootstrapStatus afterFirstRestart = asked.get(101);
        assertThat(afterFirstRestart.restarts(), is(1));
        assertThat(afterFirstRestart.sinceLastProgress(), is(Duration.ofMillis(100)));
        assertThat(afterFirstRestart.sinceStart(), is(Duration.ofMillis(10_100)));
    }

    @Test
    void itShouldTimeOutIfPolicyAlwaysRestarts() {
        FakeTor tor = new FakeTor(_ -> 5);

        assertThrows(TimeoutException.class, () -> EmbeddedTorClient.awaitReady(tor, _ -> Action.RESTART, 5 * SECOND, tor));

        assertThat(tor.restarts, hasSize(50));
    }

    @Test
    void itShouldTellHowOftenTorWasRestartedIfItTimesOut() {
        FakeTor tor = new FakeTor(_ -> 5);

        EmbeddedTorClient.BootstrapTimeoutException e = assertThrows(EmbeddedTorClient.BootstrapTimeoutException.class,
                () -> EmbeddedTorClient.awaitReady(tor, RESTART_AFTER_A_MINUTE, 200 * SECOND, tor));

        assertThat(e.restarts(), is(3));
    }

    @Test
    void itShouldTellThatTorWasNotRestartedIfItTimesOut() {
        FakeTor tor = new FakeTor(_ -> 5);

        EmbeddedTorClient.BootstrapTimeoutException e = assertThrows(EmbeddedTorClient.BootstrapTimeoutException.class,
                () -> EmbeddedTorClient.awaitReady(tor, BootstrapStallPolicy.neverRestart(), 200 * SECOND, tor));

        assertThat(e.restarts(), is(0));
    }

    @Test
    void itShouldCountTheRestartThatTimesOut() {
        TimeoutException failure = new TimeoutException("restart timed out");
        FakeTor tor = new FakeTor(_ -> 5).failingToRestartWith(failure);

        EmbeddedTorClient.BootstrapTimeoutException e = assertThrows(EmbeddedTorClient.BootstrapTimeoutException.class,
                () -> EmbeddedTorClient.awaitReady(tor, RESTART_AFTER_A_MINUTE, 200 * SECOND, tor));

        assertThat(e.restarts(), is(1));
        assertThat(e.getCause(), is(sameInstance(failure)));
        assertThat(tor.restarts, contains(60 * SECOND));
    }

    @Test
    void itShouldFailIfPolicyThrows() {
        FakeTor tor = new FakeTor(_ -> 5);
        IllegalArgumentException failure = new IllegalArgumentException("boom");

        TorStartException e = assertThrows(TorStartException.class, () -> EmbeddedTorClient.awaitReady(tor, _ -> {
            throw failure;
        }, 60 * SECOND, tor));

        assertThat(e.getMessage(), containsString("stall policy failed"));
        assertThat(e.getCause(), is(sameInstance(failure)));
        assertThat(tor.restarts, is(empty()));
    }

    @Test
    void itShouldFailIfPolicyReturnsNoAction() {
        FakeTor tor = new FakeTor(_ -> 5);

        TorStartException e = assertThrows(TorStartException.class,
                () -> EmbeddedTorClient.awaitReady(tor, _ -> null, 60 * SECOND, tor));

        assertThat(e.getMessage(), containsString("stall policy returned no action"));
        assertThat(tor.restarts, is(empty()));
    }

    @Test
    void itShouldNotAskThePolicyIfTorIsReady() throws InterruptedException, TimeoutException {
        FakeTor tor = new FakeTor(_ -> 100).readyAt(0);

        EmbeddedTorClient.awaitReady(tor, _ -> {
            throw new AssertionError("not asked");
        }, 60 * SECOND, tor);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void itShouldTellTheProgressOfASlowStart(CapturedOutput output) throws InterruptedException, TimeoutException {
        FakeTor tor = new FakeTor(now -> now < 15 * SECOND ? 30 : 75).readyAt(25 * SECOND);

        EmbeddedTorClient.awaitReady(tor, RESTART_AFTER_A_MINUTE, 60 * SECOND, tor);

        List<String> progress = output.getAll().lines().filter(it -> it.contains("Tor is starting")).toList();
        assertThat(progress, contains(containsString("Tor is starting: 30%"), containsString("Tor is starting: 75%")));
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void itShouldNotTellTheProgressOfAFastStart(CapturedOutput output) throws InterruptedException, TimeoutException {
        FakeTor tor = new FakeTor(now -> now / SECOND * 10).readyAt(9 * SECOND);

        EmbeddedTorClient.awaitReady(tor, RESTART_AFTER_A_MINUTE, 60 * SECOND, tor);

        assertThat(output.getAll(), not(containsString("Tor is starting")));
    }

    @Test
    void itShouldExplainWhyTorIsNotReady() {
        assertThat(EmbeddedTorClient.notReadyMessage(Duration.ofMinutes(2), 5, 0), allOf(
                containsString("did not become ready within 120s"),
                containsString("bootstrapped 5%"),
                containsString("could not connect to any relay")
        ));
        assertThat(EmbeddedTorClient.notReadyMessage(Duration.ofMinutes(2), 45, 0), allOf(
                containsString("bootstrapped 45%"),
                not(containsString("relay"))
        ));
    }

    @Test
    void itShouldNotMentionRestartsIfTorWasNotRestarted() {
        assertThat(EmbeddedTorClient.notReadyMessage(Duration.ofMinutes(2), 45, 0),
                is("Tor did not become ready within 120s: bootstrapped 45%"));
    }

    @Test
    void itShouldTellHowOftenTorWasRestartedWhenExplainingWhyItIsNotReady() {
        assertThat(EmbeddedTorClient.notReadyMessage(Duration.ofMinutes(2), 45, 1),
                is("Tor did not become ready within 120s: bootstrapped 45% after 1 restart"));
        assertThat(EmbeddedTorClient.notReadyMessage(Duration.ofMinutes(2), 5, 2),
                is("Tor did not become ready within 120s: bootstrapped 5% after 2 restarts, "
                        + "could not connect to any relay (is the network unavailable or is Tor blocked?)"));
    }

    /**
     * A starting tor and a clock: time passes only when sleeping.
     */
    private static final class FakeTor implements EmbeddedTorClient.Bootstrap, EmbeddedTorClient.Clock {
        private final List<Long> restarts = new ArrayList<>();
        private long now;
        private long readyAt = Long.MAX_VALUE;
        private LongUnaryOperator progressAt;
        private Runnable onRestart = () -> {
        };
        private TimeoutException restartFailure;

        FakeTor(LongUnaryOperator progressAt) {
            this.progressAt = progressAt;
        }

        FakeTor readyAt(long time) {
            this.readyAt = time;
            return this;
        }

        FakeTor failingToRestartWith(TimeoutException failure) {
            this.restartFailure = failure;
            return this;
        }

        FakeTor progressing(LongUnaryOperator progressAt) {
            this.progressAt = progressAt;
            return this;
        }

        @Override
        public boolean isReady() {
            return now >= readyAt;
        }

        @Override
        public int progress() {
            return (int) progressAt.applyAsLong(now);
        }

        @Override
        public void restart(long deadline) throws TimeoutException {
            restarts.add(now);
            onRestart.run();
            if (restartFailure != null) {
                throw restartFailure;
            }
        }

        @Override
        public long nanoTime() {
            return now;
        }

        @Override
        public void sleep(Duration duration) {
            now += duration.toNanos();
        }
    }

    private static final String ONION = "xao2lxsmia2edq2n5zxg6uahx6xox2t7bfjw6b5vdzsxi7ezmqob6qid";

    @ParameterizedTest
    @ValueSource(strings = {
            "UPLOADED " + ONION + " UNKNOWN $ABCDEF0123456789ABCDEF0123456789ABCDEF01~relay DESCID",
            "HS_DESC UPLOADED " + ONION + " UNKNOWN $ABCDEF0123456789ABCDEF0123456789ABCDEF01",
            "  UPLOADED   " + ONION + "  UNKNOWN  ",
    })
    void itShouldRecognizeUploadedDescriptors(String event) {
        assertThat(EmbeddedTorClient.uploadedOnionAddress(event), is(Optional.of(ONION)));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // tor uploads the descriptor, but it has not been accepted (yet)
            "UPLOAD " + ONION + " UNKNOWN $ABCDEF0123456789ABCDEF0123456789ABCDEF01 DESCID HSDIR_INDEX=00",
            "FAILED " + ONION + " UNKNOWN $ABCDEF0123456789ABCDEF0123456789ABCDEF01 DESCID REASON=UPLOAD_REJECTED",
            // the client side: fetching descriptors of other services
            "REQUESTED " + ONION + " NO_AUTH $ABCDEF0123456789ABCDEF0123456789ABCDEF01 DESCID",
            "RECEIVED " + ONION + " NO_AUTH $ABCDEF0123456789ABCDEF0123456789ABCDEF01 DESCID",
            "UPLOADED UNKNOWN UNKNOWN $ABCDEF0123456789ABCDEF0123456789ABCDEF01",
            // not a v3 onion address
            "UPLOADED " + ONION + "x UNKNOWN $ABCDEF0123456789ABCDEF0123456789ABCDEF01",
            "UPLOADED XAO2LXSMIA2EDQ2N5ZXG6UAHX6XOX2T7BFJW6B5VDZSXI7EZMQOB6QID UNKNOWN $ABCDEF0123456789ABCDEF0123456789ABCDEF01",
            "UPLOADED",
            "",
    })
    void itShouldIgnoreOtherDescriptorEvents(String event) {
        assertThat(EmbeddedTorClient.uploadedOnionAddress(event), is(Optional.empty()));
    }

    @Test
    @SuppressFBWarnings(value = "PATH_TRAVERSAL_IN", justification = "test directories are constant")
    void itShouldRejectMissingStallPolicyBeforeUsingTheWorkingDirectory() {
        File workingDirectory = new File("build/tmp/embedded-tor-client-test/missing-policy-" + System.nanoTime());

        NullPointerException e = assertThrows(NullPointerException.class,
                () -> EmbeddedTorClient.start(workingDirectory, List.of(), Duration.ofSeconds(60), null));

        assertThat(e.getMessage(), containsString("stallPolicy"));
        assertThat("working directory is untouched", workingDirectory.exists(), is(false));
    }

    @ParameterizedTest
    @CsvSource({"PT30S, PT60S, true", "PT60S, PT60S, true", "PT61S, PT60S, false", "PT20S, PT20S, true", "PT30S, PT20S, false"})
    void itShouldTellWhetherStartupTimeoutLeavesNoTimeForRestart(Duration startupTimeout, Duration stallTimeout, boolean expected) {
        BootstrapStallPolicy policy = BootstrapStallPolicy.restartAfterNoProgress(stallTimeout);

        assertThat(EmbeddedTorClient.leavesNoTimeForRestart(startupTimeout, policy), is(expected));
    }

    @Test
    void itShouldNotJudgeTheStartupTimeoutForOtherPolicies() {
        assertThat(EmbeddedTorClient.leavesNoTimeForRestart(Duration.ofSeconds(1), BootstrapStallPolicy.neverRestart()), is(false));
        assertThat(EmbeddedTorClient.leavesNoTimeForRestart(Duration.ofSeconds(1), _ -> Action.RESTART), is(false));
    }

    @ParameterizedTest
    @CsvSource({"PT60S, 60", "PT2M, 120", "PT1.5S, 1.5", "PT0.1S, 0.1", "PT0S, 0", "PT10S, 10"})
    void itShouldTellDurationsInSecondsWithoutCuttingOffFractions(Duration duration, String expected) {
        assertThat(EmbeddedTorClient.seconds(duration), is(expected));
    }

    @ParameterizedTest
    @CsvSource({"PT0.1S, true", "PT1S, true", "PT9.999S, true", "PT10S, false", "PT60S, false"})
    void itShouldTellWhetherStallTimeoutRestartsAHealthyTor(Duration stallTimeout, boolean expected) {
        BootstrapStallPolicy policy = BootstrapStallPolicy.restartAfterNoProgress(stallTimeout);

        assertThat(EmbeddedTorClient.restartsHealthyTor(policy), is(expected));
    }

    @Test
    void itShouldNotJudgeTheStallTimeoutOfOtherPolicies() {
        assertThat(EmbeddedTorClient.restartsHealthyTor(BootstrapStallPolicy.neverRestart()), is(false));
        assertThat(EmbeddedTorClient.restartsHealthyTor(_ -> Action.RESTART), is(false));
    }
}
