# Deployment

All modules are deployed to Maven Central in one go with [JReleaser](https://jreleaser.org/) (see `deploy.gradle`):
every module publishes to a single staging repository (`build/staging-deploy`), which is then deployed by `jreleaserDeploy`.

- **Release versions** (e.g. `0.13.0`) are uploaded as **one** deployment to the Central Portal, validated, and must
  then be published manually on https://central.sonatype.com/publishing.
- **Snapshot versions** (e.g. `0.13.0-SNAPSHOT`) are deployed to https://central.sonatype.com/repository/maven-snapshots/.

Release tags have no "v" prefix (e.g. `0.13.0`), hence the version must be passed explicitly with `-Prelease.version`.

Deploy a snapshot:
```sh
./gradlew --no-parallel -Prelease.version=0.13.0-SNAPSHOT \
    clean assemble -PjavadocEnabled \
    publishNebulaPublicationToStagingDeployRepository \
    jreleaserDeploy
```

Deploy a release (notice param `signing.password`):
```sh
./gradlew --no-parallel -Prelease.version=0.13.0 \
    clean assemble -PjavadocEnabled \
    sign -Psigning.password=secret \
    publishNebulaPublicationToStagingDeployRepository \
    jreleaserDeploy
```

Add `--dryrun` to `jreleaserDeploy` to check a deployment without uploading anything (missing signatures are not detected).

In your local `~/.jreleaser/config.properties` you need
```properties
JRELEASER_MAVENCENTRAL_USERNAME=<token username>
JRELEASER_MAVENCENTRAL_TOKEN=<token password>
JRELEASER_NEXUS2_USERNAME=<token username>
JRELEASER_NEXUS2_PASSWORD=<token password>
```
No GitHub token is required: JReleaser neither creates tags nor GitHub releases.

See [publishing.md](publishing.md) for signing with a local keyring. Alternatively, pass an ascii-armored key in memory
with env variables `ORG_GRADLE_PROJECT_signingKey` and `ORG_GRADLE_PROJECT_signingPassword` (and
`ORG_GRADLE_PROJECT_signingKeyId` for a subkey).


## Resources
- JReleaser (Docs): https://jreleaser.org/guide/latest/examples/maven/maven-central.html
- Central Publisher Portal: https://central.sonatype.com/publishing
- Publishing snapshots: https://central.sonatype.org/publish/publish-portal-snapshots/
- Signing in-memory keys: https://docs.gradle.org/current/userguide/signing_plugin.html#sec:in-memory-keys
