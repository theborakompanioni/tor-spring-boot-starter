# Onion Services

- [The address](#the-address)
- [Security](#security)
- [When the application is not published](#when-the-application-is-not-published)
- [Applications with TLS](#applications-with-tls)
- [Your own onion services](#your-own-onion-services)
- [Published is not yet reachable](#published-is-not-yet-reachable)
- [Onion-Location header](#onion-location-header)

## The Address

Once the application is published, the log shows its address:

```
Published onion service <address>.onion
```

You also find it in the [info endpoint](operation.md#health-info-and-metrics) and in the file
`<working-directory>/spring_boot_app/hostname`.

The address belongs to the secret key in this directory, which is created at the first start:

- Keep the directory: without it, the application gets a new address. In a container, put `org.tbk.tor.working-directory` on
  a persistent volume.
- Keep it private and back it up: whoever has the key can run a service under your address.
- During development, add the default directory `tor-working-dir` to `.gitignore`.

## Security

Everything the web server serves is public, also actuator endpoints on the same port. To use Tor for requests only, set
`org.tbk.tor.auto-publish-enabled: false`. Check the log after the first start: it shows the address if the application is
published.

- Visitors of the onion service are anonymous, and their requests come from `127.0.0.1`. Everything that trusts localhost
  trusts them, too: access rules, admin pages, allow lists. A rate limit per address counts all of them as one.
- If the application evaluates `X-Forwarded-*` headers, visitors of the onion service can pretend any address, host or scheme:
  there is no reverse proxy that removes them. This is the case if `server.forward-headers-strategy` is set, and by default on
  Kubernetes and other cloud platforms. Set it to `none` if you do not need it.

## When the Application Is Not Published

The embedded Tor forwards visitors as plain HTTP to `127.0.0.1`. The application starts without being published if this cannot
work. It logs the reason.

| Reason                                                                      | What to do                                                                   |
|-----------------------------------------------------------------------------|------------------------------------------------------------------------------|
| random port (`server.port: 0`, `WebEnvironment.RANDOM_PORT`)                | set a fixed `server.port`                                                    |
| no web server of its own: `@SpringBootTest` with its default (mock) environment, war file in a servlet container | tests: `WebEnvironment.DEFINED_PORT`; war file: [define the onion service](#your-own-onion-services) |
| TLS (`server.ssl.*`)                                                        | see [below](#applications-with-tls)                                          |
| `server.address` is neither `127.0.0.1` nor a wildcard address              | remove it, or set it to `127.0.0.1`                                          |
| the application defines its own `TorClient` bean                            | publish it with that Tor                                                     |
| the application defines an `OnionServiceDefinition` bean (not logged)       | [define one for the application, too](#your-own-onion-services)              |
| `org.tbk.tor.mode: external` (not logged)                                   | configure the onion service in that Tor                                      |

## Applications with TLS

Onion services do not need TLS: Tor encrypts the traffic. Add a plain HTTP port for Tor that only listens on `127.0.0.1`,
and publish that one. With Tomcat:

```java
import org.apache.catalina.connector.Connector;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.tomcat.TomcatWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.tbk.tor.OnionServiceDefinition;

import java.io.File;

@Configuration(proxyBeanMethods = false)
class OnionServiceConfig {
    private static final int HTTP_PORT = 8081;

    @Bean
    WebServerFactoryCustomizer<TomcatWebServerFactory> plainHttpConnector() {
        return factory -> {
            Connector connector = new Connector();
            connector.setProperty("address", "127.0.0.1"); // not reachable from other hosts
            connector.setPort(HTTP_PORT);
            factory.addAdditionalConnectors(connector);
        };
    }

    @Bean
    OnionServiceDefinition onionService(@Value("${org.tbk.tor.working-directory:tor-working-dir}") String torDirectory) {
        return OnionServiceDefinition.builder()
                .directory(new File(torDirectory, "spring_boot_app")) // contains the key, i.e. the onion address
                .virtualPort(80)
                .host("127.0.0.1")
                .port(HTTP_PORT)
                .build();
    }
}
```

`spring_boot_app` is the directory that the starter uses, so an application that was published before keeps its address.
If the application redirects HTTP to HTTPS, exclude the onion service from that.

## Your Own Onion Services

The embedded Tor publishes every `OnionServiceDefinition` bean, as in the example above. Each needs a directory of its own.
As soon as there is one, the starter does not publish the application itself: define a bean for it, too, if you want both.

The URL of an onion service is in the info endpoint. In code, call `getUrl()` of its definition once Tor has started.

If a library or an auto-configuration of yours defines the `OnionServiceDefinition` or the `TorClient`, order it before the
ones of the starter, which otherwise do not see it:

```java
@AutoConfiguration(before = {TorOnionServiceAutoConfiguration.class, TorAutoConfiguration.class})
```

## Published Is Not Yet Reachable

Publishing takes from a few seconds up to minutes. The health entry `onionService` and `EmbeddedTorClient.isPublished(..)`
tell when it is done.

- Do not request an onion service before. Tor then considers it unreachable for up to 15 minutes, unless you request a
  [new identity](requests.md#separate-identities).
- Even then, the first connections can take a minute or so. Wait patiently: short timeouts with retries take longer.

## Onion-Location Header

If the same application is also on the web, the starter adds the
[`Onion-Location`](https://community.torproject.org/onion-services/advanced/onion-location/) header to its HTTPS responses,
and Tor Browser offers visitors to switch to the onion service. This only works

- in servlet applications, not with WebFlux
- if the application knows that the request was HTTPS: behind a reverse proxy, it needs `server.forward-headers-strategy`
  (see [Security](#security))
- with a single onion service, or if one of the definitions is `@Primary`

Switch it off with `org.tbk.tor.onion-location-header.enabled: false`.
