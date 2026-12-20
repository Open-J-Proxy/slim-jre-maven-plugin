package io.github.openjproxy.slimjre;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import javax.tools.ToolProvider;
import org.apache.maven.plugin.logging.SystemStreamLog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

class RuntimeBuilderTest {
    private Path root;
    private Path jar;

    @BeforeEach void setup() throws Exception {
        root = Path.of("target", "test work-" + UUID.randomUUID()).toAbsolutePath();
        Files.createDirectories(root);
        Path source = root.resolve("Hello.java");
        Files.writeString(source, "public class Hello { public static void main(String[] args) throws Exception { "
                + "if (!\"yes\".equals(System.getenv(\"VALIDATE_TEST\")) || args.length != 1 || !args[0].equals(\"ok\")) throw new Exception(); "
                + "System.out.println(java.sql.Date.valueOf(\"2020-01-01\")); } }");
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", root.toString(), source.toString()));
        jar = root.resolve("app.jar");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            entry(out, "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\nMain-Class: Hello\n\n".getBytes());
            entry(out, "Hello.class", Files.readAllBytes(root.resolve("Hello.class")));
        }
    }

    @AfterEach void cleanup() throws Exception {
        if (Files.exists(root)) try (var files = Files.walk(root)) {
            for (Path path : files.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }

    private RuntimeBuilder.Config config(Path jdk, List<String> add, List<String> exclude, boolean ignore, boolean app, int compression) {
        return new RuntimeBuilder.Config(jar, jdk, root.resolve("image"), root.resolve("report.txt"),
                root.resolve("report.json"), root.toString(), List.of(), add, exclude, ignore,
                120, true, true, compression, true, true, true, false, app, List.of("ok"), Map.of("VALIDATE_TEST", "yes"));
    }

    private RuntimeBuilder builder(RuntimeBuilder.Config config) throws IOException { return new RuntimeBuilder(config, new SystemStreamLog()); }
    private Path jdk(int version) { return Path.of("/usr/lib/jvm/temurin-" + version + "-jdk-amd64"); }

    @Test void majorVersionHandlesJvmDiagnosticsAndRejectsInvalidOutput() throws Exception {
        assertEquals(21, RuntimeBuilder.majorVersion(
                "Picked up JAVA_TOOL_OPTIONS: -Djavax.net.ssl.trustStore=/path/to/cacerts\n21.0.13"));
        assertEquals(17, RuntimeBuilder.majorVersion("openjdk 17.0.12+7-LTS"));
        IOException invalid = assertThrows(IOException.class,
                () -> RuntimeBuilder.majorVersion("Picked up JAVA_TOOL_OPTIONS: -Dexample=true\nnot a version"));
        assertTrue(invalid.getMessage().contains("Cannot determine JDK version"));
        assertTrue(invalid.getMessage().contains("not a version"));
    }

    @Test void versionCommandPreservesJavaToolOptionsOutputAndFailureDiagnostics() throws Exception {
        if (!Files.isExecutable(Path.of("/bin/sh"))) return;
        Path script = root.resolve("jdeps");
        Files.writeString(script, "#!/bin/sh\n"
                + "if [ \"$1\" = \"--fail\" ]; then\n"
                + "  echo 'Invalid jdeps option' >&2\n"
                + "  exit 7\n"
                + "fi\n"
                + "echo \"Picked up JAVA_TOOL_OPTIONS: $JAVA_TOOL_OPTIONS\"\n"
                + "echo '21.0.13'\n");
        assertTrue(script.toFile().setExecutable(true));

        RuntimeBuilder b = builder(config(Path.of(System.getProperty("java.home")), List.of(), List.of(), false, false, 2));
        java.lang.reflect.Method command = RuntimeBuilder.class.getDeclaredMethod("command", List.class, Map.class);
        command.setAccessible(true);
        String output = (String) command.invoke(b, List.of(script.toString()),
                Map.of("JAVA_TOOL_OPTIONS", "-Djavax.net.ssl.trustStore=/path/to/cacerts"));
        assertTrue(output.contains("Picked up JAVA_TOOL_OPTIONS"));
        assertEquals(21, RuntimeBuilder.majorVersion(output));

        java.lang.reflect.InvocationTargetException failure = assertThrows(java.lang.reflect.InvocationTargetException.class,
                () -> command.invoke(b, List.of(script.toString(), "--fail"), Map.of()));
        Throwable cause = failure.getCause();
        assertInstanceOf(IOException.class, cause);
        assertTrue(cause.getMessage().contains("Command failed (7)"));
        assertTrue(cause.getMessage().contains("Invalid jdeps option"));
    }

    @Test void missingJdkComponentsFailBeforeWritingWithRepairInstructions() throws Exception {
        Path jdk = Files.createDirectories(root.resolve("incomplete-jdk"));
        var c = config(jdk, List.of(), List.of(), false, false, 2);
        var missing = assertThrows(IOException.class, () -> builder(c).run("build"));
        assertTrue(missing.getMessage().contains("jmods directory not found"));
        assertTrue(missing.getMessage().contains("slimjre.jdkHome"));
        Files.createDirectories(jdk.resolve("jmods"));
        missing = assertThrows(IOException.class, () -> builder(c).run("build"));
        assertTrue(missing.getMessage().contains("contains no module files"));
        Files.copy(Path.of(System.getProperty("java.home"), "jmods", "java.base.jmod"),
                jdk.resolve("jmods/java.base.jmod"));
        Path bin = Files.createDirectories(jdk.resolve("bin"));
        String suffix = System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("windows") ? ".exe" : "";
        for (String tool : List.of("java", "jdeps", "jlink")) {
            missing = assertThrows(IOException.class, () -> builder(c).run("build"));
            assertTrue(missing.getMessage().contains(tool + suffix));
            assertTrue(missing.getMessage().contains("Maven JDK toolchain"));
            assertTrue(missing.getMessage().contains("executable permissions"));
            assertFalse(Files.exists(c.output()));
            assertFalse(Files.exists(c.report()));
            assertFalse(Files.exists(c.jsonReport()));
            Files.copy(Path.of(System.getProperty("java.home"), "bin", tool + suffix), bin.resolve(tool + suffix));
            assertTrue(bin.resolve(tool + suffix).toFile().setExecutable(true));
        }
        builder(c).validateConfiguration("build");
    }

    @Test @EnabledOnOs(OS.LINUX)
    void rejectsSymlinkedJdkModule() throws Exception {
        Path jdk = Files.createDirectories(root.resolve("jdk"));
        Path jmods = Files.createDirectories(jdk.resolve("jmods"));
        Path external = Files.writeString(root.resolve("external.jmod"), "module");
        Files.createSymbolicLink(jmods.resolve("java.base.jmod"), external);
        var error = assertThrows(IOException.class,
                () -> builder(config(jdk, List.of(), List.of(), false, false, 2)).validateJdk("build"));
        assertTrue(error.getMessage().contains("must belong to the selected JDK"));
    }

    @Test void analyzesAndRejectsTransitiveExclusionsAndUnknownModules() throws Exception {
        RuntimeBuilder.Config c = config(Path.of(System.getProperty("java.home")), List.of("java.net.http"), List.of(), false, false, 2);
        builder(c).run("analyse");
        assertFalse(Files.exists(c.output()));
        assertTrue(Files.readString(c.report()).contains("java.sql"));
        assertTrue(Files.readString(c.jsonReport()).contains("\"java.net.http\""));
        Exception transitive = assertThrows(Exception.class, () -> builder(config(c.jdkHome(), List.of(), List.of("java.logging"), false, false, 2)).run("analyse"));
        assertTrue(transitive.getMessage().contains("required transitively"), transitive.getMessage());
        Exception unknown = assertThrows(Exception.class, () -> builder(config(c.jdkHome(), List.of("no.such.module"), List.of(), false, false, 2)).run("analyse"));
        assertTrue(unknown.getMessage().contains("no.such.module"), unknown.getMessage());
    }

    @Test void buildsValidatesAndReusesImageWithoutReplacingUnmanagedData() throws Exception {
        RuntimeBuilder.Config c = config(Path.of(System.getProperty("java.home")), List.of(), List.of(), false, true, 2);
        Files.createDirectories(c.output());
        Files.writeString(c.output().resolve("important"), "keep");
        assertThrows(IOException.class, () -> builder(c).run("build"));
        assertEquals("keep", Files.readString(c.output().resolve("important")));
        Files.delete(c.output().resolve("important"));
        Files.delete(c.output());
        builder(c).run("build");
        assertTrue(Files.isRegularFile(c.output().resolve("bin").resolve(
                System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("windows") ? "java.exe" : "java")));
        builder(c).run("validate");
        builder(c).run("build");
        assertTrue(Files.readString(c.jsonReport()).contains("\"cacheHit\": true"));
        Files.delete(c.output().resolve("lib/security/cacerts"));
        builder(c).run("build");
        assertTrue(Files.exists(c.output().resolve("lib/security/cacerts")));
        assertTrue(Files.readString(c.jsonReport()).contains("\"cacheHit\": false"));
        RuntimeBuilder.Config changed = config(c.jdkHome(), List.of("java.net.http"), List.of(), false, true, 2);
        builder(changed).run("build");
        assertTrue(Files.readString(c.jsonReport()).contains("\"cacheHit\": false"));
        assertTrue(Files.readString(c.jsonReport()).contains("java.net.http"));
    }

    @Test void handlesBootArchivesAndRejectsZipSlip() throws Exception {
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            entry(out, "BOOT-INF/classes/Hello.class", Files.readAllBytes(root.resolve("Hello.class")));
        }
        RuntimeBuilder.Config c = config(Path.of(System.getProperty("java.home")), List.of(), List.of(), false, false, 0);
        builder(c).run("analyse");
        assertTrue(Files.readString(c.report()).contains("java.sql"));
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            entry(out, "BOOT-INF/classes/Hello.class", Files.readAllBytes(root.resolve("Hello.class")));
            entry(out, "BOOT-INF/classes/../../escape", new byte[]{1});
        }
        Exception failure = assertThrows(Exception.class, () -> builder(c).run("analyse"));
        assertTrue(failure.getMessage().contains("Unsafe archive entry"));
        assertFalse(Files.exists(root.resolve("escape")));
    }

    @Test void missingDependencyFailsUnlessExplicitlyIgnored() throws Exception {
        Path missing = root.resolve("Missing.java");
        Path use = root.resolve("UsesMissing.java");
        Files.writeString(missing, "package q; public class Missing {}");
        Files.writeString(use, "package p; public class UsesMissing { public Object get() { return new q.Missing(); } }");
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", root.toString(), missing.toString(), use.toString()));
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            entry(out, "p/UsesMissing.class", Files.readAllBytes(root.resolve("p/UsesMissing.class")));
        }
        RuntimeBuilder.Config c = config(Path.of(System.getProperty("java.home")), List.of(), List.of(), false, false, 2);
        Exception failure = assertThrows(Exception.class, () -> builder(c).run("analyse"));
        assertTrue(failure.getMessage().contains("Missing"), failure.getMessage());
        builder(config(c.jdkHome(), List.of(), List.of(), true, false, 2)).run("analyse");
        assertTrue(Files.readString(c.report()).contains("Ignore missing dependencies: true"));
        assertTrue(Files.readString(c.report()).contains("q.Missing"));
    }

    @Test void analyzesExternalAndNestedDependencies() throws Exception {
        Path depSource = root.resolve("Dep.java");
        Path appSource = root.resolve("UsesDep.java");
        Files.writeString(depSource, "package q; public class Dep { public java.net.http.HttpClient get() { return null; } }");
        Files.writeString(appSource, "package p; public class UsesDep { public Object get() { return new q.Dep(); } }");
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", root.toString(), depSource.toString(), appSource.toString()));
        Path depJar = root.resolve("dependency.jar");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(depJar))) {
            entry(out, "q/Dep.class", Files.readAllBytes(root.resolve("q/Dep.class")));
        }

        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            entry(out, "p/UsesDep.class", Files.readAllBytes(root.resolve("p/UsesDep.class")));
        }
        RuntimeBuilder.Config base = config(Path.of(System.getProperty("java.home")), List.of(), List.of(), false, false, 2);
        RuntimeBuilder.Config withDep = new RuntimeBuilder.Config(base.artifact(), base.jdkHome(), base.output(), base.report(),
                base.jsonReport(), base.buildDirectory(), List.of(depJar.toFile()), base.add(), base.exclude(), base.ignoreMissing(),
                base.timeout(), base.cache(), base.validate(), base.compression(), base.stripDebug(), base.excludeManPages(),
                base.excludeHeaderFiles(), base.bindServices(), base.validateApplication(), base.applicationArguments(), base.applicationEnvironment());
        builder(withDep).run("analyse");
        assertTrue(Files.readString(base.report()).contains("java.net.http"));
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            entry(out, "BOOT-INF/classes/p/UsesDep.class", Files.readAllBytes(root.resolve("p/UsesDep.class")));
            entry(out, "BOOT-INF/lib/dependency.jar", Files.readAllBytes(depJar));
        }
        builder(base).run("analyse");
        assertTrue(Files.readString(base.report()).contains("java.net.http"));
    }

    @Test void argumentFileHandlesLongDependencyListsAndSpecialPaths() throws Exception {
        Path dependency = root.resolve("dependency.jar");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(dependency))) {
            entry(out, "Hello.class", Files.readAllBytes(root.resolve("Hello.class")));
        }
        Path longPath = root.resolve("dependencies with spaces");
        Files.createDirectories(longPath);
        List<java.io.File> dependencies = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            Path file = longPath.resolve(String.format("dependency-%03d-%s.jar", i, "x".repeat(75)));
            Files.copy(dependency, file);
            dependencies.add(file.toFile());
        }
        RuntimeBuilder.Config c = config(Path.of(System.getProperty("java.home")), List.of(), List.of(), false, false, 2);
        String accent = java.nio.charset.Charset.forName(System.getProperty("native.encoding",
                java.nio.charset.Charset.defaultCharset().name())).newEncoder().canEncode("é") ? " café" : "";
        Path special = root.resolve(System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("windows")
                ? "application with spaces" + accent + ".jar" : "application with \\ and \" quote" + accent + ".jar");
        Files.copy(jar, special);
        RuntimeBuilder.Config longConfig = new RuntimeBuilder.Config(special, c.jdkHome(), c.output(), c.report(), c.jsonReport(),
                c.buildDirectory(), dependencies, c.add(), c.exclude(), c.ignoreMissing(), c.timeout(), c.cache(), c.validate(),
                c.compression(), c.stripDebug(), c.excludeManPages(), c.excludeHeaderFiles(), c.bindServices(),
                c.validateApplication(), c.applicationArguments(), c.applicationEnvironment());
        assertTrue(dependencies.stream().mapToInt(f -> f.toString().length() + 1).sum() > 32767);
        builder(longConfig).run("analyse");
        assertTrue(Files.readString(c.report()).contains("java.sql"));
    }

    @Test void analyzesExplicitModulesWithAutomaticDependenciesOnTheClasspath() throws Exception {
        Path source = root.resolve("Metrics.java");
        Files.writeString(source, "package q; public class Metrics { public java.net.http.HttpClient client; }");
        Path metricsClasses = root.resolve("metrics");
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "-d", metricsClasses.toString(), source.toString()));
        Path metrics = root.resolve("metrics.jar");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(metrics))) {
            entry(out, "META-INF/MANIFEST.MF",
                    "Manifest-Version: 1.0\nAutomatic-Module-Name: example.metrics\n\n".getBytes());
            entry(out, "q/Metrics.class", Files.readAllBytes(metricsClasses.resolve("q/Metrics.class")));
        }
        Path descriptor = root.resolve("module-info.java");
        Path exporterSource = root.resolve("Exporter.java");
        Files.writeString(descriptor, "module example.exporter { requires example.metrics; exports p; }");
        Files.writeString(exporterSource, "package p; public class Exporter { public q.Metrics metrics; }");
        Path exporterClasses = root.resolve("exporter");
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "--module-path", metrics.toString(), "-d", exporterClasses.toString(),
                descriptor.toString(), exporterSource.toString()));
        Files.writeString(exporterSource, "package p; public class Exporter { public q.Metrics metrics; "
                + "public Object management() { return java.lang.management.ManagementFactory.getRuntimeMXBean(); } }");
        Path versionedClasses = root.resolve("versioned");
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "--class-path", metrics.toString(), "-d", versionedClasses.toString(), exporterSource.toString()));
        Path exporter = root.resolve("exporter.jar");
        byte[] metricsBytes = Files.readAllBytes(metrics);
        for (boolean multiRelease : List.of(false, true)) {
            try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(exporter))) {
                entry(out, "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\nMulti-Release: true\n\n".getBytes());
                entry(out, multiRelease ? "META-INF/versions/9/module-info.class" : "module-info.class",
                        Files.readAllBytes(exporterClasses.resolve("module-info.class")));
                entry(out, "p/Exporter.class", Files.readAllBytes(exporterClasses.resolve("p/Exporter.class")));
                if (multiRelease) entry(out, "META-INF/versions/17/p/Exporter.class",
                        Files.readAllBytes(versionedClasses.resolve("p/Exporter.class")));
            }
            byte[] exporterBytes = Files.readAllBytes(exporter);
            for (boolean ignore : List.of(false, true)) {
                RuntimeBuilder.Config c = config(Path.of(System.getProperty("java.home")), List.of(), List.of(), ignore, false, 2);
                builder(withDependencies(c, List.of(exporter.toFile(), metrics.toFile()))).run("analyse");
                assertTrue(Files.readString(c.report()).contains("java.net.http"));
                assertEquals(multiRelease, Files.readString(c.jsonReport()).contains("java.management"));
                assertFalse(Files.readString(c.jsonReport()).contains("example.exporter"));
            }
            assertArrayEquals(exporterBytes, Files.readAllBytes(exporter));
            assertArrayEquals(metricsBytes, Files.readAllBytes(metrics));
        }
        RuntimeBuilder.Config base = config(Path.of(System.getProperty("java.home")), List.of(), List.of(), false, false, 2);
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            entry(out, "BOOT-INF/classes/Hello.class", Files.readAllBytes(root.resolve("Hello.class")));
            entry(out, "BOOT-INF/classes/module-info.class", Files.readAllBytes(exporterClasses.resolve("module-info.class")));
            entry(out, "BOOT-INF/lib/exporter.jar", Files.readAllBytes(exporter));
            entry(out, "BOOT-INF/lib/metrics.jar", metricsBytes);
        }
        builder(base).run("analyse");
        assertTrue(Files.readString(base.report()).contains("java.net.http"));
        jar = exporter;
        RuntimeBuilder.Config modularApp = config(base.jdkHome(), List.of(), List.of(), false, false, 2);
        builder(withDependencies(modularApp, List.of(metrics.toFile()))).run("analyse");
        assertTrue(Files.readString(base.report()).contains("java.net.http"));
        builder(withDependencies(modularApp, List.of(metrics.toFile()))).run("build");
        assertTrue(Files.readString(base.jsonReport()).contains("java.management"));
        Exception missing = assertThrows(Exception.class, () -> builder(modularApp).run("analyse"));
        assertTrue(missing.getMessage().contains("q.Metrics"), missing.getMessage());
        try (var paths = Files.list(root)) {
            assertFalse(paths.anyMatch(path -> path.getFileName().toString().startsWith("slim-jre-work-")));
        }
    }

    private RuntimeBuilder.Config withDependencies(RuntimeBuilder.Config c, List<java.io.File> dependencies) {
        return new RuntimeBuilder.Config(c.artifact(), c.jdkHome(), c.output(), c.report(), c.jsonReport(), c.buildDirectory(),
                dependencies, c.add(), c.exclude(), c.ignoreMissing(), c.timeout(), c.cache(), c.validate(), c.compression(),
                c.stripDebug(), c.excludeManPages(), c.excludeHeaderFiles(), c.bindServices(), c.validateApplication(),
                c.applicationArguments(), c.applicationEnvironment());
    }

    @Test void reportsCannotOverwriteSymlinkedInputs() throws Exception {
        RuntimeBuilder.Config c = config(Path.of(System.getProperty("java.home")), List.of(), List.of(), false, false, 2);
        Path link = root.resolve("report-link");
        try {
            Files.createSymbolicLink(link, jar);
        } catch (IOException | UnsupportedOperationException | SecurityException e) {
            org.junit.jupiter.api.Assumptions.abort("Symbolic links unavailable: " + e);
        }
        RuntimeBuilder.Config alias = withReport(c, link);
        assertThrows(IOException.class, () -> builder(alias).run("analyse"));
        assertTrue(Files.size(jar) > 0);
    }

    @Test void reportsCannotOverwriteHardLinkedInputs() throws Exception {
        RuntimeBuilder.Config c = config(Path.of(System.getProperty("java.home")), List.of(), List.of(), false, false, 2);
        Path link = root.resolve("report-link");
        Files.createLink(link, jar);
        assertThrows(IOException.class, () -> builder(withReport(c, link)).run("analyse"));
        assertTrue(Files.size(jar) > 0);
    }

    @Test void validationTimeoutTerminatesChildProcesses() throws Exception {
        if (!Files.isExecutable(Path.of("/bin/sh"))) return;
        RuntimeBuilder.Config c = config(Path.of(System.getProperty("java.home")), List.of(), List.of(), false, false, 2);
        builder(c).run("build");
        Path source = root.resolve("Slow.java");
        Files.writeString(source, "public class Slow { public static void main(String[] args) throws Exception { "
                + "new ProcessBuilder(\"/bin/sh\", \"-c\", \"sleep 30\").inheritIO().start(); Thread.sleep(30000); } }");
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", root.toString(), source.toString()));
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            entry(out, "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\nMain-Class: Slow\n\n".getBytes());
            entry(out, "Slow.class", Files.readAllBytes(root.resolve("Slow.class")));
        }
        RuntimeBuilder.Config timeout = new RuntimeBuilder.Config(c.artifact(), c.jdkHome(), c.output(), c.report(), c.jsonReport(),
                c.buildDirectory(), c.dependencies(), c.add(), c.exclude(), c.ignoreMissing(), 1, c.cache(), c.validate(),
                c.compression(), c.stripDebug(), c.excludeManPages(), c.excludeHeaderFiles(), c.bindServices(), true, List.of(), Map.of());
        long start = System.nanoTime();
        Exception failure = assertThrows(Exception.class, () -> builder(timeout).run("validate"));
        assertTrue(failure.getMessage().contains("timed out"), failure.getMessage());
        assertTrue((System.nanoTime() - start) < java.util.concurrent.TimeUnit.SECONDS.toNanos(10));
    }

    private RuntimeBuilder.Config withReport(RuntimeBuilder.Config c, Path report) {
        return new RuntimeBuilder.Config(c.artifact(), c.jdkHome(), c.output(), report, c.jsonReport(), c.buildDirectory(),
                c.dependencies(), c.add(), c.exclude(), c.ignoreMissing(), c.timeout(), c.cache(), c.validate(), c.compression(),
                c.stripDebug(), c.excludeManPages(), c.excludeHeaderFiles(), c.bindServices(), c.validateApplication(),
                c.applicationArguments(), c.applicationEnvironment());
    }

    @Test void crossJdkCompressionWorks() throws Exception {
        for (int version : List.of(17, 21, 25)) {
            if (!Files.isDirectory(jdk(version).resolve("jmods"))) continue;
            for (int compression : List.of(0, 1, 2)) {
                RuntimeBuilder.Config c = config(jdk(version), List.of(), List.of(), false, false, compression);
                builder(c).run("build");
                assertTrue(Files.readString(c.report()).contains("JDK: " + version));
            }
        }
    }

    private static void entry(JarOutputStream out, String name, byte[] bytes) throws IOException {
        out.putNextEntry(new JarEntry(name));
        out.write(bytes);
        out.closeEntry();
    }
}
