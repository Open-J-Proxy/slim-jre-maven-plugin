# Getting started

## What do I need before building?

- Maven 3.9.9+ running on Java 17+.
- A full local JDK 17+ containing `jdeps`, `jlink` and `jmods`.
- For containers, Linux and a compatible JDK/base/deployment platform.

Check `mvn -version`; see [base selection](docker.md#runtime-and-platform-compatibility).
Use a released version from Maven Central (`0.0.5` shown).

## How do I build both container images?

Choose a Linux base compatible with the selected JDK's architecture, libc and
native dependencies. For Alpine or another musl base, use a matching musl JDK.
Replace the example base reference with the one you selected, then start Docker:

```xml
<build>
  <plugins>
    <plugin>
      <groupId>org.openjproxy</groupId>
      <artifactId>slim-jre-maven-plugin</artifactId>
      <version>0.0.5</version>
      <configuration>
        <fromImage>your-compatible-linux-base:tag</fromImage>
      </configuration>
    </plugin>
  </plugins>
</build>
```

```sh
mvn package slim-jre:dockerBuild
```

Both images are built by default: a custom slim JRE and a full copy of the
selected JDK. Application JARs remain unchanged. See
[naming and variants](docker.md#names-variants-and-aliases), then
[build locally or publish](docker.md#build-locally-or-publish).

## How do I make image generation part of packaging?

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

Declare it after Boot or Shade repackaging. Plugin declaration alone does not
bind a goal. Only bind registry publication if every build should publish.
For registry or daemonless tar builds, see [container targets](jib.md).

## What if I only need a runtime or analysis report?

These goals do not assemble or publish containers:

```sh
mvn package slim-jre:analyse
mvn package slim-jre:runtime
mvn slim-jre:validate
```

Defaults: `target/slim-jre`, `target/slim-jre-report.txt` and
`target/slim-jre-report.json`. Validation checks the launcher/modules, not
application correctness; see [configuration](configuration.md).

For parameter help:

```sh
mvn org.openjproxy:slim-jre-maven-plugin:0.0.5:help -Ddetail=true
```
