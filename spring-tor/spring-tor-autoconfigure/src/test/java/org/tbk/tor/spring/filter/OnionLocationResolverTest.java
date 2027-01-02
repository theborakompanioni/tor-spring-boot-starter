package org.tbk.tor.spring.filter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.tbk.tor.OnionServiceDefinition;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

class OnionLocationResolverTest {

    @TempDir
    private Path directory;

    private OnionLocationResolver sut;

    @BeforeEach
    void setUp() throws IOException {
        Files.writeString(directory.resolve("hostname"), "test.onion\n");
        sut = new OnionLocationResolver(onionService(80));
    }

    private OnionServiceDefinition onionService(int virtualPort) {
        return OnionServiceDefinition.builder()
                .directory(directory.toFile())
                .virtualPort(virtualPort)
                .host("127.0.0.1")
                .port(8080)
                .build();
    }

    @ParameterizedTest
    @CsvSource({
            "80, http://test.onion/foo",
            "443, http://test.onion:443/foo",
            "8080, http://test.onion:8080/foo"
    })
    void itShouldReturnTheUrlOfTheOnionService(int virtualPort, String expected) {
        sut = new OnionLocationResolver(onionService(virtualPort));

        assertThat(sut.resolve("GET", "www.example.com", "/foo", true), is(Optional.of(expected)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", "/foo/bar", "/foo%20bar", "/f%C3%B6%C3%B6", "/a%2Fb", "/foo;v=1/bar"})
    void itShouldPreserveThePathAsRequested(String path) {
        assertThat(sut.resolve("GET", "www.example.com", path, true), is(Optional.of("http://test.onion" + path)));
    }

    @ParameterizedTest
    @CsvSource({
            "GET, true", "HEAD, true", "OPTIONS, true",
            "POST, false", "PUT, false", "PATCH, false", "DELETE, false"
    })
    void itShouldOnlySupportMethodsThatDoNotChangeAnything(String method, boolean supported) {
        assertThat(sut.resolve(method, "www.example.com", "/", true).isPresent(), is(supported));
    }

    @ParameterizedTest
    @CsvSource({
            // host, secure, allowed on localhost with http, expected
            "www.example.com, true, false, true",
            "www.example.com, false, false, false",
            "www.example.com, false, true, false",
            "localhost, true, false, true",
            "localhost, false, false, false",
            "localhost, false, true, true",
            "127.0.0.1, false, false, false",
            "127.0.0.1, false, true, true",
            // already served by the onion service
            "test.onion, true, false, false",
            "test.onion, false, true, false",
            // it might be served by the onion service: play it safe
            ", true, true, false"
    })
    void itShouldOnlySupportSecureRequestsToOtherSites(String host, boolean secure, boolean allowOnLocalhostWithHttp, boolean supported) {
        sut.setAllowOnLocalhostWithHttp(allowOnLocalhostWithHttp);

        assertThat(sut.resolve("GET", host, "/", secure).isPresent(), is(supported));
    }

    @Test
    void itShouldReturnNothingWithoutOnionService() {
        sut = new OnionLocationResolver(null);

        assertThat(sut.resolve("GET", "www.example.com", "/", true), is(Optional.empty()));
    }

    @Test
    void itShouldReturnTheUrlAsSoonAsTorHasCreatedTheAddress() throws IOException {
        Files.delete(directory.resolve("hostname"));
        assertThat(sut.resolve("GET", "www.example.com", "/", true), is(Optional.empty()));

        Files.writeString(directory.resolve("hostname"), "late.onion\n");
        assertThat(sut.resolve("GET", "www.example.com", "/", true), is(Optional.of("http://late.onion/")));
    }
}
