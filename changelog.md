# Changelog
All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]
Breaking changes are marked. Before you upgrade, back up `<working-directory>/spring_boot_app`: it contains the key of your onion
address, which stays the same.

### Changed
- **breaking:** upgrade: update java from v21 to v25
- **breaking:** the application is published even if `server.port` is not set, on port 8080. Opt out with
  `org.tbk.tor.auto-publish-enabled=false`, and read [Security](docs/onion-services.md#security) if you do not.
- **breaking:** the application is only published if it runs its own web server: not in tests with a mock web environment (the
  default of `@SpringBootTest`, use `DEFINED_PORT` instead), and not as war file in a servlet container
  ([define the onion service](docs/onion-services.md#your-own-onion-services) yourself)
- **breaking:** replace [netlayer](https://github.com/bisq-network/netlayer), which is archived, with
  [kmp-tor](https://github.com/05nelsonm/kmp-tor). The JitPack repository is no longer needed.
  - `Tor`, `NativeTor`, bean `nativeTor`, `Tor.getDefault()`: inject `TorClient` or `EmbeddedTorClient`, bean `torClient`
  - `tor.getProxy(..)`: `torClient.getSocksAddress()`
  - `new TorSocket(..)` with a stream id: `Socks5Socket.isolated(torClient.getSocksAddress(), streamId)`, then `connect(..)`
  - `HiddenServiceSocket`, `TorHiddenServiceSocketFactory`: a server socket on `127.0.0.1`, and an `OnionServiceDefinition`
    bean for its port
  - bean `torrc`: not supported, run Tor yourself and use `org.tbk.tor.mode=external`
- **breaking:** "hidden service" is called "onion service" everywhere. In your code, replace `HiddenService` with `OnionService`, e.g.
  - `org.tbk.tor.hs.HiddenServiceDefinition`: `org.tbk.tor.OnionServiceDefinition`, now in the module `spring-tor-core`
  - bean `applicationHiddenServiceDefinition`: `applicationOnionServiceDefinition`
  - health `hiddenService`: `onionService`. Adapt your monitoring.
  - `management.health.hiddenService.enabled`: `management.health.onion-service.enabled`. The old one is ignored.
  - `getVirtualHost()`, `getVirtualHostUncached()` and `getVirtualHostOrThrow()`: `getOnionAddress()`
- **breaking:** all `OnionServiceDefinition` beans are published, not only the last one. Their host must be `127.0.0.1` or a
  wildcard address.
- **breaking:** the `torHttpClient` bean and `TorHttpClientBuilderCustomizer` use Apache HttpClient 5 instead of 4, see its
  [migration guide](https://hc.apache.org/httpcomponents-client-5.6.x/migration-guide/index.html)
- **breaking:** the `torHttpClient` bean is only injected with `@Qualifier("torHttpClient")`. Better inject the new type
  `TorHttpClient`, and use `tor.httpClient()`: Lombok's `@RequiredArgsConstructor` loses the qualifier.
- **breaking:** `SimpleTorHttpClient5Builder.tor(..)` takes a `TorClient`, and does not throw `TorCtlException` anymore
- **breaking:** health `onionService` tells whether the onion service is published, without requesting it. It is `STARTING`
  (before: `DOWN`) until then. Its details are now `name`, `url` and `published`. To know whether visitors can reach it, use
  [a monitor outside the application](docs/operation.md#health-info-and-metrics).
- **breaking:** info `tor` consists of `mode`, `socksAddress` and `onionServices` (with `name`, `url` and `published`). It replaces
  the entry `hiddenService`, and `proxy_address` and `proxy_port`. The new health `tor` replaces `proxy_available`.
- **breaking:** durations without a unit are seconds, as documented, e.g. `org.tbk.tor.startup-timeout: 60`. Since v0.7.0, they
  were milliseconds by mistake.
- **breaking:** `TorAutoConfigProperties` is a record: `virtualPort()` instead of `getVirtualPort()`
- ordinary `RestClient`s and `RestTemplate`s use Apache HttpClient 5, which the starter adds to the classpath, but still not Tor:
  [how to switch back](docs/requests.md#ordinary-restclients-use-httpclient-5)
- clients for requests through Tor open up to 20 connections per host and 100 altogether, more than by default: Tor is slow, and
  requests soon waited for each other. Change this with a bean of type `TorConnectionManagerCustomizer`.
- raise the default of `org.tbk.tor.startup-timeout` from `60s` to `120s`, for a first start on slow or busy hosts
- upgrade: update spring-boot from v4.1.1 to v4.2.1
- upgrade: update guava from v33.7.1 to v33.8.0

### Removed
- **breaking:** remove module `spring-tor-http` (Apache HttpClient 4): use `SimpleTorHttpClient5Builder` of module
  `spring-tor-http-client`
- **breaking:** remove `custom(proxy)` of the http client builders: use `SimpleTorHttpClient5Builder.tor(new ExternalTorClient(address))`
  with the address of the proxy, which must support username and password (`ssh -D` does not)
- **breaking:** remove `org.tbk.tor.health.path` and `org.tbk.tor.health.timeout`: the health check does not request the onion
  service anymore. Delete them: the application does not start with them, or ignores them if they are environment variables.
- **breaking:** remove health `hiddenServiceSocket`, and the properties `HiddenServiceSocketProperties` and `HiddenServiceProperties`
- **breaking:** remove `management.info.hiddenService.enabled`, which had no effect: use `management.info.tor.enabled`
- **breaking:** remove module `spring-tor-hidden-service`: its only remaining class is part of `spring-tor-core`
- remove dependency on `reactor-core` from module `spring-tor-core`

### Added
- add `TorHttpClient`, the client for requests through Tor: injected by type, without a qualifier
- add `org.tbk.tor.mode=external`, to use a Tor that is already running, e.g. in a sidecar container
- add separate identities: `SimpleTorHttpClient5Builder.tor(torClient, isolationKey)`, `Socks5Socket` for plain sockets, and
  `EmbeddedTorClient#newIdentity()`
- the embedded Tor is started again if it dies, with the same onion address
- the embedded Tor is restarted if it makes no progress during its start: after `org.tbk.tor.stall-timeout`, or
  when a bean of type `BootstrapStallPolicy` decides so
- log the progress while the embedded Tor starts
- tell why Tor could not be started, and what to do, instead of a stack trace with many causes
- add health `tor`: whether Tor is available. Disable it with `management.health.tor.enabled=false`.
- add metrics `tor.available` and `tor.onion.service.published`
- add `OnionServiceDefinition#getUrl()` and `EmbeddedTorClient#isPublished(OnionServiceDefinition)`
- add the `Onion-Location` header in WebFlux applications, too
- add metadata of all properties: IDEs complete them, and show descriptions and default values

### Fixed
- fix: applications with a random port, TLS or an unsuitable `server.address` were published with an onion service that did not
  work, or failed to start. They start without being published now, and the log tells
  [what to do](docs/onion-services.md#when-the-application-is-not-published).
- fix: with `spring.main.lazy-initialization=true`, the application may not have been published
- fix: the health check made onion services unreachable for up to 15 minutes after the start
- fix: a failing health check logged a stack trace each time. Only changes are logged now.
- fix: http clients sent the name of the OS user, or credentials of a JVM-wide `Authenticator`, to Tor's SOCKS proxy
- fix: the `Onion-Location` header pointed to the wrong port if `org.tbk.tor.virtual-port` is not 80
- fix: `org.tbk.tor.working-directory` may contain spaces
- fix: an application with actuator did not start without the module `spring-tor-http-client`
- fix: invalid ports and timeouts are rejected at startup, and messages contain the complete name of the property
- fix: the starter raised the version of Spring Boot for Gradle users that import its BOM with `platform(...)`

## [0.12.0] - 2026-08-26
### Changed
- upgrade: update spring-boot from v4.0.1 to v4.1.1
- upgrade: update httpclient5 from v5.2 to v5.5.2 (managed by spring)
- upgrade: update netlayer from v0.7.6 to 09c287b457 

## [0.11.0] - 2026-01-04
### Breaking
- upgrade: update java from v17 to v21
- upgrade: update spring-boot from v3.5.9 to v4.0.1

## [0.10.0] - 2025-12-30
### Changed
- upgrade: update spring-boot from v3.3.5 to v3.5.9
- upgrade: update guava from v33.3.1 to v33.5.0
- upgrade: update httpclient to v4.5.14
- upgrade: update lombok from v1.18.26 to v1.18.42

## [0.9.0] - 2024-11-10
### Changed
- upgrade: update spring-boot from v3.1.4 to v3.3.5
- upgrade: update guava from v30.1 to v33.3.1

## [0.8.0] - 2023-05-03
### Added
- add http client module based on apache httpclient5

### Changed
- upgrade: update spring-boot from v3.0.0 to v3.1.4
- upgrade: update netlayer from v0.7.5 to v0.7.6
- upgrade: update lombok from v1.18.20 to v1.18.26

## [0.7.0] - 2022-12-05

### Breaking
- upgrade: update spring-boot from v2.7.5 to v3.0.0
- feat: immutable configuration properties

### Added
- ability to provide request path and timeout for health check

### Changed
- upgrade: update checkstyle from v8.44 to v10.3.4


## [0.6.0] - 2022-11-23

### Breaking
- upgrade: update java from v11 to v17

### Changed
- upgrade: update gradle from v7.4.2 to v7.5.1
- upgrade: update spotbugs plugin from v5.0.9 to v5.0.13
- upgrade: update findsecbugs plugin from v1.11.0 to v1.12.0
- upgrade: update nebula lint plugin from v17.6.1 to v17.7.1
- upgrade: update nebula release plugin from v16.0.0 to v17.1.0
- upgrade: update nebula project plugin from v9.6.3 to v10.0.1
- upgrade: update spring-boot from v2.7.3 to v2.7.5


## [0.5.0] - 2022-10-21

### Added
- Initial release

[Unreleased]: https://github.com/theborakompanioni/tor-spring-boot-starter/compare/0.12.0...HEAD
[0.12.0]: https://github.com/theborakompanioni/tor-spring-boot-starter/compare/0.11.0...0.12.0
[0.11.0]: https://github.com/theborakompanioni/tor-spring-boot-starter/compare/0.10.0...0.11.0
[0.10.0]: https://github.com/theborakompanioni/tor-spring-boot-starter/compare/0.9.0...0.10.0
[0.9.0]: https://github.com/theborakompanioni/tor-spring-boot-starter/compare/0.8.0...0.9.0
[0.8.0]: https://github.com/theborakompanioni/tor-spring-boot-starter/compare/0.7.0...0.8.0
[0.7.0]: https://github.com/theborakompanioni/tor-spring-boot-starter/compare/0.6.0...0.7.0
[0.6.0]: https://github.com/theborakompanioni/tor-spring-boot-starter/compare/0.5.0...0.6.0
[0.5.0]: https://github.com/theborakompanioni/tor-spring-boot-starter/releases/tag/0.5.0
