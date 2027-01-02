package com.example.webmvc;

import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.impl.classic.BasicHttpClientResponseHandler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.tbk.tor.http.client.TorHttpClient;

import java.io.IOException;

/**
 * Tells the address that other servers see, without and with Tor.
 */
@RestController
// there is no TorHttpClient if tor is switched off
@ConditionalOnBooleanProperty(name = "org.tbk.tor.enabled", matchIfMissing = true)
class IpAddressController {
    private final RestClient restClient;
    private final TorHttpClient tor;
    private final String ipService;

    IpAddressController(RestClient.Builder restClientBuilder,
                        TorHttpClient tor,
                        @Value("${app.ip-service}") String ipService) {
        this.restClient = restClientBuilder.build();
        this.tor = tor;
        this.ipService = ipService;
    }

    @GetMapping("/ip/direct")
    String direct() {
        return restClient.get().uri(ipService).retrieve().body(String.class);
    }

    @GetMapping("/ip/tor")
    String tor() throws IOException {
        return tor.httpClient().execute(new HttpGet(ipService), new BasicHttpClientResponseHandler());
    }
}
