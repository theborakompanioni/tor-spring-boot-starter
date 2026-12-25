package org.tbk.tor;

import com.runjva.sourceforge.jsocks.protocol.Socks5Proxy;
import org.berndpruenster.netlayer.tor.Tor;
import org.berndpruenster.netlayer.tor.TorCtlException;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NetlayerTorClientTest {

    @Test
    void itShouldReturnSocksAddressOfTorProxy() throws TorCtlException {
        Tor tor = mock(Tor.class);
        when(tor.getProxy(anyString())).thenReturn(new Socks5Proxy(InetAddress.getLoopbackAddress(), 9050));

        InetSocketAddress socksAddress = new NetlayerTorClient(tor).getSocksAddress();

        assertThat(socksAddress, is(new InetSocketAddress(InetAddress.getLoopbackAddress(), 9050)));
    }

    @Test
    void itShouldThrowIfTorProxyIsUnavailable() throws TorCtlException {
        Tor tor = mock(Tor.class);
        TorCtlException cause = new TorCtlException("unavailable", null);
        when(tor.getProxy(anyString())).thenThrow(cause);

        NetlayerTorClient sut = new NetlayerTorClient(tor);

        IllegalStateException e = assertThrows(IllegalStateException.class, sut::getSocksAddress);
        assertThat(e.getCause(), is(sameInstance(cause)));
    }
}
