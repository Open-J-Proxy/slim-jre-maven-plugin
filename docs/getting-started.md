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

## Analyze and build an application runtime

Add the plugin to the application project's `pom.xml`:

```xml
<build>
  <plugins>
    <plugin>
      <groupId>org.openjproxy</groupId>
      <artifactId>slim-jre-maven-plugin</artifactId>
      <version>0.1.0-SNAPSHOT</version>
    </plugin>
  </plugins>
</build>
```

In the application project, package the JAR first, then invoke the goals:

```sh
mvn package
mvn org.openjproxy:slim-jre-maven-plugin:0.1.0-SNAPSHOT:analyse
mvn org.openjproxy:slim-jre-maven-plugin:0.1.0-SNAPSHOT:build
mvn org.openjproxy:slim-jre-maven-plugin:0.1.0-SNAPSHOT:validate
```

For the plugin's own parameter descriptions, run:

```sh
mvn org.openjproxy:slim-jre-maven-plugin:0.1.0-SNAPSHOT:help -Ddetail=true
```

By default, the generated runtime is placed in `target/slim-jre`, and analysis
reports are written to `target/slim-jre-report.txt` and
`target/slim-jre-report.json`. The validation goal checks the runtime, not the
application, unless application execution is explicitly enabled. Examine the
reports and test your application with that runtime; neither a successful build
nor a launcher check proves application correctness. For available options,
see [configuration](configuration.md).
