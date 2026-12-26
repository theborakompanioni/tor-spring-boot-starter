package org.tbk.tor.http.client;

import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.impl.classic.BasicHttpClientResponseHandler;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.tbk.tor.ExternalTorClient;
import org.tbk.tor.TorClient;
import org.tbk.tor.socks.FakeSocks5Server;
import org.tbk.tor.socks.FakeSocks5Server.ConnectRequest;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SimpleTorHttpClient5BuilderTest {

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

    private static String get(CloseableHttpClient client, String url) throws IOException {
        return client.execute(new HttpGet(url), new BasicHttpClientResponseHandler());
    }

    @Test
    void itShouldSendIsolationKeyAndUnresolvedHostnameToTor() throws IOException {
        try (CloseableHttpClient client = SimpleTorHttpClient5Builder.tor(torClient, "identity-a").build()) {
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
        try (CloseableHttpClient clientA = SimpleTorHttpClient5Builder.tor(torClient, "identity-a").build();
             CloseableHttpClient clientB = SimpleTorHttpClient5Builder.tor(torClient, "identity-b").build()) {
            assertThat(get(clientA, "http://example.org:8080/"), is("identity-a"));
            assertThat(get(clientB, "http://example.org:8080/"), is("identity-b"));
            assertThat(get(clientA, "http://example.org:8080/"), is("identity-a"));
        }

        assertThat(tor.getRequests().stream().map(ConnectRequest::username).toList(),
                contains("identity-a", "identity-b", "identity-a"));
    }

    @Test
    void itShouldRejectInvalidIsolationKeys() {
        assertThrows(IllegalArgumentException.class, () -> SimpleTorHttpClient5Builder.tor(torClient, ""));
        assertThrows(IllegalArgumentException.class, () -> SimpleTorHttpClient5Builder.tor(torClient, "x".repeat(256)));
        assertThrows(NullPointerException.class, () -> SimpleTorHttpClient5Builder.tor(torClient, null));
    }

    @Test
    void itShouldNeverResolveHostnamesLocally() {
        // a local DNS lookup would leak the hostname outside of tor (and fails for onion addresses anyway)
        SimpleTorHttpClient5Builder.SocksProxyFakeDnsResolver resolver = new SimpleTorHttpClient5Builder.SocksProxyFakeDnsResolver();

        List<InetSocketAddress> addresses = resolver.resolve(ONION, 80);
        assertThat(addresses, hasSize(1));
        assertThat("resolved by tor", addresses.getFirst().isUnresolved(), is(true));
        assertThat(addresses.getFirst().getHostString(), is(ONION));
        assertThat(addresses.getFirst().getPort(), is(80));

        assertThat(resolver.resolveCanonicalHostname(ONION), is(ONION));
        assertThat("legacy lookup returns a placeholder instead of resolving", resolver.resolve(ONION),
                is(arrayContaining(InetAddress.getLoopbackAddress())));
    }
}
