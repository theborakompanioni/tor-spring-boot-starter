package org.tbk.tor.hs;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Optional;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HiddenServiceDefinitionTest {

    @Test
    void verifyExceptionOnMissingArguments() {
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> HiddenServiceDefinition.builder().build(),
                "Verify it throws IAE (instead of NPE)");
        assertThat(exception.getMessage(), containsString(""));
    }

    @Test
    void verifyExceptionOnMissingFiles() {
        String directory = "./build/tmp/hidden-service-definition-test";
        HiddenServiceDefinition definition = HiddenServiceDefinition.builder()
                .directory(new File(directory))
                .virtualPort(80)
                .port(8080)
                .host(InetAddress.getLoopbackAddress().getHostAddress())
                .build();

        assertThat(definition.getVirtualHost(), is(Optional.empty()));

        IllegalStateException exception = assertThrows(IllegalStateException.class,
                definition::getVirtualHostOrThrow,
                "Verify it throws exception as no hostname file is present");

        assertThat(exception.getCause(), instanceOf(NoSuchFileException.class));
        assertThat(exception.getMessage(), containsString(directory + "/hostname"));
    }

    private static HiddenServiceDefinition hiddenService(Path directory) {
        return HiddenServiceDefinition.builder()
                .directory(directory.toFile())
                .virtualPort(80)
                .port(8080)
                .host("127.0.0.1")
                .build();
    }

    @Test
    void itShouldRejectEmptyHostnameFile(@TempDir Path directory) throws IOException {
        Files.writeString(directory.resolve("hostname"), "\n", StandardCharsets.UTF_8);
        HiddenServiceDefinition definition = hiddenService(directory);

        IllegalStateException exception = assertThrows(IllegalStateException.class, definition::getVirtualHostOrThrow);
        assertThat(exception.getMessage(), containsString("File is empty"));
        assertThat(definition.getVirtualHost(), is(Optional.empty()));
        assertThat(definition.getVirtualHostUncached(), is(Optional.empty()));
    }

    @Test
    void itShouldReadVirtualHostOnceTorHasWrittenIt(@TempDir Path directory) throws IOException {
        HiddenServiceDefinition definition = hiddenService(directory);
        assertThat("not yet written by tor", definition.getVirtualHost(), is(Optional.empty()));
        assertThat(definition.toString(), containsString("virtualHost=unknown"));

        Files.writeString(directory.resolve("hostname"), "first.onion\n", StandardCharsets.UTF_8);
        assertThat(definition.getVirtualHost(), is(Optional.of("first.onion")));
        assertThat(definition.toString(), allOf(containsString("virtualHost=first.onion"), containsString("port=8080")));

        Files.writeString(directory.resolve("hostname"), "second.onion\n", StandardCharsets.UTF_8);
        assertThat("cached once read", definition.getVirtualHost(), is(Optional.of("first.onion")));
        assertThat(definition.getVirtualHostUncached(), is(Optional.of("second.onion")));
    }
}