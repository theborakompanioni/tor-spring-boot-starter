package org.tbk.tor.embedded;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.tbk.tor.TorStartException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongPredicate;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

class TorWatchdogTest {

    private static final long SECOND = Duration.ofSeconds(1).toNanos();

    private static final long MINUTE = Duration.ofMinutes(1).toNanos();

    @Test
    void itShouldNotStartARunningTor() {
        FakeTor tor = new FakeTor(60 * MINUTE);

        new TorWatchdog(tor, tor).run();

        assertThat(tor.starts, is(empty()));
    }

    @Test
    void itShouldStartTorAgainWheneverItHasStopped() {
        FakeTor tor = new FakeTor(60 * MINUTE).stoppingAt(5 * MINUTE).stoppingAt(30 * MINUTE);

        new TorWatchdog(tor, tor).run();

        // noticed within a second, started after 10 more
        assertThat(tor.starts, contains(
                both(greaterThanOrEqualTo(5 * MINUTE + 10 * SECOND)).and(lessThanOrEqualTo(5 * MINUTE + 11 * SECOND)),
                both(greaterThanOrEqualTo(30 * MINUTE + 10 * SECOND)).and(lessThanOrEqualTo(30 * MINUTE + 11 * SECOND))
        ));
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void itShouldStaySilentIfTheClientIsClosedShortlyAfterTorHasStopped(CapturedOutput output) {
        // ctrl+c, or systemd: the signal reaches the application and tor
        FakeTor tor = new FakeTor(5 * SECOND).stoppingAt(0);

        new TorWatchdog(tor, tor).run();

        assertThat(tor.starts, is(empty()));
        assertThat(output.getAll(), not(containsString("Tor has stopped")));
    }

    @Test
    void itShouldWaitLongerAfterEachFailedStartButNotLongerThanFiveMinutes() {
        FakeTor tor = new FakeTor(60 * MINUTE).stoppingAt(0).failingToStart(time -> time < 20 * MINUTE);

        new TorWatchdog(tor, tor).run();

        List<Long> waited = new ArrayList<>();
        long previous = tor.noticedAt;
        for (long start : tor.starts) {
            waited.add((start - previous) / SECOND);
            previous = start;
        }
        assertThat(waited, contains(10L, 20L, 40L, 80L, 160L, 300L, 300L, 300L));
    }

    @Test
    void itShouldStartWithAShortWaitAgainAfterASuccessfulStart() {
        FakeTor tor = new FakeTor(60 * MINUTE).stoppingAt(0).failingToStart(time -> time < 2 * MINUTE).stoppingAt(30 * MINUTE);

        new TorWatchdog(tor, tor).run();

        assertThat(tor.starts.getLast(), is(lessThanOrEqualTo(30 * MINUTE + 11 * SECOND)));
    }

    @Test
    void itShouldTryAgainAfterUnexpectedFailures() {
        FakeTor tor = new FakeTor(60 * MINUTE).stoppingAt(0).failingToStart(time -> time < MINUTE);
        tor.failure = new IllegalArgumentException("a bug");

        new TorWatchdog(tor, tor).run();

        assertThat(tor.starts, hasSize(3));
        assertThat(tor.isRunning(), is(true));
    }

    /**
     * A tor and a clock: time passes only when sleeping, and the client is closed at the given time.
     */
    private static final class FakeTor implements TorWatchdog.Tor, EmbeddedTorClient.Clock {
        private final List<Long> starts = new ArrayList<>();
        private final List<Long> stops = new ArrayList<>();
        private final long closedAt;
        private LongPredicate failing = _ -> false;
        private RuntimeException failure = new TorStartException("no network", "Check the network.", null);
        private long now;
        private long noticedAt = -1;
        private boolean running = true;

        FakeTor(long closedAt) {
            this.closedAt = closedAt;
        }

        FakeTor stoppingAt(long time) {
            stops.add(time);
            return this;
        }

        FakeTor failingToStart(LongPredicate failing) {
            this.failing = failing;
            return this;
        }

        @Override
        public boolean isRunning() {
            if (stops.removeIf(time -> time <= now)) {
                running = false;
            }
            if (!running && noticedAt < 0) {
                noticedAt = now;
            }
            return running;
        }

        @Override
        public void start() {
            starts.add(now);
            if (failing.test(now)) {
                throw failure;
            }
            running = true;
        }

        @Override
        public long nanoTime() {
            return now;
        }

        @Override
        public void sleep(Duration duration) throws InterruptedException {
            now += duration.toNanos();
            if (now >= closedAt) {
                throw new InterruptedException("closed");
            }
        }
    }
}
