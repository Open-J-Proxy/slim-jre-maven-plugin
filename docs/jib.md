# Jib

This is an illustrative configuration fragment, not a tested integration or
a complete plugin declaration. Generate the runtime and application artifact
before invoking Jib. Select a compatible `from.image`, configure the target
image and Jib version separately, and ensure the runtime and JAR exist. The
fragment assumes an executable, self-contained JAR at
`target/${project.build.finalName}.jar`.

The runtime's operating system, CPU architecture and C library/ABI must match
the image. In particular, a glibc runtime is not generally suitable for
Alpine/musl. Native application dependencies and system resources must also be
compatible. Test the final image with the actual application.

```xml
<configuration>
  <extraDirectories>
    <paths>
      <path>
        <from>${project.build.directory}/slim-jre</from>
        <into>/opt/slim-jre</into>
      </path>
      <path>
        <from>${project.build.directory}</from>
        <into>/app</into>
        <includes>${project.build.finalName}.jar</includes>
      </path>
    </paths>
    <permissions>
      <permission>
        <file>/opt/slim-jre/bin/*</file>
        <mode>755</mode>
      </permission>
      <permission>
        <file>/opt/slim-jre/lib/jspawnhelper</file>
        <mode>755</mode>
      </permission>
    </permissions>
  </extraDirectories>
  <container>
    <entrypoint>
      <arg>/opt/slim-jre/bin/java</arg>
      <arg>-jar</arg>
      <arg>/app/${project.build.finalName}.jar</arg>
    </entrypoint>
  </container>
</configuration>
```

Review the runtime for other files that need executable permissions or special
handling and verify that the final image preserves the required files and
links. An explicit Jib entrypoint replaces its generated entrypoint; adjust it
for your application and JVM arguments. See the
[Jib Maven plugin documentation](https://github.com/GoogleContainerTools/jib/blob/master/jib-maven-plugin/README.md)
for `extraDirectories`, permissions, and entrypoint semantics.
