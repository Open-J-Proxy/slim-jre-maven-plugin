# Slim JRE Maven Plugin

Build two container images in one Maven invocation:

- **Slim:** a custom slim JRE with detected and explicitly added JDK modules.
- **Full:** a full JRE linked from **all modules in the selected JDK's `jmods`**,
  not a copied JDK installation.

Both use `jdeps`, `jlink` and Jib Core; no Dockerfile is required.
Application JARs stay unchanged. Both variants are enabled by default.

```mermaid
flowchart LR
    App["Application"] --> Plugin["Plugin"]
    Plugin --> Slim["App + slim JRE"]
    Plugin --> Full["App + full JRE"]
```

Test both images: static analysis and launcher checks do not prove application
correctness. See [limitations](docs/troubleshooting.md#runtime-builds-but-the-application-fails).

## How do I build my first images?

Use a released version from Maven Central (`0.1.0` shown).

Prerequisites for this Alpine example:

- Maven 3.9.9+ running on Java 17+.
- A packaged executable application JAR.
- Linux with an **Alpine-compatible (musl) full JDK 17+** containing `jdeps`,
  `jlink` and `jmods`.
- The JDK and base image must use the same CPU architecture.
- Alpine needs the JDK's and application's native libraries; see
  [base preparation](docs/docker.md#runtime-and-platform-compatibility).
- A running Docker daemon for `dockerBuild`.

Add this plugin inside the application POM's `<build><plugins>`:

```xml
<plugin>
  <groupId>org.openjproxy</groupId>
  <artifactId>slim-jre-maven-plugin</artifactId>
  <version>0.1.0</version>
  <configuration>
    <fromImage>alpine:3.21</fromImage>
  </configuration>
  <executions>
    <execution>
      <phase>package</phase>
      <goals><goal>dockerBuild</goal></goals>
    </execution>
  </executions>
</plugin>
```

```sh
mvn package
```

This loads `<artifactId>:<version>-slim` and `-full`. Put this execution after
Boot or Shade repackaging. Without the execution, use
`mvn package slim-jre:dockerBuild`.

## What should I read next?

| Your question | Guide |
| --- | --- |
| How do I set up packaging or generate just a runtime? | [Getting started](docs/getting-started.md) |
| How do I run, name or publish images (including OJP)? | [Docker](docs/docker.md) |
| Can I build without Docker, and how does this differ from Jib? | [Jib-style goals](docs/jib.md) |
| How do I package and test a Boot application? | [Spring Boot](docs/spring-boot.md) |
| Why did analysis, startup or publication fail? | [Troubleshooting](docs/troubleshooting.md) |
| What does each option do? | [Configuration reference](docs/configuration.md) |
| How do analysis, caching and measurement work? | [Architecture](docs/architecture.md) |
| How do I contribute, report a vulnerability or release? | [Contributing](CONTRIBUTING.md), [security](SECURITY.md), [releasing](docs/releasing.md) |
| What changed? | [Changelog](CHANGELOG.md) |

**Migrating:** `build` now publishes container images; use `runtime` for the
old runtime-directory-only behavior.

Licensed under the [Apache License 2.0](LICENSE).
