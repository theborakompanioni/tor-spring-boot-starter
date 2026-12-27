# Changelog
All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]
### Added
- add module `spring-tor-embedded` with `EmbeddedTorClient`, a `TorClient` that runs Tor via
  [kmp-tor](https://github.com/05nelsonm/kmp-tor) (Tor binaries from Maven Central, multiple onion services supported).
  It restarts Tor if its bootstrap makes no progress for 60 seconds (e.g. because relays
  do not answer; not while Tor downloads the consensus, when it reports no progress; a warning is logged if the
  startup timeout leaves no time for this), and refuses to start in a
  working directory that is in use by another process. The auto-configured `torClient` bean can be injected as `EmbeddedTorClient`.
- add `BootstrapStallPolicy`: decides when a stalled embedded Tor is restarted. Configure the default with
  `org.tbk.tor.embedded.restart-on-stall` (default `true`) and `org.tbk.tor.embedded.stall-timeout` (default `60s`),
  or define a bean of this type; `EmbeddedTorClient.start` accepts a policy, too.
- add `ExternalTorClient`, a `TorClient` for a Tor instance managed outside the application (e.g. a sidecar container)
- add stream isolation: `SimpleTorHttpClientBuilder.tor(torClient, isolationKey)` and
  `SimpleTorHttpClient5Builder.tor(torClient, isolationKey)` create http clients whose connections Tor puts on
  circuits separate from other isolation keys. `Socks5Socket` provides the same for plain sockets.
- add `EmbeddedTorClient#newIdentity()` to switch new connections to new circuits (Tor's `SIGNAL NEWNYM`)
- add `EmbeddedTorClient#isPublished(HiddenServiceDefinition)`: whether Tor has published an onion service

### Fixed
- fix: the health indicator of onion services requested them through Tor before they were published (embedded
  mode), which made them seem unreachable (`DOWN`) for up to 15 minutes after the start: Tor asks each directory
  responsible for an onion service only once within this time. It now reports them as down (`published: false`)
  without requesting them until they are published. In external mode, onion services are requested right away.
- fix: `Onion-Location` header pointed to the wrong port for hidden services with a non-default virtual port
  on HTTPS requests (e.g. `virtual-port: 443` resulted in `http://<onion>/` instead of `http://<onion>:443/`).
  The port is now omitted only if it is the default HTTP port (80) of the onion URL.
- fix: `HiddenServiceProperties` validated the `directory` instead of the `host` for whitespaces
- fix: durations without unit (e.g. `org.tbk.tor.startup-timeout: 60`, `org.tbk.tor.health.timeout: 30`) were
  interpreted as milliseconds instead of seconds since properties use constructor binding (v0.7.0).
  **Note:** if you relied on the millisecond interpretation, specify the unit explicitly (e.g. `500ms`).

### Changed
- **breaking:** upgrade: update java from v21 to v25 (the published artifacts require Java 25).
  The project is built and tested with Eclipse Temurin.
- raise the default of `org.tbk.tor.startup-timeout` from `60s` to `120s`: a first start of the embedded Tor
  downloads the network directory, which exceeded 60s on slow or busy hosts and made the application fail to start
- upgrade: update spring-boot from v4.1.1 to v4.2.1
- upgrade: update guava from v33.7.1 to v33.8.0
- **breaking:** replace [netlayer](https://github.com/bisq-network/netlayer), which is archived, with
  [kmp-tor](https://github.com/05nelsonm/kmp-tor) for the embedded Tor (`mode: embedded`, the default).
  Tor binaries are now resolved from Maven Central, the JitPack repository is no longer needed.
  Hidden service keys in the working directory are reused, so onion addresses stay the same.
  - all `HiddenServiceDefinition` beans are published (netlayer only published the last one)
  - in embedded mode, hidden services must target `127.0.0.1` (or a wildcard address): Tor forwards onion service
    traffic to `127.0.0.1`, other addresses (e.g. `::1`, `127.0.0.2`) are rejected at startup
  - the `torClient` bean replaces the beans `nativeTor`, `nativeTorFactory`, `torrc` and `torrcWithHiddenServiceDefinitions`
- add property `org.tbk.tor.mode` (`embedded` or `external`) and `org.tbk.tor.external.socks-host`/`socks-port`
  to use a Tor instance managed outside the application (the application is not published as hidden service in this mode)
- **breaking:** add `org.tbk.tor.TorClient`, an abstraction of the Tor instance the application routes traffic through.
  `SimpleTorHttpClientBuilder.tor(..)` and `SimpleTorHttpClient5Builder.tor(..)` now take a `TorClient` instead of a
  netlayer `Tor` (and no longer throw `TorCtlException`). A `TorClient` bean named `torClient` is auto-configured.
- refactor: use `@AutoConfiguration` for all auto-configuration classes (ordering via `before`/`after`, no bean method proxying)

### Removed
- remove `TorHiddenServiceAutoConfiguration.ManagementApplicationHiddenServicePublishAutoConfiguration`,
  which was non-functional and only active with a dedicated "disabled" profile
- **breaking:** remove netlayer based types: `NativeTorFactory`, `TorFactory`, `TorHiddenServiceSocketFactory`,
  `DefaultTorHiddenServiceSocketFactory`, `HiddenServiceSocketPublishService`, `HiddenServiceSocketHealthIndicator`
  (health indicator `hiddenServiceSocket`) and `TorAutoConfigProperties.HiddenServiceSocketProperties`.
  Creating hidden service sockets programmatically is no longer supported.
- remove dependency on `reactor-core` from modules `spring-tor-core` and `spring-tor-hidden-service`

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
