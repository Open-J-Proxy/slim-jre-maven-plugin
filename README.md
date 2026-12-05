# Slim JRE Maven Plugin

Build two container images in one Maven invocation:

- **Slim:** a custom slim JRE with detected and explicitly added JDK modules.
- **Full:** a complete JRE with **every module available in the selected JDK**,
  including modules the application does not use. No modules are trimmed.

`jlink` creates both JREs from the JDK's `jmods` (module files); full can also
include tool modules. Jib Core packages each JRE with your unchanged application
and chosen base image. No Dockerfile is required; both variants default to enabled.

```mermaid
flowchart LR
    App["Application"] --> Scan["jdeps: detect modules"]
    Scan --> Link["jlink"]
    Modules["JDK jmods"] --> Link
    Link --> Runtimes["Slim / full JREs"]
    Runtimes --> Jib["Jib Core: assemble images"]
    App --> Jib
    Jib --> Images["Slim / full images"]
```

Slim links detected and configured modules; full links all available modules.
Jib Core adds the base image and handles Docker, registry or tar delivery;
see [Jib's role](docs/jib.md#why-and-when-is-jib-core-used).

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

**musl** is a small C standard library used by Alpine to keep its OS lightweight.
Java's native code depends on that library: use a musl-built JDK for Alpine.
A JRE built for glibc (common on other Linux distributions) may not start there.

Add this to the application project's `pom.xml` (merge into existing
`<build><plugins>` if present):

```xml
<build>
  <plugins>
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
  </plugins>
</build>
```

- `fromImage` selects the required OS base; Java comes from your local JDK.
- The execution binds `dockerBuild` to Maven's `package` phase, so packaging
  also creates both images in local Docker. Plugin declaration alone does not bind it.
- For [image names, aliases and variant switches](docs/docker.md#choose-names-tags-and-variants)
  or other settings, see the [configuration reference](docs/configuration.md).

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
