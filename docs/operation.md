# Operation

- [Running](#running)
- [Health, info and metrics](#health-info-and-metrics)

## Running

- Set an absolute and persistent `org.tbk.tor.working-directory`: it [contains the address](onion-services.md#the-address).
- Each running application needs its own working directory.
- Within a JVM, a working directory can only be used with the same onion services: restarting the context with another
  `server.port`, e.g. with DevTools, needs another directory.
- The web server only answers once Tor is ready. Startup probes must allow for `org.tbk.tor.startup-timeout`; after this
  time, the start fails.
- If the embedded Tor dies while the application is running, it is started again after 10 seconds, with the same onion address
  and, if possible, the same SOCKS port. There is no need to restart the application: do not add `tor` to its liveness probe.
- On slow or unreliable networks, allow more time, e.g. `org.tbk.tor.startup-timeout: 5m`.
  This also applies when Tor is started again.
- If Tor makes no progress for `org.tbk.tor.stall-timeout` during a start, it is restarted. To decide yourself when this happens,
  or to prevent it, define a bean of type
  [`BootstrapStallPolicy`](../spring-tor/spring-tor-embedded/src/main/java/org/tbk/tor/embedded/BootstrapStallPolicy.java).

## Health, Info and Metrics

With `spring-boot-starter-actuator` in your application, you get:

| Endpoint  | Entry                         | Content                                                                 |
|-----------|-------------------------------|-------------------------------------------------------------------------|
| `health`  | `tor`                         | `UP` if Tor's SOCKS proxy accepts connections, otherwise `DOWN`         |
| `health`  | `onionService`                | whether the onion service is published, see below                       |
| `info`    | `tor`                         | mode, SOCKS address, and name, url and state of the onion services      |
| `metrics` | `tor.available`               | `1` or `0`                                                              |
| `metrics` | `tor.onion.service.published` | `1` or `0`, tag `name` (not with an external Tor)                       |

| `onionService`  | Meaning                                                                                                    |
|-----------------|------------------------------------------------------------------------------------------------------------|
| `STARTING`      | not published yet; does not affect the overall health                                                      |
| `UP`            | published                                                                                                  |
| `DOWN`          | not published after 5 minutes, or not anymore because Tor died (until it is published again)               |
| `UNKNOWN`       | cannot be observed (external Tor)                                                                          |

The check of `tor` gives up after 2 seconds, plus the DNS lookup of an external host.

- **Probes:** use `/actuator/health/liveness` and `/actuator/health/readiness`. Unlike `/actuator/health`, they do not depend on
  Tor.
- **Can visitors reach it?** Only a monitor outside the application can tell, e.g.
  [Onionprobe](https://onionservices.torproject.org/apps/web/onionprobe/) of the Tor Project.

**Keep the endpoints private.** What you expose on `server.port` is reachable through the onion service, too. Another
port is not:

```yaml
management.server.port: 9001
management.endpoints.web.exposure.include: health, info
```
