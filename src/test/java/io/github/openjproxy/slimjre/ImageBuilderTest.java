package io.github.openjproxy.slimjre;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.cloud.tools.jib.api.buildplan.FileEntry;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.concurrent.TimeUnit;
import javax.tools.ToolProvider;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.logging.SystemStreamLog;
import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.OS;

class ImageBuilderTest {
    private Path root;
    private Path artifact;

    @BeforeEach void setup() throws Exception {
        root = Path.of("target", "image-test-" + UUID.randomUUID()).toAbsolutePath();
        Files.createDirectories(root);
        artifact = root.resolve("application.jar");
        jar(artifact, "example.Main", false);
    }

    @AfterEach void cleanup() throws Exception {
        try (var files = Files.walk(root)) {
            for (Path path : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }

    private static void jar(Path path, String main, boolean boot) throws Exception {
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().putValue("Manifest-Version", "1.0");
        if (main != null) manifest.getMainAttributes().putValue("Main-Class", main);
        try (var out = new JarOutputStream(Files.newOutputStream(path), manifest)) {
            if (boot) {
                out.putNextEntry(new JarEntry("BOOT-INF/classes/placeholder"));
                out.write(0);
                out.closeEntry();
            }
        }
    }

    private void helloApplication() throws Exception {
        Path source = root.resolve("Hello.java");
        Files.writeString(source, "public class Hello { public static void main(String[] args) { System.out.println(\"hello\"); } }");
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", root.toString(), source.toString()));
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().putValue("Manifest-Version", "1.0");
        manifest.getMainAttributes().putValue("Main-Class", "Hello");
        try (var out = new JarOutputStream(Files.newOutputStream(artifact), manifest)) {
            out.putNextEntry(new JarEntry("Hello.class"));
            out.write(Files.readAllBytes(root.resolve("Hello.class")));
            out.closeEntry();
        }
    }

    private RuntimeBuilder.Config config(List<String> excluded) {
        return new RuntimeBuilder.Config(artifact, Path.of(System.getProperty("java.home")),
                root.resolve("runtime"), root.resolve("report.txt"), root.resolve("report.json"), root.toString(),
                List.of(), List.of(), excluded, false, 120, true, true, 2, true, true, true, false,
                false, List.of(), Map.of());
    }

    private ImageBuilder.Settings settings(String name) {
        return new ImageBuilder.Settings(name, "scratch", null, List.of("-Dmessage=a b"),
                List.of("an argument"), Map.of("APP_MODE", "test"), "65532:65532", true);
    }

    private ImageBuilder.Settings settings(String name, boolean slim, boolean full, String slimImage,
                                            String fullImage, List<String> slimTags, List<String> fullTags) {
        var s = settings(name);
        return new ImageBuilder.Settings(s.destination(), s.base(), s.mainClass(), s.jvmFlags(), s.args(),
                s.environment(), s.user(), s.offline(), slim, full, slimImage, fullImage, slimTags, fullTags);
    }

    @Test void exactVariantReferencesOverrideSuffixesAndAliasesStayInTheirRepositories() throws Exception {
        for (var target : ImageBuilder.Target.values()) {
            var names = ImageBuilder.imageNames(settings("unused bad name", true, true,
                    "registry.example:5000/team/slim:release", "other.example/team/full",
                    List.of("latest", "release", "latest"), List.of("release")), target);
            assertEquals(List.of("registry.example:5000/team/slim:release", "other.example/team/full:latest"),
                    names.stream().map(v -> v.name().toStringWithQualifier()).toList());
            assertEquals(Set.of("latest"), names.get(0).tags());
            assertEquals(Set.of("release"), names.get(1).tags());
            names = ImageBuilder.imageNames(settings("app:1.0", true, true,
                    "custom:exact", null, List.of(), List.of()), target);
            assertEquals(List.of("custom:exact", "app:1.0-full"),
                    names.stream().map(v -> v.name().toStringWithQualifier()).toList());
            names = ImageBuilder.imageNames(settings(null, true, false, "app:" + "a".repeat(128),
                    null, List.of(), List.of()), target);
            assertEquals("a".repeat(128), names.get(0).name().getTag().orElseThrow());
        }
    }

    @Test void rejectsAliasAndPrimaryCollisionsAndInvalidEnabledConfigurationBeforeWrites() throws Exception {
        for (var s : List.of(
                settings("app", false, false, null, null, List.of(), List.of()),
                settings("app", true, true, "app:same", "docker.io/library/app:same", List.of(), List.of()),
                settings("app", true, true, null, null, List.of("latest-full"), List.of()),
                settings("app", true, true, null, null, List.of("alias"), List.of("alias")),
                settings("app", true, true, "scratch", null, List.of(), List.of()),
                settings("app", true, true, null, "app@sha256:" + "a".repeat(64), List.of(), List.of()),
                settings("app", true, true, "bad name", null, List.of(), List.of()))) {
            assertThrows(Exception.class, () -> new ImageBuilder(config(List.of()), s,
                    new SystemStreamLog()).build(ImageBuilder.Target.TAR));
            assertFalse(Files.exists(root.resolve("runtime")));
            assertFalse(Files.exists(root.resolve("slim-jre-images")));
        }
        for (String tag : List.of("", " ", "repo:tag", "repo/tag", "@sha256:abc", "-bad", "a".repeat(129))) {
            for (boolean slim : List.of(true, false)) {
                var s = settings("app", true, true, null, null,
                        slim ? List.of(tag) : List.of(), slim ? List.of() : List.of(tag));
                assertThrows(IllegalArgumentException.class, () -> new ImageBuilder(config(List.of()), s,
                        new SystemStreamLog()).build(ImageBuilder.Target.TAR));
                assertFalse(Files.exists(root.resolve("runtime")));
                assertFalse(Files.exists(root.resolve("slim-jre-images")));
            }
        }
        var separate = settings("app", true, true, "one:release", "two:release",
                List.of("latest"), List.of("latest"));
        assertEquals(2, ImageBuilder.imageNames(separate, ImageBuilder.Target.REGISTRY).size());
    }

    @Test void dockerHubEffectiveNameAndAliasCollisionsFailBeforeWritesForEveryTarget() throws Exception {
        for (String fullRepository : List.of("docker.io/app", "docker.io/library/app",
                "registry-1.docker.io/app", "index.docker.io/app", "registry.hub.docker.com/app")) {
            for (var s : List.of(
                    settings(null, true, true, "app:release", fullRepository + ":release", List.of(), List.of()),
                    settings(null, true, true, "app:slim", fullRepository + ":full", List.of("full"), List.of()),
                    settings(null, true, true, "app:slim", fullRepository + ":full", List.of(), List.of("slim")),
                    settings(null, true, true, "app:slim", fullRepository + ":full", List.of("alias"), List.of("alias")))) {
                for (var target : ImageBuilder.Target.values()) {
                    var error = assertThrows(IllegalArgumentException.class,
                            () -> new ImageBuilder(config(List.of()), s, new SystemStreamLog()).build(target));
                    assertTrue(error.getMessage().contains("tags overlap"));
                    assertFalse(Files.exists(root.resolve("runtime")));
                    assertFalse(Files.exists(root.resolve("runtime-full")));
                    assertFalse(Files.exists(root.resolve("slim-jre-images")));
                }
            }
        }
        for (var target : ImageBuilder.Target.values()) {
            assertEquals(2, ImageBuilder.imageNames(settings(null, true, true, "app:release",
                    "docker.io/team/app:release", List.of("alias"), List.of("alias")), target).size());
            assertEquals(2, ImageBuilder.imageNames(settings(null, true, true, "registry.example/app:release",
                    "registry.example/library/app:release", List.of("alias"), List.of("alias")), target).size());
            if (target != ImageBuilder.Target.REGISTRY) {
                var serializedCollision = settings(null, true, true, "docker.io/library/team/app:release",
                        "docker.io/team/app:release", List.of(), List.of());
                assertThrows(IllegalArgumentException.class,
                        () -> ImageBuilder.imageNames(serializedCollision, target));
            }
        }
    }

    @Test void registryNeedsAnExplicitDestinationForEveryEnabledVariantAndIgnoresDisabledNames() throws Exception {
        for (boolean slim : List.of(true, false)) {
            var s = settings(null, slim, !slim, slim ? "app:slim" : "bad name",
                    slim ? "scratch" : "app:full", slim ? List.of("latest") : List.of("invalid tag"),
                    slim ? List.of("invalid tag") : List.of("latest"));
            assertEquals(1, ImageBuilder.imageNames(s, ImageBuilder.Target.REGISTRY).size());
            var missing = settings(null, true, true, slim ? "app:slim" : null,
                    slim ? null : "app:full", List.of(), List.of());
            assertThrows(IllegalArgumentException.class,
                    () -> ImageBuilder.imageNames(missing, ImageBuilder.Target.REGISTRY));
        }
        assertEquals(2, ImageBuilder.imageNames(settings(null, true, true, "app:slim", "app:full",
                List.of(), List.of()), ImageBuilder.Target.REGISTRY).size());
        BuildMojo mojo = new BuildMojo();
        mojo.project = new MavenProject();
        mojo.project.setArtifactId("must-not-be-used");
        mojo.project.setVersion("1.0");
        mojo.fromImage = "scratch";
        mojo.slimImage = "app:slim";
        var missing = assertThrows(MojoExecutionException.class, mojo::execute);
        assertTrue(missing.getMessage().contains("slimjre.full.image"));
        mojo.fullImage = "app:full";
        jar(artifact, null, false);
        mojo.artifact = artifact.toFile();
        mojo.outputDirectory = root.resolve("runtime").toFile();
        mojo.reportFile = root.resolve("report.txt").toFile();
        mojo.jsonReportFile = root.resolve("report.json").toFile();
        var launch = assertThrows(MojoExecutionException.class, mojo::execute);
        assertTrue(launch.getMessage().contains("Main-Class"), launch.getMessage());
        assertFalse(Files.exists(root.resolve("runtime")));
    }

    @Test void bothDisabledFailsForEveryTargetBeforeInspectingJdkOrWritingOutputs() throws Exception {
        for (var target : ImageBuilder.Target.values()) {
            var s = settings(null, false, false, "bad name", "scratch",
                    List.of("invalid tag"), List.of("invalid tag"));
            var error = assertThrows(IllegalArgumentException.class,
                    () -> new ImageBuilder(config(List.of()), s, new SystemStreamLog()).build(target));
            assertTrue(error.getMessage().contains("slimjre.buildSlim"));
            assertTrue(error.getMessage().contains("slimjre.buildFull"));
            assertFalse(Files.exists(root.resolve("runtime")));
            assertFalse(Files.exists(root.resolve("runtime-full")));
            assertFalse(Files.exists(root.resolve("slim-jre-images")));
        }
    }

    @Test @EnabledOnOs(OS.LINUX)
    void missingJmodsFailsWithRepairInstructionsForEveryVariantAndLeavesOutputsUntouched() throws Exception {
        Path jdk = Files.createDirectories(root.resolve("jdk"));
        Path bin = Files.createDirectories(jdk.resolve("bin"));
        Files.createSymbolicLink(bin.resolve("java"), Path.of(System.getProperty("java.home"), "bin", "java"));
        assertFalse(Files.exists(jdk.resolve("jmods")));
        Path full = Files.createDirectories(root.resolve("runtime-full"));
        Files.writeString(full.resolve("important.txt"), "keep full");
        Files.writeString(root.resolve("report-full.txt"), "keep full report");
        Path images = Files.createDirectories(root.resolve("slim-jre-images"));
        Files.createLink(images.resolve("full.tar"), artifact);
        var c = config(List.of());
        var missingJmods = new RuntimeBuilder.Config(c.artifact(), jdk, c.output(), c.report(), c.jsonReport(),
                c.buildDirectory(), c.dependencies(), c.add(), c.exclude(), c.ignoreMissing(), c.timeout(),
                c.cache(), c.validate(), c.compression(), c.stripDebug(), c.excludeManPages(),
                c.excludeHeaderFiles(), c.bindServices(), c.validateApplication(),
                c.applicationArguments(), c.applicationEnvironment());
        for (var target : ImageBuilder.Target.values()) {
            for (var selected : List.of(
                    settings(null, true, false, "test-image:slim", "invalid disabled name",
                            List.of(), List.of("invalid disabled tag")),
                    settings("test-image", true, true, null, null, List.of(), List.of()))) {
                var error = assertThrows(IOException.class, () -> new ImageBuilder(missingJmods,
                        selected, new SystemStreamLog()).build(target));
                assertTrue(error.getMessage().startsWith("JDK jmods directory not found: " + jdk),
                        "JDK validation must report missing jmods before image generation");
                assertTrue(error.getMessage().contains("slimjre.jdkHome"));
                assertEquals("keep full", Files.readString(full.resolve("important.txt")));
                assertEquals("keep full report", Files.readString(root.resolve("report-full.txt")));
                assertTrue(Files.isSameFile(images.resolve("full.tar"), artifact));
                assertFalse(Files.exists(c.output()));
                assertFalse(Files.exists(c.report()));
                assertFalse(Files.exists(c.jsonReport()));
                assertFalse(Files.exists(images.resolve("slim.tar")));
            }
        }
    }

    @Test void suffixesTagsRatherThanNamesAndHandlesRegistryPortsAndDefaults() throws Exception {
        assertEquals(List.of("registry.example:5000/team/app:1.2-slim", "registry.example:5000/team/app:1.2-full"),
                ImageBuilder.imageNames("registry.example:5000/team/app:1.2").stream().map(Object::toString).toList());
        assertEquals("localhost:5000/app:latest-slim", ImageBuilder.imageNames("localhost:5000/app").get(0).toString());
        assertEquals("app:latest-full", ImageBuilder.imageNames("app").get(1).toString());
        assertThrows(IllegalArgumentException.class, () -> ImageBuilder.imageNames("app@sha256:" + "a".repeat(64)));
        assertThrows(IllegalArgumentException.class, () -> ImageBuilder.imageNames("scratch"));
        assertThrows(Exception.class, () -> ImageBuilder.imageNames("bad name:tag"));
        assertThrows(IllegalArgumentException.class, () -> ImageBuilder.imageNames("app:" + "a".repeat(125)));
    }

    @Test void choosesManifestAndExplicitThinAndShadedMainOrBootJarLauncher() throws Exception {
        assertEquals(List.of("/opt/java/bin/java", "-Xmx64m", "-cp", "/app/app.jar:/app/libs/*", "example.Main"),
                ImageBuilder.entrypoint(artifact, null, List.of("-Xmx64m")));
        assertEquals("other.Main", ImageBuilder.entrypoint(artifact, "other.Main", List.of()).get(3));
        jar(artifact, null, false);
        assertThrows(IllegalArgumentException.class, () -> ImageBuilder.entrypoint(artifact, null, List.of()));
        assertEquals("explicit.Main", ImageBuilder.entrypoint(artifact, "explicit.Main", List.of()).get(3));
        jar(artifact, "org.springframework.boot.loader.launch.JarLauncher", true);
        assertEquals(List.of("/opt/java/bin/java", "-jar", "/app/app.jar"),
                ImageBuilder.entrypoint(artifact, null, List.of()));
        assertThrows(IllegalArgumentException.class, () -> ImageBuilder.entrypoint(artifact, "example.Main", List.of()));
    }

    @Test void rejectsNonLinuxAndMismatchedOrNonElfJdks() throws Exception {
        Path java = root.resolve("java");
        Files.writeString(java, "not an ELF executable");
        var host = assertThrows(IllegalArgumentException.class, () -> ImageBuilder.platform(java, "Mac OS X", "aarch64"));
        assertTrue(host.getMessage().contains("run Maven in Linux"));
        assertThrows(IllegalArgumentException.class, () -> ImageBuilder.platform(java, "Windows 11", "amd64"));
        var arch = assertThrows(IllegalArgumentException.class, () -> ImageBuilder.platform(java, "Linux", "riscv64"));
        assertTrue(arch.getMessage().contains("amd64 or arm64"));
        Path fake = root.resolve("java");
        Files.writeString(fake, "#!/bin/sh\n");
        assertThrows(IllegalArgumentException.class, () -> ImageBuilder.platform(fake, "Linux", "amd64"));
        byte[] elf = new byte[20];
        elf[0] = 0x7f; elf[1] = 'E'; elf[2] = 'L'; elf[3] = 'F'; elf[4] = 2; elf[5] = 1; elf[18] = 62;
        Files.write(fake, elf);
        assertEquals("amd64", ImageBuilder.platform(fake, "Linux", "x86_64").getArchitecture());
        var mismatch = assertThrows(IllegalArgumentException.class, () -> ImageBuilder.platform(fake, "Linux", "aarch64"));
        assertTrue(mismatch.getMessage().contains("slimjre.jdkHome"));
        assertTrue(mismatch.getMessage().contains("Linux arm64 JDK"));
        elf[18] = (byte) 183;
        Files.write(fake, elf);
        assertEquals("arm64", ImageBuilder.platform(fake, "Linux", "aarch64").getArchitecture());
    }

    @Test void fullJdkLayerRetainsToolsModulesAndNativeLibraries() throws Exception {
        Path jdk = Path.of(System.getProperty("java.home"));
        var files = ImageBuilder.runtimeLayer(jdk, true).getEntries();
        Set<String> paths = files.stream().map(entry -> entry.getExtractionPath().toString()).collect(java.util.stream.Collectors.toSet());
        assertHostJdkPaths(paths);
        if (Files.exists(jdk.resolve("jmods/java.base.jmod"))) {
            assertTrue(paths.contains("/opt/java/jmods/java.base.jmod"));
        }
    }

    @Test void fullJdkLayerCanOmitOnlyJmods() throws Exception {
        Path jdk = Path.of(System.getProperty("java.home"));
        var files = ImageBuilder.runtimeLayer(jdk, true, true).getEntries();
        Set<String> paths = files.stream().map(entry -> entry.getExtractionPath().toString()).collect(java.util.stream.Collectors.toSet());
        Set<String> allPaths = ImageBuilder.runtimeLayer(jdk, true, false).getEntries().stream()
                .map(entry -> entry.getExtractionPath().toString()).collect(java.util.stream.Collectors.toSet());
        allPaths.removeIf(path -> path.equals("/opt/java/jmods") || path.startsWith("/opt/java/jmods/"));
        assertEquals(allPaths, paths);
        assertFalse(paths.stream().anyMatch(path -> path.equals("/opt/java/jmods")
                || path.startsWith("/opt/java/jmods/")));
        assertHostJdkPaths(paths);
    }

    private static void assertHostJdkPaths(Set<String> paths) {
        String os = System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT);
        boolean windows = os.startsWith("windows");
        String suffix = windows ? ".exe" : "";
        assertTrue(paths.contains("/opt/java/bin/javac" + suffix));
        assertTrue(paths.contains("/opt/java/bin/jlink" + suffix));
        assertTrue(paths.contains("/opt/java/bin/java" + suffix));
        String nativeLibrary = windows ? "bin/server/jvm.dll"
                : os.startsWith("mac") ? "lib/server/libjvm.dylib" : "lib/server/libjvm.so";
        assertTrue(paths.contains("/opt/java/" + nativeLibrary));
    }

    @Test void fullJdkLayerIncludesOrOmitsFixtureJmods() throws Exception {
        Path jdk = Files.createDirectories(root.resolve("fixture-jdk"));
        for (String file : List.of("bin/java", "bin/javac", "bin/jlink",
                "lib/server/libjvm.so", "jmods/java.base.jmod")) {
            Path path = jdk.resolve(file);
            Files.createDirectories(path.getParent());
            Files.writeString(path, file);
        }
        Set<String> allPaths = ImageBuilder.runtimeLayer(jdk, false, false).getEntries().stream()
                .map(entry -> entry.getExtractionPath().toString()).collect(java.util.stream.Collectors.toSet());
        Set<String> withoutJmods = ImageBuilder.runtimeLayer(jdk, false, true).getEntries().stream()
                .map(entry -> entry.getExtractionPath().toString()).collect(java.util.stream.Collectors.toSet());
        for (String file : List.of("bin/java", "bin/javac", "bin/jlink",
                "lib/server/libjvm.so", "jmods/java.base.jmod")) {
            assertTrue(allPaths.contains("/opt/java/" + file));
        }
        allPaths.removeIf(path -> path.equals("/opt/java/jmods") || path.startsWith("/opt/java/jmods/"));
        assertEquals(allPaths, withoutJmods);
    }

    @Test void dependencyNamesAreStableAndDoNotCollideOrModifyOriginalJar() throws Exception {
        Path a = Files.createDirectories(root.resolve("a")).resolve("same.jar");
        Path b = Files.createDirectories(root.resolve("b")).resolve("same.jar");
        jar(a, "first.Main", false);
        jar(b, "second.Main", false);
        byte[] original = Files.readAllBytes(artifact);
        var first = ImageBuilder.applicationLayer(artifact, List.of(a.toFile(), b.toFile(), a.toFile(), artifact.toFile()));
        var second = ImageBuilder.applicationLayer(artifact, List.of(b.toFile(), a.toFile()));
        assertEquals(2, first.getEntries().stream().filter(e -> e.getExtractionPath().toString().startsWith("/app/libs/")).count());
        assertEquals(first.getEntries(), second.getEntries());
        assertEquals(first.getEntries().size(), first.getEntries().stream().map(FileEntry::getExtractionPath).distinct().count());
        FileEntry appDirectory = first.getEntries().stream()
                .filter(entry -> entry.getExtractionPath().toString().equals("/app")).findFirst().orElseThrow();
        assertEquals("755", appDirectory.getPermissions().toOctalString());
        assertEquals("65532:65532", appDirectory.getOwnership());
        assertArrayEquals(original, Files.readAllBytes(artifact));
    }

    @Test void jarLauncherPathsFilesOwnershipPermissionsAndMountTargetsAreComposable() throws Exception {
        Path configDirectory = Files.createDirectories(root.resolve("config-tree/nested"));
        Path configFile = configDirectory.resolve("settings.yml");
        Files.writeString(configFile, "value");
        ImageFile file = new ImageFile();
        file.setSource(root.resolve("config-tree").toFile());
        file.setDestination("/etc/service");
        file.setFilePermissions("640");
        file.setDirectoryPermissions("750");
        file.setOwnership("1234:2345");
        var layer = ImageBuilder.applicationLayer(artifact, List.of(), "/opt/service/service.jar",
                "/opt/service/libs", "/opt/service", "775", "1234:2345", List.of(file),
                List.of("/var/lib/service"));
        Map<String, FileEntry> entries = new HashMap<>();
        for (FileEntry entry : layer.getEntries()) entries.put(entry.getExtractionPath().toString(), entry);
        assertTrue(entries.containsKey("/var/lib/service"));
        assertFalse(entries.containsKey("/var/lib/service/settings.yml"));
        assertEquals("640", entries.get("/etc/service/nested/settings.yml").getPermissions().toOctalString());
        assertEquals("1234:2345", entries.get("/etc/service/nested/settings.yml").getOwnership());
        assertEquals("775", entries.get("/opt/service").getPermissions().toOctalString());
        assertEquals("1234:2345", entries.get("/opt/service/service.jar").getOwnership());
        assertFalse(entries.containsKey("/opt"));
        assertFalse(entries.containsKey("/opt/java"));
        assertEquals(List.of("/opt/java/bin/java", "-Xmx256m", "-jar", "/opt/service/service.jar"),
                ImageBuilder.entrypoint(artifact, null, List.of("-Xmx256m"), "/opt/service/service.jar",
                        "jar", "/opt/service/libs"));
        assertThrows(IllegalArgumentException.class, () -> ImageBuilder.applicationLayer(artifact, List.of(),
                "/app/app.jar", "/app/libs", "/app", "755", "65532:65532", List.of(),
                List.of("/mnt/data", "/mnt/data/subdir")));
    }

    @Test void rejectsUnsafeImagePathsAndConfiguredFileCollisions() throws Exception {
        for (String path : List.of("relative/file", "/app/../secret", "/app//secret", "/app/")) {
            assertThrows(IllegalArgumentException.class, () -> ImageBuilder.applicationLayer(artifact, List.of(),
                    path, "/app/libs", "/app", "755", "65532:65532", List.of(), List.of()));
        }
        ImageFile collision = new ImageFile();
        collision.setSource(artifact.toFile());
        collision.setDestination("/app/app.jar");
        assertThrows(IllegalArgumentException.class, () -> ImageBuilder.applicationLayer(artifact, List.of(),
                "/app/app.jar", "/app/libs", "/app", "755", "65532:65532", List.of(collision), List.of()));
        collision.setDestination("/app/mount/file");
        assertThrows(IllegalArgumentException.class, () -> ImageBuilder.applicationLayer(artifact, List.of(),
                "/app/app.jar", "/app/libs", "/app", "755", "65532:65532", List.of(collision), List.of("/app/mount")));
    }

    @Test @EnabledOnOs(OS.LINUX)
    void dependencyPackagingCanBeDisabledWithoutExcludingDependenciesFromAnalysis() throws Exception {
        helloApplication();
        Path source = root.resolve("Dependency.java");
        Files.writeString(source, "public class Dependency { java.sql.Connection connection; }");
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "-d", root.toString(), source.toString()));
        Path dependency = root.resolve("dependency.jar");
        try (var jar = new JarOutputStream(Files.newOutputStream(dependency))) {
            jar.putNextEntry(new JarEntry("Dependency.class"));
            jar.write(Files.readAllBytes(root.resolve("Dependency.class")));
            jar.closeEntry();
        }
        var config = new RuntimeBuilder.Config(artifact, Path.of(System.getProperty("java.home")),
                root.resolve("runtime"), root.resolve("report.txt"), root.resolve("report.json"), root.toString(),
                List.of(dependency.toFile()), List.of(), List.of(), false, 120, true, true, 2, true, true, true,
                false, false, List.of(), Map.of());
        for (boolean include : List.of(true, false)) {
            var s = settings("app");
            var selected = new ImageBuilder.Settings(s.destination(), s.base(), s.mainClass(), s.jvmFlags(),
                    s.args(), s.environment(), s.user(), s.offline(), true, false, null, null,
                    List.of(), List.of(), include, "/app/app.jar", "/app", "auto", "755",
                    "65532:65532", List.of(), List.of(), List.of(), null,
                    include ? List.of(dependency.toFile()) : List.of());
            new ImageBuilder(config, selected, new SystemStreamLog()).build(ImageBuilder.Target.TAR);
            assertTrue(modules(config.output()).contains("java.sql"), "Dependency must still be analyzed");
            Set<String> entries = new HashSet<>();
            try (var in = new TarArchiveInputStream(Files.newInputStream(root.resolve("slim-jre-images/slim.tar")))) {
                for (var entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                    if (entry.isDirectory() || entry.getName().endsWith(".json")) continue;
                    byte[] bytes = in.readAllBytes();
                    var stream = bytes.length > 2 && bytes[0] == 0x1f && bytes[1] == (byte) 0x8b
                            ? new GzipCompressorInputStream(new ByteArrayInputStream(bytes)) : new ByteArrayInputStream(bytes);
                    try (var layer = new TarArchiveInputStream(stream)) {
                        for (var file = layer.getNextEntry(); file != null; file = layer.getNextEntry()) {
                            entries.add(file.getName());
                        }
                    }
                }
            }
            assertTrue(entries.contains("app/app.jar"));
            assertEquals(include, entries.stream().anyMatch(name -> name.startsWith("app/libs/") && name.endsWith(".jar")));
        }
        var s = settings("app");
        var analysisOnly = new ImageBuilder.Settings(s.destination(), s.base(), s.mainClass(), s.jvmFlags(),
                s.args(), s.environment(), s.user(), s.offline(), true, false, null, null,
                List.of(), List.of(), true, "/app/app.jar", "/app", "auto", "755",
                "65532:65532", List.of(), List.of(), List.of(), null, List.of());
        new ImageBuilder(config, analysisOnly, new SystemStreamLog()).build(ImageBuilder.Target.TAR);
        assertFalse(imageEntries(root.resolve("slim-jre-images/slim.tar")).stream()
                .anyMatch(name -> name.startsWith("app/libs/") && name.endsWith(".jar")),
                "Analysis dependencies are not copied when the project packaging selection is empty");
        var external = new ImageBuilder.Settings(s.destination(), s.base(), s.mainClass(), s.jvmFlags(),
                s.args(), s.environment(), s.user(), s.offline(), true, false, null, null,
                List.of(), List.of(), false, "/app/app.jar", "/app", "classpath", "755",
                "65532:65532", List.of(), List.of(), List.of(dependency.toFile()), null);
        new ImageBuilder(config, external, new SystemStreamLog()).build(ImageBuilder.Target.TAR);
        assertTrue(imageEntries(root.resolve("slim-jre-images/slim.tar")).stream()
                .anyMatch(name -> name.startsWith("app/libs/") && name.endsWith(".jar")),
                "Explicit external dependencies are packaged independently of project dependency packaging");
    }

    @Test @EnabledOnOs(OS.LINUX)
    void runtimePermissionsAndInternalLinksAreSafeAndExternalLinksAreRejected() throws Exception {
        Path runtime = Files.createDirectories(root.resolve("runtime"));
        Path bin = Files.createDirectories(runtime.resolve("bin"));
        Path java = bin.resolve("java");
        Files.writeString(java, "executable");
        assertTrue(java.toFile().setExecutable(true, true));
        Path legal = Files.createDirectories(runtime.resolve("legal"));
        Files.writeString(legal.resolve("COPYRIGHT"), "copyright");
        Files.createSymbolicLink(legal.resolve("LICENSE"), Path.of("COPYRIGHT"));
        Files.createSymbolicLink(runtime.resolve("licenses"), Path.of("legal"));
        Map<String, FileEntry> files = new HashMap<>();
        for (var entry : ImageBuilder.runtimeLayer(runtime).getEntries()) files.put(entry.getExtractionPath().toString(), entry);
        assertEquals("755", files.get("/opt/java/bin/java").getPermissions().toOctalString());
        assertEquals("755", files.get("/opt/java/legal/LICENSE").getPermissions().toOctalString());
        assertTrue(Files.isSymbolicLink(files.get("/opt/java/legal/LICENSE").getSourceFile()));
        assertEquals("COPYRIGHT", Files.readSymbolicLink(files.get("/opt/java/legal/LICENSE").getSourceFile()).toString());
        assertTrue(Files.isSymbolicLink(files.get("/opt/java/licenses").getSourceFile()));
        assertEquals("755", files.get("/opt/java/licenses").getPermissions().toOctalString());
        assertEquals("legal", Files.readSymbolicLink(files.get("/opt/java/licenses").getSourceFile()).toString());
        Files.createSymbolicLink(runtime.resolve("outside"), artifact);
        assertThrows(IOException.class, () -> ImageBuilder.runtimeLayer(runtime));
        Files.delete(runtime.resolve("outside"));
        Files.createSymbolicLink(legal.resolve("cycle"), Path.of("cycle"));
        assertThrows(IOException.class, () -> ImageBuilder.runtimeLayer(runtime));
        Files.delete(legal.resolve("cycle"));
        Files.createSymbolicLink(legal.resolve("dangling"), Path.of("missing"));
        assertThrows(IOException.class, () -> ImageBuilder.runtimeLayer(runtime));
        Files.delete(legal.resolve("dangling"));
        Files.createSymbolicLink(legal.resolve("absolute"), legal.resolve("COPYRIGHT").toAbsolutePath());
        Map<String, FileEntry> absoluteFiles = new HashMap<>();
        for (var entry : ImageBuilder.runtimeLayer(runtime).getEntries()) {
            absoluteFiles.put(entry.getExtractionPath().toString(), entry);
        }
        assertFalse(Files.isSymbolicLink(absoluteFiles.get("/opt/java/legal/absolute").getSourceFile()));
        assertEquals("755", absoluteFiles.get("/opt/java/legal/absolute").getPermissions().toOctalString());
        assertEquals("copyright", Files.readString(
                absoluteFiles.get("/opt/java/legal/absolute").getSourceFile()));
    }

    @Test void validatesDestinationAndMainBeforeGeneratingAnyRuntimeAndRegistryNeedsDestination() throws Exception {
        ImageBuilder invalid = new ImageBuilder(config(List.of()), settings("bad name"), new SystemStreamLog());
        assertThrows(Exception.class, () -> invalid.build(ImageBuilder.Target.TAR));
        assertFalse(Files.exists(config(List.of()).output()));
        jar(artifact, null, false);
        assertThrows(Exception.class, () -> new ImageBuilder(config(List.of()), settings("app"), new SystemStreamLog()).build(ImageBuilder.Target.TAR));
        assertFalse(Files.exists(config(List.of()).output()));
        BuildMojo mojo = new BuildMojo();
        mojo.project = new MavenProject();
        MojoExecutionException error = assertThrows(MojoExecutionException.class, mojo::execute);
        assertTrue(error.getMessage().contains("slimjre.to.image is required"));
    }

    @Test @EnabledOnOs(OS.LINUX)
    void rejectsImageDirectorySymlinksBeforeGeneratingRuntime() throws Exception {
        Path external = Files.createDirectories(root.resolve("external"));
        Files.createSymbolicLink(root.resolve("slim-jre-images"), external);
        var error = assertThrows(IOException.class, () -> new ImageBuilder(config(List.of()), settings("app"),
                new SystemStreamLog()).build(ImageBuilder.Target.TAR));
        assertTrue(error.getMessage().contains("symbolic"));
        assertFalse(Files.exists(config(List.of()).output()));
    }

    @Test void requiresExplicitBaseBeforeGeneratingRuntimes() throws Exception {
        for (String base : new String[]{null, "", "  "}) {
            for (var target : ImageBuilder.Target.values()) {
                var s = settings("app");
                var missing = new ImageBuilder.Settings(s.destination(), base, s.mainClass(), s.jvmFlags(),
                        s.args(), s.environment(), s.user(), s.offline());
                var error = assertThrows(IllegalArgumentException.class,
                        () -> new ImageBuilder(config(List.of()), missing, new SystemStreamLog()).build(target));
                assertTrue(error.getMessage().contains("slimjre.from.image"));
                assertFalse(Files.exists(config(List.of()).output()));
                assertFalse(Files.exists(root.resolve("slim-jre-images")));
            }
        }
        for (AbstractImageMojo mojo : List.of(new BuildMojo(), new DockerBuildMojo(), new BuildTarMojo())) {
            mojo.project = new MavenProject();
            mojo.toImage = "app";
            var error = assertThrows(MojoExecutionException.class,
                    () -> mojo.buildImages(ImageBuilder.Target.TAR));
            assertTrue(error.getMessage().contains("slimjre.from.image is required"));
        }
    }

    @Test @EnabledOnOs(OS.LINUX)
    void rejectsHardLinkedTarOutputsBeforeGeneratingRuntime() throws Exception {
        var c = config(List.of());
        Path images = Files.createDirectories(root.resolve("slim-jre-images"));
        Files.createLink(images.resolve("slim.tar"), artifact);
        byte[] original = Files.readAllBytes(artifact);
        var error = assertThrows(IOException.class, () -> new ImageBuilder(c, settings("app"),
                new SystemStreamLog()).build(ImageBuilder.Target.TAR));
        assertTrue(error.getMessage().contains("overlaps an input"));
        assertArrayEquals(original, Files.readAllBytes(artifact));
        assertFalse(Files.exists(c.output()));
    }

    @Test @EnabledOnOs(OS.LINUX)
    void slimOnlyPreservesDisabledUnmanagedFullRuntimeReportsAndUnsafeTar() throws Exception {
        helloApplication();
        var c = config(List.of());
        Path full = Files.createDirectories(root.resolve("runtime-full"));
        Files.writeString(full.resolve("important.txt"), "keep");
        Files.createSymbolicLink(root.resolve("report-full.txt"), artifact);
        Files.writeString(root.resolve("report-full.json"), "keep report");
        Path images = Files.createDirectories(root.resolve("slim-jre-images"));
        Files.createLink(images.resolve("full.tar"), artifact);
        byte[] original = Files.readAllBytes(artifact);
        BuildTarMojo mojo = new BuildTarMojo();
        mojo.project = new MavenProject();
        mojo.project.setArtifactId("project-default");
        mojo.project.setVersion("1.0");
        mojo.project.getBuild().setDirectory(root.toString());
        mojo.artifact = artifact.toFile();
        mojo.outputDirectory = c.output().toFile();
        mojo.reportFile = c.report().toFile();
        mojo.jsonReportFile = c.jsonReport().toFile();
        mojo.fromImage = "scratch";
        mojo.user = "65532:65532";
        mojo.timeoutSeconds = 120;
        mojo.buildFull = false;
        mojo.fullImage = "invalid disabled name";
        mojo.fullTags = List.of("invalid disabled tag");
        mojo.execute();
        assertEquals(Set.of("project-default:1.0-slim"), repoTags(images.resolve("slim.tar")));
        assertEquals("keep", Files.readString(full.resolve("important.txt")));
        assertTrue(Files.isSymbolicLink(root.resolve("report-full.txt")));
        assertEquals("keep report", Files.readString(root.resolve("report-full.json")));
        assertTrue(Files.isSameFile(images.resolve("full.tar"), artifact));
        assertArrayEquals(original, Files.readAllBytes(artifact));
    }

    @Test @EnabledOnOs(OS.LINUX)
    void fullOnlySkipsSlimRuntimeValidationAndPreservesItsOutputs() throws Exception {
        helloApplication();
        var c = config(List.of("java.base"));
        Path slim = Files.createDirectories(c.output());
        Files.writeString(slim.resolve("important.txt"), "keep slim");
        Files.createSymbolicLink(c.report(), artifact);
        Files.writeString(c.jsonReport(), "keep slim report");
        Path images = Files.createDirectories(root.resolve("slim-jre-images"));
        Files.createSymbolicLink(images.resolve("slim.tar"), artifact);
        byte[] original = Files.readAllBytes(artifact);
        StringBuilder warnings = new StringBuilder();
        var log = new SystemStreamLog() {
            @Override public void warn(CharSequence content) { warnings.append(content).append('\n'); }
        };
        new ImageBuilder(c, settings(null, false, true, "bad name", "example:full",
                List.of("bad tag"), List.of("latest-full")), log).build(ImageBuilder.Target.TAR);
        assertTrue(warnings.toString().contains("libc and native libraries are not verified"));
        assertTrue(warnings.toString().contains("Alpine needs a musl JDK, not glibc"));
        assertTrue(warnings.toString().contains("fromImage"));
        assertEquals(Set.of("example:full", "example:latest-full"), repoTags(images.resolve("full.tar")));
        assertEquals("keep slim", Files.readString(slim.resolve("important.txt")));
        assertTrue(Files.isSymbolicLink(c.report()));
        assertEquals("keep slim report", Files.readString(c.jsonReport()));
        assertTrue(Files.isSymbolicLink(images.resolve("slim.tar")));
        assertArrayEquals(original, Files.readAllBytes(artifact));
        assertFalse(Files.exists(root.resolve("runtime-full")));
        assertTrue(Files.isRegularFile(Path.of(System.getProperty("java.home"), "bin", "javac")));
    }

    @Test @EnabledOnOs(OS.LINUX)
    void fullOnlySeparateJdkOmitsJmodsByDefaultAndCanRetainUsableArchives() throws Exception {
        helloApplication();
        Path sourceJdk = Path.of(System.getProperty("java.home")).toRealPath();
        Path fullJdk = root.resolve("separate-jdk");
        command(List.of("cp", "-a", sourceJdk.toString(), fullJdk.toString()));
        Files.writeString(fullJdk.resolve("separate-jdk-marker"), "selected");
        Path sourceJmod = sourceJdk.resolve("jmods/java.base.jmod");
        byte[] originalJmod = java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(sourceJmod));
        var c = config(List.of());
        BuildTarMojo mojo = new BuildTarMojo();
        mojo.project = new MavenProject();
        mojo.project.setArtifactId("separate-jdk");
        mojo.project.setVersion("1.0");
        mojo.project.getBuild().setDirectory(root.toString());
        mojo.artifact = artifact.toFile();
        mojo.outputDirectory = c.output().toFile();
        mojo.reportFile = c.report().toFile();
        mojo.jsonReportFile = c.jsonReport().toFile();
        mojo.fromImage = "scratch";
        mojo.user = "65532:65532";
        mojo.buildSlim = false;
        mojo.fullJdkHome = fullJdk.toFile();
        mojo.execute();

        Path fullTar = root.resolve("slim-jre-images/full.tar");
        long omittedSize = Files.size(fullTar);
        Path omitted = extractImage(fullTar, root.resolve("omitted"));
        assertFalse(Files.exists(omitted.resolve("opt/java/jmods")));
        assertEquals("selected", Files.readString(omitted.resolve("opt/java/separate-jdk-marker")));
        assertEquals(modules(sourceJdk), modules(omitted.resolve("opt/java")));
        assertEquals("hello", command(List.of(omitted.resolve("opt/java/bin/java").toString(),
                "-jar", artifact.toString())).trim());

        mojo.omitJmodsFromFull = false;
        mojo.execute();
        assertTrue(Files.size(fullTar) > omittedSize);
        Path retained = extractImage(fullTar, root.resolve("retained"));
        Path packagedJdk = retained.resolve("opt/java");
        assertEquals(-1, Files.mismatch(sourceJmod, packagedJdk.resolve("jmods/java.base.jmod")));
        assertEquals(modules(sourceJdk), modules(packagedJdk));
        assertEquals("hello", command(List.of(packagedJdk.resolve("bin/java").toString(),
                "-jar", artifact.toString())).trim());
        assertTrue(command(List.of(packagedJdk.resolve("bin/jmod").toString(), "describe",
                packagedJdk.resolve("jmods/java.base.jmod").toString())).contains("java.base"));
        Path linked = root.resolve("linked-from-image");
        command(List.of(packagedJdk.resolve("bin/jlink").toString(), "--module-path",
                packagedJdk.resolve("jmods").toString(), "--add-modules", "java.base",
                "--output", linked.toString()));
        assertEquals("hello", command(List.of(linked.resolve("bin/java").toString(),
                "-jar", artifact.toString())).trim());
        assertArrayEquals(originalJmod, java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(sourceJmod)));
        assertTrue(Files.exists(fullJdk.resolve("jmods/java.base.jmod")));
        assertFalse(Files.exists(c.output()));
    }

    @Test @EnabledOnOs(OS.LINUX)
    void buildsBothOfflineTarImagesWithDistinctRuntimesAndRunnableManifestApplication() throws Exception {
        helloApplication();
        byte[] original = Files.readAllBytes(artifact);
        var config = config(List.of("java.desktop"));
        Path unrelated = root.resolve("unrelated-input");
        Files.writeString(unrelated, "preserve shared inode");
        Path extraConfig = root.resolve("extra.conf");
        Files.writeString(extraConfig, "configured image file");
        ImageFile extra = new ImageFile();
        extra.setSource(extraConfig.toFile());
        extra.setDestination("/etc/example/extra.conf");
        extra.setFilePermissions("640");
        extra.setOwnership("65532:65532");
        Path images = Files.createDirectories(root.resolve("slim-jre-images"));
        Files.createLink(images.resolve("slim.tar"), unrelated);
        Files.createLink(images.resolve("full.tar"), unrelated);
        var baseSettings = settings("example:0.4.0-beta", true, true, null, null,
                List.of("0.4.0-beta", "latest", "latest"), List.of("latest-full"));
        var mountedSettings = new ImageBuilder.Settings(baseSettings.destination(), baseSettings.base(),
                baseSettings.mainClass(), baseSettings.jvmFlags(), baseSettings.args(), baseSettings.environment(),
                baseSettings.user(), baseSettings.offline(), baseSettings.buildSlim(), baseSettings.buildFull(),
                baseSettings.slimImage(), baseSettings.fullImage(), baseSettings.slimTags(), baseSettings.fullTags(),
                false, "/app/app.jar", "/app", "auto", "755", "65532:65532", List.of(extra),
                List.of("/var/lib/app"), List.of(), null);
        new ImageBuilder(config, mountedSettings,
                new SystemStreamLog()).build(ImageBuilder.Target.TAR);
        assertEquals("preserve shared inode", Files.readString(unrelated));
        assertFalse(Files.isSameFile(images.resolve("slim.tar"), unrelated));
        assertFalse(Files.isSameFile(images.resolve("full.tar"), unrelated));
        assertFalse(modules(config.output()).contains("java.sql"));
        assertFalse(modules(config.output()).contains("java.desktop"));
        String fullModules = command(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "--list-modules"));
        assertTrue(fullModules.contains("java.sql"));
        assertTrue(fullModules.contains("java.desktop"));
        assertEquals("hello", command(List.of(config.output().resolve("bin/java").toString(), "-jar", artifact.toString())).trim());
        assertEquals("hello", command(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-jar", artifact.toString())).trim());
        for (String variant : List.of("slim", "full")) {
            Path tar = root.resolve("slim-jre-images/" + variant + ".tar");
            Map<String, byte[]> json = new HashMap<>();
            boolean executable = false;
            boolean helper = false;
            boolean compiler = false;
            boolean moduleArchive = false;
            boolean nativeLibrary = false;
            boolean configuredFile = false;
            boolean mountFile = false;
            try (var in = new TarArchiveInputStream(Files.newInputStream(tar))) {
                var entry = in.getNextEntry();
                while (entry != null) {
                    if (entry.getName().endsWith(".json")) json.put(entry.getName(), in.readAllBytes());
                    else if (!entry.isDirectory()) {
                        byte[] bytes = in.readAllBytes();
                        var stream = bytes.length > 2 && bytes[0] == 0x1f && bytes[1] == (byte) 0x8b
                                ? new GzipCompressorInputStream(new ByteArrayInputStream(bytes)) : new ByteArrayInputStream(bytes);
                        try (var layer = new TarArchiveInputStream(stream)) {
                            var file = layer.getNextEntry();
                            while (file != null) {
                                if (file.getName().equals("opt/java/bin/java")) executable = (file.getMode() & 0111) == 0111;
                                if (file.getName().equals("opt/java/lib/jspawnhelper")) helper = (file.getMode() & 0111) == 0111;
                                if (file.getName().equals("opt/java/bin/javac")) compiler = true;
                                if (file.getName().equals("opt/java/jmods/java.base.jmod")) moduleArchive = true;
                                if (file.getName().equals("opt/java/lib/server/libjvm.so")) nativeLibrary = true;
                                if (file.getName().equals("etc/example/extra.conf")) configuredFile = true;
                                if (!file.isDirectory() && file.getName().startsWith("var/lib/app/")) mountFile = true;
                                file = layer.getNextEntry();
                            }
                        }
                    }
                    entry = in.getNextEntry();
                }
            }
            ObjectMapper mapper = new ObjectMapper();
            JsonNode imageManifest = mapper.readTree(json.get("manifest.json")).get(0);
            Set<String> expectedTags = variant.equals("slim")
                    ? Set.of("example:0.4.0-beta-slim", "example:0.4.0-beta", "example:latest")
                    : Set.of("example:0.4.0-beta-full", "example:latest-full");
            assertEquals(expectedTags, tags(imageManifest));
            assertEquals(expectedTags.size(), imageManifest.get("RepoTags").size());
            JsonNode imageConfig = mapper.readTree(json.get(imageManifest.get("Config").asText()));
            assertEquals("linux", imageConfig.get("os").asText());
            JsonNode container = imageConfig.get("config");
            assertEquals("65532:65532", container.get("User").asText());
            assertEquals("/app", container.get("WorkingDir").asText());
            assertEquals(List.of("/opt/java/bin/java", "-Dmessage=a b", "-cp", "/app/app.jar:/app/libs/*", "Hello"),
                    mapper.convertValue(container.get("Entrypoint"), List.class));
            assertEquals(List.of("an argument"), mapper.convertValue(container.get("Cmd"), List.class));
            assertTrue(container.get("Env").toString().contains("JAVA_HOME=/opt/java"));
            assertTrue(container.get("Env").toString().contains("APP_MODE=test"));
            assertTrue(container.get("Volumes").has("/var/lib/app"));
            assertTrue(configuredFile);
            assertFalse(mountFile);
            assertTrue(executable);
            assertTrue(helper);
            if (variant.equals("full")) {
                assertTrue(compiler);
                assertFalse(moduleArchive);
                assertTrue(nativeLibrary);
            }
        }
        assertArrayEquals(original, Files.readAllBytes(artifact));
    }

    @Test @EnabledOnOs(OS.LINUX)
    @EnabledIfSystemProperty(named = "slimjre.test.docker", matches = "true")
    void selectedBaseSupportsNativeLibrariesEnvironmentAndWritablePaths() throws Exception {
        Path source = root.resolve("NativeProbe.java");
        Files.writeString(source, "public class NativeProbe { public static void main(String[] args) throws Exception { "
                + "System.load(\"/lib/\" + System.getProperty(\"os.arch\").replace(\"amd64\", \"x86_64\") + \"-linux-gnu/libz.so.1\"); "
                + "var log = java.nio.file.Path.of(System.getProperty(\"app.log.file\")); "
                + "java.nio.file.Files.createDirectories(log.getParent()); "
                + "java.nio.file.Files.writeString(log, \"container probe\"); "
                + "java.nio.file.Files.writeString(java.nio.file.Path.of(\"writable.txt\"), \"non-root writable\"); "
                + "java.nio.file.Path opt = java.nio.file.Path.of(\"/opt\"); "
                + "java.nio.file.Path javaRuntime = java.nio.file.Path.of(\"/opt/java\"); "
                + "try { java.nio.file.Files.createFile(opt.resolve(\"ancestor-write-probe\")); "
                + "throw new AssertionError(\"/opt is writable by the non-root application user\"); } "
                + "catch (java.nio.file.AccessDeniedException expected) {} "
                + "try { java.nio.file.Files.createFile(javaRuntime.resolve(\"sibling-write-probe\")); "
                + "throw new AssertionError(\"/opt/java is writable by the non-root application user\"); } "
                + "catch (java.nio.file.AccessDeniedException expected) {} "
                + "Integer optUid = (Integer) java.nio.file.Files.getAttribute(opt, \"unix:uid\"); "
                + "Integer javaUid = (Integer) java.nio.file.Files.getAttribute(javaRuntime, \"unix:uid\"); "
                + "Integer appUid = (Integer) java.nio.file.Files.getAttribute(java.nio.file.Path.of(\"/opt/ojp\"), \"unix:uid\"); "
                + "if (optUid == 65532 || javaUid == 65532) throw new AssertionError(\"base ancestor ownership changed\"); "
                + "if (appUid != 65532) throw new AssertionError(\"application directory ownership: \" + appUid); "
                + "if (!\"/opt/app-data\".equals(System.getenv(\"APP_DATA_PATH\"))) throw new AssertionError(\"data path\"); "
                + "if (!\"mounted\".equals(java.nio.file.Files.readString(java.nio.file.Path.of(System.getenv(\"APP_DATA_PATH\"), \"mounted.txt\")))) "
                + "throw new AssertionError(\"runtime mount\"); "
                + "byte[] input = \"native-library-smoke-ok\".getBytes(java.nio.charset.StandardCharsets.UTF_8); "
                + "var bytes = new java.io.ByteArrayOutputStream(); "
                + "try (var zip = new java.util.zip.GZIPOutputStream(bytes)) { zip.write(input); } "
                + "try (var zip = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray()))) { "
                + "System.out.println(new String(zip.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)); } } }");
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", root.toString(), source.toString()));
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().putValue("Manifest-Version", "1.0");
        manifest.getMainAttributes().putValue("Main-Class", "NativeProbe");
        try (var out = new JarOutputStream(Files.newOutputStream(artifact), manifest)) {
            out.putNextEntry(new JarEntry("NativeProbe.class"));
            out.write(Files.readAllBytes(root.resolve("NativeProbe.class")));
            out.closeEntry();
        }
        String base = System.getProperty("slimjre.test.fromImage");
        assertNotNull(base, "Select a glibc test base with -Dslimjre.test.fromImage");
        String name = "slim-jre-image-test:" + UUID.randomUUID();
        String aliasTag = "alias-" + UUID.randomUUID();
        Path mountedData = Files.createDirectories(root.resolve("mounted-data"));
        Files.writeString(mountedData.resolve("mounted.txt"), "mounted");
        var settings = new ImageBuilder.Settings(name, base, null, List.of("--enable-native-access=ALL-UNNAMED",
                "-Dapp.log.file=/tmp/test-logs/app.log"), List.of(),
                Map.of("APP_DATA_PATH", "/opt/baked-data"), "65532:65532", false,
                true, true, null, null, List.of(aliasTag + "-slim"), List.of(aliasTag + "-full"),
                false, "/opt/ojp/ojp-server.jar", "/opt/ojp", "auto", "755", "65532:65532", List.of(),
                List.of("/opt/app-data"), List.of(), null);
        try {
            new ImageBuilder(config(List.of()), settings, new SystemStreamLog()).build(ImageBuilder.Target.DOCKER);
            for (String variant : List.of("slim", "full")) {
                assertEquals("native-library-smoke-ok",
                        command(List.of("docker", "run", "--rm", "-v",
                                mountedData + ":/opt/app-data", "-e", "APP_DATA_PATH=/opt/app-data",
                                name + "-" + variant)).trim());
                if (variant.equals("full")) {
                    assertTrue(command(List.of("docker", "run", "--rm", "--entrypoint",
                            "/opt/java/bin/javac", name + "-full", "-version")).contains("javac"));
                }
                String alias = "slim-jre-image-test:" + aliasTag + "-" + variant;
                assertEquals(command(List.of("docker", "image", "inspect", "--format", "{{.Id}}", name + "-" + variant)),
                        command(List.of("docker", "image", "inspect", "--format", "{{.Id}}", alias)));
                assertEquals("native-library-smoke-ok", command(List.of("docker", "run", "--rm", "-v",
                        mountedData + ":/opt/app-data", "-e", "APP_DATA_PATH=/opt/app-data", alias)).trim());
            }
        } finally {
            command(List.of("docker", "image", "rm", "--force", name + "-slim", name + "-full",
                    "slim-jre-image-test:" + aliasTag + "-slim", "slim-jre-image-test:" + aliasTag + "-full"));
        }
    }

    private static String modules(Path runtime) throws Exception {
        return command(List.of(runtime.resolve("bin/java").toString(), "--list-modules"));
    }

    private Path extractImage(Path tar, Path destination) throws Exception {
        Files.createDirectories(destination);
        Path layer = root.resolve("image-layer.tar");
        try (var in = new TarArchiveInputStream(Files.newInputStream(tar))) {
            for (var entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                if (entry.isDirectory() || entry.getName().endsWith(".json")) continue;
                Files.copy(in, layer, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                command(List.of("tar", "-xf", layer.toString(), "-C", destination.toString()));
            }
        } finally {
            Files.deleteIfExists(layer);
        }
        return destination;
    }

    private static Set<String> repoTags(Path tar) throws Exception {
        try (var in = new TarArchiveInputStream(Files.newInputStream(tar))) {
            var entry = in.getNextEntry();
            while (entry != null) {
                if (entry.getName().equals("manifest.json")) {
                    JsonNode manifest = new ObjectMapper().readTree(in.readAllBytes());
                    assertEquals(1, manifest.size(), "One image with all aliases per archive");
                    return tags(manifest.get(0));
                }
                entry = in.getNextEntry();
            }
        }
        throw new AssertionError("Missing image manifest");
    }

    private static Set<String> imageEntries(Path tar) throws Exception {
        Set<String> names = new HashSet<>();
        try (var in = new TarArchiveInputStream(Files.newInputStream(tar))) {
            for (var entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                if (entry.isDirectory() || entry.getName().endsWith(".json")) continue;
                byte[] bytes = in.readAllBytes();
                var stream = bytes.length > 2 && bytes[0] == 0x1f && bytes[1] == (byte) 0x8b
                        ? new GzipCompressorInputStream(new ByteArrayInputStream(bytes))
                        : new ByteArrayInputStream(bytes);
                try (var layer = new TarArchiveInputStream(stream)) {
                    for (var file = layer.getNextEntry(); file != null; file = layer.getNextEntry()) {
                        names.add(file.getName());
                    }
                }
            }
        }
        return names;
    }

    private static Set<String> tags(JsonNode manifest) {
        Set<String> tags = new HashSet<>();
        manifest.get("RepoTags").forEach(tag -> tags.add(tag.asText()));
        assertEquals(tags.size(), manifest.get("RepoTags").size(), "Aliases must be deduplicated");
        return tags;
    }

    private static String command(List<String> command) throws Exception {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        assertTrue(process.waitFor(30, TimeUnit.SECONDS));
        String result = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.exitValue(), result);
        return result;
    }
}
