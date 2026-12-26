package org.tbk.tor.spring.actuate.health;

import org.tbk.tor.hs.HiddenServiceDefinition;

/**
 * Tells whether an onion service has been published in the Tor network.
 *
 * <p>Requests to an onion service before it is published can make it seem unreachable to a Tor client for up to
 * 15 minutes: Tor asks each directory responsible for it only once within this time.
 */
@FunctionalInterface
public interface HiddenServicePublicationStatus {

    /**
     * Assumes that onion services are published, e.g. by an external Tor whose publication cannot be observed.
     */
    HiddenServicePublicationStatus ASSUME_PUBLISHED = _ -> true;

    boolean isPublished(HiddenServiceDefinition hiddenService);
}
