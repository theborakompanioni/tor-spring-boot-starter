package org.tbk.tor.http.client;

import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;

/**
 * Provides an HTTP client that sends all requests through Tor.
 *
 * <p>A type of its own, so that it can be injected without a qualifier and is never mistaken for an ordinary client.
 * Hence, it must not extend {@link org.apache.hc.client5.http.classic.HttpClient}. In tests, replace it with a lambda.
 */
@FunctionalInterface
public interface TorHttpClient {

    /**
     * Returns the client, always the same one. Do not close it: it is shared, and closed by its owner, e.g. by Spring.
     *
     * @return the client
     */
    CloseableHttpClient httpClient();
}
