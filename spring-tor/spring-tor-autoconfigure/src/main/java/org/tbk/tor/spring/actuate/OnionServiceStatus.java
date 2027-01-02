package org.tbk.tor.spring.actuate;

import lombok.extern.slf4j.Slf4j;
import org.tbk.tor.OnionServiceDefinition;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What health and info tell about an onion service.
 *
 * @param name      the name of the onion service
 * @param url       the url of the onion service, null if its onion address is not known
 * @param published whether the onion service is published, null if this cannot be observed
 */
@Slf4j
public record OnionServiceStatus(String name, @Nullable String url, @Nullable Boolean published) {

    /**
     * Returns the current status.
     *
     * @param publicationStatus null if the publication cannot be observed, e.g. because an external Tor publishes the service
     */
    public static OnionServiceStatus of(OnionServiceDefinition onionService,
                                        @Nullable OnionServicePublicationStatus publicationStatus) {
        return new OnionServiceStatus(onionService.getName(), onionService.getUrl().orElse(null),
                isPublished(onionService, publicationStatus));
    }

    @Nullable
    private static Boolean isPublished(OnionServiceDefinition onionService,
                                       @Nullable OnionServicePublicationStatus publicationStatus) {
        if (publicationStatus == null) {
            return null;
        }
        try {
            return publicationStatus.isPublished(onionService);
        } catch (RuntimeException e) { // may be user-defined: must not break the endpoints
            log.debug("Could not tell whether an onion service is published", e);
            return null;
        }
    }

    /**
     * Returns the known values.
     */
    public Map<String, Object> toMap() {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("name", name);
        if (url != null) {
            details.put("url", url);
        }
        if (published != null) {
            details.put("published", published);
        }
        return details;
    }
}
