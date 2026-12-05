# Getting started

## Prerequisites

Use Maven 3.9.9 or later on Java 17 or later, and a full local JDK 17 or later
containing `jdeps`, `jlink`, and `jmods`. Check `mvn -version` and
`java -version`. The JDK used to generate the runtime must match the target
operating system, architecture and C library/ABI; see
[how it works](how-it-works.md).

The current coordinates are
`org.openjproxy:slim-jre-maven-plugin:0.1.0-SNAPSHOT`. A snapshot is not
necessarily published. To use the current source locally, run `mvn install` in
this repository, then use the same local Maven repository for the application.
This builds and installs the plugin; it does not publish a release.

## Build both container images

Add the plugin to the application project's `pom.xml`:

```xml
<build>
  <plugins>
    <plugin>
      <groupId>org.openjproxy</groupId>
      <artifactId>slim-jre-maven-plugin</artifactId>
      <version>0.1.0-SNAPSHOT</version>
      <configuration>
        <fromImage>alpine:3.21</fromImage>
      </configuration>
    </plugin>
  </plugins>
</build>
```

For an executable JAR, package the application and create both images in one
Maven invocation:

```sh
mvn package slim-jre:dockerBuild
```

There is no separate runtime-generation command or Dockerfile. The plugin
generates the slim runtime, generates a full runtime from the same JDK's
complete module set, then builds the two images. Container goals currently
require Linux and a matching Linux JDK; Docker must be running for `dockerBuild`.
The original application JAR is not renamed or minimized.

Both variants are enabled by default. Select them with `buildSlim`/`buildFull`,
override names with `slimImage`/`fullImage`, and add aliases with
`slimTags`/`fullTags`; see [image naming](docker.md#choose-names-tags-and-variants).

`fromImage` is required: choose a base matching your selected JDK. The example
uses Alpine 3.21 and requires a musl JDK with `jdeps`, `jlink`, and `jmods` in a
compatible build environment. If bare Alpine lacks native dependencies,
select a prepared Alpine-based image with those libraries installed.
Do not use a glibc JDK with Alpine; see
[base-image selection](docker.md#runtime-and-platform-compatibility).

To run this automatically during `mvn package`, add an execution to the plugin:

```xml
<executions>
  <execution>
    <id>container-images</id>
    <phase>package</phase>
    <goals>
      <goal>dockerBuild</goal>
    </goals>
  </execution>
</executions>
```

Declare it after any plugin that repackages the application, such as Spring
Boot or Shade, so image generation sees the final artifact. Merely declaring a
Maven plugin does not bind its goals. Do not bind a registry-publishing goal
unless publishing on every build is intended.

Use `build` to publish both images to a registry, or `buildTar` to write two
image archives without a Docker daemon. Base-image pulls still need network
access. See [container usage](docker.md) for destinations, tags, credentials,
and launch configuration.

## Runtime-only goals

The former `build` behavior is available as `runtime`. These goals do not
assemble or publish containers:

```sh
mvn package slim-jre:analyse
mvn package slim-jre:runtime
mvn slim-jre:validate
```

For the plugin's own parameter descriptions, run:

```sh
mvn org.openjproxy:slim-jre-maven-plugin:0.1.0-SNAPSHOT:help -Ddetail=true
```

By default, the slim runtime is placed in `target/slim-jre`, and analysis
reports are written to `target/slim-jre-report.txt` and
`target/slim-jre-report.json`. The validation goal checks the runtime, not the
application, unless application execution is explicitly enabled. Examine the
reports and test your application with that runtime; neither a successful build
nor a launcher check proves application correctness. For available options,
see [configuration](configuration.md).
