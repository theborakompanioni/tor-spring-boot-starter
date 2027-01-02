package org.tbk.tor.spring.filter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpMethod;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import org.tbk.tor.OnionServiceDefinition;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OnionLocationHeaderWebFilterTest {
    private static final String HEADER_NAME = "Onion-Location";

    @TempDir
    private Path directory;

    private OnionLocationHeaderWebFilter sut;

    @BeforeEach
    void setUp() throws IOException {
        Files.writeString(directory.resolve("hostname"), "test.onion\n");
        sut = OnionLocationHeaderWebFilter.create(OnionServiceDefinition.builder()
                .directory(directory.toFile())
                .virtualPort(80)
                .host("127.0.0.1")
                .port(8080)
                .build());
    }

    /**
     * Returns the values of the header, and checks that the request is always handled.
     */
    private List<String> filter(MockServerWebExchange exchange) {
        AtomicReference<ServerWebExchange> handled = new AtomicReference<>();
        sut.filter(exchange, it -> Mono.fromRunnable(() -> handled.set(it))).block();
        assertThat("filter chain is continued", handled.get(), is(sameInstance(exchange)));
        return exchange.getResponse().getHeaders().getOrDefault(HEADER_NAME, List.of());
    }

    private List<String> filter(MockServerHttpRequest.BaseBuilder<?> request) {
        return filter(MockServerWebExchange.from(request));
    }

    @Test
    void itShouldAddHeaderOnHttpsRequest() {
        assertThat(filter(MockServerHttpRequest.get("https://www.example.com/")), contains("http://test.onion/"));
    }

    @Test
    void itShouldPreserveEncodedRequestPathWithoutQuery() {
        // a string would be a template, and encoded again
        URI uri = URI.create("https://www.example.com/foo%20bar/baz?a=b");

        assertThat(filter(MockServerHttpRequest.method(HttpMethod.GET, uri)), contains("http://test.onion/foo%20bar/baz"));
    }

    @Test
    void itShouldNotAddHeaderOnHttpRequest() {
        assertThat(filter(MockServerHttpRequest.get("http://www.example.com/")), is(empty()));
    }

    @Test
    void itShouldAddHeaderOnLocalhostHttpOnlyIfAllowed() {
        assertThat(filter(MockServerHttpRequest.get("http://localhost:8080/")), is(empty()));

        sut.setAllowOnLocalhostWithHttp(true);
        assertThat(filter(MockServerHttpRequest.get("http://localhost:8080/")), contains("http://test.onion/"));
    }

    @Test
    void itShouldNotAddHeaderWhenServedByOnionSite() {
        assertThat(filter(MockServerHttpRequest.get("https://test.onion/")), is(empty()));
    }

    @Test
    void itShouldNotAddHeaderIfHostIsUnknown() {
        assertThat(filter(MockServerHttpRequest.get("/")), is(empty()));
    }

    @Test
    void itShouldNotAddHeaderOnUnsupportedMethod() {
        assertThat(filter(MockServerHttpRequest.post("https://www.example.com/")), is(empty()));
    }

    @Test
    void itShouldNotOverrideExistingHeader() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("https://www.example.com/"));
        exchange.getResponse().getHeaders().add(HEADER_NAME, "http://existing.onion/");

        assertThat(filter(exchange), contains("http://existing.onion/"));
    }

    @Test
    void itShouldNotAddHeaderIfOnionAddressIsUnknown() throws IOException {
        Files.delete(directory.resolve("hostname"));

        assertThat(filter(MockServerHttpRequest.get("https://www.example.com/")), is(empty()));
    }

    @Test
    void itShouldPropagateErrorsOfTheApplication() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("https://www.example.com/"));
        Mono<Void> result = sut.filter(exchange, _ -> Mono.error(new IllegalArgumentException("expected")));

        assertThat(assertThrows(IllegalArgumentException.class, result::block).getMessage(), is("expected"));
    }

    @Test
    void noop() {
        sut = OnionLocationHeaderWebFilter.noop();
        sut.setAllowOnLocalhostWithHttp(true);

        assertThat(filter(MockServerHttpRequest.get("https://www.example.com/")), is(empty()));
    }
}
