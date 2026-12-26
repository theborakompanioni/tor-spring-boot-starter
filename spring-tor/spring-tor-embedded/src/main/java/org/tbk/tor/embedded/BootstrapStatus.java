package org.tbk.tor.embedded;

import java.time.Duration;

import static java.util.Objects.requireNonNull;

/**
 * How far a starting Tor has come, as a {@link BootstrapStallPolicy} is told.
 *
 * @param progress          Tor's bootstrap progress in percent
 * @param sinceLastProgress the time since the progress last changed; it starts from zero after a restart
 * @param sinceStart        the time since the client began waiting for Tor to become ready
 * @param restarts          how often Tor has been restarted during this start
 * @param remaining         the time left until the startup timeout
 */
public record BootstrapStatus(int progress,
                              Duration sinceLastProgress,
                              Duration sinceStart,
                              int restarts,
                              Duration remaining) {

    // tor's bootstrap progress while it downloads the consensus of the network directory (phase "loading_status")
    private static final int LOADING_CONSENSUS = 30;

    // tor's bootstrap progress once it has the consensus (phase "loading_keys")
    private static final int LOADED_CONSENSUS = 40;

    public BootstrapStatus {
        requireNonNull(sinceLastProgress);
        requireNonNull(sinceStart);
        requireNonNull(remaining);
    }

    /**
     * Returns whether Tor downloads the consensus of the network directory (bootstrapped 30%).
     *
     * <p>Tor reports no progress during this single download, which takes longer on a slow network,
     * and a restart starts it from scratch.
     *
     * @return whether the progress is at least 30% and below 40%
     */
    public boolean isDownloadingConsensus() {
        return progress >= LOADING_CONSENSUS && progress < LOADED_CONSENSUS;
    }
}
