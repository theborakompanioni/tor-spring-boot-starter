package org.tbk.tor.http.client;

import lombok.extern.slf4j.Slf4j;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.impl.classic.BasicHttpClientResponseHandler;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.RetryingTest;
import org.tbk.tor.embedded.EmbeddedTorClient;
import org.tbk.tor.embedded.TorCacheSeed;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.List;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

@Slf4j
class TorHttpClient5Test {
    // "onion.torproject.org" as onion. taken from https://onion.torproject.org/ on 2022-07-01
    private static final URI ONION_URL = URI.create("http://xao2lxsmia2edq2n5zxg6uahx6xox2t7bfjw6b5vdzsxi7ezmqob6qid.on" + "ion/");

    private static final URI CHECK_TOR_API_URL_HTTP = URI.create("http://check.torproject.org/api/ip");
    private static final URI CHECK_TOR_API_URL_HTTPS = URI.create("https://check.torproject.org/api/ip");

    private CloseableHttpClient sut;

    private EmbeddedTorClient torClient;

    @BeforeEach
    void setUp() {
        File workingDirectory = TorCacheSeed.seed(new File("build/tmp/tor-working-dir"));
        this.torClient = EmbeddedTorClient.start(workingDirectory, List.of(), Duration.ofSeconds(120));

        HttpClientBuilder torHttpClientBuilder = SimpleTorHttpClient5Builder.tor(this.torClient);

        this.sut = torHttpClientBuilder.build();
    }

    @AfterEach
    void tearDown() {
        try {
            this.sut.close();
        } catch (IOException e) {
            log.warn("Error while closing http client in teardown phase", e);
        }

        this.torClient.close();
    }

    // the real tor network sometimes drops a connection, e.g. at an exit relay: retry on network errors
    @RetryingTest(maxAttempts = 3, onExceptions = IOException.class)
    void testOnionWithTor() throws IOException {
        HttpGet req = new HttpGet(ONION_URL);

        String body = this.sut.execute(req, new BasicHttpClientResponseHandler());

        // body should contain a list of addresses - including the one we fetched from!
        assertThat(body, containsString("onion.torproject.org"));
        assertThat(body, containsString(ONION_URL.toString()));
    }

    @RetryingTest(maxAttempts = 3, onExceptions = IOException.class)
    void testHttpWithTor() throws IOException {
        for (URI url : List.of(CHECK_TOR_API_URL_HTTP, CHECK_TOR_API_URL_HTTPS)) {
            HttpGet req = new HttpGet(url);

            String body = this.sut.execute(req, new BasicHttpClientResponseHandler());

            assertThat(body, containsString("\"IsTor\":true"));
        }
    }

    @RetryingTest(maxAttempts = 3, onExceptions = IOException.class)
    void testIsolatedClientWithTor() throws IOException {
        try (CloseableHttpClient isolatedClient = SimpleTorHttpClient5Builder.tor(this.torClient, "isolated-identity").build()) {
            for (URI url : List.of(CHECK_TOR_API_URL_HTTP, CHECK_TOR_API_URL_HTTPS)) {
                String body = isolatedClient.execute(new HttpGet(url), new BasicHttpClientResponseHandler());

                assertThat(body, containsString("\"IsTor\":true"));
            }

            String onionBody = isolatedClient.execute(new HttpGet(ONION_URL), new BasicHttpClientResponseHandler());
            assertThat(onionBody, containsString("onion.torproject.org"));
        }
    }

    @Test
    void testOnionWithoutTor() {
        HttpGet req = new HttpGet(ONION_URL);

        UnknownHostException expectedException = assertThrows(UnknownHostException.class, () -> {
            try (CloseableHttpClient client = HttpClientBuilder.create().build()) {
                client.execute(req, new BasicHttpClientResponseHandler());
                fail("Should have thrown exception");
            }
        });

        assertThat(expectedException.getMessage(), Matchers.anyOf(
                containsString("Temporary failure in name resolution"),
                containsString("Name or service not known"),
                containsString("No address associated with hostname")
        ));
    }

    @RetryingTest(maxAttempts = 3, onExceptions = IOException.class)
    void testHttpWithoutTor() throws IOException {
        HttpGet req = new HttpGet(CHECK_TOR_API_URL_HTTPS);
        try (CloseableHttpClient client = HttpClientBuilder.create().build()) {
            String body = client.execute(req, new BasicHttpClientResponseHandler());

            assertThat(body, containsString("\"IsTor\":false"));
        }
    }
}