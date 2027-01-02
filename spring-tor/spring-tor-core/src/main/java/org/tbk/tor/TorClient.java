package org.tbk.tor;

import java.net.InetSocketAddress;

/**
 * A Tor client the application can route its traffic through.
 *
 * <p>Implementations decide how Tor is provided, e.g. by starting an embedded Tor process
 * or by connecting to a Tor instance that is managed outside the application.
 */
public interface TorClient {

    /**
     * Returns the address of Tor's SOCKS5 proxy.
     *
     * <p>Connections made through this proxy are routed through the Tor network. Clients should
     * let the proxy resolve hostnames (e.g. by passing unresolved addresses) to avoid DNS leaks
     * and to be able to reach onion services.
     *
     * <p>The address can change, e.g. if an embedded Tor is restarted: ask for it before each connection.
     *
     * @return the address of the SOCKS5 proxy
     * @throws IllegalStateException if the proxy is not available, e.g. because Tor is not running
     */
    InetSocketAddress getSocksAddress();
}
