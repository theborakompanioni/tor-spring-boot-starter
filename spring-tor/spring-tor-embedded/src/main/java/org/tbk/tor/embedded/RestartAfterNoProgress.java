package org.tbk.tor.embedded;

import java.time.Duration;

import static java.util.Objects.requireNonNull;

/**
 * See {@link BootstrapStallPolicy#restartAfterNoProgress(Duration)}.
 */
record RestartAfterNoProgress(Duration timeout) implements BootstrapStallPolicy {

    RestartAfterNoProgress {
        requireNonNull(timeout);
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive: " + timeout);
        }
    }

    @Override
    public Action decide(BootstrapStatus status) {
        if (status.isDownloadingConsensus()) {
            return Action.WAIT;
        }
        return status.sinceLastProgress().compareTo(timeout) >= 0 ? Action.RESTART : Action.WAIT;
    }
}
