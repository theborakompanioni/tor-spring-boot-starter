package org.tbk.tor.spring.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.info.Info;
import org.springframework.boot.actuate.info.InfoContributor;
import org.tbk.tor.ExternalTorClient;
import org.tbk.tor.TorClient;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Map;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

class TorInfoContributorTest {

    private static Map<?, ?> torDetails(TorClient torClient) {
        InfoContributor contributor = new TorHealthContributorAutoConfiguration().torInfoContributor(torClient);

        Info.Builder builder = new Info.Builder();
        contributor.contribute(builder);

        Object tor = builder.build().getDetails().get("tor");
        assertThat(tor, is(instanceOf(Map.class)));
        return (Map<?, ?>) tor;
    }

    @Test
    void itShouldContributeProxyDetailsIfProxyIsAvailable() {
        InetSocketAddress socksAddress = new InetSocketAddress(InetAddress.getLoopbackAddress(), 9050);

        Map<?, ?> details = torDetails(new ExternalTorClient(socksAddress));

        assertThat(details.get("proxy_available"), is(true));
        assertThat(details.get("proxy_port"), is(9050));
        assertThat(details.get("proxy_address"), is(InetAddress.getLoopbackAddress().getHostName()));
    }

    @Test
    void itShouldContributeProxyHostIfNotResolved() {
        // e.g. the host of an external tor that could not be resolved at startup
        InetSocketAddress socksAddress = InetSocketAddress.createUnresolved("tor-sidecar.invalid", 9050);

        Map<?, ?> details = torDetails(new ExternalTorClient(socksAddress));

        assertThat(details.get("proxy_available"), is(true));
        assertThat(details.get("proxy_address"), is("tor-sidecar.invalid"));
    }

    @Test
    void itShouldContributeUnavailabilityIfProxyIsUnavailable() {
        TorClient unavailable = () -> {
            throw new IllegalStateException("Tor SOCKS proxy is not available");
        };

        Map<?, ?> details = torDetails(unavailable);

        assertThat(details.get("proxy_available"), is(false));
        assertThat(details.keySet(), contains("proxy_available"));
    }
}
