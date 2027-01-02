package org.tbk.tor.spring.config;

import com.google.common.base.Throwables;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.actuate.info.Info;
import org.springframework.boot.actuate.info.InfoContributor;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.TorClient;

import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Pattern;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

/**
 * Runs an application whose classpath does not contain a module of the starter that is optional. A
 * {@link org.springframework.boot.test.context.FilteredClassLoader} only hides it from the conditions.
 */
class WithoutOptionalModuleTest {

    private static final String EMBEDDED = "spring-tor-embedded";
    // with the library that only comes with this module
    private static final String HTTP_CLIENT = "spring-tor-http-client|httpclient5";

    // imported by name, as in an application: a class that is registered directly is loaded before its conditions are evaluated
    @ImportAutoConfiguration({
            TorAutoConfiguration.class,
            TorOnionServiceAutoConfiguration.class,
            TorHttpClientAutoConfiguration.class,
            TorHealthContributorAutoConfiguration.class,
            TorMetricsAutoConfiguration.class,
            TorWebFilterAutoConfiguration.class
    })
    static class AutoConfiguredApplication {
    }

    /**
     * Returns what health and info tell by the given properties, or why the application does not start.
     */
    public static class Application implements Function<List<String>, String> {
        @Override
        public String apply(List<String> properties) {
            ApplicationContextRunner application = new ApplicationContextRunner()
                    .withClassLoader(Application.class.getClassLoader())
                    .withUserConfiguration(AutoConfiguredApplication.class)
                    .withPropertyValues(properties.toArray(String[]::new))
                    .withPropertyValues("org.tbk.tor.external.socks-host=tor.invalid")
                    .withBean(OnionServiceDefinition.class, () -> OnionServiceDefinition.builder()
                            .name("sidecar")
                            .directory(new File("does-not-exist"))
                            .virtualPort(80)
                            .host("127.0.0.1")
                            .port(8080)
                            .build());
            if (properties.contains("org.tbk.tor.mode=embedded")) {
                application = application.withBean("myTorClient", TorClient.class, () -> () -> InetSocketAddress.createUnresolved("tor.invalid", 9050));
            }

            Map<String, Object> result = new TreeMap<>();
            application.run(context -> {
                if (context.getStartupFailure() != null) {
                    result.put("failure", Throwables.getRootCause(context.getStartupFailure()));
                    return;
                }
                result.put("torHealth", context.getBean("torHealthContributor", HealthIndicator.class).health());
                result.put("onionHealth", context.getBean("onionServiceHealthContributor", HealthIndicator.class).health());

                Info.Builder info = new Info.Builder();
                context.getBean("torInfoContributor", InfoContributor.class).contribute(info);
                result.put("torInfo", info.build().get("tor"));
            });
            return result.toString();
        }
    }

    @ParameterizedTest
    @CsvSource({
            EMBEDDED + ",external,external",
            EMBEDDED + ",embedded,custom",
            HTTP_CLIENT + ",external,external",
            HTTP_CLIENT + ",embedded,custom"
    })
    void itShouldWorkInExternalModeOrWithUserDefinedClient(String missing, String configuredMode, String expectedMode)
            throws IOException, ReflectiveOperationException {
        assertThat(runWithout(missing, "org.tbk.tor.mode=" + configuredMode), allOf(
                containsString("torHealth=DOWN {mode=" + expectedMode + ", socksAddress=tor.invalid:9050, "),
                containsString("onionHealth=UNKNOWN {name=sidecar}"),
                containsString("torInfo={mode=" + expectedMode + ", socksAddress=tor.invalid:9050, onionServices=[{name=sidecar}]}")
        ));
    }

    @SuppressWarnings("unchecked")
    private static String runWithout(String missing, String... properties) throws IOException, ReflectiveOperationException {
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        try (URLClassLoader classLoader = new URLClassLoader(classpathWithout(missing), ClassLoader.getPlatformClassLoader())) {
            Thread.currentThread().setContextClassLoader(classLoader);

            var application = (Function<List<String>, String>) classLoader.loadClass(Application.class.getName())
                    .getDeclaredConstructor().newInstance();
            return application.apply(List.of(properties));
        } finally {
            Thread.currentThread().setContextClassLoader(original);
        }
    }

    private static URL[] classpathWithout(String missing) throws IOException {
        Pattern pattern = Pattern.compile(missing);
        List<URL> urls = new ArrayList<>();
        boolean found = false;
        for (String entry : System.getProperty("java.class.path").split(File.pathSeparator)) {
            if (pattern.matcher(entry).find()) {
                found = true;
            } else {
                urls.add(Path.of(entry).toUri().toURL());
            }
        }
        assertThat("the classpath contains " + missing, found, is(true));
        return urls.toArray(URL[]::new);
    }
}
