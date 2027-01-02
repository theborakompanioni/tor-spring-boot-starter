package org.tbk.tor.spring.actuate.info;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.actuate.info.Info;
import org.tbk.tor.ExternalTorClient;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.TorClient;
import org.tbk.tor.spring.actuate.OnionServicePublicationStatus;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

class TorInfoContributorTest {

    @TempDir
    Path directory;

    private static Map<?, ?> torInfo(TorClient torClient, List<OnionServiceDefinition> onionServices,
                                     OnionServicePublicationStatus publicationStatusOrNull) {
        Info.Builder builder = new Info.Builder();
        new TorInfoContributor(torClient, "external", onionServices, publicationStatusOrNull).contribute(builder);

        Map<String, Object> details = builder.build().getDetails();
        assertThat(details.keySet(), contains("tor"));
        return (Map<?, ?>) details.get("tor");
    }

    private OnionServiceDefinition onionService(String name, int virtualPort) throws IOException {
        Path onionServiceDirectory = Files.createDirectories(directory.resolve(name));
        Files.writeString(onionServiceDirectory.resolve("hostname"), name + ".onion\n", StandardCharsets.UTF_8);
        return OnionServiceDefinition.builder()
                .directory(onionServiceDirectory.toFile())
                .virtualPort(virtualPort)
                .host("127.0.0.1")
                .port(8080)
                .build();
    }

    @Test
    void itShouldContributeModeAddressAndOnionServices() throws IOException {
        OnionServiceDefinition first = onionService("first", 80);
        OnionServiceDefinition second = onionService("second", 8080);

        Map<?, ?> info = torInfo(new ExternalTorClient(new InetSocketAddress("127.0.0.1", 9050)), List.of(first, second), it -> it == first);

        assertThat(info, is(Map.of(
                "mode", "external",
                "socksAddress", "127.0.0.1:9050",
                "onionServices", List.of(
                        Map.of("name", "first", "url", "http://first.onion", "published", true),
                        Map.of("name", "second", "url", "http://second.onion:8080", "published", false)
                )
        )));
        // a stable order
        assertThat(info.keySet(), contains("mode", "socksAddress", "onionServices"));
        assertThat(((Map<?, ?>) ((List<?>) info.get("onionServices")).getFirst()).keySet(), contains("name", "url", "published"));
    }

    @Test
    void itShouldOmitUnknownValues() throws IOException {
        OnionServiceDefinition onionService = onionService("sidecar", 80);
        Files.delete(directory.resolve("sidecar").resolve("hostname"));
        TorClient unavailable = () -> {
            throw new IllegalStateException("Tor SOCKS proxy is not available");
        };

        assertThat(torInfo(unavailable, List.of(onionService), null), is(Map.of(
                "mode", "external",
                "onionServices", List.of(Map.of("name", "sidecar"))
        )));
    }

    @Test
    void itShouldContributeTheHostAsConfiguredIfItCannotBeResolved() {
        TorClient torClient = new ExternalTorClient(InetSocketAddress.createUnresolved("tor-sidecar.invalid", 9050));

        assertThat(torInfo(torClient, List.of(), null), is(Map.of(
                "mode", "external",
                "socksAddress", "tor-sidecar.invalid:9050",
                "onionServices", List.of()
        )));
    }

    @Test
    void itShouldPutIpv6AddressesInBrackets() {
        TorClient torClient = new ExternalTorClient(InetSocketAddress.createUnresolved("::1", 9050));

        assertThat(torInfo(torClient, List.of(), null).get("socksAddress"), is("[::1]:9050"));
    }
}
