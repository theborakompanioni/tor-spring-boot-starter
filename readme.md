[![Build](https://github.com/theborakompanioni/tor-spring-boot-starter/actions/workflows/build.yml/badge.svg)](https://github.com/theborakompanioni/tor-spring-boot-starter/actions/workflows/build.yml)
[![GitHub Release](https://img.shields.io/github/release/theborakompanioni/tor-spring-boot-starter.svg?maxAge=3600)](https://github.com/theborakompanioni/tor-spring-boot-starter/releases/latest)
[![Maven Central](https://img.shields.io/maven-central/v/io.github.theborakompanioni/spring-tor-core.svg?maxAge=3600)](https://search.maven.org/#search|g%3A%22io.github.theborakompanioni%22)
[![License](https://img.shields.io/github/license/theborakompanioni/tor-spring-boot-starter.svg?maxAge=2592000)](https://github.com/theborakompanioni/tor-spring-boot-starter/blob/master/LICENSE)


<p align="center">
    <img src="https://github.com/theborakompanioni/tor-spring-boot-starter/blob/master/docs/assets/images/logo.png" alt="Logo" width="255" />
</p>


tor-spring-boot-starter
===

A module containing a spring boot starter for an embedded [Tor daemon](https://www.torproject.org/).
The starter will automatically expose your application as hidden service!
Alternatively, connect to a Tor instance that is managed outside your application (e.g. a sidecar container).

A common configuration can look like this:
```yaml
org.tbk.tor:
  enabled: true  # whether auto-config should run - default is `true`
  auto-publish-enabled: true # auto publish the web port as hidden service - default is `true`
  working-directory: 'my-tor-directory' # the working directory for tor - default is `tor-working-dir`
  startup-timeout: 120s # max startup duration for tor to successfully start - default is `120s`
  mode: embedded # `embedded` runs tor as child process, `external` connects to a running tor - default is `embedded`
  embedded:
    restart-on-stall: true # restart tor if its bootstrap makes no progress - default is `true`
    stall-timeout: 60s # how long tor's bootstrap may make no progress before tor is restarted - default is `60s`
```

Things to know about the embedded Tor (`mode: embedded`):
- A working directory can only be used by one running Tor at a time, also across processes, e.g. when an
  application is started twice. Use separate working directories for multiple instances.
- The onion services of a working directory are fixed for the lifetime of the JVM: restarting the application
  context within the same JVM (e.g. Spring DevTools, cached test contexts) with other onion services,
  e.g. another `server.port`, requires another working directory.
- Tor forwards onion service traffic to `127.0.0.1`: the web server must listen on `127.0.0.1` or on all interfaces.
- If Tor's bootstrap makes no progress for 60 seconds (`embedded.stall-timeout`), e.g. because relays do not
  answer, Tor is restarted to try again on new connections (within `startup-timeout`); it keeps the parts of the
  network directory it has downloaded so far. Except while it downloads the consensus (bootstrapped 30%): Tor
  reports no progress during this download. A `startup-timeout` that is not longer than the stall timeout leaves
  no time for a restart, and a stall timeout below 10 seconds restarts a Tor that is starting normally (a warning
  is logged for both). Set `embedded.restart-on-stall: false` to never restart Tor, or define a bean of type
  `BootstrapStallPolicy` to decide yourself; the two properties have no effect then:
  ```java
  @Bean
  BootstrapStallPolicy stallPolicy() {
      // restart at most twice, after 30 seconds without progress
      return status -> status.restarts() < 2
              && !status.isDownloadingConsensus() // tor reports no progress during this download
              && status.sinceLastProgress().toSeconds() >= 30
              ? BootstrapStallPolicy.Action.RESTART
              : BootstrapStallPolicy.Action.WAIT;
  }
  ```
- Publishing an onion service takes a few seconds up to minutes after the start: `EmbeddedTorClient#isPublished`
  tells when it is done. Do not request an onion service before: Tor asks each directory responsible for it only
  once within 15 minutes, so it would seem unreachable for this time. The health indicator of onion services
  reports them as down (`published: false`) without requesting them until they are published.

To use a Tor instance that is managed outside your application (no hidden service is published in this mode):
```yaml
org.tbk.tor:
  mode: external
  external:
    socks-host: 127.0.0.1 # host of tor's SOCKS proxy - default is `127.0.0.1`
    socks-port: 9050 # port of tor's SOCKS proxy - default is `9050`
```

## Table of Contents

- [Install](#install)
- [Example](#example)  
- [Stream Isolation](#stream-isolation)
- [Development](#development)
- [Contributing](#contributing)
- [Resources](#resources)
- [License](#license)


## Install

[Download](https://search.maven.org/#search|g%3A%22io.github.theborakompanioni%22) from Maven Central.

### Gradle
```groovy
implementation "io.github.theborakompanioni:spring-tor-starter:${torSpringBootStarterVersion}"
```

### Maven
```xml
<dependency>
    <groupId>io.github.theborakompanioni</groupId>
    <artifactId>spring-tor-starter</artifactId>
    <version>${torSpringBootStarter.version}</version>
</dependency>
```

The example above imports module `spring-tor-starter` - you can import any module by its name.

## Example

Start the example application with
```shell
just run-example
# or
./gradlew -p spring-tor/spring-tor-example-application bootRun
```

Example output (2021-01-21):
```
2021-01-21 01:23:30.035  INFO [...] : Starting Tor
2021-01-21 01:23:33.490  INFO [...] : Tomcat started on port(s): 8080 (http) with context path ''
2021-01-21 01:23:33.511  INFO [...] : Started TorExampleApplication in 8.417 seconds (JVM running for 8.972)
2021-01-21 01:23:33.605  INFO [...] : =================================================
2021-01-21 01:23:33.606  INFO [...] : url: http://<your_onion_url>.onion:80
2021-01-21 01:23:33.607  INFO [...] : virtual host: <your_onion_url>.onion
2021-01-21 01:23:33.607  INFO [...] : virtual port: 80
2021-01-21 01:23:33.607  INFO [...] : host: 127.0.0.1
2021-01-21 01:23:33.607  INFO [...] : port: 8080
2021-01-21 01:23:33.607  INFO [...] : directory: /home/tbk/workspace/tor-spring-boot-starter/spring-tor/spring-tor-example-application/tor-working-dir/spring_boot_app
2021-01-21 01:23:33.608  INFO [...] : -------------------------------------------------
2021-01-21 01:23:33.608  INFO [...] : run: curl --verbose --proxy socks5h://localhost:9050 http://<your_onion_url>.onion:80/index.html -v
2021-01-21 01:23:33.608  INFO [...] : =================================================
```

## Stream Isolation

By default, requests share Tor circuits: an observer of a circuit (e.g. the exit relay) can link them.
To separate identities, e.g. per user or per remote service, create an http client with an isolation key.
Tor uses different circuits (and most likely different exit relays) for different keys:
```java
CloseableHttpClient alice = SimpleTorHttpClient5Builder.tor(torClient, "alice").build();
CloseableHttpClient bob = SimpleTorHttpClient5Builder.tor(torClient, "bob").build();
```
`SimpleTorHttpClientBuilder.tor(torClient, isolationKey)` does the same for Apache HttpClient 4,
`Socks5Socket.isolated(socksAddress, isolationKey)` for plain sockets.
The key is sent to Tor as SOCKS username (Tor's `IsolateSOCKSAuth`, enabled by default): it is not a secret.

To switch all new connections to new circuits, request a new identity from the embedded Tor
(the auto-configured bean can be injected as `EmbeddedTorClient`):
```java
embeddedTorClient.newIdentity(); // Tor's "SIGNAL NEWNYM", rate-limited by Tor to once every 10 seconds
```
Existing (e.g. pooled keep-alive) connections keep their circuits.

## Development

### Requirements
- java >=25

### Build
```shell script
./gradlew build -x test
```
 
### Test
```shell script
./gradlew test integrationTest
```

### Test Coverage
Unit and integration tests of all library modules must cover at least 92% of instructions and 87% of branches
(runs the tests if needed, report in `spring-tor/build/reports/jacoco/jacocoAggregatedReport`):
```shell script
./gradlew jacocoAggregatedCoverageVerification
```

### Dependency Verification
Gradle is used for checksum and signature verification of dependencies.

```shell script
# write metadata for dependency verification
./gradlew --write-verification-metadata pgp,sha256 --export-keys
# update buildscript dependency locks
./gradlew dependencies --write-locks
```

See Gradle Userguides [Verifying dependencies](https://docs.gradle.org/current/userguide/dependency_verification.html)
and [Locking dependency versions](https://docs.gradle.org/current/userguide/dependency_locking.html)
for more information.

### Checkstyle
[Checkstyle](https://github.com/checkstyle/checkstyle) with adapted [google_checks](https://github.com/checkstyle/checkstyle/blob/master/src/main/resources/google_checks.xml)
is used for checking Java source code for adherence to a Code Standard.

```shell script
# check for code standard violations with checkstyle
./gradlew checkstyleMain
```

### SpotBugs
[SpotBugs](https://spotbugs.github.io/) is used for static code analysis.

```shell script
# invoke static code analysis with spotbugs
./gradlew spotbugsMain
```


## Contributing
All contributions and ideas are always welcome. For any question, bug or feature request, 
please create an [issue](https://github.com/theborakompanioni/tor-spring-boot-starter/issues). 
Before you start, please read the [contributing guidelines](contributing.md).


## Resources

- Spring Boot (GitHub): https://github.com/spring-projects/spring-boot
---
- Tor: https://www.torproject.org/
- kmp-tor (GitHub): https://github.com/05nelsonm/kmp-tor

## License

The project is licensed under the Apache License. See [LICENSE](LICENSE) for details.
