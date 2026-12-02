package io.github.openjproxy.slimjre;

import com.google.cloud.tools.jib.api.Containerizer;
import com.google.cloud.tools.jib.api.DockerDaemonImage;
import com.google.cloud.tools.jib.api.ImageReference;
import com.google.cloud.tools.jib.api.Jib;
import com.google.cloud.tools.jib.api.JibContainerBuilder;
import com.google.cloud.tools.jib.api.RegistryImage;
import com.google.cloud.tools.jib.api.TarImage;
import com.google.cloud.tools.jib.api.buildplan.AbsoluteUnixPath;
import com.google.cloud.tools.jib.api.buildplan.FileEntriesLayer;
import com.google.cloud.tools.jib.api.buildplan.FilePermissions;
import com.google.cloud.tools.jib.api.buildplan.Platform;
import com.google.cloud.tools.jib.frontend.CredentialRetrieverFactory;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.jar.JarFile;
import org.apache.maven.plugin.logging.Log;

/** Builds both application images without a Dockerfile or modifying application inputs. */
final class ImageBuilder {
    enum Target { REGISTRY, DOCKER, TAR }

    record Settings(String destination, String base, String mainClass, List<String> jvmFlags,
                    List<String> args, Map<String, String> environment, String user, boolean offline) {}

    private final RuntimeBuilder.Config runtime;
    private final Settings settings;
    private final Log log;

    ImageBuilder(RuntimeBuilder.Config runtime, Settings settings, Log log) {
        this.runtime = runtime;
        this.settings = settings;
        this.log = log;
    }

    void build(Target target) throws Exception {
        // Validate naming, launch configuration and platform before running jdeps/jlink.
        List<ImageReference> names = imageNames(settings.destination);
        baseBuilder(settings.base);
        List<String> entrypoint = entrypoint(runtime.artifact(), settings.mainClass, settings.jvmFlags);
        if (settings.user == null || settings.user.isBlank()) throw new IllegalArgumentException("Container user must not be empty");
        Platform platform = platform(runtime.jdkHome().resolve("bin/java"), System.getProperty("os.name"), System.getProperty("os.arch"));
        FileEntriesLayer application = applicationLayer(runtime.artifact(), runtime.dependencies());
        RuntimeBuilder.Config full = fullConfig(runtime);
        new RuntimeBuilder(runtime, log).validateConfiguration("build");
        new RuntimeBuilder(full, log).validateConfiguration("build");
        checkReports(runtime, full);
        Path imageDirectory = Path.of(runtime.buildDirectory()).toAbsolutePath().normalize().resolve("slim-jre-images");
        List<Path> protectedPaths = new ArrayList<>(List.of(runtime.output(), full.output(), runtime.artifact(), runtime.jdkHome(),
                runtime.report(), runtime.jsonReport(), full.report(), full.jsonReport()));
        if (settings.base.startsWith("tar://")) protectedPaths.add(Path.of(settings.base.substring("tar://".length())));
        checkImageDirectory(imageDirectory, protectedPaths, runtime.dependencies());
        Files.createDirectories(imageDirectory);
        for (int i = 0; i < 2; i++) {
            RuntimeBuilder.Config config = i == 0 ? runtime : full;
            String variant = i == 0 ? "slim" : "full";
            new RuntimeBuilder(config, log).run("build");
            JibContainerBuilder builder = container(config.output(), application, entrypoint, platform);
            Path stagedTar = imageDirectory.resolve("." + variant + "-" + UUID.randomUUID() + ".tar");
            try {
                if (target == Target.TAR) Files.createFile(stagedTar);
                Containerizer containerizer = switch (target) {
                    case REGISTRY -> Containerizer.to(registry(names.get(i)));
                    case DOCKER -> Containerizer.to(DockerDaemonImage.named(names.get(i)));
                    case TAR -> Containerizer.to(TarImage.at(stagedTar).named(names.get(i)));
                };
                builder.containerize(containerizer
                        .setBaseImageLayersCache(imageDirectory.resolve("base-cache"))
                        .setApplicationLayersCache(imageDirectory.resolve("application-cache"))
                        .setOfflineMode(settings.offline)
                        .setToolName("slim-jre-maven-plugin"));
                if (target == Target.TAR) {
                    Path destination = imageDirectory.resolve(variant + ".tar");
                    try {
                        Files.move(stagedTar, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    } catch (AtomicMoveNotSupportedException e) {
                        Files.move(stagedTar, destination, StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            } finally {
                if (target == Target.TAR) Files.deleteIfExists(stagedTar);
            }
            log.info("Built " + variant + " image: " + names.get(i).toStringWithQualifier()
                    + (target == Target.TAR ? " (" + imageDirectory.resolve(variant + ".tar") + ")" : ""));
        }
    }

    JibContainerBuilder container(Path runtimeDirectory, FileEntriesLayer application,
                                  List<String> entrypoint, Platform platform) throws Exception {
        Map<String, String> env = new LinkedHashMap<>();
        env.put("JAVA_HOME", "/opt/java");
        env.put("PATH", "/opt/java/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin");
        env.putAll(settings.environment);
        return baseBuilder(settings.base)
                .setPlatforms(Set.of(platform))
                .addFileEntriesLayer(runtimeLayer(runtimeDirectory))
                .addFileEntriesLayer(application)
                .setEntrypoint(entrypoint)
                .setProgramArguments(settings.args)
                .setEnvironment(env)
                .setUser(settings.user)
                .setWorkingDirectory(AbsoluteUnixPath.get("/app"));
    }

    static List<ImageReference> imageNames(String destination) throws Exception {
        ImageReference reference = ImageReference.parse(destination);
        if (reference.isScratch() || reference.getDigest().isPresent()) {
            throw new IllegalArgumentException("Destination must be an image name with a tag, not scratch or a digest");
        }
        String tag = reference.getTag().orElse("latest");
        List<ImageReference> result = new ArrayList<>();
        for (String variant : List.of("slim", "full")) {
            String suffixed = tag + "-" + variant;
            if (!ImageReference.isValidTag(suffixed)) throw new IllegalArgumentException("Invalid suffixed image tag: " + suffixed);
            result.add(reference.withQualifier(suffixed));
        }
        return result;
    }

    static List<String> entrypoint(Path artifact, String configuredMain, List<String> flags) throws IOException {
        String main = configuredMain;
        boolean boot;
        try (JarFile jar = new JarFile(artifact.toFile())) {
            var manifest = jar.getManifest();
            if (main == null || main.isBlank()) main = manifest == null ? null : manifest.getMainAttributes().getValue("Main-Class");
            boot = jar.stream().anyMatch(e -> e.getName().startsWith("BOOT-INF/"));
        }
        if (main == null || main.isBlank()) {
            throw new IllegalArgumentException("Application has no Main-Class manifest entry; configure slimjre.mainClass");
        }
        List<String> result = new ArrayList<>(List.of("/opt/java/bin/java"));
        result.addAll(flags);
        if (boot) {
            if (configuredMain != null && !configuredMain.isBlank()) {
                throw new IllegalArgumentException("Spring Boot archives use their manifest launcher; do not set slimjre.mainClass");
            }
            result.addAll(List.of("-jar", "/app/app.jar"));
        } else {
            result.addAll(List.of("-cp", "/app/app.jar:/app/libs/*", main));
        }
        return result;
    }

    static Platform platform(Path java, String os, String architecture) throws IOException {
        if (!os.toLowerCase(Locale.ROOT).contains("linux")) {
            throw new IllegalArgumentException("Container goals require a Linux host and Linux JDK");
        }
        String arch = switch (architecture.toLowerCase(Locale.ROOT)) {
            case "amd64", "x86_64" -> "amd64";
            case "aarch64", "arm64" -> "arm64";
            default -> throw new IllegalArgumentException("Unsupported container architecture: " + architecture);
        };
        byte[] header;
        try (var in = Files.newInputStream(java)) { header = in.readNBytes(20); }
        if (header.length != 20 || header[0] != 0x7f || header[1] != 'E' || header[2] != 'L'
                || header[3] != 'F' || header[4] != 2 || header[5] != 1 || (header[7] != 0 && header[7] != 3)
                || Byte.toUnsignedInt(header[18]) != (arch.equals("amd64") ? 62 : 183) || header[19] != 0) {
            throw new IllegalArgumentException("Selected JDK java must be a Linux ELF executable matching host architecture " + arch);
        }
        return new Platform(arch, "linux");
    }

    static RuntimeBuilder.Config fullConfig(RuntimeBuilder.Config slim) throws IOException {
        List<String> modules;
        try (var paths = Files.list(slim.jdkHome().resolve("jmods"))) {
            modules = paths.filter(p -> fileName(p).endsWith(".jmod"))
                    .map(p -> fileName(p).replaceFirst("\\.jmod$", "")).sorted().toList();
        }
        if (modules.isEmpty()) throw new IOException("Selected JDK contains no jmods");
        Path output = slim.output().toAbsolutePath().normalize();
        return new RuntimeBuilder.Config(slim.artifact(), slim.jdkHome(),
                output.resolveSibling(fileName(output) + "-full"),
                fullReport(slim.report()), fullReport(slim.jsonReport()), slim.buildDirectory(),
                slim.dependencies(), modules, List.of(), slim.ignoreMissing(), slim.timeout(), slim.cache(),
                slim.validate(), slim.compression(), slim.stripDebug(), slim.excludeManPages(),
                slim.excludeHeaderFiles(), slim.bindServices(), slim.validateApplication(),
                slim.applicationArguments(), slim.applicationEnvironment());
    }

    private static Path fullReport(Path report) {
        String name = fileName(report);
        int dot = name.lastIndexOf('.');
        return report.resolveSibling(dot < 0 ? name + "-full" : name.substring(0, dot) + "-full" + name.substring(dot));
    }

    static FileEntriesLayer applicationLayer(Path artifact, List<File> dependencies) throws Exception {
        var layer = FileEntriesLayer.builder().setName("application");
        layer.addEntry(artifact, AbsoluteUnixPath.get("/app/app.jar"), FilePermissions.fromOctalString("644"));
        Map<String, Path> jars = new TreeMap<>();
        for (File dependency : dependencies) {
            Path file = dependency.toPath().toRealPath();
            if (Files.isSameFile(file, artifact)) continue;
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (var in = Files.newInputStream(file)) {
                byte[] buffer = new byte[65536];
                int count;
                while ((count = in.read(buffer)) != -1) digest.update(buffer, 0, count);
            }
            String name = HexFormat.of().formatHex(digest.digest()) + "-"
                    + fileName(file).replaceAll("[^A-Za-z0-9._-]", "_");
            jars.putIfAbsent(name, file);
        }
        for (var entry : jars.entrySet()) layer.addEntry(entry.getValue(),
                AbsoluteUnixPath.get("/app/libs/" + entry.getKey()), FilePermissions.fromOctalString("644"));
        return layer.build();
    }

    static FileEntriesLayer runtimeLayer(Path runtime) throws IOException {
        Path root = runtime.toRealPath();
        var layer = FileEntriesLayer.builder().setName("java-runtime");
        addRuntime(layer, root, root, AbsoluteUnixPath.get("/opt/java"), new HashSet<>());
        return layer.build();
    }

    private static void addRuntime(FileEntriesLayer.Builder layer, Path source, Path root,
                                   AbsoluteUnixPath destination, Set<Path> ancestors) throws IOException {
        Path real = source.toRealPath();
        if (!real.startsWith(root)) throw new IOException("Runtime symlink escapes runtime directory: " + source);
        boolean directory = Files.isDirectory(real);
        if (!directory && !Files.isRegularFile(real)) throw new IOException("Unsupported runtime file: " + source);
        // Materialize internal links so absolute host paths cannot leak into the container.
        layer.addEntry(real, destination, FilePermissions.fromOctalString(directory || Files.isExecutable(real) ? "755" : "644"));
        if (directory) {
            if (!ancestors.add(real)) throw new IOException("Cyclic runtime symlink: " + source);
            try (var paths = Files.list(real)) {
                for (Path child : paths.sorted(Comparator.comparing(ImageBuilder::fileName)).toList()) {
                    if (fileName(child).startsWith(".slim-jre-")) continue;
                    addRuntime(layer, child, root, destination.resolve(fileName(child)), ancestors);
                }
            }
            ancestors.remove(real);
        }
    }

    private static RegistryImage registry(ImageReference reference) {
        var factory = CredentialRetrieverFactory.forImage(reference, ignored -> {});
        return RegistryImage.named(reference).addCredentialRetriever(factory.dockerConfig())
                .addCredentialRetriever(factory.wellKnownCredentialHelpers());
    }

    private static JibContainerBuilder baseBuilder(String base) throws Exception {
        if (base == null || base.isBlank()) throw new IllegalArgumentException("slimjre.from.image must not be empty");
        if (base.equals("scratch")) return Jib.fromScratch();
        if (base.startsWith("docker://") || base.startsWith("tar://")) return Jib.from(base);
        return Jib.from(registry(ImageReference.parse(base)));
    }

    private static void checkImageDirectory(Path directory, List<Path> protectedPaths, List<File> dependencies) throws IOException {
        for (Path p = directory; p != null; p = p.getParent()) {
            if (Files.isSymbolicLink(p)) throw new IOException("Image output path must not contain symbolic links: " + p);
        }
        List<Path> inputs = new ArrayList<>(protectedPaths);
        for (File file : dependencies) inputs.add(file.toPath());
        for (Path path : inputs) {
            Path normalized = RuntimeBuilder.canonical(path);
            if (normalized.startsWith(directory) || directory.startsWith(normalized)) {
                throw new IOException("Image output directory overlaps an input or runtime output: " + path);
            }
        }
        if (Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) {
            try (var paths = Files.walk(directory)) {
                for (Path path : paths.toList()) {
                    if (Files.isSymbolicLink(path)) throw new IOException("Image output contains a symbolic link: " + path);
                    if (Files.isRegularFile(path)) {
                        for (Path input : inputs) {
                            if (Files.exists(input) && Files.isSameFile(path, input)) {
                                throw new IOException("Image output overlaps an input: " + path);
                            }
                        }
                    }
                }
            }
        }
    }

    private static void checkReports(RuntimeBuilder.Config slim, RuntimeBuilder.Config full) throws IOException {
        List<Path> reports = List.of(slim.report(), slim.jsonReport(), full.report(), full.jsonReport());
        for (int i = 0; i < reports.size(); i++) {
            Path report = RuntimeBuilder.canonical(reports.get(i));
            for (Path output : List.of(slim.output(), full.output())) {
                if (report.startsWith(RuntimeBuilder.canonical(output))) throw new IOException("Image report overlaps a runtime output: " + report);
            }
            for (int j = 0; j < i; j++) {
                Path other = RuntimeBuilder.canonical(reports.get(j));
                if (report.equals(other) || (Files.exists(report) && Files.exists(other) && Files.isSameFile(report, other))) {
                    throw new IOException("Slim and full image reports overlap: " + report);
                }
            }

        }
    }

    private static String fileName(Path path) {
        Path name = path.getFileName();
        if (name == null) throw new IllegalArgumentException("Path must have a filename: " + path);
        return name.toString();
    }
}
