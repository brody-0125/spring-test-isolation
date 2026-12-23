# Publishing (Maven Central)

All public artifacts ship through **Maven Central** (Sonatype Central Portal). Consumers use `mavenCentral()` only — no JitPack or Gradle Plugin Portal for this project.

| Artifact | Role | Coordinates |
|----------|------|-------------|
| Runtime | Test dependency | `io.github.brody-0125:spring-test-isolation-runtime:VERSION` |
| Gradle plugin JAR | Plugin implementation | `io.github.brody-0125:spring-test-isolation-gradle-plugin:VERSION` |
| Plugin marker | Plugin ID resolution | `io.github.brody-0125.spring-test-isolation:io.github.brody-0125.spring-test-isolation.gradle.plugin:VERSION` |
| PostgreSQL-only marker | PostgreSQL-only plugin ID resolution | `io.github.brody-0125.spring-test-isolation-postgresql:io.github.brody-0125.spring-test-isolation-postgresql.gradle.plugin:VERSION` |
| Descriptor | Shared worker descriptor library | `io.github.brody-0125:spring-test-isolation-descriptor:VERSION` |
| Maven plugin | Surefire fork wiring | `io.github.brody-0125:spring-test-isolation-maven-plugin:VERSION` |

Version is defined in [gradle.properties](gradle.properties).

## Consumer setup (after Central publish)

`settings.gradle`:

```groovy
pluginManagement {
    repositories { mavenCentral() }
}
```

`build.gradle`:

```groovy
plugins {
    id 'java'
    id 'io.github.brody-0125.spring-test-isolation' version '2.0.0'
}
repositories { mavenCentral() }
dependencies {
    // Required only when importing runtime APIs.
    testImplementation 'io.github.brody-0125:spring-test-isolation-runtime:2.0.0'
    // …
}
```

## Local development

```powershell
./gradlew :descriptor:publishToMavenLocal :runtime:publishToMavenLocal :maven-plugin:publishToMavenLocal
./gradlew -p plugin publishToMavenLocal
```

Put `mavenLocal()` before `mavenCentral()` in the consumer's plugin and dependency repositories.
The runtime depends on the descriptor at the same version.

## One-time publisher setup

1. Register at [central.sonatype.com](https://central.sonatype.com/) and verify namespace `io.github.brody-0125`.
2. Create an OpenPGP key and publish the public key to a keyserver.
3. Add repository **Secrets** (Settings → Secrets and variables → Actions):

   | Secret | Value |
   |--------|--------|
   | `MAVEN_CENTRAL_USERNAME` | Sonatype user token username |
   | `MAVEN_CENTRAL_PASSWORD` | Sonatype user token password |
   | `GPG_PRIVATE_KEY` | Armored OpenPGP private key (full `BEGIN … END` block) |
   | `GPG_PASSPHRASE` | Private key passphrase |

## Publish a release

Pushing an annotated version tag triggers [.github/workflows/publish-maven-central.yml](.github/workflows/publish-maven-central.yml). The workflow strips the `v` prefix and passes `-Pversion=…` to Gradle (for example tag `v2.0.0` → version `2.0.0`).

```powershell
git tag -a v2.0.0 -m "Release 2.0.0"
git push origin v2.0.0
```

Signing uses in-memory key properties (`signingInMemoryKey` / `signingInMemoryKeyPassword`) from those secrets. For ad-hoc local publishes, set the same properties via `ORG_GRADLE_PROJECT_*` environment variables or `~/.gradle/gradle.properties` — never commit credentials.

Gradle uses the [Vanniktech Maven Publish](https://github.com/vanniktech/gradle-maven-publish-plugin) plugin. The `java-gradle-plugin` setup publishes the plugin implementation and both Gradle marker publications to Central. The tag workflow also publishes the descriptor, runtime and Maven plugin.

## Release order

See [RELEASING.md](RELEASING.md): merge → verify → tag → **publish to Maven Central** → GitHub Release.
