# Configuration

IDEs complete all of these properties and show what they mean.

| Property `org.tbk.tor.*`                         | Default           | Meaning                                                                                  |
|--------------------------------------------------|-------------------|------------------------------------------------------------------------------------------|
| `enabled`                                        | `true`            | Whether to use Tor at all                                                                |
| `mode`                                           | `embedded`        | `embedded` starts Tor, `external` uses one that is already running                       |
| `auto-publish-enabled`                           | `true`            | Whether to publish the web server as onion service (only `embedded`)                     |
| `virtual-port`                                   | `80`              | Port of the onion service of the application, not of [your own](onion-services.md#your-own-onion-services) |
| `working-directory`                              | `tor-working-dir` | Directory of the embedded Tor, with the keys of the onion services                       |
| `startup-timeout`                                | `120s`            | How long the embedded Tor may take to become ready before the start fails                |
| `stall-timeout`                                  | `20s`             | How long its start may make no progress before Tor is restarted                          |
| `external.socks-host`                            | `127.0.0.1`       | Host of the SOCKS proxy of the external Tor                                              |
| `external.socks-port`                            | `9050`            | Port of the SOCKS proxy of the external Tor                                              |
| `onion-location-header.enabled`                  | `true`            | Whether to tell visitors of the HTTPS site about the [onion service](onion-services.md#onion-location-header) |
| `onion-location-header.allow-on-localhost-http`  | `false`           | Whether to do so on `http://localhost`, too, e.g. during development                     |

| Property                                   | Default | Meaning                                   |
|--------------------------------------------|---------|-------------------------------------------|
| `management.health.tor.enabled`            | `true`  | Health entry `tor`                        |
| `management.health.onion-service.enabled`  | `true`  | Health entry `onionService`               |
| `management.info.tor.enabled`              | `true`  | Info entry `tor`                          |

Durations must be greater than zero; without a unit, they are seconds. Beware of environment variables that are set but empty:
`ORG_TBK_TOR_ENABLED=` and `ORG_TBK_TOR_AUTO_PUBLISH_ENABLED=` switch the feature off.

## Use a Tor That Is Already Running

E.g. a system service or a sidecar container. Nothing is published in this mode.

```yaml
org.tbk.tor:
  mode: external
  external:
    socks-host: 127.0.0.1
    socks-port: 9050
```

## Tests Without Tor

By default, a `@SpringBootTest` starts a real Tor and needs the network. To avoid this, add
`src/test/resources/config/application.yml`:

```yaml
org.tbk.tor.mode: external            # starts no Tor; `TorHttpClient` exists, but cannot connect
management.health.tor.enabled: false  # only if a test looks at the overall health: it is DOWN without a Tor
```

To test with a real onion service, see this
[complete example](../downstream-tests/webmvc-app/src/test/java/com/example/webmvc/OnionServiceTest.java). If several test
classes start Tor, give each its own JVM: `test { forkEvery = 1 }` in Gradle.
