package org.tbk.tor.spring.actuate;

import org.tbk.tor.OnionServiceDefinition;

/**
 * Tells whether an onion service is published in the Tor network.
 *
 * <p>There is only a bean of this type if this can be observed, i.e. if the embedded Tor publishes the onion services.
 * Define one to tell health, info and metrics what is known about the onion services of an external Tor.
 */
@FunctionalInterface
public interface OnionServicePublicationStatus {

    boolean isPublished(OnionServiceDefinition onionService);
}
