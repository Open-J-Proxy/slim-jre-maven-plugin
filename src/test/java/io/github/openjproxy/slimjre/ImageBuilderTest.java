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
import java.util.List;
import java.util.Map;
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
        assertThrows(IllegalArgumentException.class, () -> ImageBuilder.platform(java, "Mac OS X", "aarch64"));
        assertThrows(IllegalArgumentException.class, () -> ImageBuilder.platform(java, "Windows 11", "amd64"));
        assertThrows(IllegalArgumentException.class, () -> ImageBuilder.platform(java, "Linux", "riscv64"));
        Path fake = root.resolve("java");
        Files.writeString(fake, "#!/bin/sh\n");
        assertThrows(IllegalArgumentException.class, () -> ImageBuilder.platform(fake, "Linux", "amd64"));
        byte[] elf = new byte[20];
        elf[0] = 0x7f; elf[1] = 'E'; elf[2] = 'L'; elf[3] = 'F'; elf[4] = 2; elf[5] = 1; elf[18] = 62;
        Files.write(fake, elf);
        assertEquals("amd64", ImageBuilder.platform(fake, "Linux", "x86_64").getArchitecture());
        assertThrows(IllegalArgumentException.class, () -> ImageBuilder.platform(fake, "Linux", "aarch64"));
        elf[18] = (byte) 183;
        Files.write(fake, elf);
        assertEquals("arm64", ImageBuilder.platform(fake, "Linux", "aarch64").getArchitecture());
    }

    @Test void allJmodsAreIncludedOnlyInFullRuntimeWithSeparateOutputsAndReports() throws Exception {
        var slim = config(List.of("java.desktop"));
        var full = ImageBuilder.fullConfig(slim);
        assertEquals(root.resolve("runtime-full"), full.output());
        assertEquals(root.resolve("report-full.txt"), full.report());
        assertEquals(root.resolve("report-full.json"), full.jsonReport());
        assertTrue(full.exclude().isEmpty());
        assertTrue(full.add().containsAll(List.of("java.sql", "java.desktop", "jdk.jlink", "jdk.crypto.ec")));
        assertEquals(slim.jdkHome(), full.jdkHome());
        assertEquals(slim.ignoreMissing(), full.ignoreMissing());
        try (var paths = Files.list(full.jdkHome().resolve("jmods"))) {
            assertEquals(paths.filter(p -> p.toString().endsWith(".jmod")).count(), full.add().size());
        }
    }

    @Test void dependencyNamesAreStableAndDoNotCollideOrModifyOriginalJar() throws Exception {
        Path a = Files.createDirectories(root.resolve("a")).resolve("same.jar");
        Path b = Files.createDirectories(root.resolve("b")).resolve("same.jar");
        jar(a, "first.Main", false);
        jar(b, "second.Main", false);
        byte[] original = Files.readAllBytes(artifact);
        var first = ImageBuilder.applicationLayer(artifact, List.of(a.toFile(), b.toFile(), a.toFile(), artifact.toFile()));
        var second = ImageBuilder.applicationLayer(artifact, List.of(b.toFile(), a.toFile()));
        assertEquals(3, first.getEntries().size());
        assertEquals(first.getEntries(), second.getEntries());
        assertEquals(3, first.getEntries().stream().map(FileEntry::getExtractionPath).distinct().count());
        assertTrue(first.getEntries().get(1).getExtractionPath().toString().startsWith("/app/libs/"));
        assertArrayEquals(original, Files.readAllBytes(artifact));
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
        assertEquals("644", files.get("/opt/java/legal/LICENSE").getPermissions().toOctalString());
        assertEquals("copyright", Files.readString(files.get("/opt/java/licenses/COPYRIGHT").getSourceFile()));
        assertFalse(Files.isSymbolicLink(files.get("/opt/java/legal/LICENSE").getSourceFile()));
        Files.createSymbolicLink(runtime.resolve("outside"), artifact);
        assertThrows(IOException.class, () -> ImageBuilder.runtimeLayer(runtime));
        Files.delete(runtime.resolve("outside"));
        Files.createSymbolicLink(legal.resolve("cycle"), Path.of(".."));
        assertThrows(IOException.class, () -> ImageBuilder.runtimeLayer(runtime));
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
    void rejectsCrossVariantReportsAndHardLinkedTarOutputsBeforeGeneratingRuntime() throws Exception {
        var c = config(List.of());
        var overlapping = new RuntimeBuilder.Config(c.artifact(), c.jdkHome(), c.output(), c.report(),
                root.resolve("report-full.txt"), c.buildDirectory(), c.dependencies(), c.add(), c.exclude(),
                c.ignoreMissing(), c.timeout(), c.cache(), c.validate(), c.compression(), c.stripDebug(),
                c.excludeManPages(), c.excludeHeaderFiles(), c.bindServices(), c.validateApplication(),
                c.applicationArguments(), c.applicationEnvironment());
        var error = assertThrows(IOException.class, () -> new ImageBuilder(overlapping, settings("app"),
                new SystemStreamLog()).build(ImageBuilder.Target.TAR));
        assertTrue(error.getMessage().contains("reports overlap"));
        assertFalse(Files.exists(c.output()));
        Path images = Files.createDirectories(root.resolve("slim-jre-images"));
        Files.createLink(images.resolve("slim.tar"), artifact);
        byte[] original = Files.readAllBytes(artifact);
        error = assertThrows(IOException.class, () -> new ImageBuilder(c, settings("app"),
                new SystemStreamLog()).build(ImageBuilder.Target.TAR));
        assertTrue(error.getMessage().contains("overlaps an input"));
        assertArrayEquals(original, Files.readAllBytes(artifact));
        assertFalse(Files.exists(c.output()));
    }

    @Test @EnabledOnOs(OS.LINUX)
    void protectsUnmanagedFullRuntimeBeforeBuildingTheSlimImage() throws Exception {
        var c = config(List.of());
        Path full = Files.createDirectories(ImageBuilder.fullConfig(c).output());
        Files.writeString(full.resolve("important.txt"), "keep");
        var error = assertThrows(IOException.class, () -> new ImageBuilder(c, settings("app"),
                new SystemStreamLog()).build(ImageBuilder.Target.TAR));
        assertTrue(error.getMessage().contains("unmarked output"));
        assertEquals("keep", Files.readString(full.resolve("important.txt")));
        assertFalse(Files.exists(c.output()));
        assertFalse(Files.exists(root.resolve("slim-jre-images")));
    }

    @Test @EnabledOnOs(OS.LINUX)
    void buildsBothOfflineTarImagesWithDistinctRuntimesAndRunnableManifestApplication() throws Exception {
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
        byte[] original = Files.readAllBytes(artifact);
        var config = config(List.of("java.desktop"));
        Path unrelated = root.resolve("unrelated-input");
        Files.writeString(unrelated, "preserve shared inode");
        Path images = Files.createDirectories(root.resolve("slim-jre-images"));
        Files.createLink(images.resolve("slim.tar"), unrelated);
        Files.createLink(images.resolve("full.tar"), unrelated);
        new ImageBuilder(config, settings("example:1.0"), new SystemStreamLog()).build(ImageBuilder.Target.TAR);
        assertEquals("preserve shared inode", Files.readString(unrelated));
        assertFalse(Files.isSameFile(images.resolve("slim.tar"), unrelated));
        assertFalse(Files.isSameFile(images.resolve("full.tar"), unrelated));
        var full = ImageBuilder.fullConfig(config);
        assertFalse(modules(config.output()).contains("java.sql"));
        assertFalse(modules(config.output()).contains("java.desktop"));
        assertTrue(modules(full.output()).contains("java.sql"));
        assertTrue(modules(full.output()).contains("java.desktop"));
        assertEquals("hello", command(List.of(config.output().resolve("bin/java").toString(), "-jar", artifact.toString())).trim());
        assertEquals("hello", command(List.of(full.output().resolve("bin/java").toString(), "-jar", artifact.toString())).trim());
        for (String variant : List.of("slim", "full")) {
            Path tar = root.resolve("slim-jre-images/" + variant + ".tar");
            Map<String, byte[]> json = new HashMap<>();
            boolean executable = false;
            boolean helper = false;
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
                                file = layer.getNextEntry();
                            }
                        }
                    }
                    entry = in.getNextEntry();
                }
            }
            ObjectMapper mapper = new ObjectMapper();
            JsonNode imageManifest = mapper.readTree(json.get("manifest.json")).get(0);
            assertEquals("example:1.0-" + variant, imageManifest.get("RepoTags").get(0).asText());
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
            assertTrue(executable);
            assertTrue(helper);
        }
        assertArrayEquals(original, Files.readAllBytes(artifact));
    }

    @Test @EnabledOnOs(OS.LINUX)
    @EnabledIfSystemProperty(named = "slimjre.test.docker", matches = "true")
    void selectedBaseRunsBothImagesWithNativeZlibAndConfiguredLogPaths() throws Exception {
        Path source = root.resolve("NativeProbe.java");
        Files.writeString(source, "public class NativeProbe { public static void main(String[] args) throws Exception { "
                + "System.load(\"/lib/\" + System.getProperty(\"os.arch\").replace(\"amd64\", \"x86_64\") + \"-linux-gnu/libz.so.1\"); "
                + "var log = java.nio.file.Path.of(System.getProperty(\"ojp.server.log.file\")); "
                + "java.nio.file.Files.createDirectories(log.getParent()); "
                + "java.nio.file.Files.writeString(log, \"log probe\"); "
                + "if (!\"/opt/ojp/ojp-libs\".equals(System.getenv(\"OJP_LIBS_PATH\"))) throw new AssertionError(\"driver path\"); "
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
        String name = "slim-jre-native-test:" + UUID.randomUUID();
        var settings = new ImageBuilder.Settings(name, base, null, List.of("--enable-native-access=ALL-UNNAMED",
                "-Dojp.server.log.file=/tmp/ojp-logs/ojp-server.log"), List.of(),
                Map.of("OJP_LIBS_PATH", "/opt/ojp/ojp-libs"), "65532:65532", false);
        try {
            new ImageBuilder(config(List.of()), settings, new SystemStreamLog()).build(ImageBuilder.Target.DOCKER);
            for (String variant : List.of("slim", "full")) {
                assertEquals("native-library-smoke-ok",
                        command(List.of("docker", "run", "--rm", name + "-" + variant)).trim());
            }
        } finally {
            command(List.of("docker", "image", "rm", "--force", name + "-slim", name + "-full"));
        }
    }

    private static String modules(Path runtime) throws Exception {
        return command(List.of(runtime.resolve("bin/java").toString(), "--list-modules"));
    }

    private static String command(List<String> command) throws Exception {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        assertTrue(process.waitFor(30, TimeUnit.SECONDS));
        String result = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.exitValue(), result);
        return result;
    }
}
