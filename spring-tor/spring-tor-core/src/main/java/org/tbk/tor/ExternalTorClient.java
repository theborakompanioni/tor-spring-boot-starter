package org.tbk.tor;

import java.net.InetSocketAddress;

import static java.util.Objects.requireNonNull;

/**
 * A {@link TorClient} for a Tor instance that is managed outside the application,
 * e.g. a system service or a sidecar container.
 *
 * <p>The application neither starts nor stops this Tor instance; it only connects to its SOCKS5 proxy.
 */
public final class ExternalTorClient implements TorClient {

    private final InetSocketAddress socksAddress;

    public ExternalTorClient(InetSocketAddress socksAddress) {
        this.socksAddress = requireNonNull(socksAddress);
    }

    @Override
    public InetSocketAddress getSocksAddress() {
        return socksAddress;
    }

    @Override
    public String toString() {
        return "ExternalTorClient[socksAddress=" + socksAddress + "]";
    }
}
