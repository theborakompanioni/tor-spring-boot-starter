package com.example.webmvc;

import com.jayway.jsonpath.JsonPath;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.impl.classic.BasicHttpClientResponseHandler;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.awaitility.Awaitility;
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
import org.springframework.test.web.servlet.client.RestTestClient;
import org.tbk.tor.embedded.EmbeddedTorClient;

import java.nio.file.Path;
import java.time.Duration;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

/**
 * Visits the application through the real Tor network. Finds its address in the actuator endpoints.
 */
@Tag("tor")
@DirtiesContext // stops tor before its directory is deleted
@SpringBootTest(webEnvironment = WebEnvironment.DEFINED_PORT, properties = "server.port=18082")
class OnionServiceTest {

    private static final Logger log = LoggerFactory.getLogger(OnionServiceTest.class);

    @TempDir
    private static Path torDirectory;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("org.tbk.tor.working-directory", () -> torDirectory.toString());
    }

    private final RestTestClient client = RestTestClient.bindToServer().baseUrl("http://localhost:18082").build();

    @Autowired
    private EmbeddedTorClient torClient;

    @Autowired
    @Qualifier("torHttpClient")
    private CloseableHttpClient torHttpClient;

    @Test
    void itShouldBeReachableThroughItsOnionService() {
        // an onion service that is requested too early seems unreachable for a while
        Awaitility.await().atMost(Duration.ofMinutes(3))
                .until(() -> JsonPath.read(actuator("health"), "$.components.onionService.status"), is("UP"));
        assertThat(JsonPath.read(actuator("health"), "$.status"), is("UP"));
        assertThat(JsonPath.read(actuator("metrics/tor.onion.service.published"), "$.measurements[0].value"), is(1.0));

        String url = JsonPath.read(actuator("info"), "$.tor.onionServices[0].url");
        assertThat(url, matchesPattern("http://[a-z2-7]{56}\\.onion"));

        // tor retries for up to two minutes itself. if it gives up, a new identity makes it look for the onion service
        // again (at most every 10 seconds).
        Awaitility.await().atMost(Duration.ofMinutes(5)).pollDelay(Duration.ZERO).pollInterval(Duration.ofSeconds(11))
                .untilAsserted(() -> {
                    try {
                        String page = torHttpClient.execute(new HttpGet(url), new BasicHttpClientResponseHandler());
                        assertThat(page, is("Hello from webmvc"));
                    } catch (Exception e) {
                        log.info("Trying again after a failure", e);
                        torClient.newIdentity();
                        throw new AssertionError(e);
                    }
                });
    }

    private String actuator(String endpoint) {
        return client.get().uri("/actuator/" + endpoint)
                .headers(headers -> headers.setBasicAuth("alice", "wonderland"))
                .exchange()
                .expectBody(String.class).returnResult().getResponseBody();
    }
}
