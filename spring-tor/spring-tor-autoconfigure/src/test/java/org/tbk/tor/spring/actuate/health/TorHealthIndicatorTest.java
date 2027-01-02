package org.tbk.tor.spring.actuate.health;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.tbk.tor.ExternalTorClient;
import org.tbk.tor.TorClient;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

@SuppressFBWarnings(value = {"UNENCRYPTED_SOCKET", "UNENCRYPTED_SERVER_SOCKET"}, justification = "nothing is sent")
@ExtendWith(OutputCaptureExtension.class)
class TorHealthIndicatorTest {

    private static ServerSocket listen(int port) throws IOException {
        return new ServerSocket(port, 1, InetAddress.getLoopbackAddress());
    }

    private static int unusedPort() throws IOException {
        try (ServerSocket socket = listen(0)) {
            return socket.getLocalPort();
        }
    }

    private static TorHealthIndicator indicator(TorClient torClient) {
        return new TorHealthIndicator(torClient, "external");
    }

    private static TorClient torAt(String host, int port) {
        return new ExternalTorClient(new InetSocketAddress(host, port));
    }

    @Test
    void itShouldBeUpIfSocksProxyAcceptsConnections() throws IOException {
        try (ServerSocket proxy = listen(0)) {
            Health health = indicator(torAt("127.0.0.1", proxy.getLocalPort())).health();

            assertThat(health.getStatus(), is(Status.UP));
            assertThat(health.getDetails(), is(Map.of(
                    "mode", "external",
                    "socksAddress", "127.0.0.1:" + proxy.getLocalPort()
            )));
        }
    }

    @Test
    void itShouldBeDownIfNothingListens() throws IOException {
        int port = unusedPort();

        Health health = indicator(torAt("127.0.0.1", port)).health();

        assertThat(health.getStatus(), is(Status.DOWN));
        assertThat(health.getDetails().keySet(), contains("mode", "socksAddress", "error"));
        assertThat(health.getDetails().get("socksAddress"), is("127.0.0.1:" + port));
        assertThat((String) health.getDetails().get("error"), containsString("Connection refused"));
    }

    @Test
    @Timeout(30)
    void itShouldBeDownIfConnectingTakesTooLong() throws IOException {
        try (ServerSocket proxy = listen(0)) {
            // connections that are never accepted: the operating system ignores further ones once its queue is full
            List<Socket> queued = fillQueue(proxy);
            try {
                long startedAt = System.nanoTime();
                Health health = indicator(torAt("127.0.0.1", proxy.getLocalPort())).health();

                assertThat(health.getStatus(), is(Status.DOWN));
                assertThat((String) health.getDetails().get("error"), containsString("timed out"));
                assertThat((System.nanoTime() - startedAt) / 1_000_000, is(both(greaterThan(1_500L)).and(lessThan(5_000L))));
            } finally {
                for (Socket socket : queued) {
                    socket.close();
                }
            }
        }
    }

    private static List<Socket> fillQueue(ServerSocket server) throws IOException {
        List<Socket> sockets = new ArrayList<>();
        while (true) {
            Socket socket = new Socket();
            sockets.add(socket);
            try {
                socket.connect(server.getLocalSocketAddress(), 200);
            } catch (SocketTimeoutException _) {
                return sockets;
            }
        }
    }

    @Test
    void itShouldBeDownIfClientProvidesNoAddress() {
        Health health = indicator(() -> {
            throw new IllegalStateException("Tor SOCKS proxy is not available");
        }).health();

        assertThat(health.getStatus(), is(Status.DOWN));
        assertThat(health.getDetails().keySet(), contains("mode", "error"));
        assertThat((String) health.getDetails().get("error"), containsString("Tor SOCKS proxy is not available"));
    }

    @Test
    void itShouldBeDownIfClientFails() {
        // a user-defined client must not break the health endpoint
        Health health = indicator(() -> {
            throw new UnsupportedOperationException("boom");
        }).health();

        assertThat(health.getStatus(), is(Status.DOWN));
        assertThat((String) health.getDetails().get("error"), containsString("boom"));
    }

    @Test
    void itShouldResolveTheHostAtEachCheck() throws IOException {
        // e.g. a sidecar container that could not be resolved when the application started
        try (ServerSocket proxy = listen(0)) {
            InetSocketAddress unresolved = InetSocketAddress.createUnresolved("127.0.0.1", proxy.getLocalPort());

            assertThat(indicator(() -> unresolved).health().getStatus(), is(Status.UP));
        }

        Health health = indicator(() -> InetSocketAddress.createUnresolved("tor-sidecar.invalid", 9050)).health();

        assertThat(health.getStatus(), is(Status.DOWN));
        assertThat(health.getDetails().get("socksAddress"), is("tor-sidecar.invalid:9050"));
        assertThat((String) health.getDetails().get("error"), containsString("UnknownHostException"));
    }

    @Test
    void itShouldLogStatusChangesOnce(CapturedOutput output) throws IOException {
        int port = unusedPort();
        TorHealthIndicator indicator = indicator(torAt("127.0.0.1", port));

        indicator.health();
        indicator.health();
        try (ServerSocket _ = listen(port)) {
            indicator.health();
            indicator.health();
        }
        indicator.health();

        assertThat(output.getAll().lines().toList(), contains(
                allOf(containsString("WARN"), containsString("Tor is DOWN"), containsString("Connection refused")),
                allOf(containsString("INFO"), containsString("Tor is UP"), containsString("127.0.0.1:" + port)),
                allOf(containsString("WARN"), containsString("Tor is DOWN"))
        ));
    }

    @Test
    void itShouldNotLogIfItIsUpFromTheStart(CapturedOutput output) throws IOException {
        try (ServerSocket proxy = listen(0)) {
            indicator(torAt("127.0.0.1", proxy.getLocalPort())).health();
        }

        assertThat(output.getAll(), is(emptyString()));
    }
}
