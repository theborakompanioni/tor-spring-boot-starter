package org.tbk.tor.embedded;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import lombok.extern.slf4j.Slf4j;
import org.tbk.tor.TorStartException;

import java.time.Duration;

import static java.util.Objects.requireNonNull;

/**
 * Starts Tor again if it has stopped by itself, e.g. because its process was killed. Runs until it is interrupted.
 */
@Slf4j
final class TorWatchdog implements Runnable {

    private static final Duration CHECK_INTERVAL = Duration.ofSeconds(1);

    // doubled after each failed start: what stops tor might not go away soon
    private static final Duration FIRST_DELAY = Duration.ofSeconds(10);

    private static final Duration MAX_DELAY = Duration.ofMinutes(5);

    /**
     * The view of a Tor that the watchdog needs.
     */
    interface Tor {
        boolean isRunning();

        /**
         * Starts Tor unless it is running, and waits until it is ready.
         *
         * @throws TorStartException if Tor cannot be started or does not become ready in time
         */
        void start() throws InterruptedException;
    }

    private final Tor tor;
    private final EmbeddedTorClient.Clock clock;

    TorWatchdog(Tor tor, EmbeddedTorClient.Clock clock) {
        this.tor = requireNonNull(tor);
        this.clock = requireNonNull(clock);
    }

    @Override
    public void run() {
        try {
            while (true) {
                clock.sleep(CHECK_INTERVAL);
                if (!tor.isRunning()) {
                    clock.sleep(FIRST_DELAY);
                    // only now: ctrl+c stops tor, too, and the client is closed a moment later
                    log.warn("Tor has stopped unexpectedly. Starting it again.");
                    startAgain();
                }
            }
        } catch (InterruptedException _) {
            // the client is closed: the thread ends
        }
    }

    @SuppressFBWarnings(value = "SECCRLFLOG", justification = "the message is created by this library and Tor itself")
    private void startAgain() throws InterruptedException {
        Duration delay = FIRST_DELAY;
        while (true) {
            try {
                tor.start();
                return;
            } catch (RuntimeException e) { // not only TorStartException: nobody else would start tor
                Duration doubled = delay.multipliedBy(2);
                delay = doubled.compareTo(MAX_DELAY) < 0 ? doubled : MAX_DELAY;
                log.warn("Could not start Tor again, next attempt in {}s: {}", delay.toSeconds(), e.toString());
                clock.sleep(delay);
            }
        }
    }
}
