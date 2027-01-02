package org.tbk.tor.spring.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.json.JsonParserFactory;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.regex.Pattern;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

/**
 * Tests the metadata that IDEs use to complete and document the properties of the starter.
 */
class TorAutoConfigPropertiesMetadataTest {
    private static final String PREFIX = "org.tbk.tor.";
    private static final String NO_DEFAULT = "<none>";

    @Test
    void itShouldContainAllPropertiesWithTheirDefaults() throws IOException {
        Map<String, Object> defaults = new TreeMap<>();
        readProperties().forEach((name, property) -> defaults.put(name, property.getOrDefault("defaultValue", NO_DEFAULT)));

        assertThat(defaults, is(Map.ofEntries(
                Map.entry("enabled", true),
                Map.entry("mode", "embedded"),
                Map.entry("working-directory", "tor-working-dir"),
                Map.entry("startup-timeout", "120s"),
                Map.entry("auto-publish-enabled", true),
                Map.entry("virtual-port", 80),
                Map.entry("embedded.restart-on-stall", true),
                Map.entry("embedded.stall-timeout", "20s"),
                Map.entry("external.socks-host", "127.0.0.1"),
                Map.entry("external.socks-port", 9050),
                Map.entry("health.timeout", "30s"),
                Map.entry("health.path", NO_DEFAULT),
                Map.entry("onion-location-header.enabled", true),
                Map.entry("onion-location-header.allow-on-localhost-http", false)
        )));
    }

    @Test
    void itShouldDescribeAllProperties() throws IOException {
        Map<String, Map<String, Object>> properties = readProperties();

        assertThat(properties, is(not(anEmptyMap())));
        properties.forEach((name, property) ->
                assertThat(name, (String) property.get("description"), is(not(blankOrNullString()))));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "management.health.tor.enabled",
            "management.health.onion-service.enabled",
            "management.info.tor.enabled"
    })
    void itShouldContainTheSwitchesOfTheActuator(String name) throws IOException {
        Map<String, Object> property = readAllProperties().get(name);

        assertThat(property, is(notNullValue()));
        assertThat(property.get("type"), is("java.lang.Boolean"));
        assertThat(property.get("defaultValue"), is(true));
        assertThat((String) property.get("description"), is(not(blankOrNullString())));
    }

    @Test
    void itShouldAgreeWithTheDocumentation() throws IOException {
        // e.g. "| `virtual-port` | `80` | Port of the onion service |"
        Map<String, String> documented = new TreeMap<>();
        Pattern.compile("^\\| `([^`]+)` *\\| *(?:`([^`]*)`)? *\\|", Pattern.MULTILINE)
                .matcher(Files.readString(Path.of("../../docs/configuration.md"))).results()
                .forEach(row -> documented.put(
                        row.group(1).startsWith("management.") ? row.group(1) : PREFIX + row.group(1),
                        Objects.requireNonNullElse(row.group(2), NO_DEFAULT)));

        Map<String, String> actual = new TreeMap<>();
        readAllProperties().forEach((name, property) -> {
            if (name.startsWith(PREFIX) || documented.containsKey(name)) {
                actual.put(name, String.valueOf(property.getOrDefault("defaultValue", NO_DEFAULT)));
            }
        });

        assertThat(documented, is(actual));
    }

    /**
     * Reads the properties of the starter by their name without prefix.
     */
    private static Map<String, Map<String, Object>> readProperties() throws IOException {
        Map<String, Map<String, Object>> properties = new TreeMap<>();
        readAllProperties().forEach((name, property) -> {
            if (name.startsWith(PREFIX)) {
                properties.put(name.substring(PREFIX.length()), property);
            }
        });
        return properties;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Map<String, Object>> readAllProperties() throws IOException {
        Map<String, Map<String, Object>> properties = new TreeMap<>();
        // spring boot's own modules have such a file, too
        for (URL url : Collections.list(TorAutoConfigPropertiesMetadataTest.class.getClassLoader()
                .getResources("META-INF/spring-configuration-metadata.json"))) {
            try (InputStream in = url.openStream()) {
                String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                var metadata = JsonParserFactory.getJsonParser().parseMap(json);
                for (Map<String, Object> property : (List<Map<String, Object>>) metadata.get("properties")) {
                    properties.put((String) property.get("name"), property);
                }
            }
        }
        return properties;
    }
}
