package org.tbk.tor.spring.actuate.info;

import org.springframework.boot.actuate.info.Info;
import org.springframework.boot.actuate.info.InfoContributor;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.TorClient;
import org.tbk.tor.spring.actuate.OnionServicePublicationStatus;
import org.tbk.tor.spring.actuate.OnionServiceStatus;
import org.tbk.tor.spring.actuate.SocksProxyStatus;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static java.util.Objects.requireNonNull;

/**
 * Tells how the application uses Tor and where its onion services can be found. Does not connect to Tor.
 */
public final class TorInfoContributor implements InfoContributor {
    private final TorClient torClient;
    private final String mode;
    private final List<OnionServiceDefinition> onionServices;
    @Nullable
    private final OnionServicePublicationStatus publicationStatus;

    /**
     * Creates a contributor.
     *
     * @param mode              how Tor is provided to the application, e.g. {@code embedded}
     * @param publicationStatus null if the publication of the onion services cannot be observed
     */
    public TorInfoContributor(TorClient torClient,
                              String mode,
                              List<OnionServiceDefinition> onionServices,
                              @Nullable OnionServicePublicationStatus publicationStatus) {
        this.torClient = requireNonNull(torClient);
        this.mode = requireNonNull(mode);
        this.onionServices = List.copyOf(onionServices);
        this.publicationStatus = publicationStatus;
    }

    @Override
    public void contribute(Info.Builder builder) {
        Map<String, Object> tor = new LinkedHashMap<>();
        tor.put("mode", mode);
        SocksProxyStatus.addressOf(torClient).ifPresent(address -> tor.put("socksAddress", address));
        tor.put("onionServices", onionServices.stream()
                .map(it -> OnionServiceStatus.of(it, publicationStatus).toMap())
                .toList());
        builder.withDetail("tor", tor);
    }
}
