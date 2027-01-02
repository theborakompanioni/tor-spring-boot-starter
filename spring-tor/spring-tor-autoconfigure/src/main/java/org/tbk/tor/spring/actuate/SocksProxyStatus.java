package org.tbk.tor.spring.actuate;

import com.google.common.net.HostAndPort;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.tbk.tor.TorClient;

import javax.annotation.Nullable;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.util.Optional;

/**
 * Tells whether Tor's SOCKS proxy can be used.
 *
 * @param address the address ({@code host:port}), null if the client provides none
 * @param error   why the proxy is not available, null if it is
 */
public record SocksProxyStatus(@Nullable String address, @Nullable String error) {

    private static final int CONNECT_TIMEOUT_MILLIS = 2_000;

    /**
     * Returns the address of the proxy ({@code host:port}) without connecting to it, empty if the client provides none.
     */
    public static Optional<String> addressOf(TorClient torClient) {
        try {
            return Optional.of(format(torClient.getSocksAddress()));
        } catch (RuntimeException _) { // not only IllegalStateException: the client may be user-defined
            return Optional.empty();
        }
    }

    /**
     * Checks whether the proxy accepts a connection.
     */
    @SuppressFBWarnings(value = "UNENCRYPTED_SOCKET", justification = "nothing is sent")
    public static SocksProxyStatus check(TorClient torClient) {
        String address = null;
        // connect to the proxy directly: Socket() would use a SOCKS proxy of the default ProxySelector
        try (Socket socket = new Socket(Proxy.NO_PROXY)) {
            InetSocketAddress socksAddress = torClient.getSocksAddress();
            address = format(socksAddress);
            // resolves the host at each check: the one of a sidecar might not have been resolvable before
            socket.connect(new InetSocketAddress(socksAddress.getHostString(), socksAddress.getPort()), CONNECT_TIMEOUT_MILLIS);
            return new SocksProxyStatus(address, null);
        } catch (IOException | RuntimeException e) {
            return new SocksProxyStatus(address, e.toString());
        }
    }

    public boolean isAvailable() {
        return error == null;
    }

    private static String format(InetSocketAddress address) {
        return HostAndPort.fromParts(address.getHostString(), address.getPort()).toString();
    }
}
