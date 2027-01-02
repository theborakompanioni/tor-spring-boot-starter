package org.tbk.tor.spring.example;

import lombok.extern.slf4j.Slf4j;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.client.utils.URIBuilder;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.util.EntityUtils;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.TorClient;
import org.tbk.tor.embedded.EmbeddedTorClient;
import org.tbk.tor.embedded.TorCacheSeed;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

@Slf4j
@SpringBootTest(
        // a real server must be listening on the port the onion service points to
        webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT,
        properties = {
                "server.port=18080",
                "management.server.port=18081"
        }
)
@ActiveProfiles("test")
class TorExampleApplicationTest {

    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);

    // the default working directory, with the directory of the tor network: tor only has to connect
    @BeforeAll
    static void seedTorCache() {
        TorCacheSeed.seed(new File("tor-working-dir"));
    }

    @Autowired(required = false)
    private TorClient torClient;

    @Autowired(required = false)
    private EmbeddedTorClient embeddedTorClient;

    @Autowired(required = false)
    @Qualifier("torHttpClient")
    private CloseableHttpClient torHttpClient;

    @Autowired(required = false)
    @Qualifier("applicationOnionServiceDefinition")
    private OnionServiceDefinition applicationOnionServiceDefinition;

    @Test
    void contextLoads() {
        assertThat(torClient, is(notNullValue()));
        assertThat(torHttpClient, is(notNullValue()));
        assertThat(applicationOnionServiceDefinition, is(notNullValue()));
    }

    @Test
    void itShouldPublishApplicationAsOnionService() {
        String onionUrl = applicationOnionServiceDefinition.getOnionAddress().orElseThrow();

        // v3 onion addresses consist of 56 base32 characters
        assertThat(onionUrl, matchesPattern("^[a-z2-7]{56}\\.onion$"));
    }

    @Test
    void itShouldVerifyServerIsReachableViaOnionUrl() throws URISyntaxException {
        URI url = new URIBuilder()
                .setScheme("http")
                .setHost(applicationOnionServiceDefinition.getOnionAddress().orElseThrow())
                .setPort(applicationOnionServiceDefinition.getVirtualPort())
                .setPath("index.html")
                .build();

        RequestConfig requestConfig = RequestConfig.custom()
                .setConnectionRequestTimeout((int) REQUEST_TIMEOUT.toMillis())
                .setConnectTimeout((int) REQUEST_TIMEOUT.toMillis())
                .setSocketTimeout((int) REQUEST_TIMEOUT.toMillis())
                .build();

        HttpGet request = new HttpGet(url);
        request.setConfig(requestConfig);

        // the onion service takes a while to be published. wait till tor has published it before requesting it:
        // a request before may make it seem unreachable for 15 minutes (see below)
        Awaitility.await()
                .atMost(Duration.ofMinutes(3))
                .pollInterval(Duration.ofSeconds(1))
                .until(() -> embeddedTorClient.isPublished(applicationOnionServiceDefinition));

        // other directories may receive the descriptor a moment later: poll till it is reachable
        String body = Awaitility.await()
                .atMost(Duration.ofMinutes(3))
                .pollInterval(Duration.ofSeconds(11))
                .ignoreExceptions()
                .until(() -> fetchOrRenewIdentity(request), Objects::nonNull);

        assertThat(body, containsString("<title>Tor Example Application</title>"));
        assertThat(body, containsString("<h1>It works!</h1>"));
    }

    private String fetch(HttpGet request) throws IOException {
        try (CloseableHttpResponse response = torHttpClient.execute(request)) {
            return EntityUtils.toString(response.getEntity(), StandardCharsets.UTF_8);
        }
    }

    // the onion service may not be published yet. tor does not ask a directory for the same descriptor again within
    // 15 minutes, even if the service has published it meanwhile: once all responsible directories have been asked,
    // the service seems unreachable. a new identity purges this state (tor's SIGNAL NEWNYM, rate-limited to once
    // every 10 seconds, hence the poll interval).
    private String fetchOrRenewIdentity(HttpGet request) throws IOException {
        try {
            return fetch(request);
        } catch (IOException e) {
            embeddedTorClient.newIdentity();
            throw e;
        }
    }
}
