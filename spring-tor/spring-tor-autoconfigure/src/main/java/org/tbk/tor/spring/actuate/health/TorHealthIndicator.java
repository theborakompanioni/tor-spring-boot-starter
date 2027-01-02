package org.tbk.tor.spring.actuate.health;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.tbk.tor.TorClient;
import org.tbk.tor.spring.actuate.SocksProxyStatus;

import static java.util.Objects.requireNonNull;

/**
 * Tells whether the application can use Tor: up if its SOCKS proxy accepts connections, down otherwise.
 */
public final class TorHealthIndicator implements HealthIndicator {
    private final TorClient torClient;
    private final String mode;
    private final StatusChangeLog statusChangeLog = new StatusChangeLog("Tor");

    /**
     * Creates an indicator.
     *
     * @param mode how Tor is provided to the application, e.g. {@code embedded}
     */
    public TorHealthIndicator(TorClient torClient, String mode) {
        this.torClient = requireNonNull(torClient);
        this.mode = requireNonNull(mode);
    }

    @Override
    public Health health() {
        SocksProxyStatus proxy = SocksProxyStatus.check(torClient);

        Health.Builder builder = (proxy.isAvailable() ? Health.up() : Health.down()).withDetail("mode", mode);
        if (proxy.address() != null) {
            builder.withDetail("socksAddress", proxy.address());
        }
        if (proxy.error() != null) {
            builder.withDetail("error", proxy.error());
        }

        Health health = builder.build();
        statusChangeLog.update(health);
        return health;
    }
}
