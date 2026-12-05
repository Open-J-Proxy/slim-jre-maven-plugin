# Docker and container images

## One invocation, two images

First [install and configure the plugin](getting-started.md), package an
executable JAR (or configure `mainClass`), and start Docker. Container goals
require Linux and a full local JDK with `jdeps`, `jlink` and `jmods`, matching
the base's CPU architecture and libc/ABI. Explicitly select `fromImage`;
Alpine requires a musl JDK and all required native libraries, not a glibc JDK.
See [base selection](#runtime-and-platform-compatibility) before building.

Then run:

```sh
mvn package slim-jre:dockerBuild
```

For a project with artifact ID `my-app` and version `1.0`, this loads
`my-app:1.0-slim` and `my-app:1.0-full` into the local Docker daemon. Both
images have an application entrypoint:

```sh
docker run --rm my-app:1.0-slim
docker run --rm my-app:1.0-full
```

No separate `analyse` or `runtime` invocation is required. To make
`mvn package` alone generate both images, configure the execution shown in
[getting started](getting-started.md).

## Choose names, tags and variants

By default both variants are enabled. Override their exact references with
`slimImage` and `fullImage`; no suffix is added to these explicit names.
Use `slimTags` and `fullTags` for additional bare tags in the respective
repository. Those tags point to the same image, not separately generated copies.

The Alpine snippet below requires the compatible musl JDK with tools and
`jmods` described above, plus every native library required by that JDK and
application in the base. Use a prepared Alpine-based image when necessary.

```xml
<configuration>
  <fromImage>alpine:3.21</fromImage>
  <buildSlim>true</buildSlim>
  <buildFull>false</buildFull>
  <slimImage>registry.example.com/team/app:1.0</slimImage>
  <slimTags><tag>1.0-slim</tag><tag>latest</tag></slimTags>
</configuration>
```

For example, `-Dslimjre.buildFull=false` skips the full runtime and image.
Both switches default to `true`; disabling both is an error. Existing outputs
of disabled variants are not deleted. The options apply to Docker, registry
and tar goals; each enabled variant's tar archive contains all its tags.

## Registry and archive targets

Keep the same compatible JDK and explicit base configuration. Registry builds
need a destination and permission to publish; authenticate with Docker's
external configuration/credential helpers first. Registry and tar goals do not
need a Docker daemon, but base pulls still need network access.

```sh
mvn package slim-jre:build \
  -Dslimjre.to.image=registry.example.com/team/my-app:1.0

mvn package slim-jre:buildTar
```

The registry goal publishes
`registry.example.com/team/my-app:1.0-slim` and
`registry.example.com/team/my-app:1.0-full`. The suffix is appended to the
**tag**, not to the repository name or application JAR. A registry port is
preserved; digest-only destinations are not valid output tags. The registry
goal requires `toImage` or explicit names for every enabled variant to avoid
accidental publication. `slimImage` and `fullImage` override derived names.

The tar goal writes `target/slim-jre-images/slim.tar` and
`target/slim-jre-images/full.tar`, suitable for `docker load`:

```sh
docker load --input target/slim-jre-images/slim.tar
docker load --input target/slim-jre-images/full.tar
```

Registry and tar builds do not need a Docker daemon. Both may download base
layers, so daemonless does not mean network-free.

<details>
<summary>Which credential settings are used?</summary>

Registry credentials are read from Docker's external configuration and
credential helpers, for both base pulls and destination pushes. Authenticate
with your registry's normal tooling (for example `docker login`) before
publishing; do not put passwords in the POM. Maven `settings.xml` server
credentials and the Jib Maven plugin's `jib.*` credential properties are not
used by these goals.

</details>

## How do I configure application startup?

An executable JAR's manifest supplies `Main-Class`. For a normal JAR without
that entry, configure the fully qualified main class:

```xml
<configuration>
  <mainClass>com.example.Main</mainClass>
  <jvmFlags>
    <jvmFlag>-Xmx512m</jvmFlag>
  </jvmFlags>
  <args>
    <arg>--server.port=8080</arg>
  </args>
  <environment>
    <APP_PROFILE>production</APP_PROFILE>
  </environment>
</configuration>
```

JVM flags and application arguments are separate array entries, not shell
commands. Do not put credentials in any of these settings.

<details>
<summary>Ordinary JAR versus Spring Boot entrypoints</summary>

The application
JAR remains unchanged; dependencies are included under `/app/libs` for
classpath applications, and Spring Boot archives launch with `java -jar` and
retain their nested-loader layout. Do not override `mainClass` for Boot
archives: their manifest identifies the Boot launcher, not the application
class. Ordinary JARs launch with the manifest/configured main class and a
classpath containing `/app/app.jar` and `/app/libs/*`.

</details>

### How do I include externally loaded dependency JARs?

For applications that explicitly load an external directory, include those
JARs in analysis and packaging and point the application at their container
location. For example, an OJP project with drivers in `ojp-libs` can use:

```xml
<configuration>
  <additionalDependenciesDirectory>${project.basedir}/ojp-libs</additionalDependenciesDirectory>
  <jvmFlags>
    <jvmFlag>-Dojp.libs.path=/app/libs</jvmFlag>
  </jvmFlags>
</configuration>
```

Dependency filenames inside the container are made collision-resistant; do not
rely on their original basenames. File contents are unchanged. Only JARs are
included from `additionalDependenciesDirectory`, not arbitrary configuration
files or native libraries.

## OJP with a mounted driver directory

To keep OJP's run command short, bake its driver directory and writable log
paths into the image. This example selects `alpine:3.21`, matching the runtime
base in OJP's Dockerfile. Run the build in a compatible musl environment with
a musl JDK containing `jdeps`, `jlink`, and `jmods`. Use this plugin
configuration in the OJP server POM (after application packaging).

**Before using the snippet:** bare Alpine must supply every native library
required by that JDK and application. Prepare an Alpine 3.21-based base if
needed; the plugin cannot run `apk add`. The supplied OJP Dockerfile's
`eclipse-temurin:25-jdk-alpine` distribution is described as lacking `jmods`,
so it is not a drop-in plugin build JDK, even for slim-only builds. Select a
compatible musl JDK with `jmods`; never substitute glibc `jmods`.
This is configuration guidance, not a verified replacement of the entire OJP
Dockerfile.

Provide actual driver JARs in `ojp-libs` before building. The mount and JARs
must be readable by UID 65532. Do not set a conflicting `-Dojp.libs.path`:
it takes precedence over `OJP_LIBS_PATH`.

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

Build with `mvn package slim-jre:dockerBuild` (or `mvn package` when bound).
The same build creates these three references:

- `rrobetti/ojp:1.0.0`: slim image.
- `rrobetti/ojp:1.0.0-slim`: the **same** slim image, with the same image ID.
- `rrobetti/ojp:1.0.0-full`: full image.

No manual `docker tag` is needed. `build` publishes all three references;
`buildTar` writes slim's two tags into `slim.tar` and full's into `full.tar`.
OJP defaults to INFO without a log-level override:

```sh
docker run --rm --name benchmark-ojp --network host \
  -e OJP_SERVER_SLOWQUERYSEGREGATION_ENABLED=true \
  -e JAVA_TOOL_OPTIONS=-Dojp.server.logLevel=ERROR \
  -v "$(pwd)/ojp-libs:/opt/ojp/ojp-libs" \
  rrobetti/ojp:1.0.0
```

Run from the directory containing `ojp-libs`. Alternatively, use either
suffixed tag directly. To build only slim and its alias, set `buildFull` to
`false`; to build only full, set `buildSlim` to `false`.
The shown `JAVA_TOOL_OPTIONS` deliberately overrides INFO to ERROR without
changing the baked-in log paths. Omit that option to run at the default INFO.
The read-write driver mount works; adding `:ro` is preferable when drivers
do not need to be modified.

<details>
<summary>OJP Dockerfile differences, driver packaging and persistent data</summary>

The plugin does **not** execute the Dockerfile's
`eclipse-temurin:25-jdk-alpine` build stages or obtain Java from `fromImage`.
It uses `jdkHome`, a Maven toolchain, or Maven's JDK. The supplied Dockerfile
copies its JDK for full; this plugin links full from every module in `jmods`.
Changing `fromImage` does not turn a glibc build machine/JDK into musl.

Driver JARs are analyzed and packaged under `/app/libs`, while the configured
OJP external loader uses the mounted `/opt/ojp/ojp-libs`.
Logs and `jdbc:h2:~/test` data under `/tmp` are ephemeral. For persistence,
mount writable storage and configure the log paths and `user.home` (or an
explicit H2 data URL) accordingly. No root user or world-writable application
directory is needed. This example does not reproduce every setting in OJP's
Dockerfile; test actual database access and enabled integrations in both images.

</details>

## Runtime and platform compatibility

Both variants require an explicit `fromImage`, with a non-root container user
`65532:65532` by default. Select it in the POM or with
`-Dslimjre.from.image=your-compatible-base`; prefer a digest-pinned base for
reproducible builds. The plugin adds a runtime from the selected local JDK.
Selecting a base that already contains Java can retain an unwanted second
runtime in its lower layers.

```mermaid
flowchart LR
    JDK["Local JDK: OS + CPU + libc/ABI + jmods"] --> Runtime["Platform-specific linked Java"]
    Runtime --> Image["Compatible base + required native libraries"]
    Image --> Host["Matching deployment platform"]
```

Consider **Alpine** for a small musl-based image. You must generate the runtime
using a matching musl JDK on a compatible Linux environment, with `jdeps`,
`jlink`, and `jmods` available. Merely selecting Alpine does not convert a
glibc JDK into a musl JDK. Bare `alpine:3.21` may lack native dependencies:
prepare a base with those required by your JDK and application, for example:

```dockerfile
FROM alpine:3.21
RUN apk add --no-cache zlib libstdc++ ca-certificates
```

Build and name that base with your normal image tooling, then explicitly
select it via `fromImage` instead of bare `alpine:3.21` in the examples.
These packages are a starting point, not a guarantee
for every JDK or native application dependency; fonts/AWT may need more.
For a compatible glibc JDK instead, `gcr.io/distroless/java-base-debian12:nonroot`
supplies native Java dependencies including zlib, but no Java runtime.

Container builds currently require Linux and a Linux JDK. Match the CPU
architecture, libc and ABI of the JDK, base image and deployment host. Do not
copy a glibc runtime into an Alpine/musl image or assume that a newer JDK built
against a newer libc will run on Debian 12. Native application dependencies,
certificates, fonts and other OS resources may need a custom base. Selecting a
different base image does not cross-compile the runtime.

The full variant includes every module provided in that JDK's `jmods`; the
slim variant contains statically detected and explicitly added modules.
The full runtime is generated beside the slim runtime in
`target/slim-jre-full` by default, with separate `-full` reports. Both variants
use `/opt/java` inside the container.
Neither supplies missing third-party JARs. Test startup, database access,
TLS, metrics and enabled integrations in **both** final images. The default
launcher validation is not a container integration test, and static analysis
does not prove that the slim variant is complete.
