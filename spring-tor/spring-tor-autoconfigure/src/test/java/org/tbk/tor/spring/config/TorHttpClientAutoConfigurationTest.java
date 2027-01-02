package org.tbk.tor.spring.config;

import jakarta.annotation.PreDestroy;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.impl.DefaultHttpRequestRetryStrategy;
import org.apache.hc.client5.http.impl.classic.BasicHttpClientResponseHandler;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.core5.http.HttpResponse;
import org.apache.hc.core5.util.TimeValue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.tbk.tor.http.client.TorHttpClient;
import org.tbk.tor.socks.FakeSocks5Server;
import org.tbk.tor.socks.FakeSocks5Server.ConnectRequest;
import org.tbk.tor.spring.config.TorHttpClientAutoConfiguration.TorConnectionManagerCustomizer;
import org.tbk.tor.spring.config.TorHttpClientAutoConfiguration.TorHttpClientBuilderCustomizer;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TorHttpClientAutoConfigurationTest {

    private static final String ONION = "xao2lxsmia2edq2n5zxg6uahx6xox2t7bfjw6b5vdzsxi7ezmqob6qid.onion";

    // the fake tor answers requests with the SOCKS username
    private static final String VIA_TOR = "tor-spring-boot-starter";

    private FakeSocks5Server tor;

    private ApplicationContextRunner contextRunner;

    @BeforeEach
    void setUp() throws IOException {
        this.tor = new FakeSocks5Server();
        this.contextRunner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(TorAutoConfiguration.class, TorHttpClientAutoConfiguration.class))
                .withPropertyValues(
                        "org.tbk.tor.mode=external",
                        "org.tbk.tor.external.socks-port=" + tor.getAddress().getPort()
                );
    }

    @AfterEach
    void tearDown() throws IOException {
        this.tor.close();
    }

    @Configuration(proxyBeanMethods = false)
    static class InjectionPoints {
        @Autowired
        private ObjectProvider<CloseableHttpClient> byType;

        @Autowired
        @Qualifier("torHttpClient")
        private CloseableHttpClient torHttpClient;

        @Autowired
        private TorHttpClient tor;
    }

    @Configuration(proxyBeanMethods = false)
    static class OwnHttpClientConfiguration {
        @Bean
        CloseableHttpClient myHttpClient() {
            return HttpClients.createDefault();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class SaysGoodbye {
        @Autowired
        private TorHttpClient tor;

        @Autowired
        private AtomicReference<String> responseOnShutdown;

        @PreDestroy
        void sayGoodbye() throws IOException {
            responseOnShutdown.set(get(tor.httpClient(), "http://" + ONION + "/goodbye"));
        }
    }

    private static String get(CloseableHttpClient client, String url) throws IOException {
        return client.execute(new HttpGet(url), new BasicHttpClientResponseHandler());
    }

    @Test
    void itShouldRouteTrafficThroughTor() {
        contextRunner.withUserConfiguration(InjectionPoints.class).run(context -> {
            assertThat(get(context.getBean(InjectionPoints.class).torHttpClient, "http://" + ONION + "/"), is(VIA_TOR));
            assertThat(tor.getRequests(), contains(new ConnectRequest(VIA_TOR, VIA_TOR, 3, ONION, 80)));
        });
    }

    @Test
    void itShouldKeepTheHttpClientOfTheApplication() {
        contextRunner.withUserConfiguration(InjectionPoints.class, OwnHttpClientConfiguration.class).run(context -> {
            assertThat(context.getStartupFailure(), is(nullValue()));
            InjectionPoints injected = context.getBean(InjectionPoints.class);

            assertThat(injected.byType.getObject(), is(sameInstance(context.getBean("myHttpClient"))));
            assertThat(injected.torHttpClient, is(sameInstance(context.getBean("torHttpClient"))));
        });
    }

    @Test
    void itShouldOnlyInjectTheTorHttpClientIfAskedFor() {
        contextRunner.withUserConfiguration(InjectionPoints.class).run(context -> {
            assertThat(context.containsBean("torHttpClient"), is(true));
            assertThat(context.getBean(InjectionPoints.class).byType.getIfAvailable(), is(nullValue()));
        });
    }

    @Test
    void itShouldBackOffIfUserDefinesTorHttpClient() throws IOException {
        try (CloseableHttpClient userDefined = HttpClients.createDefault()) {
            contextRunner.withUserConfiguration(InjectionPoints.class)
                    .withBean("torHttpClient", CloseableHttpClient.class, () -> userDefined)
                    .run(context -> {
                        assertThat(context.getStartupFailure(), is(nullValue()));
                        assertThat(context.getBean(InjectionPoints.class).torHttpClient, is(sameInstance(userDefined)));
                    });
        }
    }

    @Test
    void itShouldProvideTheSameClientWithAndWithoutQualifier() {
        // the application's own client does not matter
        contextRunner.withUserConfiguration(InjectionPoints.class, OwnHttpClientConfiguration.class).run(context -> {
            InjectionPoints injected = context.getBean(InjectionPoints.class);

            assertThat(injected.tor.httpClient(), is(sameInstance(injected.torHttpClient)));
            assertThat(get(injected.tor.httpClient(), "http://" + ONION + "/"), is(VIA_TOR));
        });
    }

    @Test
    void itShouldProvideTheTorHttpClientOfTheUser() throws IOException {
        try (CloseableHttpClient userDefined = HttpClients.createDefault()) {
            contextRunner.withUserConfiguration(InjectionPoints.class)
                    .withBean("torHttpClient", CloseableHttpClient.class, () -> userDefined)
                    .run(context -> assertThat(context.getBean(TorHttpClient.class).httpClient(), is(sameInstance(userDefined))));
        }
    }

    @Test
    void itShouldBackOffIfUserDefinesTorHttpClientType() throws IOException {
        try (CloseableHttpClient userDefined = HttpClients.createDefault()) {
            contextRunner.withUserConfiguration(InjectionPoints.class)
                    .withBean("myTor", TorHttpClient.class, () -> () -> userDefined)
                    .run(context -> assertThat(context.getBean(InjectionPoints.class).tor.httpClient(), is(sameInstance(userDefined))));
        }
    }

    @Test
    void itShouldStartIfAnUnrelatedBeanHasTheNameOfTheClient() {
        // e.g. a component class of the application that is called TorHttpClient, too
        contextRunner.withBean("torHttpClient", String.class, () -> "unrelated").run(context -> {
            assertThat(context.getStartupFailure(), is(nullValue()));
            assertThat(context.getBeanProvider(TorHttpClient.class).getIfAvailable(), is(nullValue()));
        });
    }

    @Test
    void itShouldNotProvideTorHttpClientIfTorIsDisabled() {
        contextRunner.withPropertyValues("org.tbk.tor.enabled=false").run(context -> {
            assertThat(context.getStartupFailure(), is(nullValue()));
            assertThat(context.getBeanProvider(TorHttpClient.class).getIfAvailable(), is(nullValue()));
        });
    }

    @Test
    void itShouldCloseTheClientWithTheContext() {
        AtomicReference<String> responseOnShutdown = new AtomicReference<>();
        AtomicReference<TorHttpClient> client = new AtomicReference<>();

        contextRunner.withUserConfiguration(SaysGoodbye.class)
                .withBean("responseOnShutdown", AtomicReference.class, () -> responseOnShutdown)
                .run(context -> client.set(context.getBean(TorHttpClient.class)));

        assertThat("beans that use it can do so until they are destroyed", responseOnShutdown.get(), is(VIA_TOR));
        assertThrows(IllegalStateException.class, () -> get(client.get().httpClient(), "http://" + ONION + "/"));
    }

    @Test
    void itShouldApplyCustomizers() {
        List<String> requestedPaths = new CopyOnWriteArrayList<>();
        TorHttpClientBuilderCustomizer customizer = builder -> builder
                .addRequestInterceptorFirst((request, _, _) -> requestedPaths.add(request.getPath()));

        contextRunner.withUserConfiguration(InjectionPoints.class)
                .withBean(TorHttpClientBuilderCustomizer.class, () -> customizer)
                .run(context -> {
                    assertThat(get(context.getBean(InjectionPoints.class).torHttpClient, "http://" + ONION + "/path"), is(VIA_TOR));
                    assertThat(requestedPaths, contains("/path"));
                });
    }

    @Test
    void itShouldApplyCustomizersOfTheConnections() {
        List<String> openedConnections = new CopyOnWriteArrayList<>();
        TorConnectionManagerCustomizer customizer = connections -> connections.setConnectionConfigResolver(route -> {
            openedConnections.add(route.getTargetHost().getHostName());
            return ConnectionConfig.DEFAULT;
        });

        contextRunner.withUserConfiguration(InjectionPoints.class)
                .withBean(TorConnectionManagerCustomizer.class, () -> customizer)
                .run(context -> {
                    assertThat(get(context.getBean(InjectionPoints.class).torHttpClient, "http://" + ONION + "/"), is(VIA_TOR));
                    assertThat(openedConnections, hasItem(ONION));
                });
    }

    @Test
    void itShouldNotRepeatRequestsBecauseOfTheResponseStatus() {
        // otherwise, the server decides how long the client waits
        tor.withNextResponse("503 Service Unavailable", "Retry-After: 1");

        contextRunner.withUserConfiguration(InjectionPoints.class).run(context -> {
            CloseableHttpClient client = context.getBean(InjectionPoints.class).torHttpClient;

            assertThat(client.execute(new HttpGet("http://" + ONION + "/"), HttpResponse::getCode), is(503));
            assertThat(tor.getRequests(), hasSize(1));
        });
    }

    @Test
    void itShouldLetCustomizersChangeTheRetryStrategy() {
        tor.withNextResponse("503 Service Unavailable");

        contextRunner.withUserConfiguration(InjectionPoints.class)
                .withBean(TorHttpClientBuilderCustomizer.class, () -> builder -> builder
                        .setRetryStrategy(new DefaultHttpRequestRetryStrategy(1, TimeValue.ZERO_MILLISECONDS)))
                .run(context -> {
                    CloseableHttpClient client = context.getBean(InjectionPoints.class).torHttpClient;

                    assertThat(client.execute(new HttpGet("http://" + ONION + "/"), HttpResponse::getCode), is(200));
                    assertThat(tor.getRequests(), hasSize(2));
                });
    }

    @Test
    void itShouldRouteTrafficOfRestClientThroughTor() {
        contextRunner.withUserConfiguration(InjectionPoints.class).run(context -> {
            RestClient restClient = RestClient.builder()
                    .requestFactory(new HttpComponentsClientHttpRequestFactory(context.getBean(InjectionPoints.class).torHttpClient))
                    .build();

            assertThat(restClient.get().uri("http://" + ONION + "/").retrieve().body(String.class), is(VIA_TOR));
            assertThat(tor.getRequests(), contains(new ConnectRequest(VIA_TOR, VIA_TOR, 3, ONION, 80)));
        });
    }
}
