# How it works and limitations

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

The container goals (`build`, `dockerBuild`, and `buildTar`) generate this slim
runtime and a full runtime containing all modules supplied in the selected
JDK's `jmods` directory. Jib Core assembles two images with the same application
and base OS image, differing in runtime modules. The `-slim` and `-full` suffixes
apply to container tags, not JAR filenames. Application classes and dependency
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
