package org.tbk.tor.http.client;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.impl.classic.BasicHttpClientResponseHandler;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.io.SocketConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.tbk.tor.ExternalTorClient;
import org.tbk.tor.TorClient;
import org.tbk.tor.socks.FakeSocks5Server;
import org.tbk.tor.socks.FakeSocks5Server.ConnectRequest;

import java.io.IOException;
import java.net.Authenticator;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.IntStream;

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

    // hostnames are resolved by tor (address type 3), and neither the OS user name nor other data of the JVM is sent
    private static ConnectRequest withoutIsolationKey(String host, int port) {
        return new ConnectRequest("tor-spring-boot-starter", "tor-spring-boot-starter", 3, host, port);
    }

    @Test
    void itShouldSendFixedCredentialsAndUnresolvedHostnameToTorWithoutIsolationKey() throws IOException {
        try (CloseableHttpClient client = SimpleTorHttpClient5Builder.tor(torClient).build()) {
            get(client, "http://" + ONION + "/");
        }

        assertThat(tor.getRequests(), contains(withoutIsolationKey(ONION, 80)));
    }

    @Test
    void itShouldSendFixedCredentialsAndUnresolvedHostnameToTorWithoutIsolationKeyForHttps() throws IOException {
        // the request to the proxy is enough: the connection fails before the TLS handshake
        tor.withConnectReply(5);

        try (CloseableHttpClient client = SimpleTorHttpClient5Builder.tor(torClient).disableAutomaticRetries().build()) {
            assertThrows(IOException.class, () -> get(client, "https://" + ONION + "/"));
        }

        assertThat(tor.getRequests(), contains(withoutIsolationKey(ONION, 443)));
    }

    @Test
    void itShouldNotSendCredentialsOfTheJvmToTor() throws IOException {
        Authenticator previous = Authenticator.getDefault();
        Authenticator.setDefault(new Authenticator() {
            @Override
            @SuppressFBWarnings(value = "HARD_CODE_PASSWORD", justification = "not a secret")
            protected PasswordAuthentication getPasswordAuthentication() {
                return new PasswordAuthentication("jvm-wide-user", "jvm-wide-password".toCharArray());
            }
        });

        try (CloseableHttpClient client = SimpleTorHttpClient5Builder.tor(torClient).build()) {
            get(client, "http://" + ONION + "/");
        } finally {
            Authenticator.setDefault(previous);
        }

        assertThat(tor.getRequests(), contains(withoutIsolationKey(ONION, 80)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"http", "https"})
    void itShouldNotLookUpHostnamesLocally(String scheme) throws IOException {
        tor.withConnectReply(5);
        String host = scheme + ".via-tor.example.org";

        for (HttpClientBuilder builder : List.of(
                SimpleTorHttpClient5Builder.tor(torClient),
                SimpleTorHttpClient5Builder.tor(torClient, "identity-a"))) {
            try (CloseableHttpClient client = builder.disableAutomaticRetries().build()) {
                assertThrows(IOException.class, () -> get(client, scheme + "://" + host + "/"));
            }
        }
        InetAddress.getByName("localhost");

        assertThat(tor.getRequests().stream().map(ConnectRequest::host).toList(), contains(host, host));
        assertThat("local lookups are noticed", RecordingDnsResolverProvider.getLookups(), hasItem("localhost"));
        assertThat(RecordingDnsResolverProvider.getLookups(), not(hasItem(host)));
    }

    @Test
    void itShouldFollowRedirectsThroughTor() throws IOException {
        tor.withNextResponse("302 Found", "Location: http://redirected.example.org/");

        try (CloseableHttpClient client = SimpleTorHttpClient5Builder.tor(torClient).build()) {
            get(client, "http://" + ONION + "/");
        }

        assertThat(tor.getRequests(), contains(withoutIsolationKey(ONION, 80), withoutIsolationKey("redirected.example.org", 80)));
        assertThat(RecordingDnsResolverProvider.getLookups(), not(hasItem("redirected.example.org")));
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
    void itShouldUseTheCurrentAddressOfTor() throws IOException {
        // a restarted embedded tor listens on another port
        try (FakeSocks5Server restartedTor = new FakeSocks5Server()) {
            AtomicReference<InetSocketAddress> address = new AtomicReference<>(tor.getAddress());

            try (CloseableHttpClient client = SimpleTorHttpClient5Builder.tor(address::get).build()) {
                get(client, "http://" + ONION + "/before");
                address.set(restartedTor.getAddress());
                get(client, "http://" + ONION + "/after");
            }

            assertThat(tor.getRequests(), hasSize(1));
            assertThat(restartedTor.getRequests(), contains(withoutIsolationKey(ONION, 80)));
        }
    }

    @Test
    void itShouldFailToConnectWhileTorIsNotAvailable() throws IOException {
        IllegalStateException notAvailable = new IllegalStateException("Tor SOCKS proxy is not available");
        AtomicInteger asked = new AtomicInteger();

        try (CloseableHttpClient client = SimpleTorHttpClient5Builder.tor(() -> {
            asked.incrementAndGet();
            throw notAvailable;
        }).build()) {
            // an I/O error, like any other failed connection
            ConnectException e = assertThrows(ConnectException.class, () -> get(client, "http://" + ONION + "/"));

            assertThat(e.getMessage(), is("Tor SOCKS proxy is not available"));
            assertThat(e.getCause(), is(sameInstance(notAvailable)));
            assertThat("not repeated", asked.get(), is(1));
        }
    }

    @ParameterizedTest
    @CsvSource({
            "1, 20",
            "5, 100"
    })
    void itShouldOpenManyConnectionsAtTheSameTime(int hosts, int connections) throws IOException, InterruptedException {
        assertOpensConnectionsAtTheSameTime(hosts, connections, _ -> {
        });
    }

    @Test
    void itShouldLetTheCustomizerChangeTheNumberOfConnections() throws IOException, InterruptedException {
        assertOpensConnectionsAtTheSameTime(1, 110, connections -> connections.setMaxConnPerRoute(110).setMaxConnTotal(110));
    }

    private static void assertOpensConnectionsAtTheSameTime(
            int hosts, int connections, Consumer<PoolingHttpClientConnectionManagerBuilder> customizer) throws IOException, InterruptedException {
        // tor is asked for its address for each connection: nobody gets an answer before all have asked
        CountDownLatch asked = new CountDownLatch(connections);
        CompletableFuture<Void> allHaveAsked = new CompletableFuture<>();
        TorClient waitingTorClient = () -> {
            asked.countDown();
            allHaveAsked.join();
            throw new IllegalStateException("Nothing to connect to");
        };

        try (CloseableHttpClient client = SimpleTorHttpClient5Builder.tor(waitingTorClient, "identity-a", customizer).build();
             ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<String>> responses = IntStream.range(0, connections)
                    .mapToObj(i -> executor.submit(() -> get(client, "http://host" + i % hosts + ".example.org/")))
                    .toList();

            boolean opened = asked.await(10, TimeUnit.SECONDS);
            allHaveAsked.complete(null);

            assertThat("missing connections: " + asked.getCount(), opened, is(true));
            for (Future<String> response : responses) {
                ExecutionException e = assertThrows(ExecutionException.class, response::get);
                assertThat(e.getCause(), is(instanceOf(ConnectException.class)));
            }
        }
    }

    @Test
    void itShouldNotLetTheCustomizerBypassTor() throws IOException {
        String host = "customized.via-tor.example.org";

        try (FakeSocks5Server otherProxy = new FakeSocks5Server();
             CloseableHttpClient client = SimpleTorHttpClient5Builder.tor(torClient, "identity-a", connections -> connections
                     .setDnsResolver(SystemDefaultDnsResolver.INSTANCE)
                     .setDefaultSocketConfig(SocketConfig.custom().setSocksProxyAddress(otherProxy.getAddress()).build())).build()) {
            assertThat(get(client, "http://" + host + "/"), is("identity-a"));

            assertThat(otherProxy.getRequests(), is(empty()));
        }

        assertThat(tor.getRequests(), contains(new ConnectRequest("identity-a", "tor-spring-boot-starter", 3, host, 80)));
        assertThat(RecordingDnsResolverProvider.getLookups(), not(hasItem(host)));
    }

    @Test
    void itShouldRejectInvalidIsolationKeys() {
        assertThrows(IllegalArgumentException.class, () -> SimpleTorHttpClient5Builder.tor(torClient, ""));
        assertThrows(IllegalArgumentException.class, () -> SimpleTorHttpClient5Builder.tor(torClient, "x".repeat(256)));
        assertThrows(NullPointerException.class, () -> SimpleTorHttpClient5Builder.tor(torClient, null));
    }

    @Test
    void itShouldNotResolveCanonicalHostnames() {
        // only used for Kerberos authentication: it must not look up the hostname outside of tor either
        assertThat(new SimpleTorHttpClient5Builder.SocksProxyDnsResolver().resolveCanonicalHostname(ONION), is(ONION));
    }
}
