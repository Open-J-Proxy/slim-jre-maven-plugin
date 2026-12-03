# Docker and container images

## One invocation, two images

After adding the plugin to the application POM, run:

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

## Registry and archive targets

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
goal requires an explicit destination to avoid accidental publication.

The tar goal writes `target/slim-jre-images/slim.tar` and
`target/slim-jre-images/full.tar`, suitable for `docker load`:

```sh
docker load --input target/slim-jre-images/slim.tar
docker load --input target/slim-jre-images/full.tar
```

Registry and tar builds do not need a Docker daemon. Both may download base
layers, so daemonless does not mean network-free.

Registry credentials are read from Docker's external configuration and
credential helpers, for both base pulls and destination pushes. Authenticate
with your registry's normal tooling (for example `docker login`) before
publishing; do not put passwords in the POM. Maven `settings.xml` server
credentials and the Jib Maven plugin's `jib.*` credential properties are not
used by these goals.

## Application launch configuration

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
commands. Do not put credentials in any of these settings. The application
JAR remains unchanged; dependencies are included under `/app/libs` for
classpath applications, and Spring Boot archives launch with `java -jar` and
retain their nested-loader layout. Do not override `mainClass` for Boot
archives: their manifest identifies the Boot launcher, not the application
class. Ordinary JARs launch with the manifest/configured main class and a
classpath containing `/app/app.jar` and `/app/libs/*`.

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

## Runtime and platform compatibility

Both variants use `gcr.io/distroless/java-base-debian12:nonroot` by default, with a
non-root container user `65532:65532`. Despite its name, this base supplies
Java's native-library dependencies (including zlib), not a Java runtime:
the plugin adds a runtime from the selected local JDK. Override it
with `-Dslimjre.from.image=your-compatible-base`; prefer a digest-pinned base
for reproducible builds. Selecting a base that already contains Java can
retain an unwanted second runtime in its lower layers.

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
