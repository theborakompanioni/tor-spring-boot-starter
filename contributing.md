# Contributing to tor-spring-boot-starter

Thanks for taking the time to contribute!

- **Bugs and ideas:** search the [issues](https://github.com/theborakompanioni/tor-spring-boot-starter/issues) first, then create
  one. For a bug, tell how to reproduce it, ideally with a small example and the latest `devel` branch.
- **Pull requests:** please ask in an issue before you start anything significant. Create a branch off `devel`, keep the
  change focused, add tests, and run `./gradlew check`. Open the pull request against `devel`, and describe the
  change in the imperative, present tense: "change", not "changed" or "changes".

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

[`downstream-tests`](downstream-tests) is a build of its own with ordinary applications that import the published
artifacts, as users do. This publishes them to `build/staging-deploy` and tests the applications (requires
[just](https://github.com/casey/just)):
```shell script
just test-downstream # with the spring boot version of this project
just test-downstream -PspringBootVersion=4.0.+ # with another one
just test-downstream torTest # the tests that use the real tor network
```

### Example Application
It logs the address of its onion service and a command to request it:
```shell script
./gradlew -p spring-tor/spring-tor-example-application bootRun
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

## License

By contributing your code, you agree to license your contribution under the [Apache License](LICENSE).
