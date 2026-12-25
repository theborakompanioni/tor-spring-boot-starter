package org.tbk.tor.http;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.apache.http.HttpHost;
import org.apache.http.config.Registry;
import org.apache.http.config.RegistryBuilder;
import org.apache.http.conn.DnsResolver;
import org.apache.http.conn.socket.ConnectionSocketFactory;
import org.apache.http.conn.socket.PlainConnectionSocketFactory;
import org.apache.http.conn.ssl.DefaultHostnameVerifier;
import org.apache.http.conn.ssl.SSLConnectionSocketFactory;
import org.apache.http.impl.client.HttpClientBuilder;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.impl.conn.PoolingHttpClientConnectionManager;
import org.apache.http.protocol.HttpContext;
import org.apache.http.protocol.HttpCoreContext;
import org.apache.http.ssl.SSLContexts;
import org.tbk.tor.TorClient;
import org.tbk.tor.socks.Socks5Socket;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.net.*;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static java.util.Objects.requireNonNull;


public final class SimpleTorHttpClientBuilder {

    private SimpleTorHttpClientBuilder() {
        throw new UnsupportedOperationException();
    }

    public static HttpClientBuilder tor(TorClient torClient) {
        return custom(new Proxy(Proxy.Type.SOCKS, torClient.getSocksAddress()));
    }

    /**
     * Creates an {@link HttpClientBuilder} that routes all traffic through Tor, isolated from traffic with other
     * isolation keys: Tor uses different circuits (and most likely different exit relays) for different keys.
     *
     * <p>All connections of the built client share the given key. Use a client per identity, e.g. per user
     * or per remote service, to prevent that their requests can be linked by observing a common circuit.
     *
     * <p>Requires {@code IsolateSOCKSAuth} on Tor's SOCKS port, which is enabled by default.
     * The key is sent to Tor as SOCKS username: it is not a secret, do not use sensitive data.
     *
     * @param torClient    the Tor client
     * @param isolationKey the isolation key, 1 to 255 bytes in UTF-8
     * @return an {@link HttpClientBuilder} pre-configured for Tor
     */
    public static HttpClientBuilder tor(TorClient torClient, String isolationKey) {
        Socks5Socket.requireValidIsolationKey(isolationKey);
        InetSocketAddress socksAddress = torClient.getSocksAddress();

        return custom(context -> Socks5Socket.isolated(socksAddress, isolationKey));
    }

    public static HttpClientBuilder custom(Proxy proxy) {
        requireNonNull(proxy);
        return custom(context -> createSocket(context, proxy));
    }

    private static HttpClientBuilder custom(SocketSupplier socketSupplier) {
        DefaultHostnameVerifier defaultHostnameVerifier = new DefaultHostnameVerifier();
        SSLContext sslContext = SSLContexts.createSystemDefault();
        ProxySelectorSslConnectionSocketFactory sslSocketFactory = new ProxySelectorSslConnectionSocketFactory(socketSupplier, sslContext, defaultHostnameVerifier);
        ProxySelectorPlainConnectionSocketFactory plainSocketFactory = new ProxySelectorPlainConnectionSocketFactory(socketSupplier);

        Registry<ConnectionSocketFactory> reg = RegistryBuilder.<ConnectionSocketFactory>create()
                .register("http", plainSocketFactory)
                .register("https", sslSocketFactory)
                .build();

        PoolingHttpClientConnectionManager cm = new PoolingHttpClientConnectionManager(reg, new FakeDnsResolver());

        return HttpClients.custom()
                .setConnectionManager(cm);
    }

    @SuppressFBWarnings("UNENCRYPTED_SOCKET")
    private static Socket createSocket(HttpContext context, Proxy proxyOrNull) {
        HttpHost httpTargetHost = (HttpHost) context.getAttribute(HttpCoreContext.HTTP_TARGET_HOST);
        URI uri = URI.create(httpTargetHost.toURI());

        Proxy proxy = Optional.ofNullable(proxyOrNull)
                .orElseGet(() -> ProxySelector.getDefault().select(uri).getFirst());

        return new Socket(proxy);
    }

    @FunctionalInterface
    private interface SocketSupplier {
        Socket createSocket(HttpContext context);
    }

    /*
     * It is very difficult to say to an Apache HTTP client to "not use my DNS servers while connecting through a proxy".
     *
     * Some code taken from:
     * https://stackoverflow.com/questions/22937983/how-to-use-socks-5-proxy-with-apache-http-client-4/25203021#25203021
     */
    private static final class ProxySelectorPlainConnectionSocketFactory implements ConnectionSocketFactory {
        private final SocketSupplier socketSupplier;

        ProxySelectorPlainConnectionSocketFactory(SocketSupplier socketSupplier) {
            this.socketSupplier = requireNonNull(socketSupplier);
        }

        @Override
        public Socket createSocket(HttpContext context) {
            return socketSupplier.createSocket(context);
        }

        @Override
        public Socket connectSocket(int connectTimeout, Socket sock, HttpHost host, InetSocketAddress remoteAddress, InetSocketAddress localAddress, HttpContext context) throws IOException {
            InetSocketAddress unresolvedRemote = InetSocketAddress.createUnresolved(host.getHostName(), remoteAddress.getPort());

            return PlainConnectionSocketFactory.INSTANCE.connectSocket(connectTimeout, sock, host, unresolvedRemote, localAddress, context);
        }
    }

    private static final class ProxySelectorSslConnectionSocketFactory extends SSLConnectionSocketFactory {
        private final SocketSupplier socketSupplier;

        ProxySelectorSslConnectionSocketFactory(SocketSupplier socketSupplier,
                                                SSLContext sslContext,
                                                HostnameVerifier hostnameVerifier) {
            super(sslContext, hostnameVerifier);
            this.socketSupplier = requireNonNull(socketSupplier);
        }

        @Override
        public Socket createSocket(HttpContext context) {
            return socketSupplier.createSocket(context);
        }

        @Override
        public Socket connectSocket(int connectTimeout, Socket sock, HttpHost host, InetSocketAddress remoteAddress, InetSocketAddress localAddress, HttpContext context) throws IOException {
            InetSocketAddress unresolvedRemote = InetSocketAddress.createUnresolved(host.getHostName(), remoteAddress.getPort());

            return super.connectSocket(connectTimeout, sock, host, unresolvedRemote, localAddress, context);
        }
    }

    static final class FakeDnsResolver implements DnsResolver {
        // Return this fake DNS record for every request, we won't be using it
        private static final List<InetAddress> fakeDnsEntry = Collections.singletonList(InetAddress.getLoopbackAddress());

        @Override
        public InetAddress[] resolve(String host) {
            return fakeDnsEntry.toArray(InetAddress[]::new);
        }
    }
}