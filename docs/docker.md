# Docker and container images

## One invocation, two images

[Configure the plugin](getting-started.md), package an executable JAR (or set
`mainClass`), choose a [compatible base/JDK](#runtime-and-platform-compatibility)
and start Docker:

```sh
mvn package slim-jre:dockerBuild
docker run --rm my-app:1.0-slim
docker run --rm my-app:1.0-full
```

For artifact ID `my-app`, version `1.0`, both images include the application
entrypoint. No separate runtime generation is needed. Test both with real settings.

## Choose names, tags and variants

Both variants default to enabled. `slimImage`/`fullImage` override exact names
without adding a suffix; `slimTags`/`fullTags` add bare tags in that variant's
repository, pointing to the same image.

This example requires an Alpine-compatible musl JDK and native dependencies:

```xml
<configuration>
  <fromImage>alpine:3.21</fromImage>
  <buildSlim>true</buildSlim>
  <buildFull>false</buildFull>
  <slimImage>registry.example.com/team/app:1.0</slimImage>
  <slimTags><tag>1.0-slim</tag><tag>latest</tag></slimTags>
</configuration>
```

At least one variant must be enabled. `-Dslimjre.buildFull=false` skips full;
disabled outputs are left untouched. These settings apply to all container goals.

## Registry and archive targets

```sh
mvn package slim-jre:build \
  -Dslimjre.to.image=registry.example.com/team/my-app:1.0
mvn package slim-jre:buildTar
docker load --input target/slim-jre-images/slim.tar
docker load --input target/slim-jre-images/full.tar
```

The registry example publishes `registry.example.com/team/my-app:1.0-slim` and
`:1.0-full`. Suffixes modify the tag, not the repository or JAR; registry ports
are preserved. Registry builds require `toImage` or exact names for every
enabled variant. Digest-only destinations are invalid.

Tar builds write one archive per enabled variant, including aliases.
Registry/tar goals need no Docker daemon, but base pulls still require network
access. Publication is not atomic; check registry state after partial failure.

Authenticate using external Docker configuration/credential helpers, for base
pulls and pushes. Do not put passwords in the POM. Maven `settings.xml` server
credentials and `jib.*` credential properties are not used.

## How do I configure application startup?

Ordinary JARs use manifest `Main-Class` or an explicit class, launching with
`/app/app.jar` and `/app/libs/*` on the classpath. Boot archives retain their
manifest launcher and run with `java -jar`; do not override `mainClass` for Boot.

```xml
<configuration>
  <mainClass>com.example.Main</mainClass>
  <jvmFlags><jvmFlag>-Xmx512m</jvmFlag></jvmFlags>
  <args><arg>--server.port=8080</arg></args>
  <environment><APP_PROFILE>production</APP_PROFILE></environment>
</configuration>
```

Flags and arguments are separate array entries, not shell commands. Never embed
credentials in these settings.

### How do I include externally loaded dependency JARs?

Include external JARs in analysis/packaging and configure their container location:

```xml
<configuration>
  <additionalDependenciesDirectory>${project.basedir}/ojp-libs</additionalDependenciesDirectory>
  <jvmFlags><jvmFlag>-Dojp.libs.path=/app/libs</jvmFlag></jvmFlags>
</configuration>
```

Only JARs are included, not native libraries or configuration files. Contents
are unchanged; container filenames are collision-resistant, so do not depend
on original basenames.

## OJP with a mounted driver directory

Use this configuration after OJP packaging. Alpine 3.21 is a musl suggestion,
**not a tested compatibility claim**: select a musl JDK with `jdeps`, `jlink`
and `jmods`, and supply all native dependencies in the base. The plugin does
not execute OJP's Dockerfile or install OS packages. Its referenced
`eclipse-temurin:25-jdk-alpine` build JDK was reported to lack `jmods`; verify
your chosen distribution and never substitute glibc `jmods`.

Provide actual drivers in `ojp-libs`, readable by UID 65532. Do not set a
conflicting `-Dojp.libs.path`, which overrides `OJP_LIBS_PATH`.

```xml
<configuration>
  <fromImage>alpine:3.21</fromImage>
  <toImage>rrobetti/ojp:1.0.0</toImage>
  <buildSlim>true</buildSlim>
  <buildFull>true</buildFull>
  <slimImage>rrobetti/ojp:1.0.0</slimImage>
  <slimTags><tag>1.0.0-slim</tag></slimTags>
  <fullImage>rrobetti/ojp:1.0.0-full</fullImage>
  <additionalDependenciesDirectory>${project.basedir}/ojp-libs</additionalDependenciesDirectory>
  <jvmFlags>
    <jvmFlag>-Dojp.server.log.file=/tmp/ojp-logs/ojp-server.log</jvmFlag>
    <jvmFlag>-Dojp.server.log.fileNamePattern=/tmp/ojp-logs/ojp-server.%d{yyyy-MM-dd}.log</jvmFlag>
    <jvmFlag>-Duser.home=/tmp</jvmFlag>
  </jvmFlags>
  <environment>
    <OJP_LIBS_PATH>/opt/ojp/ojp-libs</OJP_LIBS_PATH>
    <JDK_JAVA_OPTIONS>-XX:+UseG1GC -Duser.timezone=UTC</JDK_JAVA_OPTIONS>
  </environment>
</configuration>
```

`mvn package slim-jre:dockerBuild` creates three references without manual tagging:

- `rrobetti/ojp:1.0.0`: slim.
- `rrobetti/ojp:1.0.0-slim`: the same slim image ID.
- `rrobetti/ojp:1.0.0-full`: full.

`build` publishes all three; `buildTar` includes both slim tags in `slim.tar`
and full's tag in `full.tar`. Use `buildSlim`/`buildFull` to skip a variant.

```sh
docker run --rm --name benchmark-ojp --network host \
  -e OJP_SERVER_SLOWQUERYSEGREGATION_ENABLED=true \
  -e JAVA_TOOL_OPTIONS=-Dojp.server.logLevel=ERROR \
  -v "$(pwd)/ojp-libs:/opt/ojp/ojp-libs" \
  rrobetti/ojp:1.0.0
```

Run beside `ojp-libs`; add `:ro` if drivers need no writes. Omit
`JAVA_TOOL_OPTIONS` for default INFO logging; ERROR preserves baked-in log paths.
Drivers are analyzed/packaged under `/app/libs`, but this OJP loader uses the mount.

Logs and `jdbc:h2:~/test` data under `/tmp` are ephemeral. For persistence,
mount writable storage and adjust log paths and `user.home` or the H2 URL.
No root user or world-writable application directory is needed.
This does not reproduce the entire OJP Dockerfile: test database access and
enabled integrations in both images.

## Runtime and platform compatibility

- `fromImage` is required, with no default. Prefer digest pinning.
- Container builds require Linux and a matching Linux JDK/CPU architecture.
  Platform/tool/`jmods` errors identify the missing or incompatible component;
  select a suitable full JDK via `jdkHome` or a Maven toolchain.
- The plugin **warns that base libc/native-library compatibility is unverified**.
  It does not inspect the base or automatically detect musl. Changing the base
  does not cross-compile the runtime.
- Alpine 3.21 requires a musl JDK containing `jdeps`, `jlink` and `jmods`.
  Bare Alpine may lack native dependencies; prepare a base when needed.
- Earlier Linux amd64 native-library startup probes used Temurin 17/21 with
  `gcr.io/distroless/java-base-debian12:nonroot`. These were not comprehensive
  OJP tests; other JDK builds or native dependencies may still prevent startup.

A starting point for a prepared musl base is:

```dockerfile
FROM alpine:3.21
RUN apk add --no-cache zlib libstdc++ ca-certificates
```

Build it with normal image tooling and select its name via `fromImage`.
These packages are not exhaustive: fonts/AWT and application native libraries
may need more. The plugin cannot run `apk add`.

The base supplies OS resources, not the runtime; a Java-bearing base retains
its extra Java layers. Both linked JREs use `/opt/java`, with default user
`65532:65532`. Full output defaults to `target/slim-jre-full` and separate
`-full` reports. Neither variant supplies missing third-party JARs.
Test startup, TLS, database access and integrations in both final images.
