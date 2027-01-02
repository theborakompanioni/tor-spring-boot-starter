package com.example.plain;

import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.tbk.tor.http.client.TorHttpClient;

/**
 * Lets users choose whether to download through Tor.
 */
@Component
class Downloads {
    private final CloseableHttpClient httpClient;
    // none if tor is switched off
    private final ObjectProvider<TorHttpClient> tor;

    Downloads(CloseableHttpClient httpClient, ObjectProvider<TorHttpClient> tor) {
        this.httpClient = httpClient;
        this.tor = tor;
    }

    CloseableHttpClient client(boolean anonymous) {
        return anonymous ? tor.getObject().httpClient() : httpClient;
    }
}
