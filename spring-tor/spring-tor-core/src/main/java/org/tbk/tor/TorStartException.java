package org.tbk.tor;

import javax.annotation.Nullable;

import static java.util.Objects.requireNonNull;

/**
 * Tells that Tor could not be started, and what can be done about it.
 */
public final class TorStartException extends IllegalStateException {
    private static final long serialVersionUID = 1L;

    private final String action;

    /**
     * Creates an exception.
     *
     * @param message what happened
     * @param action  what the user can do
     * @param cause   the cause, null if there is none
     */
    public TorStartException(String message, String action, @Nullable Throwable cause) {
        super(message, cause);
        this.action = requireNonNull(action);
    }

    /**
     * Returns what the user can do to start Tor.
     */
    public String getAction() {
        return action;
    }
}
