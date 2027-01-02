package com.example.nostr;

import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.impl.classic.BasicHttpClientResponseHandler;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.awaitility.Awaitility;
import org.awaitility.core.ThrowingRunnable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.embedded.EmbeddedTorClient;

import java.net.Proxy;
import java.nio.file.Path;
import java.time.Duration;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;

/**
 * Uses the relay through the real Tor network.
 */
@Tag("tor")
@DirtiesContext // stops tor before its directory is deleted
@SpringBootTest(webEnvironment = WebEnvironment.DEFINED_PORT, properties = {
        "server.port=18084",
        "app.relay.database=jdbc:sqlite::memory:"
})
class OnionServiceTest {

    private static final Logger log = LoggerFactory.getLogger(OnionServiceTest.class);

    @TempDir
    private static Path torDirectory;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("org.tbk.tor.working-directory", () -> torDirectory.toString());
    }

    @Autowired
    private EmbeddedTorClient torClient;

    @Autowired
    private OnionServiceDefinition onionService;

    @Autowired
    @Qualifier("torHttpClient")
    private CloseableHttpClient torHttpClient;

    @Test
    void itShouldBeARelayInTheTorNetwork() {
        // an onion service that is requested too early seems unreachable for a while
        Awaitility.await().atMost(Duration.ofMinutes(3)).until(() -> torClient.isPublished(onionService));
        String url = onionService.getUrl().orElseThrow() + "/relay";

        retry(() -> {
            HttpGet request = new HttpGet(url);
            request.setHeader("Accept", "application/nostr+json");
            assertThat(torHttpClient.execute(request, new BasicHttpClientResponseHandler()), containsString("\"name\":\"guestbook\""));
        });

        retry(() -> {
            Proxy tor = new Proxy(Proxy.Type.SOCKS, torClient.getSocksAddress());
            try (WebSocketClient relay = new WebSocketClient(url, tor)) {
                NostrSession.itShouldAnswerRequestsAndAcceptEvents(relay);
            }
        });
    }

    // tor retries for up to two minutes itself. if it gives up, a new identity makes it look for the onion service
    // again (at most every 10 seconds).
    private void retry(ThrowingRunnable attempt) {
        Awaitility.await().atMost(Duration.ofMinutes(5)).pollDelay(Duration.ZERO).pollInterval(Duration.ofSeconds(11))
                .untilAsserted(() -> {
                    try {
                        attempt.run();
                    } catch (Exception e) {
                        log.info("Trying again after a failure", e);
                        torClient.newIdentity();
                        throw new AssertionError(e);
                    }
                });
    }
}
