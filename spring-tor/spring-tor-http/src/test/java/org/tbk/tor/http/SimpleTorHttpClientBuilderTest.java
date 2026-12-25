package org.tbk.tor.http;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.impl.client.BasicResponseHandler;
import org.apache.http.impl.client.CloseableHttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.tbk.tor.ExternalTorClient;
import org.tbk.tor.TorClient;
import org.tbk.tor.socks.FakeSocks5Server;
import org.tbk.tor.socks.FakeSocks5Server.ConnectRequest;

import java.io.IOException;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SimpleTorHttpClientBuilderTest {

    private static final String ONION = "xao2lxsmia2edq2n5zxg6uahx6xox2t7bfjw6b5vdzsxi7ezmqob6qid.onion";

    private FakeSocks5Server tor;

    private TorClient torClient;

    @BeforeEach
    void setUp() throws IOException {
        this.tor = new FakeSocks5Server();
        this.torClient = new ExternalTorClient(tor.getAddress());
    }

    @AfterEach
    void tearDown() throws IOException {
        this.tor.close();
    }

    @SuppressFBWarnings(value = "HTTP_PARAMETER_POLLUTION", justification = "urls are constants of the test")
    private static String get(CloseableHttpClient client, String url) throws IOException {
        return client.execute(new HttpGet(url), new BasicResponseHandler());
    }

    @Test
    void itShouldSendIsolationKeyAndUnresolvedHostnameToTor() throws IOException {
        try (CloseableHttpClient client = SimpleTorHttpClientBuilder.tor(torClient, "identity-a").build()) {
            assertThat(get(client, "http://" + ONION + "/"), is("identity-a"));
        }

        ConnectRequest request = tor.getRequests().getFirst();
        assertThat(request.username(), is("identity-a"));
        assertThat("hostname is resolved by tor", request.addressType(), is(3));
        assertThat(request.host(), is(ONION));
        assertThat(request.port(), is(80));
    }

    @Test
    void itShouldUseTheIsolationKeyOfEachClient() throws IOException {
        try (CloseableHttpClient clientA = SimpleTorHttpClientBuilder.tor(torClient, "identity-a").build();
             CloseableHttpClient clientB = SimpleTorHttpClientBuilder.tor(torClient, "identity-b").build()) {
            assertThat(get(clientA, "http://example.org:8080/"), is("identity-a"));
            assertThat(get(clientB, "http://example.org:8080/"), is("identity-b"));
            assertThat(get(clientA, "http://example.org:8080/"), is("identity-a"));
        }

        assertThat(tor.getRequests().stream().map(ConnectRequest::username).toList(),
                contains("identity-a", "identity-b", "identity-a"));
    }

    @Test
    void itShouldRejectInvalidIsolationKeys() {
        assertThrows(IllegalArgumentException.class, () -> SimpleTorHttpClientBuilder.tor(torClient, ""));
        assertThrows(IllegalArgumentException.class, () -> SimpleTorHttpClientBuilder.tor(torClient, "x".repeat(256)));
        assertThrows(NullPointerException.class, () -> SimpleTorHttpClientBuilder.tor(torClient, null));
    }
}
