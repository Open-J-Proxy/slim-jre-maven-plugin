# Getting started

## What do I need before building?

- Maven 3.9.9+ running on Java 17+.
- A full local JDK 17+ containing `jdeps`, `jlink` and `jmods`.
- For containers, Linux and a compatible JDK/base/deployment platform.

Check `mvn -version`; see [base selection](docker.md#runtime-and-platform-compatibility).
Use a released version from Maven Central (`0.1.0` shown).

## How do I build both container images?

The Alpine example requires a musl JDK and all necessary native libraries in
the base, not a glibc JDK. Start Docker and add this to the application's POM:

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
    </plugin>
  </plugins>
</build>
```

```sh
mvn package slim-jre:dockerBuild
```

Both images are built by default: a custom slim JRE and a full JRE linked from
the selected JDK's entire module set. Application JARs remain unchanged.
See [naming and variants](docker.md#choose-names-tags-and-variants), then
[run both images](docker.md#one-invocation-two-images).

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
mvn org.openjproxy:slim-jre-maven-plugin:0.1.0:help -Ddetail=true
```
