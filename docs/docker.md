# Container images

## Build locally or publish

Package the application, select a compatible Linux base image, and build
locally for testing:

```sh
mvn package slim-jre:dockerBuild
docker run --rm example/service:1.0-slim --help
docker run --rm example/service:1.0-full --help
```

`dockerBuild` loads the images into the local Docker daemon and never publishes
them. `buildTar` writes image archives that can be inspected or loaded later.
Only `build` pushes to a registry; use it after testing.

## Names, variants, and aliases

Both variants are enabled by default. `toImage` is a template whose tag receives
`-slim` and `-full`. `slimImage` and `fullImage` override the exact primary
reference; `slimTags` and `fullTags` add aliases in that same repository.
Aliases point at the same image and do not create another runtime.

```xml
<configuration>
  <fromImage>registry.example/team/compatible-base:tag</fromImage>
  <toImage>registry.example/team/service:1.0</toImage>
  <buildSlim>true</buildSlim>
  <buildFull>true</buildFull>
  <slimTags><tag>stable</tag></slimTags>
</configuration>
```

Names must be tagged references; digest-only destinations, invalid tags, and
overlapping aliases are rejected before outputs are written. Local builds
default to `${project.artifactId}:${project.version}`. Registry builds require
`toImage` or an explicit name for every enabled variant. At least one variant
must be enabled. Disabled variants are left untouched.

## Application launch and dependencies

The application JAR defaults to `/app/app.jar`, and the working directory to
`/app`. The `auto` launcher uses `java -jar` for Spring Boot executable
archives, and a classpath launcher for other JARs. Set `launcher` to `jar` for
an executable JAR with a manifest `Main-Class`, or `classpath` for a thin JAR.
`mainClass` overrides manifest discovery in classpath mode. A custom JAR path
is used consistently by the launcher.

JVM options and application arguments are separate lists. Each list item is
one argument; values are never shell-split. Container environment variables
are baked into the image; `docker run -e NAME=value` overrides them at runtime.

```xml
<configuration>
  <applicationJarPath>/opt/service/service.jar</applicationJarPath>
  <workingDirectory>/opt/service</workingDirectory>
  <launcher>jar</launcher>
  <jvmFlags><jvmFlag>-Xmx512m</jvmFlag></jvmFlags>
  <args><arg>--config</arg><arg>/etc/service/settings.yml</arg></args>
  <environment><APP_PROFILE>production</APP_PROFILE></environment>
</configuration>
```

Dependency analysis and image packaging are independent. Project runtime
dependencies and `additionalDependenciesDirectory` are analyzed; project
dependencies are not copied into images by default. Enable
`packageDependencies` only when those Maven dependencies are external to the
application JAR. Alternatively, configure `externalDependencies` or
`externalDependenciesDirectory` to package selected external JARs without
changing the analysis inputs. Packaged JARs are placed beside the application
JAR under `libs/` and are available to classpath launchers. `java -jar` uses the
JAR's manifest/classloader and does not add `libs/` to its classpath.

For a self-contained executable JAR, leave `packageDependencies` disabled and
use `launcher=jar`; this avoids copying bundled dependencies a second time.
Native libraries, configuration files, and non-JAR resources should be added
with `files`, not treated as dependencies.

## Additional files and runtime mounts

Each configured file is copied to its exact destination. A directory is copied
to the destination directory with its names and nested structure preserved.
Permissions are octal modes; ownership is a user or `user:group` value.

```xml
<configuration>
  <files>
    <file>
      <source>${project.basedir}/container-config</source>
      <destination>/etc/service</destination>
      <filePermissions>640</filePermissions>
      <directoryPermissions>750</directoryPermissions>
      <ownership>10001:10001</ownership>
    </file>
  </files>
  <mounts>
    <mount>/var/lib/service</mount>
  </mounts>
  <user>10001:10001</user>
</configuration>
```

`mounts` create empty image directories intended for runtime mounts. A bind
mount replaces the directory's image contents and does not add host files to
the image classpath:

```sh
docker run --rm -v "$(pwd)/service-data:/var/lib/service" \
  example/service:1.0-slim
```

Image paths must be normalized absolute Unix paths. Symlink sources, unsafe
paths, duplicate destinations, paths under `/opt/java`, and file/mount
collisions are rejected. A mount cannot cover the application JAR or packaged
dependency directory. Writable application directories can be configured with
`applicationDirectoryPermissions` and `applicationDirectoryOwnership`; set
these alongside `user` so the non-root process can write there. The plugin
sets metadata only on the application's exact directory and its packaged
directory targets; existing base-image ancestor directories such as `/opt`
and `/opt/java` are not overwritten when an application is placed beneath
`/opt/`.

## Runtime variants and platform requirements

The slim variant is linked with `jlink` from the selected JDK's `jmods`.
The full variant copies the selected full JDK, retaining its command-line
tools, all modules, native libraries, and in-tree runtime paths.
The full image omits `jmods` by default; set `omitJmodsFromFull=false` to retain
them for in-container `jlink` or `jmod` work. The source JDK is unchanged.
Internal symlinks are materialized at their image paths so they work without referring
to host paths. Distro links to optional external documentation or a missing
`src.zip` are omitted; external file links are copied as files, while other
external links fail safely.

Container builds require a Linux JDK and a `fromImage` with a matching CPU
architecture and compatible libc/native libraries. Run Maven on Linux; on
macOS or Windows, use a Linux build environment. The selected JDK must
contain `java`, `jdeps`, `jlink`, and `jmods`; the JDK and `jmods` must come
from the same distribution, version, architecture, and libc family. A JDK
without `jmods` fails with an actionable error. The plugin does not cross
compile, mix JDKs, install OS packages, or silently change the base image.
Use a musl-built JDK for musl bases such as Alpine; use a glibc-built JDK for
glibc bases. The plugin validates the local JDK architecture and asks Jib to
build for that platform; the base image must provide that platform as well.

The base image supplies OS libraries, not Java; a Java-bearing base may retain
its own Java files. libc compatibility and application native dependencies
cannot be proven from image metadata alone. Even matching glibc families can
have incompatible symbol-version requirements on an older base. Run both
variants against the real base and test TLS, native code, storage, and
application integrations.
Pin production base references by digest when reproducibility is required.

## Migration from the previous configuration

- `additionalDependenciesDirectory` remains an analysis input. To copy JARs
  from a directory, use `externalDependenciesDirectory`.
- `packageDependencies` now defaults to `false`; enable it for thin JARs that
  need Maven runtime dependencies in the image. Self-contained JARs need no
  compatibility switch.
- The default application path and working directory remain `/app/app.jar`
  and `/app`. Choose `launcher=jar` for executable non-Boot JARs; `auto`
  continues to recognize Boot executable archives.
- The `full` image is now a full JDK rather than a `jlink`-generated runtime.
  It adds JDK tools and the rest of the selected JDK, but now omits `jmods` by
  default. Set `omitJmodsFromFull=false` to retain the module archives as before
  for in-container `jlink` or `jmod` work.
- `dockerBuild` remains the local test target; it does not push. Use `build`
  only when registry publication is intended.
