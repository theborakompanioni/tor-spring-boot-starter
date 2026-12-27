package org.tbk.tor.spring.config;

import com.google.common.base.Throwables;
import com.google.common.collect.ImmutableList;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.apache.http.client.methods.HttpUriRequest;
import org.apache.http.impl.client.CloseableHttpClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.context.ApplicationContext;
import org.tbk.tor.ExternalTorClient;
import org.tbk.tor.TorClient;
import org.tbk.tor.embedded.BootstrapStallPolicy;
import org.tbk.tor.embedded.BootstrapStallPolicy.Action;
import org.tbk.tor.embedded.BootstrapStatus;
import org.tbk.tor.embedded.EmbeddedTorClient;
import org.tbk.tor.embedded.TorCacheSeed;
import org.tbk.tor.hs.HiddenServiceDefinition;
import org.tbk.tor.spring.actuate.health.HiddenServicePublicationStatus;

import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class TorAutoConfigurationTest {

    // order of the autoconfig classes is important here!
    private static final Class<?>[] autoConfigClasses = new Class[]{
            TorHiddenServiceAutoConfiguration.class,
            TorAutoConfiguration.class,
            TorHttpClientAutoConfiguration.class,
            TorHealthContributorAutoConfiguration.class,
            TorWebFilterAutoConfiguration.class,
    };

    private static final List<String> beanNames = ImmutableList.<String>builder()
            .add("torClient")
            .add("torHttpClient")
            .add("torInfoContributor")
            .build();

    // these beans will be created when "autoPublishEnabled" is true and the app is a web application
    private static final List<String> autoPublishEnabledAndWebAppBeanNames = ImmutableList.<String>builder()
            .add("applicationHiddenServiceDefinition")
            .add("hiddenServiceInfoContributor")
            .add("onionLocationHeaderFilter")
            .build();

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner();

    private final WebApplicationContextRunner webContextRunner = new WebApplicationContextRunner();

    // kmp-tor fixes the configuration of a working directory when tor is started the first time in a JVM,
    // hence tests that start tor with different hidden services must use separate working directories.
    @SuppressFBWarnings(value = "PATH_TRAVERSAL_IN", justification = "test directories are constant")
    private static String workingDirectory(String name) {
        File directory = TorCacheSeed.seed(new File("build/tmp/tor-autoconfiguration-test/" + name));
        return "org.tbk.tor.working-directory=" + directory.getPath();
    }

    private static ServerProperties serverProperties() {
        // fake a running webserver for the hidden service to bind to
        ServerProperties serverProperties = new ServerProperties();
        serverProperties.setPort(13337);
        return serverProperties;
    }

    @Test
    void noBeansCreated() {
        this.contextRunner.withUserConfiguration(autoConfigClasses)
                .withPropertyValues("org.tbk.tor.enabled=false")
                .run(context -> {
                    List<String> allBeanNames = ImmutableList.<String>builder()
                            .addAll(beanNames)
                            .addAll(autoPublishEnabledAndWebAppBeanNames)
                            .build();

                    allBeanNames.forEach(name -> {
                        boolean beanWithNameIsAvailable = context.containsBean(name);
                        assertThat(name + " is NOT available as bean", beanWithNameIsAvailable, is(false));
                    });

                    Map<String, TorClient> torClientBeans = context.getBeansOfType(TorClient.class);
                    assertThat(torClientBeans.values(), is(empty()));

                    Map<String, HiddenServiceDefinition> hiddenServiceBeans = context.getBeansOfType(HiddenServiceDefinition.class);
                    assertThat(hiddenServiceBeans.values(), is(empty()));
                });
    }

    @Test
    void torBeansCreated() {
        this.contextRunner.withUserConfiguration(autoConfigClasses)
                .withPropertyValues(workingDirectory("non-web"))
                .run(context -> {
                    beanNames.forEach(name -> {
                        boolean beanWithNameIsAvailable = context.containsBean(name);
                        assertThat(name + " is available as bean", beanWithNameIsAvailable, is(true));
                    });

                    assertThat(context.getBean(TorClient.class), is(instanceOf(EmbeddedTorClient.class)));
                    assertThat("injectable as EmbeddedTorClient, e.g. for newIdentity()",
                            context.getBean(EmbeddedTorClient.class), is(sameInstance(context.getBean(TorClient.class))));

                    Map<String, HiddenServiceDefinition> hiddenServiceBeans = context.getBeansOfType(HiddenServiceDefinition.class);
                    assertThat(hiddenServiceBeans.values(), is(empty()));
                });
    }

    @Test
    void torBeansCreatedInWebContext() {
        this.webContextRunner.withUserConfiguration(autoConfigClasses)
                .withPropertyValues(workingDirectory("web"), "server.port=13337")
                .withBean(ServerProperties.class, TorAutoConfigurationTest::serverProperties)
                .run(context -> {
                    autoPublishEnabledAndWebAppBeanNames.forEach(name -> {
                        boolean beanWithNameIsAvailable = context.containsBean(name);
                        assertThat(name + " is available as bean", beanWithNameIsAvailable, is(true));
                    });

                    Map<String, HiddenServiceDefinition> hiddenServiceBeans = context.getBeansOfType(HiddenServiceDefinition.class);
                    assertThat(hiddenServiceBeans.values(), hasSize(1));

                    HiddenServiceDefinition hiddenService = context.getBean(HiddenServiceDefinition.class);
                    assertThat("hidden service has been created", hiddenService.getVirtualHostUncached().isPresent(), is(true));

                    // the embedded tor tells the health indicator when it has published the hidden service
                    assertThat(context.getBean(HiddenServicePublicationStatus.class).isPublished(hiddenService),
                            is(context.getBean(EmbeddedTorClient.class).isPublished(hiddenService)));
                    assertThat(context.containsBean("hiddenServiceHealthContributor"), is(true));
                });
    }

    @Test
    void torBeansCreatedInWebContextWithAutoPublishDisabled() {
        this.webContextRunner.withUserConfiguration(autoConfigClasses)
                .withPropertyValues(workingDirectory("web-auto-publish-disabled"), "org.tbk.tor.auto-publish-enabled=false", "server.port=13337")
                .withBean(ServerProperties.class, TorAutoConfigurationTest::serverProperties)
                .run(context -> {
                    autoPublishEnabledAndWebAppBeanNames.forEach(name -> {
                        boolean beanWithNameIsAvailable = context.containsBean(name);
                        assertThat(name + " is NOT available as bean", beanWithNameIsAvailable, is(false));
                    });

                    beanNames.forEach(name -> {
                        boolean beanWithNameIsAvailable = context.containsBean(name);
                        assertThat(name + " is available as bean", beanWithNameIsAvailable, is(true));
                    });

                    Map<String, HiddenServiceDefinition> hiddenServiceBeans = context.getBeansOfType(HiddenServiceDefinition.class);
                    assertThat(hiddenServiceBeans.values(), is(empty()));
                });
    }

    @Test
    void externalTorClientCreatedInExternalMode() {
        this.contextRunner.withUserConfiguration(autoConfigClasses)
                .withPropertyValues(
                        "org.tbk.tor.mode=external",
                        "org.tbk.tor.external.socks-host=127.0.0.1",
                        "org.tbk.tor.external.socks-port=9150"
                )
                .run(context -> {
                    beanNames.forEach(name -> {
                        boolean beanWithNameIsAvailable = context.containsBean(name);
                        assertThat(name + " is available as bean", beanWithNameIsAvailable, is(true));
                    });

                    TorClient torClient = context.getBean(TorClient.class);
                    assertThat(torClient, is(instanceOf(ExternalTorClient.class)));
                    assertThat(torClient.getSocksAddress(), is(new InetSocketAddress("127.0.0.1", 9150)));
                    assertThat(context.getBeansOfType(EmbeddedTorClient.class).values(), is(empty()));
                });
    }

    @Test
    void applicationIsNotPublishedInExternalMode() {
        this.webContextRunner.withUserConfiguration(autoConfigClasses)
                .withPropertyValues("org.tbk.tor.mode=external", "server.port=13337")
                .withBean(ServerProperties.class, TorAutoConfigurationTest::serverProperties)
                .run(context -> {
                    assertThat(context.getStartupFailure(), is(nullValue()));

                    Map<String, HiddenServiceDefinition> hiddenServiceBeans = context.getBeansOfType(HiddenServiceDefinition.class);
                    assertThat(hiddenServiceBeans.values(), is(empty()));
                });
    }

    @Test
    void externalModeIsCaseInsensitive() {
        this.contextRunner.withUserConfiguration(autoConfigClasses)
                .withPropertyValues("org.tbk.tor.mode=EXTERNAL")
                .run(context -> {
                    assertThat(context.getStartupFailure(), is(nullValue()));
                    assertThat(context.getBean(TorClient.class), is(instanceOf(ExternalTorClient.class)));
                });
    }

    @Test
    void userDefinedTorClientTakesPrecedence() {
        TorClient userDefinedTorClient = new ExternalTorClient(new InetSocketAddress("127.0.0.1", 9999));

        // embedded mode (the default) - tor must not be started if a client is provided
        this.contextRunner.withUserConfiguration(autoConfigClasses)
                .withBean("myTorClient", TorClient.class, () -> userDefinedTorClient)
                .run(context -> {
                    assertThat(context.getStartupFailure(), is(nullValue()));
                    assertThat(context.getBeansOfType(TorClient.class).values(), contains(sameInstance(userDefinedTorClient)));
                    assertThat("auto-configured client backs off", context.containsBean("torClient"), is(false));
                    assertThat("http client uses the provided client", context.containsBean("torHttpClient"), is(true));
                });
    }

    @Test
    void userDefinedHiddenServicesAreUsedInExternalMode(@TempDir Path hiddenServiceDirectory) throws IOException {
        // e.g. a tor sidecar container publishes the application and shares its hidden service directory
        Files.writeString(hiddenServiceDirectory.resolve("hostname"), "external.onion\n", StandardCharsets.UTF_8);
        HiddenServiceDefinition hiddenService = HiddenServiceDefinition.builder()
                .directory(hiddenServiceDirectory.toFile())
                .virtualPort(80)
                .host("127.0.0.1")
                .port(13337)
                .build();

        this.webContextRunner.withUserConfiguration(autoConfigClasses)
                .withPropertyValues("org.tbk.tor.mode=external", "server.port=13337")
                .withBean(ServerProperties.class, TorAutoConfigurationTest::serverProperties)
                .withBean("sidecarHiddenService", HiddenServiceDefinition.class, () -> hiddenService)
                .run(context -> {
                    assertThat(context.getStartupFailure(), is(nullValue()));
                    assertThat(context.containsBean("applicationHiddenServiceDefinition"), is(false));
                    assertThat(context.containsBean("onionLocationHeaderFilter"), is(true));
                    assertThat(context.containsBean("hiddenServiceInfoContributor"), is(true));
                    assertThat(context.getBean(HiddenServiceDefinition.class).getVirtualHost().orElseThrow(), is("external.onion"));
                    // the publication by an external tor cannot be observed: its hidden services are checked right away
                    assertThat(context.getBeansOfType(HiddenServicePublicationStatus.class).values(), is(empty()));
                    assertThat(context.containsBean("hiddenServiceHealthContributor"), is(true));
                });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void hiddenServiceHealthRequestsOnlyPublishedHiddenServices(boolean published, @TempDir Path hiddenServiceDirectory) throws IOException {
        Files.writeString(hiddenServiceDirectory.resolve("hostname"), "external.onion\n", StandardCharsets.UTF_8);
        HiddenServiceDefinition hiddenService = HiddenServiceDefinition.builder()
                .directory(hiddenServiceDirectory.toFile())
                .virtualPort(80)
                .host("127.0.0.1")
                .port(13337)
                .build();
        CloseableHttpClient torHttpClient = mock(CloseableHttpClient.class);
        when(torHttpClient.execute(any(HttpUriRequest.class))).thenThrow(new SocketTimeoutException("timeout"));

        this.contextRunner.withUserConfiguration(autoConfigClasses)
                .withPropertyValues("org.tbk.tor.mode=external")
                .withBean("sidecarHiddenService", HiddenServiceDefinition.class, () -> hiddenService)
                .withBean("torHttpClient", CloseableHttpClient.class, () -> torHttpClient)
                // e.g. user-defined: the health indicator uses it
                .withBean(HiddenServicePublicationStatus.class, () -> _ -> published)
                .run(context -> {
                    assertThat(context.getStartupFailure(), is(nullValue()));
                    Health health = context.getBean("hiddenServiceHealthContributor", HealthIndicator.class).health();

                    assertThat(health.getStatus(), is(Status.DOWN));
                    if (published) {
                        verify(torHttpClient).execute(any(HttpUriRequest.class));
                    } else {
                        assertThat(health.getDetails().get("published"), is(false));
                        verifyNoInteractions(torHttpClient);
                    }
                });
    }

    @Test
    void hiddenServiceHealthWorksWithoutEmbeddedModule(@TempDir Path hiddenServiceDirectory) throws IOException {
        Files.writeString(hiddenServiceDirectory.resolve("hostname"), "external.onion\n", StandardCharsets.UTF_8);
        HiddenServiceDefinition hiddenService = HiddenServiceDefinition.builder()
                .directory(hiddenServiceDirectory.toFile())
                .virtualPort(80)
                .host("127.0.0.1")
                .port(13337)
                .build();

        this.contextRunner.withUserConfiguration(autoConfigClasses)
                .withClassLoader(new FilteredClassLoader("org.tbk.tor.embedded"))
                .withPropertyValues("org.tbk.tor.mode=external")
                .withBean("sidecarHiddenService", HiddenServiceDefinition.class, () -> hiddenService)
                .run(context -> {
                    assertThat(context.getStartupFailure(), is(nullValue()));
                    assertThat(context.containsBean("hiddenServiceHealthContributor"), is(true));
                    assertThat(context.getBeansOfType(HiddenServicePublicationStatus.class).values(), is(empty()));
                });
    }

    @Test
    void startupFailsIfApplicationShouldBePublishedButServerPortIsUnknown() {
        // "server.port" is present, but has no value, e.g. an empty environment variable SERVER_PORT
        this.webContextRunner.withUserConfiguration(autoConfigClasses)
                .withPropertyValues(workingDirectory("unknown-server-port"), "server.port=")
                .withBean(ServerProperties.class, ServerProperties::new)
                .run(context -> {
                    assertThat(context.getStartupFailure(), is(notNullValue()));
                    String messages = Throwables.getCausalChain(context.getStartupFailure()).stream()
                            .map(Throwable::getMessage)
                            .toList()
                            .toString();
                    assertThat(messages, containsString("Cannot publish hidden service for application"));
                    assertThat(messages, containsString("org.tbk.tor.auto-publish-enabled=false"));
                });
    }

    @Test
    void startupFailsInEmbeddedModeWithoutEmbeddedModule() {
        this.contextRunner.withUserConfiguration(autoConfigClasses)
                .withClassLoader(new FilteredClassLoader("org.tbk.tor.embedded"))
                .run(context -> {
                    // no tor client can be created: beans depending on it cannot be satisfied
                    assertThat(context.getStartupFailure(), is(notNullValue()));
                    String messages = Throwables.getCausalChain(context.getStartupFailure()).stream()
                            .map(Throwable::getMessage)
                            .toList()
                            .toString();
                    assertThat(messages, containsString(TorClient.class.getName()));
                });
    }

    @Test
    void externalModeWorksWithoutEmbeddedModule() {
        this.contextRunner.withUserConfiguration(autoConfigClasses)
                .withClassLoader(new FilteredClassLoader("org.tbk.tor.embedded"))
                .withPropertyValues("org.tbk.tor.mode=external")
                .run(context -> {
                    assertThat(context.getStartupFailure(), is(nullValue()));
                    assertThat(context.getBean(TorClient.class), is(instanceOf(ExternalTorClient.class)));
                });
    }

    private static BootstrapStatus noProgressFor(Duration duration) {
        return new BootstrapStatus(56, duration, duration, 0, Duration.ofMinutes(30));
    }

    // a user-defined tor client keeps the starter from starting tor
    private ApplicationContextRunner withoutStartingTor() {
        return this.contextRunner.withUserConfiguration(TorAutoConfiguration.class)
                .withBean("myTorClient", TorClient.class, () -> new ExternalTorClient(new InetSocketAddress("127.0.0.1", 9999)));
    }

    // the default policy is created lazily: asking for it is what the embedded tor client does
    private static BootstrapStallPolicy defaultStallPolicy(ApplicationContext context) {
        return context.getBean("torBootstrapStallPolicy", BootstrapStallPolicy.class);
    }

    @Test
    void itShouldRestartStalledTorAfterAMinuteByDefault() {
        withoutStartingTor().run(context -> {
            BootstrapStallPolicy policy = defaultStallPolicy(context);
            assertThat(policy.decide(noProgressFor(Duration.ofSeconds(59))), is(Action.WAIT));
            assertThat(policy.decide(noProgressFor(Duration.ofSeconds(60))), is(Action.RESTART));
        });
    }

    @Test
    void itShouldRestartStalledTorAfterTheConfiguredTimeout() {
        withoutStartingTor().withPropertyValues("org.tbk.tor.embedded.stall-timeout=20s").run(context -> {
            BootstrapStallPolicy policy = defaultStallPolicy(context);
            assertThat(policy.decide(noProgressFor(Duration.ofSeconds(19))), is(Action.WAIT));
            assertThat(policy.decide(noProgressFor(Duration.ofSeconds(20))), is(Action.RESTART));
        });
    }

    @Test
    void itShouldNotRestartStalledTorIfDisabled() {
        withoutStartingTor().withPropertyValues(
                "org.tbk.tor.embedded.restart-on-stall=false",
                "org.tbk.tor.embedded.stall-timeout=0s" // not used
        ).run(context -> {
            BootstrapStallPolicy policy = defaultStallPolicy(context);
            assertThat(policy.decide(noProgressFor(Duration.ofMinutes(10))), is(Action.WAIT));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"0s", "-5s"})
    void itShouldRejectNonPositiveStallTimeout(String stallTimeout) {
        withoutStartingTor().withPropertyValues("org.tbk.tor.embedded.stall-timeout=" + stallTimeout).run(context -> {
            BeanCreationException e = assertThrows(BeanCreationException.class, () -> defaultStallPolicy(context));
            assertThat(Throwables.getRootCause(e).getMessage(),
                    containsString("'org.tbk.tor.embedded.stall-timeout' must be greater than zero"));
        });
    }

    @Test
    void startupFailsBeforeStartingTorIfStallTimeoutIsNotPositive() {
        Path workingDirectory = Path.of("build/tmp/tor-autoconfiguration-test/invalid-stall-timeout-" + System.nanoTime());

        this.contextRunner.withUserConfiguration(autoConfigClasses)
                .withPropertyValues(
                        "org.tbk.tor.working-directory=" + workingDirectory,
                        "org.tbk.tor.embedded.stall-timeout=0s")
                .run(context -> {
                    assertThat(context.getStartupFailure(), is(notNullValue()));
                    String messages = Throwables.getCausalChain(context.getStartupFailure()).stream()
                            .map(Throwable::getMessage)
                            .toList()
                            .toString();
                    assertThat(messages, containsString("'org.tbk.tor.embedded.stall-timeout' must be greater than zero"));
                    assertThat("tor has not been started", Files.exists(workingDirectory), is(false));
                });
    }

    @Test
    void itShouldIgnoreStallSettingsIfUserDefinesTorClient() {
        withoutStartingTor().withPropertyValues("org.tbk.tor.embedded.stall-timeout=0s").run(context -> {
            assertThat(context.getStartupFailure(), is(nullValue()));
            assertThat("the unused default policy is not created",
                    context.getBeanFactory().containsSingleton("torBootstrapStallPolicy"), is(false));
        });
    }

    @Test
    void itShouldBackOffIfUserDefinesStallPolicy() {
        BootstrapStallPolicy userDefined = _ -> Action.WAIT;

        withoutStartingTor()
                .withPropertyValues("org.tbk.tor.embedded.stall-timeout=0s") // has no effect with a user-defined policy
                .withBean("myStallPolicy", BootstrapStallPolicy.class, () -> userDefined)
                .run(context -> {
                    assertThat(context.getStartupFailure(), is(nullValue()));
                    assertThat(context.containsBean("torBootstrapStallPolicy"), is(false));
                    assertThat(context.getBean(BootstrapStallPolicy.class), is(sameInstance(userDefined)));
                });
    }

    @Test
    void itShouldNotCreateStallPolicyInExternalMode() {
        this.contextRunner.withUserConfiguration(TorAutoConfiguration.class)
                .withPropertyValues("org.tbk.tor.mode=external", "org.tbk.tor.embedded.stall-timeout=0s") // has no effect
                .run(context -> {
                    assertThat(context.getStartupFailure(), is(nullValue()));
                    assertThat(context.getBeansOfType(BootstrapStallPolicy.class).values(), is(empty()));
                });
    }

    @Test
    void itShouldNotDependOnTheOptionalEmbeddedModule() throws IOException, URISyntaxException {
        // the auto-configuration and the properties (with their nested classes) are loaded in external mode, too,
        // where the embedded module may be absent: only the nested EmbeddedTorClientConfiguration may refer to it
        File classes = new File(TorAutoConfigProperties.class.getResource("TorAutoConfigProperties.class").toURI()).getParentFile();
        File[] classFiles = classes.listFiles((_, name) -> name.equals("TorAutoConfiguration.class")
                || (name.startsWith("TorAutoConfigProperties") && name.endsWith(".class")));
        assertThat("properties and their nested classes are found", classFiles, is(arrayWithSize(greaterThan(5))));

        for (File classFile : classFiles) {
            String constants = Files.readString(classFile.toPath(), StandardCharsets.ISO_8859_1);
            assertThat(classFile.getName() + " refers to the embedded module",
                    constants.contains("org/tbk/tor/embedded/"), is(false));
        }
    }

    @Test
    void itShouldStartTorWithUserDefinedStallPolicy() {
        // a real tor may stall: restart it like the default policy does
        BootstrapStallPolicy builtIn = BootstrapStallPolicy.restartAfterNoProgress(BootstrapStallPolicy.DEFAULT_STALL_TIMEOUT);
        AtomicInteger asked = new AtomicInteger();
        BootstrapStallPolicy userDefined = status -> {
            asked.incrementAndGet();
            return builtIn.decide(status);
        };

        this.contextRunner.withUserConfiguration(autoConfigClasses)
                .withPropertyValues(
                        workingDirectory("stall-policy"),
                        "org.tbk.tor.embedded.stall-timeout=0s") // has no effect with a user-defined policy
                .withBean("myStallPolicy", BootstrapStallPolicy.class, () -> userDefined)
                .run(context -> {
                    assertThat(context.getBean(TorClient.class), is(instanceOf(EmbeddedTorClient.class)));
                    assertThat("asked while tor was starting", asked.get(), is(greaterThan(0)));
                });
    }
}
