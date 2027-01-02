package org.tbk.tor.http.client;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SchemePortResolver;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.DefaultHttpClientConnectionOperator;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.io.DetachedSocketFactory;
import org.apache.hc.client5.http.io.HttpClientConnectionOperator;
import org.apache.hc.client5.http.ssl.TlsSocketStrategy;
import org.apache.hc.core5.http.URIScheme;
import org.apache.hc.core5.http.config.RegistryBuilder;
import org.tbk.tor.TorClient;
import org.tbk.tor.socks.Socks5Socket;

import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.function.Consumer;

import static java.util.Objects.requireNonNull;

public final class SimpleTorHttpClient5Builder {

    /**
     * The isolation key of all clients that are created without one.
     */
    public static final String DEFAULT_ISOLATION_KEY = "tor-spring-boot-starter";

    // tor is slow: with the defaults of the client (5 and 25), requests soon wait for each other. more than 20 hardly speed up
    // larger responses, and a server could take them for an attack.
    private static final int MAX_CONNECTIONS_PER_HOST = 20;
    private static final int MAX_CONNECTIONS = 100;

    private SimpleTorHttpClient5Builder() {
        throw new UnsupportedOperationException();
    }

    /**
     * Creates an {@link HttpClientBuilder} that routes all traffic through Tor.
     *
     * <p>All clients created with this method may share circuits: they use the same isolation key
     * {@code "tor-spring-boot-starter"}. See {@link #tor(TorClient, String)} to separate them.
     *
     * @param torClient the Tor client
     * @return an {@link HttpClientBuilder} pre-configured for Tor
     */
    public static HttpClientBuilder tor(TorClient torClient) {
        // not the SOCKS support of the JDK: it sends the name of the OS user, or credentials of a global Authenticator
        return tor(torClient, DEFAULT_ISOLATION_KEY);
    }

    /**
     * Creates an {@link HttpClientBuilder} that routes all traffic through Tor, isolated from traffic with other
     * isolation keys: Tor uses different circuits (and most likely different exit relays) for different keys.
     *
     * <p>All connections of the built client share the given key. Use a client per identity, e.g. per user
     * or per remote service, to prevent that their requests can be linked by observing a common circuit.
     *
     * <p>The client opens at most 20 connections per host, and 100 altogether. Further requests wait.
     *
     * <p>Requires {@code IsolateSOCKSAuth} on Tor's SOCKS port, which is enabled by default.
     * The key is sent to Tor as SOCKS username: it is not a secret, do not use sensitive data.
     *
     * @param torClient    the Tor client
     * @param isolationKey the isolation key, 1 to 255 bytes in UTF-8
     * @return an {@link HttpClientBuilder} pre-configured for Tor
     */
    public static HttpClientBuilder tor(TorClient torClient, String isolationKey) {
        return tor(torClient, isolationKey, _ -> {
        });
    }

    /**
     * Like {@link #tor(TorClient, String)}, and lets the caller change the settings of the connections, e.g. their maximum number,
     * the connect timeout or TLS. How they get to Tor, and where hostnames are resolved, cannot be changed.
     *
     * @param torClient             the Tor client
     * @param isolationKey          the isolation key, 1 to 255 bytes in UTF-8
     * @param connectionsCustomizer changes the settings of the connections
     * @return an {@link HttpClientBuilder} pre-configured for Tor
     */
    public static HttpClientBuilder tor(TorClient torClient, String isolationKey,
                                        Consumer<PoolingHttpClientConnectionManagerBuilder> connectionsCustomizer) {
        Socks5Socket.requireValidIsolationKey(isolationKey);
        requireNonNull(torClient);

        PoolingHttpClientConnectionManagerBuilder connections = new PoolingHttpClientConnectionManagerBuilder() {
            @Override
            protected HttpClientConnectionOperator createConnectionOperator(SchemePortResolver schemePortResolver,
                                                                            DnsResolver dnsResolver,
                                                                            TlsSocketStrategy tlsSocketStrategy) {
                // the socket connects through the SOCKS proxy itself: no proxy is configured in the socket config
                DetachedSocketFactory socketFactory = _ -> Socks5Socket.isolated(currentSocksAddress(torClient), isolationKey);
                return new DefaultHttpClientConnectionOperator(socketFactory, schemePortResolver, dnsResolver,
                        RegistryBuilder.<TlsSocketStrategy>create()
                                .register(URIScheme.HTTPS.id, tlsSocketStrategy)
                                .build());
            }
        }
                .setMaxConnPerRoute(MAX_CONNECTIONS_PER_HOST)
                .setMaxConnTotal(MAX_CONNECTIONS);

        connectionsCustomizer.accept(connections);

        return HttpClients.custom()
                .setConnectionManager(connections
                        .setDnsResolver(new SocksProxyDnsResolver()) // after the customizer: another one would bypass tor
                        .build());
    }

    // asked for each connection: an embedded tor can listen on another port after a restart
    private static InetSocketAddress currentSocksAddress(TorClient torClient) throws ConnectException {
        try {
            return torClient.getSocksAddress();
        } catch (IllegalStateException e) {
            ConnectException notAvailable = new ConnectException(e.getMessage());
            notAvailable.initCause(e);
            throw notAvailable;
        }
    }

    /**
     * Leaves the resolution of hostnames to the SOCKS proxy (Tor): local lookups would leak them outside of Tor.
     */
    static final class SocksProxyDnsResolver implements DnsResolver {

        @Override
        @SuppressFBWarnings(value = "PZLA_PREFER_ZERO_LENGTH_ARRAYS", justification = "null has a meaning here")
        public InetAddress[] resolve(String host) {
            // the client connects to an unresolved address then
            return null;
        }

        @Override
        public String resolveCanonicalHostname(String host) {
            return host;
        }
    }
}
