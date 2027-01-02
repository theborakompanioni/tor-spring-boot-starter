package org.tbk.tor.spring.actuate.health;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.Status;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.spring.actuate.OnionServicePublicationStatus;
import org.tbk.tor.spring.actuate.OnionServiceStatus;

import javax.annotation.Nullable;
import java.time.Duration;
import java.util.function.LongSupplier;

import static java.util.Objects.requireNonNull;

/**
 * Tells whether an onion service is published.
 *
 * <p>It is {@link #STARTING} until it is published, up afterwards, down if this takes longer than 5 minutes or if it is not
 * published anymore (e.g. because Tor died), and unknown if the publication cannot be observed.
 *
 * <p>The service is not requested: a health check must be quick, and must not fail because of the network. Whether visitors
 * can reach the service can only be told from outside the application.
 */
public final class OnionServiceHealthIndicator implements HealthIndicator {

    /**
     * Tor has not published the onion service yet. Does not affect the overall health of the application.
     */
    public static final Status STARTING = new Status("STARTING");

    // publishing usually takes seconds, and minutes at worst
    private static final Duration PUBLICATION_TIMEOUT = Duration.ofMinutes(5);

    private final OnionServiceDefinition onionService;
    @Nullable
    private final OnionServicePublicationStatus publicationStatus;
    private final LongSupplier nanoTime;
    private final long createdAt;
    private final StatusChangeLog statusChangeLog;

    private volatile boolean hasBeenPublished;

    /**
     * Creates an indicator.
     *
     * @param publicationStatus null if the publication cannot be observed, e.g. because an external Tor publishes the service
     */
    public OnionServiceHealthIndicator(OnionServiceDefinition onionService,
                                       @Nullable OnionServicePublicationStatus publicationStatus) {
        this(onionService, publicationStatus, System::nanoTime);
    }

    OnionServiceHealthIndicator(OnionServiceDefinition onionService,
                                @Nullable OnionServicePublicationStatus publicationStatus,
                                LongSupplier nanoTime) {
        this.onionService = requireNonNull(onionService);
        this.publicationStatus = publicationStatus;
        this.nanoTime = nanoTime;
        this.createdAt = nanoTime.getAsLong();
        this.statusChangeLog = new StatusChangeLog("Onion service " + onionService.getName());
    }

    @Override
    public Health health() {
        Health health = check();
        statusChangeLog.update(health);
        return health;
    }

    private Health check() {
        OnionServiceStatus service = OnionServiceStatus.of(onionService, publicationStatus);
        return Health.status(status(service.published())).withDetails(service.toMap()).build();
    }

    private Status status(@Nullable Boolean published) {
        if (published == null) {
            return Status.UNKNOWN;
        }
        if (published) {
            hasBeenPublished = true;
            return Status.UP;
        }
        return isStarting() ? STARTING : Status.DOWN;
    }

    private boolean isStarting() {
        return !hasBeenPublished && nanoTime.getAsLong() - createdAt < PUBLICATION_TIMEOUT.toNanos();
    }
}
