package org.tbk.tor.spring.actuate.health;

import org.tbk.tor.OnionServiceDefinition;

/**
 * Tells whether an onion service has been published in the Tor network.
 *
 * <p>Requests to an onion service before it is published can make it seem unreachable to a Tor client for up to
 * 15 minutes: Tor asks each directory responsible for it only once within this time.
 */
@FunctionalInterface
public interface OnionServicePublicationStatus {

    /**
     * Assumes that onion services are published, e.g. by an external Tor whose publication cannot be observed.
     */
    OnionServicePublicationStatus ASSUME_PUBLISHED = _ -> true;

    boolean isPublished(OnionServiceDefinition onionService);
}
