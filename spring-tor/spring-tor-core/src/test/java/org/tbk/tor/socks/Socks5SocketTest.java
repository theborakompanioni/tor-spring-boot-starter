package org.tbk.tor.socks;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.tbk.tor.socks.FakeSocks5Server.ConnectRequest;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.ServerSocket;
import java.net.SocketAddress;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnixDomainSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;

class Socks5SocketTest {

    private static final int TIMEOUT_MILLIS = 5_000;

    private FakeSocks5Server server;

    @BeforeEach
    void setUp() throws IOException {
        this.server = new FakeSocks5Server();
    }

    @AfterEach
    void tearDown() throws IOException {
        this.server.close();
    }

    private static String get(Socks5Socket socket, String host) throws IOException {
        OutputStream output = socket.getOutputStream();
        output.write(("GET / HTTP/1.1\r\nHost: " + host + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        output.flush();

        String response = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return response.substring(response.indexOf("\r\n\r\n") + 4);
    }

    @Test
    void itShouldSendCredentialsAndLetTheProxyResolveHostnames() throws IOException {
        String onion = "xao2lxsmia2edq2n5zxg6uahx6xox2t7bfjw6b5vdzsxi7ezmqob6qid.onion";

        try (Socks5Socket socket = new Socks5Socket(server.getAddress(), "user", "pass")) {
            socket.connect(InetSocketAddress.createUnresolved(onion, 80), TIMEOUT_MILLIS);

            assertThat("data is tunneled through the proxy", get(socket, onion), is("user"));
        }

        assertThat(server.getRequests(), contains(new ConnectRequest("user", "pass", 3, onion, 80)));
    }

    @Test
    void itShouldConnectToIpAddresses() throws IOException {
        try (Socks5Socket socket = new Socks5Socket(server.getAddress(), "user", "pass");
             Socks5Socket socket6 = new Socks5Socket(server.getAddress(), "user", "pass")) {
            socket.connect(new InetSocketAddress(InetAddress.getByName("192.0.2.1"), 443), TIMEOUT_MILLIS);
            socket6.connect(new InetSocketAddress(InetAddress.getByName("2001:db8::1"), 8080), TIMEOUT_MILLIS);
        }

        assertThat(server.getRequests(), contains(
                new ConnectRequest("user", "pass", 1, "192.0.2.1", 443),
                new ConnectRequest("user", "pass", 4, "2001:db8:0:0:0:0:0:1", 8080)
        ));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3, 4})
    void itShouldAcceptAllBoundAddressTypes(int boundAddressType) throws IOException {
        server.withBoundAddressType(boundAddressType);

        try (Socks5Socket socket = new Socks5Socket(server.getAddress(), "user", "pass")) {
            socket.connect(InetSocketAddress.createUnresolved("example.org", 80), TIMEOUT_MILLIS);

            assertThat(get(socket, "example.org"), is("user"));
        }
    }

    @Test
    void itShouldResolveProxyHostForEachConnection() throws IOException {
        // e.g. the host of a tor sidecar that could not be resolved when the application started
        InetSocketAddress unresolvedProxy = InetSocketAddress.createUnresolved("localhost", server.getAddress().getPort());

        try (Socks5Socket socket = Socks5Socket.isolated(unresolvedProxy, "identity-1")) {
            socket.connect(InetSocketAddress.createUnresolved("example.org", 80), TIMEOUT_MILLIS);

            assertThat(get(socket, "example.org"), is("identity-1"));
        }
    }

    @Test
    void itShouldConnectToProxyDirectlyIgnoringDefaultProxySelector() throws IOException {
        ProxySelector defaultProxySelector = ProxySelector.getDefault();
        // e.g. a global SOCKS proxy configured via system property "socksProxyHost": an unreachable one here
        InetSocketAddress unreachable = new InetSocketAddress(InetAddress.getLoopbackAddress(), 1);
        ProxySelector.setDefault(new ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
                return List.of(new Proxy(Proxy.Type.SOCKS, unreachable));
            }

            @Override
            public void connectFailed(URI uri, SocketAddress address, IOException e) {
                // nothing to do
            }
        });
        try (Socks5Socket socket = Socks5Socket.isolated(server.getAddress(), "identity-1")) {
            socket.connect(InetSocketAddress.createUnresolved("example.org", 80), TIMEOUT_MILLIS);

            assertThat(get(socket, "example.org"), is("identity-1"));
        } finally {
            ProxySelector.setDefault(defaultProxySelector);
        }
    }

    @Test
    void itShouldUseIsolationKeyAsUsername() throws IOException {
        try (Socks5Socket socket = Socks5Socket.isolated(server.getAddress(), "identity-1")) {
            socket.connect(InetSocketAddress.createUnresolved("example.org", 80), TIMEOUT_MILLIS);
        }

        ConnectRequest request = server.getRequests().getFirst();
        assertThat(request.username(), is("identity-1"));
        assertThat(request.password(), not(emptyOrNullString()));
    }

    @Test
    void itShouldSendSameCredentialsForSameIsolationKey() throws IOException {
        // tor may only share a circuit between connections with identical SOCKS credentials (IsolateSOCKSAuth)
        for (String isolationKey : List.of("identity-1", "identity-1", "identity-2")) {
            try (Socks5Socket socket = Socks5Socket.isolated(server.getAddress(), isolationKey)) {
                socket.connect(InetSocketAddress.createUnresolved("example.org", 80), TIMEOUT_MILLIS);
            }
        }

        List<ConnectRequest> requests = server.getRequests();
        assertThat(requests, hasSize(3));
        assertThat("same key, same credentials", credentials(requests.get(1)), is(credentials(requests.get(0))));
        assertThat("other key, other credentials", credentials(requests.get(2)), is(not(credentials(requests.get(0)))));
    }

    private static List<String> credentials(ConnectRequest request) {
        return List.of(request.username(), request.password());
    }

    @Test
    void itShouldFailIfProxyDoesNotSupportAuthentication() {
        server.withSelectedMethod(0xff);

        Socks5Socket socket = new Socks5Socket(server.getAddress(), "user", "pass");
        IOException e = assertThrows(IOException.class,
                () -> socket.connect(InetSocketAddress.createUnresolved("example.org", 80), TIMEOUT_MILLIS));

        assertThat(e.getMessage(), containsString("does not support username/password authentication"));
        assertThat("socket is closed on failure", socket.isClosed(), is(true));
    }

    @Test
    void itShouldFailIfProxySelectsAnotherMethod() {
        server.withSelectedMethod(0);

        Socks5Socket socket = new Socks5Socket(server.getAddress(), "user", "pass");
        IOException e = assertThrows(IOException.class,
                () -> socket.connect(InetSocketAddress.createUnresolved("example.org", 80), TIMEOUT_MILLIS));

        assertThat(e.getMessage(), containsString("unsupported authentication method"));
    }

    @Test
    void itShouldFailIfAuthenticationIsRejected() {
        server.withAuthStatus(1);

        Socks5Socket socket = new Socks5Socket(server.getAddress(), "user", "pass");
        IOException e = assertThrows(IOException.class,
                () -> socket.connect(InetSocketAddress.createUnresolved("example.org", 80), TIMEOUT_MILLIS));

        assertThat(e.getMessage(), containsString("authentication failed"));
        assertThat(socket.isClosed(), is(true));
    }

    @ParameterizedTest
    @CsvSource({
            "1, general failure",
            "2, connection not allowed by ruleset",
            "3, network unreachable",
            "4, host unreachable",
            "5, connection refused",
            "6, TTL expired",
            "7, command not supported",
            "8, address type not supported",
            "9, reply code 9",
    })
    void itShouldFailIfProxyCannotConnect(int reply, String description) {
        server.withConnectReply(reply);

        Socks5Socket socket = new Socks5Socket(server.getAddress(), "user", "pass");
        IOException e = assertThrows(IOException.class,
                () -> socket.connect(InetSocketAddress.createUnresolved("example.org", 80), TIMEOUT_MILLIS));

        assertThat(e.getMessage(), allOf(containsString("example.org:80"), containsString(description)));
        assertThat(socket.isClosed(), is(true));
    }

    @Test
    void itShouldFailIfConnectReplyIsNotSocks5() {
        server.withConnectReplyVersion(4);

        Socks5Socket socket = new Socks5Socket(server.getAddress(), "user", "pass");
        IOException e = assertThrows(IOException.class,
                () -> socket.connect(InetSocketAddress.createUnresolved("example.org", 80), TIMEOUT_MILLIS));

        assertThat(e.getMessage(), containsString("Not a SOCKS5 proxy (version 4)"));
        assertThat(socket.isClosed(), is(true));
    }

    @Test
    void itShouldFailOnUnknownBoundAddressType() {
        server.withBoundAddressType(9);

        Socks5Socket socket = new Socks5Socket(server.getAddress(), "user", "pass");
        IOException e = assertThrows(IOException.class,
                () -> socket.connect(InetSocketAddress.createUnresolved("example.org", 80), TIMEOUT_MILLIS));

        assertThat(e.getMessage(), containsString("Unknown SOCKS address type 9"));
        assertThat(socket.isClosed(), is(true));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 256})
    void itShouldRejectHostnamesThatAreEmptyOrLongerThan255Bytes(int length) {
        String hostname = "a".repeat(length);

        Socks5Socket socket = new Socks5Socket(server.getAddress(), "user", "pass");
        IOException e = assertThrows(IOException.class,
                () -> socket.connect(InetSocketAddress.createUnresolved(hostname, 80), TIMEOUT_MILLIS));

        assertThat(e.getMessage(), containsString("Invalid hostname"));
        assertThat(socket.isClosed(), is(true));
        assertThat("nothing is sent to the target", server.getRequests(), is(empty()));
    }

    @Test
    @SuppressFBWarnings(value = "UNENCRYPTED_SERVER_SOCKET", justification = "local test server")
    void itShouldFailIfProxyIsNotSocks5() throws IOException {
        // a server that answers with garbage, e.g. an HTTP server
        try (ServerSocket notSocks = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> {
                try (var client = notSocks.accept()) {
                    client.getOutputStream().write("HTTP/1.1 400 Bad Request\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                } catch (IOException _) {
                    // ignore
                }
            });

            InetSocketAddress proxy = new InetSocketAddress(notSocks.getInetAddress(), notSocks.getLocalPort());
            Socks5Socket socket = new Socks5Socket(proxy, "user", "pass");
            IOException e = assertThrows(IOException.class,
                    () -> socket.connect(InetSocketAddress.createUnresolved("example.org", 80), TIMEOUT_MILLIS));

            assertThat(e.getMessage(), containsString("Not a SOCKS5 proxy"));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {
            200, // passes while the proxy answers to the connect request
            30 // passes while the proxy selects the authentication method
    })
    void itShouldApplyTheTimeoutToTheWholeHandshake(int timeoutMillis) {
        // each step is faster than the timeout, all of them take 280ms at least
        server.withReplyDelay(Duration.ofMillis(20));

        Socks5Socket socket = new Socks5Socket(server.getAddress(), "user", "pass");
        assertThrows(SocketTimeoutException.class,
                () -> socket.connect(InetSocketAddress.createUnresolved("example.org", 80), timeoutMillis));

        assertThat(socket.isClosed(), is(true));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, TIMEOUT_MILLIS})
    void itShouldConnectThroughSlowProxyAndKeepTheReadTimeoutOfTheSocket(int timeoutMillis) throws IOException {
        server.withReplyDelay(Duration.ofMillis(10));

        try (Socks5Socket socket = new Socks5Socket(server.getAddress(), "user", "pass")) {
            socket.setSoTimeout(1); // applies to the connection, not to connecting

            socket.connect(InetSocketAddress.createUnresolved("example.org", 80), timeoutMillis);

            assertThat(socket.getSoTimeout(), is(1));
        }
    }

    @Test
    void itShouldRejectInvalidCredentials() {
        InetSocketAddress proxy = server.getAddress();

        assertThrows(IllegalArgumentException.class, () -> new Socks5Socket(proxy, "", "pass"));
        assertThrows(IllegalArgumentException.class, () -> new Socks5Socket(proxy, "user", ""));
        assertThrows(IllegalArgumentException.class, () -> Socks5Socket.isolated(proxy, "x".repeat(256)));
        assertThrows(NullPointerException.class, () -> Socks5Socket.isolated(proxy, null));
        assertThrows(NullPointerException.class, () -> Socks5Socket.isolated(null, "key"));
    }

    @Test
    void itShouldValidateIsolationKeysByUtf8Length() {
        String maxLength = "ä".repeat(127) + "a"; // 255 bytes in UTF-8
        String tooLong = "ä".repeat(128); // 256 bytes in UTF-8, although only 128 characters

        assertThat(Socks5Socket.requireValidIsolationKey("a"), is("a"));
        assertThat(Socks5Socket.requireValidIsolationKey(maxLength), is(maxLength));
        assertThrows(IllegalArgumentException.class, () -> Socks5Socket.requireValidIsolationKey(tooLong));
        assertThrows(IllegalArgumentException.class, () -> Socks5Socket.requireValidIsolationKey(""));
        assertThrows(NullPointerException.class, () -> Socks5Socket.requireValidIsolationKey(null));
    }

    @Test
    void itShouldRejectUnsupportedAddressTypes() {
        Socks5Socket socket = new Socks5Socket(server.getAddress(), "user", "pass");

        assertThrows(IllegalArgumentException.class,
                () -> socket.connect(UnixDomainSocketAddress.of("tor.sock"), TIMEOUT_MILLIS));
    }
}
