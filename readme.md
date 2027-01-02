[![Build](https://github.com/theborakompanioni/tor-spring-boot-starter/actions/workflows/build.yml/badge.svg)](https://github.com/theborakompanioni/tor-spring-boot-starter/actions/workflows/build.yml)
[![GitHub Release](https://img.shields.io/github/release/theborakompanioni/tor-spring-boot-starter.svg?maxAge=3600)](https://github.com/theborakompanioni/tor-spring-boot-starter/releases/latest)
[![Maven Central](https://img.shields.io/maven-central/v/io.github.theborakompanioni/spring-tor-starter.svg?maxAge=3600)](https://central.sonatype.com/artifact/io.github.theborakompanioni/spring-tor-starter)
[![License](https://img.shields.io/github/license/theborakompanioni/tor-spring-boot-starter.svg?maxAge=2592000)](LICENSE)


<p align="center">
    <img src="docs/assets/images/logo.png" alt="Logo" width="255" />
</p>

tor-spring-boot-starter
===

Puts a Spring Boot application on [Tor](https://www.torproject.org/):
- publishes it as an onion service, without any configuration
- provides an HTTP client that sends requests through Tor

An onion service is a site that is only reachable through Tor, at an address that ends with `.onion`. It needs no domain, no
certificate and no open port, and does not reveal where it runs. Tor is included: there is nothing to install.

It works with Spring MVC, WebFlux, and applications without a web server. You need Java 25 and Spring Boot 4.

## Publish Your Application

Add the starter in its [latest version](https://central.sonatype.com/artifact/io.github.theborakompanioni/spring-tor-starter):

```groovy
implementation "io.github.theborakompanioni:spring-tor-starter:VERSION"
```

```xml
<dependency>
    <groupId>io.github.theborakompanioni</groupId>
    <artifactId>spring-tor-starter</artifactId>
    <version>VERSION</version>
</dependency>
```

That is all. When the application starts, it waits some seconds for Tor, and is then reachable with
[Tor Browser](https://www.torproject.org/download/) at the address it [logs](docs/onion-services.md#the-address).

**Everything the web server serves is public then**, to anonymous visitors that seem to come from `127.0.0.1`. Read
[what that means](docs/onion-services.md#security) before you deploy, or [switch it off](#configuration).

## Send Requests Through Tor

Inject `TorHttpClient`, e.g. for a `RestClient`:

```java
@Service
class ExchangeRates {
    private final RestClient restClient;

    ExchangeRates(TorHttpClient tor) {
        this.restClient = RestClient.builder()
                .requestFactory(new HttpComponentsClientHttpRequestFactory(tor.httpClient()))
                .build();
    }
}
```

Other clients do **not** use Tor, e.g. an ordinary `RestClient`.

## Configuration

Everything is optional. What you need most:

```yaml
org.tbk.tor:
  enabled: true                       # false: no Tor at all
  auto-publish-enabled: true          # false: only send requests, do not publish the application
  mode: embedded                      # external: use a Tor that is already running
  working-directory: /var/lib/my-app  # keeps the address: set it to a persistent directory before you deploy
```

## More

- [Onion services](docs/onion-services.md): the address, security, TLS, several services
- [Requests through Tor](docs/requests.md): separate identities, timeouts, other HTTP clients
- [Configuration](docs/configuration.md): all properties, tests without Tor
- [Operation](docs/operation.md): health, info and metrics, containers, slow networks
- [Changelog](changelog.md): what changed, and what to do when you upgrade
- [Example application](spring-tor/spring-tor-example-application)

Questions, bugs and ideas are welcome: create an [issue](https://github.com/theborakompanioni/tor-spring-boot-starter/issues), or
read the [contributing guidelines](contributing.md). Licensed under the [Apache License](LICENSE). Tor runs with the help of
[kmp-tor](https://github.com/05nelsonm/kmp-tor).
