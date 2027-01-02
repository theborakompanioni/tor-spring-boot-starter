package org.tbk.tor.spring.config;

import jakarta.servlet.Filter;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.ApplicationContext;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.spring.config.TorOnionServiceAutoConfigurationTest.TorPropertiesConfiguration;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;

import static java.util.Objects.requireNonNull;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

/**
 * Tests that servlet and reactive applications get the filter that works for them, without starting Tor.
 */
class TorWebFilterAutoConfigurationTest {
    private static final String HEADER_NAME = "Onion-Location";
    private static final String HTTPS_URL = "https://www.example.com/foo";
    private static final String LOCALHOST_HTTP_URL = "http://localhost/foo";

    private final WebApplicationContextRunner servlet = new WebApplicationContextRunner()
            .withUserConfiguration(TorPropertiesConfiguration.class)
            .withConfiguration(AutoConfigurations.of(TorWebFilterAutoConfiguration.class));

    private final ReactiveWebApplicationContextRunner reactive = new ReactiveWebApplicationContextRunner()
            .withUserConfiguration(TorPropertiesConfiguration.class)
            .withConfiguration(AutoConfigurations.of(TorWebFilterAutoConfiguration.class));

    @TempDir
    private Path directory;

    @Test
    void itShouldAddHeaderInServletApplication() {
        OnionServiceDefinition onionService = onionService("first");

        servlet.withBean(OnionServiceDefinition.class, () -> onionService).run(context -> {
            assertThat(servletHeader(context, HTTPS_URL), is("http://first.onion/foo"));
            assertThat(servletHeader(context, LOCALHOST_HTTP_URL), is(nullValue()));
            assertThat(context.getBeansOfType(WebFilter.class), is(anEmptyMap()));
        });
    }

    @Test
    void itShouldAddHeaderInReactiveApplication() {
        OnionServiceDefinition onionService = onionService("first");

        // the servlet api is present, e.g. if the application runs on tomcat
        reactive.withBean(OnionServiceDefinition.class, () -> onionService).run(context -> {
            assertThat(reactiveHeader(context, HTTPS_URL), is("http://first.onion/foo"));
            assertThat(reactiveHeader(context, LOCALHOST_HTTP_URL), is(nullValue()));
            assertThat(context.getBeansOfType(FilterRegistrationBean.class), is(anEmptyMap()));
        });
    }

    @Test
    void itShouldAddHeaderInReactiveApplicationWithoutServletApi() {
        OnionServiceDefinition onionService = onionService("first");

        reactive.withClassLoader(new FilteredClassLoader(Filter.class))
                .withBean(OnionServiceDefinition.class, () -> onionService)
                .run(context -> assertThat(reactiveHeader(context, HTTPS_URL), is("http://first.onion/foo")));
    }

    @Test
    void itShouldAddHeaderOnLocalhostHttpIfAllowed() {
        OnionServiceDefinition onionService = onionService("first");
        String property = "org.tbk.tor.onion-location-header.allow-on-localhost-http=true";

        servlet.withPropertyValues(property)
                .withBean(OnionServiceDefinition.class, () -> onionService)
                .run(context -> assertThat(servletHeader(context, LOCALHOST_HTTP_URL), is("http://first.onion/foo")));
        reactive.withPropertyValues(property)
                .withBean(OnionServiceDefinition.class, () -> onionService)
                .run(context -> assertThat(reactiveHeader(context, LOCALHOST_HTTP_URL), is("http://first.onion/foo")));
    }

    @Test
    void itShouldNotAddHeaderIfThereAreSeveralOnionServices() {
        OnionServiceDefinition first = onionService("first");
        OnionServiceDefinition second = onionService("second");

        servlet.withBean("first", OnionServiceDefinition.class, () -> first)
                .withBean("second", OnionServiceDefinition.class, () -> second)
                .run(context -> assertThat(servletHeader(context, HTTPS_URL), is(nullValue())));
        reactive.withBean("first", OnionServiceDefinition.class, () -> first)
                .withBean("second", OnionServiceDefinition.class, () -> second)
                .run(context -> assertThat(reactiveHeader(context, HTTPS_URL), is(nullValue())));
    }

    @Test
    void itShouldUseThePrimaryOnionService() {
        OnionServiceDefinition first = onionService("first");
        OnionServiceDefinition second = onionService("second");

        servlet.withBean("first", OnionServiceDefinition.class, () -> first)
                .withBean("second", OnionServiceDefinition.class, () -> second, it -> it.setPrimary(true))
                .run(context -> assertThat(servletHeader(context, HTTPS_URL), is("http://second.onion/foo")));
        reactive.withBean("first", OnionServiceDefinition.class, () -> first)
                .withBean("second", OnionServiceDefinition.class, () -> second, it -> it.setPrimary(true))
                .run(context -> assertThat(reactiveHeader(context, HTTPS_URL), is("http://second.onion/foo")));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "org.tbk.tor.enabled=false",
            "org.tbk.tor.onion-location-header.enabled=false"
    })
    void itShouldNotCreateFilterIfDisabled(String property) {
        OnionServiceDefinition onionService = onionService("first");

        servlet.withPropertyValues(property)
                .withBean(OnionServiceDefinition.class, () -> onionService)
                .run(TorWebFilterAutoConfigurationTest::assertNoFilter);
        reactive.withPropertyValues(property)
                .withBean(OnionServiceDefinition.class, () -> onionService)
                .run(TorWebFilterAutoConfigurationTest::assertNoFilter);
    }

    @Test
    void itShouldNotCreateFilterWithoutOnionService() {
        servlet.run(TorWebFilterAutoConfigurationTest::assertNoFilter);
        reactive.run(TorWebFilterAutoConfigurationTest::assertNoFilter);
    }

    @Test
    void itShouldNotCreateFilterInNonWebApplication() {
        OnionServiceDefinition onionService = onionService("first");

        new ApplicationContextRunner()
                .withUserConfiguration(TorPropertiesConfiguration.class)
                .withConfiguration(AutoConfigurations.of(TorWebFilterAutoConfiguration.class))
                .withBean(OnionServiceDefinition.class, () -> onionService)
                .run(TorWebFilterAutoConfigurationTest::assertNoFilter);
    }

    private static void assertNoFilter(ApplicationContext context) {
        assertThat(context.getBeansOfType(FilterRegistrationBean.class), is(anEmptyMap()));
        assertThat(context.getBeansOfType(WebFilter.class), is(anEmptyMap()));
    }

    private static String servletHeader(ApplicationContext context, String url) throws ServletException, IOException {
        URI uri = URI.create(url);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri.getRawPath());
        request.setScheme(uri.getScheme());
        request.setSecure("https".equals(uri.getScheme()));
        request.setServerName(uri.getHost());
        MockHttpServletResponse response = new MockHttpServletResponse();

        requireNonNull(context.getBean(FilterRegistrationBean.class).getFilter()).doFilter(request, response, new MockFilterChain());
        return response.getHeader(HEADER_NAME);
    }

    private static String reactiveHeader(ApplicationContext context, String url) {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get(url));

        context.getBean(WebFilter.class).filter(exchange, _ -> Mono.empty()).block();
        return exchange.getResponse().getHeaders().getFirst(HEADER_NAME);
    }

    private OnionServiceDefinition onionService(String name) {
        try {
            Path onionServiceDirectory = Files.createDirectories(directory.resolve(name));
            Files.writeString(onionServiceDirectory.resolve("hostname"), name + ".onion\n");
            return OnionServiceDefinition.builder()
                    .directory(onionServiceDirectory.toFile())
                    .virtualPort(80)
                    .host("127.0.0.1")
                    .port(8080)
                    .build();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
