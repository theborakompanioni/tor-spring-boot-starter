package org.tbk.tor;

import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ExternalTorClientTest {

    @Test
    void itShouldReturnConfiguredSocksAddress() {
        InetSocketAddress socksAddress = new InetSocketAddress("127.0.0.1", 9050);

        assertThat(new ExternalTorClient(socksAddress).getSocksAddress(), is(socksAddress));
    }

    @Test
    void itShouldRequireSocksAddress() {
        assertThrows(NullPointerException.class, () -> new ExternalTorClient(null));
    }
}
