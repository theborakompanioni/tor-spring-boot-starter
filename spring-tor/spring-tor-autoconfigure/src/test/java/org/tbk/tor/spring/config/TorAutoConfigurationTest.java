package org.tbk.tor.spring.config;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.tbk.tor.ExternalTorClient;
import org.tbk.tor.TorClient;
import org.tbk.tor.embedded.EmbeddedTorClient;
import org.tbk.tor.hs.HiddenServiceDefinition;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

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
    private static String workingDirectory(String name) {
        return "org.tbk.tor.working-directory=build/tmp/tor-autoconfiguration-test/" + name;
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
                    assertThat("hidden service has been published", hiddenService.getVirtualHostUncached().isPresent(), is(true));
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
}
