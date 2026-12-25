package org.tbk.tor.spring.config;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.berndpruenster.netlayer.tor.Torrc;
import org.junit.jupiter.api.Test;
import org.tbk.tor.hs.HiddenServiceDefinition;

import java.io.File;
import java.io.IOException;
import java.util.List;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

class TorAutoConfigurationTorrcTest {

    private final TorAutoConfiguration sut = new TorAutoConfiguration(
            new TorAutoConfigProperties(true, null, null, null, null, null, null)
    );

    @SuppressFBWarnings("PATH_TRAVERSAL_IN")
    private static HiddenServiceDefinition hiddenService(String directory, int virtualPort, String host, int port) {
        return HiddenServiceDefinition.builder()
                .directory(new File(directory))
                .virtualPort(virtualPort)
                .host(host)
                .port(port)
                .build();
    }

    @Test
    void itShouldCreateEmptyTorrc() throws IOException {
        Torrc torrc = sut.torrc();

        assertThat(torrc.toString(), not(containsString("HiddenService")));
    }

    @Test
    void itShouldCreateTorrcWithHiddenServiceDefinition() throws IOException {
        HiddenServiceDefinition hiddenService = hiddenService("build/tmp/hs-test", 80, "127.0.0.1", 8080);

        Torrc torrc = sut.torrcWithHiddenServiceDefinitions(List.of(hiddenService));

        String torrcContent = torrc.toString();
        assertThat(torrcContent, containsString("HiddenServiceDir " + hiddenService.getDirectory().getAbsolutePath()));
        assertThat(torrcContent, containsString("HiddenServicePort 80 127.0.0.1:8080"));
    }

    @Test
    void itShouldOnlyContainLastHiddenServiceDefinition() throws IOException {
        // netlayer stores torrc entries in a map - only one hidden service is currently supported
        HiddenServiceDefinition first = hiddenService("build/tmp/hs-test-1", 80, "127.0.0.1", 8080);
        HiddenServiceDefinition second = hiddenService("build/tmp/hs-test-2", 443, "127.0.0.1", 8443);

        Torrc torrc = sut.torrcWithHiddenServiceDefinitions(List.of(first, second));

        String torrcContent = torrc.toString();
        assertThat(torrcContent, containsString("HiddenServiceDir " + second.getDirectory().getAbsolutePath()));
        assertThat(torrcContent, containsString("HiddenServicePort 443 127.0.0.1:8443"));
        assertThat(torrcContent, not(containsString(first.getDirectory().getAbsolutePath())));
        assertThat(torrcContent, not(containsString("HiddenServicePort 80 127.0.0.1:8080")));
    }
}
