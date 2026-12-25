package org.tbk.tor.embedded;

import org.junit.jupiter.api.Test;
import org.tbk.tor.hs.HiddenServiceDefinition;

import java.io.File;
import java.time.Duration;
import java.util.List;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EmbeddedTorClientTest {

    @Test
    void itShouldRejectHiddenServiceWithNonLoopbackTarget() {
        HiddenServiceDefinition hiddenService = HiddenServiceDefinition.builder()
                .name("remote")
                .directory(new File("build/tmp/embedded-tor-client-test/remote"))
                .virtualPort(80)
                .host("192.0.2.1") // TEST-NET-1, never a loopback address
                .port(8080)
                .build();

        File workingDirectory = new File("build/tmp/embedded-tor-client-test");
        List<HiddenServiceDefinition> hiddenServices = List.of(hiddenService);
        Duration timeout = Duration.ofSeconds(1);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> EmbeddedTorClient.start(workingDirectory, hiddenServices, timeout));

        assertThat(e.getMessage(), containsString("loopback"));
    }
}
