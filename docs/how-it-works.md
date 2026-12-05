# How it works and limitations

## Understand it in layers

Start with layer 1. Continue only when you want to know more: each layer answers
a different question, rather than putting every detail into one large diagram.

### Layer 1: What do I get?

**Your application stays the same; the Java runtime around it changes.**

```mermaid
flowchart LR
    App["Your packaged Java application"] --> Plugin["Slim JRE Maven plugin"]
    Config["Your choices: base image and JDK"] --> Plugin
    Plugin --> Slim["Slim image: selected Java modules"]
    Plugin --> Full["Full image: all modules from that JDK"]
```

Think of the runtime as a toolbox. Slim packs the tools the analysis identifies
plus those you explicitly request; full packs every module supplied by the
selected JDK. Neither removes application classes or third-party JARs.
Both variants are enabled by default, but you can turn either off.

One Maven invocation can package the application and create the images:
`mvn package slim-jre:dockerBuild`. With a lifecycle execution configured,
`mvn package` is enough. See [getting started](getting-started.md).

### Layer 2: How is each runtime chosen?

**The JDK supplies Java; the base image supplies the operating-system foundation.**
The plugin does not take its Java runtime from the base image.

```mermaid
flowchart TD
    App["Application and dependency JARs"] --> Scan["jdeps: inspect class references"]
    Scan --> Select["Detected modules plus your additions"]
    Select --> Slim["jlink: assemble slim runtime"]
    JDK["Selected local JDK with tools and jmods"] --> Scan
    JDK --> Slim
    JDK --> All["Every module supplied in jmods"]
    All --> Full["jlink: assemble full runtime"]
    Slim --> Images["Jib Core: runtime plus application plus base"]
    Full --> Images
    App --> Images
    Base["Explicitly chosen compatible base image"] --> Images
```

- `jdeps` reads compiled class references; it does not run your application.
- `additionalModules` adds modules that static analysis might miss.
  `excludedModules` rejects unwanted modules in the slim runtime.
- `jlink` assembles Java runtimes from the selected JDK's `jmods`.
  Full is an all-module linked runtime, not a copy of the JDK installation.
- Jib Core assembles container layers directly. No Dockerfile is generated.
  Both variants use the same application and configured base.

Disabled branches are skipped. Java and native libraries must match the base's
OS, CPU architecture, and C library; selecting Alpine does not convert a glibc
JDK to musl. See [platform compatibility](docker.md#runtime-and-platform-compatibility).

### Layer 3: What happens during a container build?

**Check inputs first, prepare each enabled runtime safely, then deliver the images.**

```mermaid
flowchart TD
    Goal["Maven container goal"] --> Check["Check names, aliases, launch settings, platform and paths"]
    Check --> Inputs["Prepare application and analysis inputs"]
    Inputs --> Runtime["For each enabled variant: generate or reuse runtime"]
    Runtime --> Checks["Configured runtime checks and analysis reports"]
    Checks --> Assemble["Jib Core: assemble image and apply tags"]
    Assemble --> Target{"Which goal?"}
    Target -->|dockerBuild| Docker["Load into local Docker"]
    Target -->|build| Registry["Publish to registry"]
    Target -->|buildTar| Tar["Write one archive per enabled variant"]
```

Runtime work uses locks and staged output to avoid publishing an unfinished
runtime. Eligible cache entries are integrity-checked; ignoring missing
dependencies bypasses runtime cache reuse so diagnostics are repeated.
Generated runtimes normally receive a launcher/module check, not a full
application test. Application execution is opt-in.

Extra tags are labels for the **same image**, not extra runtime builds. For
example, OJP's slim image can have both `1.0.0` and `1.0.0-slim`, with its full
image tagged `1.0.0-full`. See [the OJP configuration](docker.md#ojp-with-a-mounted-driver-directory).
Registry delivery of multiple variants is not atomic: an earlier image may
remain published if a later one fails.

**The boundary:** successful image generation is not proof that your application
works. Test startup, database access and dynamically loaded features in the
actual images. The sections below explain why.

## Detailed behavior

The plugin uses `jdeps` to identify module dependencies and `jlink` to assemble
a runtime from the selected JDK's modules. These tools operate locally; the
generated runtime is separate from the original application artifact. The
plugin analyzes the application and resolved runtime dependencies; for Spring
Boot executable archives it extracts `BOOT-INF/classes` and nested JARs under
`BOOT-INF/lib` for analysis. Other nested archive layouts are not generally
covered by this handling.

Analysis treats application and dependency classes as classpath inputs. For
modular JARs, temporary analysis copies omit `module-info.class` (including
multi-release descriptors), avoiding module-resolution errors when explicit
modules depend on automatic modules such as OpenTelemetry SDK libraries.
Original JARs and multi-release class implementations are unchanged. Only JDK
modules are linked; this is not validation of the application's JPMS module
graph. Requirements declared only in module descriptors, like dynamically
loaded modules, may need `additionalModules`. Missing bytecode dependencies
are reported and ignored by default; enable `failOnMissingDependencies` for
strict checking.

The `analyse` goal writes text and JSON reports without creating a runtime.
The `runtime` goal adds explicitly configured modules to the detected set, runs
`jlink`, and normally checks the image by running `java --list-modules`.
Excluded modules are checked against the selected and linked modules. Matching
cached images can be reused after integrity and launcher checks. Cache reuse is
bypassed when missing dependencies are ignored, so diagnostics are repeated.
`validate` checks an existing image; it does not by itself exercise the
application.

The container goals (`build`, `dockerBuild`, and `buildTar`) generate the enabled
variants: a slim runtime and/or a full runtime containing all modules supplied
in the selected JDK's `jmods` directory. Jib Core assembles images with the same
application and base OS image, differing in runtime modules. By default,
`-slim` and `-full` suffixes apply to container tags, not JAR filenames; exact
names and extra tags can be configured. Application classes and dependency
JARs are not minimized, renamed, or rewritten. "Full" means the complete JDK
module set, not a guarantee of application correctness or the inclusion of
arbitrary third-party libraries.

Container generation is Linux-only and uses locally generated runtimes; it does
not cross-compile JDK native code. Registry and tar builds do not need a Docker
daemon, but pulling the base image requires network access. The Docker goal
additionally requires a running local daemon. Publishing two images is not
atomic: if the second publication fails, the first may already be available.

Application execution is opt-in. When enabled, validation runs the generated
Java executable with `-jar` and the configured application arguments and
environment, subject to the process timeout. This requires an executable JAR
that exits successfully; long-running servers will normally time out. Running
an application can cause side effects, so use an appropriate test environment.

## Static analysis is not a proof of completeness

`jdeps` observes bytecode dependencies, not every possible runtime behavior.
Reflection, configuration-selected classes, `ServiceLoader`, JDBC drivers,
native code, optional features, and libraries loaded only in particular
environments can introduce requirements that static analysis misses. A
successful build or `jdeps` run does not prove that the resulting runtime is
complete. Add any required modules explicitly using the plugin's documented
configuration and test representative application paths, including startup,
TLS, database connections, locales, and service providers where relevant.
Conversely, using extra modules can make the runtime larger.

Some artifacts or dependencies may not be analyzable by `jdeps`, for example
when required classes are missing or an archive has an unsupported layout.
Inspect analysis output and errors instead of assuming they are harmless.
Applications that load files outside the analyzed inputs need particular care.

## JDK and platform compatibility

`jdeps` and `jlink` come from a full JDK, and `jlink` uses the modules supplied
by that JDK. Run Maven 3.9.9 or later with Java 17 or later and use a JDK
appropriate for the application and intended runtime. The generated runtime is
platform-specific:
match the operating system and CPU architecture of the JDK to the deployment
environment. For Linux containers, also match the C library and ABI (for
example, glibc and musl are not interchangeable). A runtime built with a
glibc-based JDK is not generally suitable for an Alpine/musl image. Native
application dependencies have their own compatibility requirements.

Do not assume that changing only the output directory or container base image
cross-compiles a runtime. Verify the generated Java version and run the actual
application on each supported target platform. Rebuild when the source JDK
changes to pick up its security updates.

## Validation and size

A successful runtime generation is not an application test. Run integration
tests against the generated Java executable and the same artifacts, settings,
native libraries, and deployment environment used in production. Test
application-specific operational needs such as certificates, time zones and
locales.

Runtime size and build time vary with selected modules, JDK distribution,
platform, compression, and application dependencies. Measure them for your
own build; this project makes no universal size or performance claim.
