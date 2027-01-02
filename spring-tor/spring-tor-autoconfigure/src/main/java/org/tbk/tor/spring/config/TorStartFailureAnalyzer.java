package org.tbk.tor.spring.config;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;
import org.tbk.tor.TorStartException;

/**
 * Reports why Tor did not start, instead of a stack trace with many causes.
 */
class TorStartFailureAnalyzer extends AbstractFailureAnalyzer<TorStartException> {

    // the exception tells what to do in general: it does not know the properties of the starter
    private static final String PROPERTIES = """
            Properties of the embedded Tor:

              - org.tbk.tor.working-directory: the directory of Tor
              - org.tbk.tor.startup-timeout: how long Tor may take to become ready
              - org.tbk.tor.mode=external: starts no Tor, e.g. in tests, or to use one that is already running""";

    @Override
    protected FailureAnalysis analyze(Throwable rootFailure, TorStartException cause) {
        return new FailureAnalysis(cause.getMessage(), cause.getAction() + "\n\n" + PROPERTIES, cause);
    }
}
