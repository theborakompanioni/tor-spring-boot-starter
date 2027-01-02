package org.tbk.tor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OnionServiceDefinitionTest {

    @Test
    void verifyExceptionOnMissingArguments() {
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> OnionServiceDefinition.builder().build(),
                "Verify it throws IAE (instead of NPE)");
        assertThat(exception.getMessage(), containsString(""));
    }

    private static OnionServiceDefinition onionService(Path directory) {
        return OnionServiceDefinition.builder()
                .directory(directory.toFile())
                .virtualPort(80)
                .port(8080)
                .host("127.0.0.1")
                .build();
    }

    @Test
    void itShouldNotKnowTheAddressIfTheHostnameFileIsEmpty(@TempDir Path directory) throws IOException {
        Files.writeString(directory.resolve("hostname"), "\n", StandardCharsets.UTF_8);

        assertThat(onionService(directory).getOnionAddress(), is(Optional.empty()));
    }

    @ParameterizedTest
    @CsvSource({"80, http://test.onion", "443, http://test.onion:443", "8080, http://test.onion:8080"})
    void itShouldOnlyContainThePortInTheUrlIfItIsNotTheDefault(int virtualPort, String expected, @TempDir Path directory) throws IOException {
        OnionServiceDefinition definition = OnionServiceDefinition.builder()
                .directory(directory.toFile())
                .virtualPort(virtualPort)
                .port(8081)
                .host("127.0.0.1")
                .build();
        assertThat("not yet written by tor", definition.getUrl(), is(Optional.empty()));

        Files.writeString(directory.resolve("hostname"), "test.onion\n", StandardCharsets.UTF_8);
        assertThat(definition.getUrl(), is(Optional.of(expected)));
    }

    @Test
    void itShouldReadTheAddressOnceTorHasWrittenIt(@TempDir Path directory) throws IOException {
        OnionServiceDefinition definition = onionService(directory);
        assertThat("not yet written by tor", definition.getOnionAddress(), is(Optional.empty()));
        assertThat(definition.toString(), containsString("onionAddress=unknown"));

        Files.writeString(directory.resolve("hostname"), "first.onion\n", StandardCharsets.UTF_8);
        assertThat(definition.getOnionAddress(), is(Optional.of("first.onion")));
        assertThat(definition.toString(), allOf(containsString("onionAddress=first.onion"), containsString("port=8080")));

        Files.writeString(directory.resolve("hostname"), "second.onion\n", StandardCharsets.UTF_8);
        assertThat("cached once read", definition.getOnionAddress(), is(Optional.of("first.onion")));
    }
}
