package org.tbk.tor.spring.actuate.health;

import com.google.common.collect.ImmutableMap;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.client.utils.URIBuilder;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.util.EntityUtils;
import org.springframework.boot.health.contributor.AbstractHealthIndicator;
import org.springframework.boot.health.contributor.Health;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.spring.config.TorAutoConfigProperties.HealthCheckProperties;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Map;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

@Slf4j
public class OnionServiceHealthIndicator extends AbstractHealthIndicator {
    private final HealthCheckProperties healthCheckProperties;
    private final OnionServiceDefinition onionService;
    private final CloseableHttpClient torHttpClient;
    private final OnionServicePublicationStatus publicationStatus;

    public OnionServiceHealthIndicator(HealthCheckProperties healthCheckProperties,
                                       OnionServiceDefinition onionService,
                                       CloseableHttpClient torHttpClient) {
        this(healthCheckProperties, onionService, torHttpClient, OnionServicePublicationStatus.ASSUME_PUBLISHED);
    }

    /**
     * Creates an indicator that reports an onion service that is not published yet as down, without requesting it:
     * a request before it is published can make it seem unreachable for up to 15 minutes.
     */
    public OnionServiceHealthIndicator(HealthCheckProperties healthCheckProperties,
                                       OnionServiceDefinition onionService,
                                       CloseableHttpClient torHttpClient,
                                       OnionServicePublicationStatus publicationStatus) {
        this.healthCheckProperties = requireNonNull(healthCheckProperties);
        this.onionService = requireNonNull(onionService);
        this.torHttpClient = requireNonNull(torHttpClient);
        this.publicationStatus = requireNonNull(publicationStatus);
    }

    @Override
    protected void doHealthCheck(Health.Builder builder) {
        Map<String, Object> baseDetails = ImmutableMap.<String, Object>builder()
                .put("name", onionService.getName())
                .put("virtual_host", onionService.getOnionAddress().orElse("unknown"))
                .put("virtual_port", onionService.getVirtualPort())
                .put("host", onionService.getHost())
                .put("port", onionService.getPort())
                .put("path", healthCheckProperties.getPath().orElse(""))
                .put("timeout", healthCheckProperties.getTimeout())
                .build();

        try {
            builder.withDetails(baseDetails);
            doHealthCheckInternal(builder);
        } catch (Exception e) {
            log.error("Exception while performing onion service health check", e);

            builder.unknown()
                    .withException(e)
                    .withDetails(baseDetails);
        }
    }

    @SuppressFBWarnings(
            value = "SECCRLFLOG",
            justification = "It's acceptable to log OnionServiceDefinition details."
    )
    @SneakyThrows(URISyntaxException.class)
    private void doHealthCheckInternal(Health.Builder builder) {
        Optional<String> virtualHost = onionService.getOnionAddress();

        if (virtualHost.isEmpty()) {
            log.warn("Cannot perform health check on onion service {}: Virtual host cannot be read", onionService.getName());

            builder.unknown();
            return;
        }

        if (!publicationStatus.isPublished(onionService)) {
            builder.down().withDetail("published", false);
            return;
        }

        if (log.isDebugEnabled()) {
            log.debug("Performing health check on onion service {}", onionService.getName());
        }

        URI url = new URIBuilder(virtualHost.get())
                .setScheme("http")
                .setHost(virtualHost.get())
                .setPort(onionService.getVirtualPort())
                .setPath(healthCheckProperties.getPath().orElse(null))
                .build();

        RequestConfig requestConfig = RequestConfig.custom()
                .setConnectionRequestTimeout((int) healthCheckProperties.getTimeout().toMillis())
                .setConnectTimeout((int) healthCheckProperties.getTimeout().toMillis())
                .setSocketTimeout((int) healthCheckProperties.getTimeout().toMillis())
                .setRedirectsEnabled(false)
                .build();

        HttpGet request = new HttpGet(url);
        request.setConfig(requestConfig);

        try (CloseableHttpResponse response = torHttpClient.execute(request)) {
            EntityUtils.consume(response.getEntity());

            builder.up().withDetails(ImmutableMap.<String, Object>builder()
                    .put("status_code", response.getStatusLine().getStatusCode())
                    .put("reason_phrase", response.getStatusLine().getReasonPhrase())
                    .build());
        } catch (IOException e) {
            log.warn("Exception while performing onion service health check: {}", e.getMessage());

            builder.down()
                    .withException(e);
        }
    }
}
