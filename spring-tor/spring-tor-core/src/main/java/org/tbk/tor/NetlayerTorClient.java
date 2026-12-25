package org.tbk.tor;

import com.runjva.sourceforge.jsocks.protocol.Socks5Proxy;
import org.berndpruenster.netlayer.tor.Tor;
import org.berndpruenster.netlayer.tor.TorCtlException;

import java.net.InetSocketAddress;

import static java.util.Objects.requireNonNull;

/**
 * A {@link TorClient} backed by a netlayer {@link Tor} instance.
 */
public final class NetlayerTorClient implements TorClient {

    private static final String PROXY_STREAM_ID = "localhost";

    private final Tor tor;

    public NetlayerTorClient(Tor tor) {
        this.tor = requireNonNull(tor);
    }

    @Override
    public InetSocketAddress getSocksAddress() {
        try {
            Socks5Proxy proxy = tor.getProxy(PROXY_STREAM_ID);
            return new InetSocketAddress(proxy.getInetAddress(), proxy.getPort());
        } catch (TorCtlException e) {
            throw new IllegalStateException("Tor SOCKS proxy is not available", e);
        }
    }
}
