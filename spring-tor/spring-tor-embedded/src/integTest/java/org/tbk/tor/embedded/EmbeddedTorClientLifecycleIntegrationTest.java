package org.tbk.tor.embedded;

import com.google.common.base.Throwables;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.tbk.tor.TorStartException;

import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.channels.ServerSocketChannel;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class EmbeddedTorClientLifecycleIntegrationTest {

    private static final Duration STARTUP_TIMEOUT = Duration.ofSeconds(120);

    // a real tor may stall: tests that start one restart it like the client does by default
    private static final BootstrapStallPolicy DEFAULT_POLICY =
            BootstrapStallPolicy.restartAfterNoProgress(BootstrapStallPolicy.DEFAULT_STALL_TIMEOUT);

    // with the directory of the tor network: tor only has to connect
    private static File workingDirectory(String name) {
        return TorCacheSeed.seed(newWorkingDirectory(name));
    }

    @SuppressFBWarnings(value = "PATH_TRAVERSAL_IN", justification = "test directories are constant")
    private static File newWorkingDirectory(String name) {
        return new File("build/tmp/embedded-tor-lifecycle/" + name);
    }

    @Test
    void itShouldFailIfTorDoesNotBecomeReadyInTimeAndReleaseWorkingDirectory() {
        File workingDirectory = workingDirectory("timeout");

        TorStartException e = assertThrows(TorStartException.class,
                () -> EmbeddedTorClient.start(workingDirectory, List.of(), Duration.ZERO));
        assertThat(e.getMessage(), containsString("did not become ready"));

        // the working directory has been released and tor stopped: it can be started again
        try (EmbeddedTorClient client = EmbeddedTorClient.start(workingDirectory, List.of(), STARTUP_TIMEOUT)) {
            assertThat(client.getSocksAddress(), is(notNullValue()));
        }
    }

    @Test
    void itShouldTellHowOftenTorWasRestartedIfItDoesNotBecomeReadyInTime() {
        File workingDirectory = workingDirectory("timeout-after-restarts");

        TorStartException e = assertThrows(TorStartException.class,
                () -> EmbeddedTorClient.start(workingDirectory, List.of(), Duration.ofSeconds(5), _ -> BootstrapStallPolicy.Action.RESTART));

        assertThat(e.getMessage(), matchesPattern("Tor did not become ready within 5s: bootstrapped \\d+% after \\d+ restarts?\\b.*"));
    }

    @Test
    void itShouldFailIfInterruptedAndReleaseWorkingDirectory() {
        File workingDirectory = workingDirectory("interrupted");

        Thread.currentThread().interrupt();
        try {
            IllegalStateException e = assertThrows(IllegalStateException.class,
                    () -> EmbeddedTorClient.start(workingDirectory, List.of(), STARTUP_TIMEOUT));
            assertThat("there is nothing to do about it", e, is(not(instanceOf(TorStartException.class))));
            assertThat("failure caused by interruption: " + Throwables.getStackTraceAsString(e),
                    e.getMessage(), containsString("Interrupted"));
            assertThat("interrupt flag is preserved", Thread.currentThread().isInterrupted(), is(true));
        } finally {
            // clear the interrupt flag for subsequent code
            Thread.interrupted();
        }

        try (EmbeddedTorClient client = EmbeddedTorClient.start(workingDirectory, List.of(), STARTUP_TIMEOUT)) {
            assertThat(client.getSocksAddress(), is(notNullValue()));
        }
    }

    @Test
    void itShouldNotProvideSocksAddressAfterClose() {
        EmbeddedTorClient client = EmbeddedTorClient.start(workingDirectory("closed"), List.of(), STARTUP_TIMEOUT);
        client.close();

        IllegalStateException e = assertThrows(IllegalStateException.class, client::getSocksAddress);
        assertThat(e.getMessage(), containsString("not available"));
    }

    @Test
    void itShouldStopTorWhenClosedFromInterruptedThread() {
        EmbeddedTorClient client = EmbeddedTorClient.start(workingDirectory("close-interrupted"), List.of(), STARTUP_TIMEOUT);

        Thread.currentThread().interrupt();
        try {
            client.close();
            assertThat("interrupt flag is preserved", Thread.currentThread().isInterrupted(), is(true));
        } finally {
            Thread.interrupted();
        }

        assertThrows(IllegalStateException.class, client::getSocksAddress, "tor has been stopped");
    }

    @Test
    void itShouldBecomeReadyAgainAfterRestart() throws InterruptedException, TimeoutException {
        // the restart of a stalled start (see EmbeddedTorClient#awaitReady): restart a running tor for real
        File workingDirectory = workingDirectory("restart");
        try (EmbeddedTorClient client = EmbeddedTorClient.start(workingDirectory, List.of(), STARTUP_TIMEOUT)) {
            EmbeddedTorClient.Bootstrap tor = client.runtimeBootstrap();
            assertThat(tor.isReady(), is(true));
            assertThat(tor.progress(), is(100));
            InetSocketAddress socksAddressBeforeRestart = client.getSocksAddress();
            ProcessHandle processBeforeRestart = TorProcess.of(workingDirectory);

            long deadline = System.nanoTime() + STARTUP_TIMEOUT.toNanos();
            tor.restart(deadline);
            EmbeddedTorClient.awaitReady(tor, DEFAULT_POLICY, deadline, EmbeddedTorClient.Clock.SYSTEM);

            assertThat(tor.isReady(), is(true));
            assertThat(tor.progress(), is(100));
            assertThat("tor has been restarted", TorProcess.of(workingDirectory), is(not(processBeforeRestart)));
            assertThat("clients may have been configured with it", client.getSocksAddress(), is(socksAddressBeforeRestart));
        }
    }

    @Test
    void itShouldUseAnotherSocksPortIfThePreviousOneIsTaken() throws IOException {
        File workingDirectory = workingDirectory("port-taken");
        EmbeddedTorClient first = EmbeddedTorClient.start(workingDirectory, List.of(), STARTUP_TIMEOUT);
        InetSocketAddress previous = first.getSocksAddress();
        first.close();

        // the port may be in use for a moment after tor has been stopped
        ServerSocketChannel otherApplication = Awaitility.await()
                .atMost(Duration.ofSeconds(10))
                .ignoreExceptions()
                .until(() -> ServerSocketChannel.open().bind(previous), Objects::nonNull);

        try (otherApplication;
             EmbeddedTorClient client = EmbeddedTorClient.start(workingDirectory, List.of(), STARTUP_TIMEOUT)) {
            assertThat(client.getSocksAddress().getPort(), is(not(previous.getPort())));
        }
    }

    @Test
    void itShouldNotStartTorAgainAfterClose() {
        File workingDirectory = workingDirectory("close-after-tor-died");
        EmbeddedTorClient client = EmbeddedTorClient.start(workingDirectory, List.of(), STARTUP_TIMEOUT);
        assertThat(watchdogs(), hasSize(1));

        TorProcess.of(workingDirectory).destroyForcibly();
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> !client.isRunning());
        client.close();

        assertThat("nothing is left that could start tor", watchdogs(), is(empty()));
        assertThat(TorProcess.find(workingDirectory).isPresent(), is(false));
    }

    @Test
    void itShouldStopTorIfClosedWhileTorIsStartedAgain() {
        File workingDirectory = workingDirectory("close-while-starting-again");
        EmbeddedTorClient client = EmbeddedTorClient.start(workingDirectory, List.of(), STARTUP_TIMEOUT);

        TorProcess.of(workingDirectory).destroyForcibly();
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> !client.isRunning());
        Awaitility.await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(10)).until(client::isRunning);
        client.close();

        assertThat(watchdogs(), is(empty()));
        // the process may end a moment after tor has been told to stop
        Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> TorProcess.find(workingDirectory).isEmpty());
    }

    private static List<Thread> watchdogs() {
        return Thread.getAllStackTraces().keySet().stream().filter(it -> "embedded-tor-watchdog".equals(it.getName())).toList();
    }

    @Test
    void itShouldAskTheGivenStallPolicyWhileStarting() {
        AtomicInteger asked = new AtomicInteger();
        BootstrapStallPolicy policy = status -> {
            asked.incrementAndGet();
            return DEFAULT_POLICY.decide(status);
        };

        try (EmbeddedTorClient client = EmbeddedTorClient.start(workingDirectory("stall-policy"), List.of(), STARTUP_TIMEOUT, policy)) {
            assertThat(client.getSocksAddress(), is(notNullValue()));
            assertThat(asked.get(), is(greaterThan(0)));
        }
    }

    @Test
    void itShouldFailAndReleaseWorkingDirectoryIfStallPolicyThrows() {
        File workingDirectory = workingDirectory("stall-policy-throws");
        IllegalArgumentException failure = new IllegalArgumentException("boom");

        TorStartException e = assertThrows(TorStartException.class,
                () -> EmbeddedTorClient.start(workingDirectory, List.of(), STARTUP_TIMEOUT, _ -> {
                    throw failure;
                }));
        assertThat(e.getMessage(), containsString("stall policy failed"));
        assertThat(e.getCause(), is(sameInstance(failure)));

        // the working directory has been released and tor stopped: it can be started again
        try (EmbeddedTorClient client = EmbeddedTorClient.start(workingDirectory, List.of(), STARTUP_TIMEOUT)) {
            assertThat(client.getSocksAddress(), is(notNullValue()));
        }
    }

    @Test
    void itShouldTolerateClosingTwice() {
        EmbeddedTorClient client = EmbeddedTorClient.start(workingDirectory("close-twice"), List.of(), STARTUP_TIMEOUT);

        client.close();
        assertDoesNotThrow(client::close);
    }

    @Test
    void itShouldCreateWorkingDirectoryAccessibleByOwnerOnly() throws IOException {
        assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"), "POSIX file system");
        // the client must create the directory itself. Tor need not become ready for that.
        File workingDirectory = newWorkingDirectory("permissions-" + System.nanoTime());

        assertThrows(TorStartException.class, () -> EmbeddedTorClient.start(workingDirectory, List.of(), Duration.ZERO));

        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(workingDirectory.toPath())), is("rwx------"));
    }

    @Test
    void itShouldNotStopTorOfAnotherClientWhenClosedAgain() {
        File workingDirectory = workingDirectory("close-again");
        EmbeddedTorClient first = EmbeddedTorClient.start(workingDirectory, List.of(), STARTUP_TIMEOUT);
        first.close();

        // kmp-tor shares the tor runtime of a working directory between clients
        try (EmbeddedTorClient second = EmbeddedTorClient.start(workingDirectory, List.of(), STARTUP_TIMEOUT)) {
            first.close();

            assertThat("tor of the second client keeps running", second.getSocksAddress(), is(notNullValue()));
            assertThrows(IllegalStateException.class, first::getSocksAddress);
            assertThrows(IllegalStateException.class, first::newIdentity);
            TorStartException e = assertThrows(TorStartException.class,
                    () -> EmbeddedTorClient.start(workingDirectory, List.of(), STARTUP_TIMEOUT));
            assertThat("working directory is still in use", e.getMessage(), containsString("already running"));
        }
    }

    @Test
    void itShouldAllowOnlyOneConcurrentStartInSameWorkingDirectory() throws InterruptedException {
        File workingDirectory = workingDirectory("concurrent");
        CountDownLatch go = new CountDownLatch(1);
        Callable<EmbeddedTorClient> start = () -> {
            go.await();
            return EmbeddedTorClient.start(workingDirectory, List.of(), STARTUP_TIMEOUT);
        };

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            List<Future<EmbeddedTorClient>> futures = List.of(executor.submit(start), executor.submit(start));
            go.countDown();

            List<EmbeddedTorClient> started = new ArrayList<>();
            List<Throwable> failures = new ArrayList<>();
            for (Future<EmbeddedTorClient> future : futures) {
                try {
                    started.add(future.get(STARTUP_TIMEOUT.toSeconds() + 10, TimeUnit.SECONDS));
                } catch (ExecutionException e) {
                    failures.add(e.getCause());
                } catch (java.util.concurrent.TimeoutException e) {
                    failures.add(e);
                }
            }
            started.forEach(EmbeddedTorClient::close);

            assertThat("exactly one start succeeds", started, hasSize(1));
            assertThat(failures, hasSize(1));
            assertThat(failures.getFirst(), is(instanceOf(TorStartException.class)));
            assertThat(failures.getFirst().getMessage(), containsString("already running"));
        } finally {
            executor.shutdownNow();
        }
    }
}
