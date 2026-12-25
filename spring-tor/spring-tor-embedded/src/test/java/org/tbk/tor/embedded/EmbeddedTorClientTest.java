package org.tbk.tor.embedded;

import io.matthewnelson.kmp.tor.runtime.core.config.TorConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.tbk.tor.hs.HiddenServiceDefinition;

import java.io.File;
import java.time.Duration;
import java.util.List;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EmbeddedTorClientTest {

    @Test
    void itShouldLetTorChooseTheSocksPort() {
        TorConfig config = TorConfig.Builder(builder -> EmbeddedTorClient.configure(builder, List.of()));

        // kmp-tor would default to 9050 if that port seems free, which races with other tor processes starting
        // at the same time (e.g. tests running in parallel): only one of them can bind the port
        assertThat(config.toString(), containsString("__SocksPort auto"));
    }

    private static HiddenServiceDefinition hiddenServiceTargeting(String host) {
        return HiddenServiceDefinition.builder()
                .name("test")
                .directory(new File("build/tmp/embedded-tor-client-test/test"))
                .virtualPort(80)
                .host(host)
                .port(8080)
                .build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1", "127.0.0.2", "localhost", "::1", "0.0.0.0", "::"})
    void itShouldAcceptLoopbackAndWildcardTargets(String host) {
        assertDoesNotThrow(() -> EmbeddedTorClient.requireLocalTarget(hiddenServiceTargeting(host)));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "192.0.2.1", // TEST-NET-1
            "2001:db8::1" // IPv6 documentation prefix
    })
    void itShouldRejectNonLoopbackTargets(String host) {
        HiddenServiceDefinition hiddenService = hiddenServiceTargeting(host);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> EmbeddedTorClient.requireLocalTarget(hiddenService));

        assertThat(e.getMessage(), containsString("loopback"));
    }

    @Test
    void itShouldRejectUnresolvableTargets() {
        // the ".invalid" top level domain is guaranteed to never resolve (RFC 2606)
        HiddenServiceDefinition hiddenService = hiddenServiceTargeting("tor-spring-boot-starter.invalid");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> EmbeddedTorClient.requireLocalTarget(hiddenService));

        assertThat(e.getMessage(), containsString("Cannot resolve host"));
    }

    @Test
    void itShouldRejectNonLoopbackTargetBeforeStartingTor() {
        File workingDirectory = new File("build/tmp/embedded-tor-client-test");
        List<HiddenServiceDefinition> hiddenServices = List.of(hiddenServiceTargeting("192.0.2.1"));
        Duration timeout = Duration.ofSeconds(1);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> EmbeddedTorClient.start(workingDirectory, hiddenServices, timeout));

        assertThat(e.getMessage(), containsString("loopback"));
    }
}
