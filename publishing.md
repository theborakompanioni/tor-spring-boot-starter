
# Publishing

Signing artifacts
```sh
./gradlew --no-configuration-cache clean sign -Psigning.password=secret
```

In your local `~/.gradle/gradle.properties` you need
```properties
signing.keyId=ABCDEF01
#signing.password=secret - must be provided via command line
signing.secretKeyRingFile=/home/user/.gnupg/secring.gpg
```


### Local Maven Repository
e.g. to publish to your local maven repository:
```sh
./gradlew --no-configuration-cache publishNebulaPublicationToMavenLocal -Prelease.stage=SNAPSHOT -Prelease.scope=patch
```
```sh
./gradlew --no-configuration-cache publishNebulaPublicationToMavenLocal -Prelease.useLastTag=true
```


### Maven Central
See [deploy.md](deploy.md).

### Jitpack
Publishing on JitPack is done by creating a GitHub Release.


## Resources
- Signing Plugin: https://docs.gradle.org/current/userguide/signing_plugin.html#signing_plugin
- Nebula Publishing Plugin: https://github.com/nebula-plugins/nebula-publishing-plugin
- Maven Central Release Guide: https://central.sonatype.org/publish/release/
- Central Publisher Portal: https://central.sonatype.com/publishing
- Jitpack: https://jitpack.io/docs/#publishing-on-jitpack
- https://discuss.gradle.org/t/how-to-publish-artifacts-signatures-asc-files-using-maven-publish-plugin/7422/24
