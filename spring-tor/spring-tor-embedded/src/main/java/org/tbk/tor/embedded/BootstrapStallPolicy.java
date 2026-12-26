package org.tbk.tor.embedded;

import java.time.Duration;

/**
 * Decides what to do while a starting Tor is not ready yet, e.g. whether to restart it if its bootstrap is stuck.
 *
 * <p>The policy is asked about every 100 milliseconds until Tor is ready or the startup timeout has passed,
 * on the thread that starts Tor (with the starter: the thread that starts the application context).
 * It must return quickly and must not block. An exception, or no action, fails the start (and Tor is stopped).
 *
 * <p>After {@link Action#RESTART}, Tor continues with the parts of the network directory it has downloaded
 * so far, and {@link BootstrapStatus#sinceLastProgress()} starts over. Note that Tor reports no progress while it
 * downloads the consensus (see {@link BootstrapStatus#isDownloadingConsensus()}): a restart starts this download
 * from scratch.
 *
 * @see EmbeddedTorClient#start(java.io.File, java.util.List, Duration, BootstrapStallPolicy)
 */
@FunctionalInterface
public interface BootstrapStallPolicy {

    /**
     * How long Tor's bootstrap may make no progress before Tor is restarted by default.
     */
    Duration DEFAULT_STALL_TIMEOUT = Duration.ofSeconds(60);

    /**
     * What to do with a starting Tor that is not ready yet.
     */
    enum Action {
        /**
         * Keep waiting for Tor to become ready.
         */
        WAIT,
        /**
         * Restart Tor, then keep waiting.
         */
        RESTART
    }

    /**
     * Decides what to do with a starting Tor that is not ready yet.
     *
     * @param status how far Tor has come
     * @return what to do, never null
     */
    Action decide(BootstrapStatus status);

    /**
     * Restarts Tor whenever its bootstrap has made no progress for the given time, except while it downloads
     * the consensus (see {@link BootstrapStatus#isDownloadingConsensus()}).
     *
     * <p>Tor sometimes keeps waiting for relays that do not answer, e.g. to connect, to complete the handshake or
     * to send the relay descriptors it has asked for: it gives up on a stalled directory connection only after
     * 5 minutes. After a restart, it usually continues within seconds on new connections.
     *
     * @param timeout how long Tor's bootstrap may make no progress; a healthy start can make no progress for
     *                several seconds, so a timeout below 10 seconds restarts it, too ({@link EmbeddedTorClient}
     *                logs a warning when it is started with such a policy)
     * @return the policy
     * @throws NullPointerException     if the timeout is null
     * @throws IllegalArgumentException if the timeout is zero or negative
     */
    static BootstrapStallPolicy restartAfterNoProgress(Duration timeout) {
        return new RestartAfterNoProgress(timeout);
    }

    /**
     * Never restarts Tor: waits until it is ready or the startup timeout has passed.
     *
     * @return the policy
     */
    static BootstrapStallPolicy neverRestart() {
        return _ -> Action.WAIT;
    }
}
