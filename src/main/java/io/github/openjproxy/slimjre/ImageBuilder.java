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
import java.nio.file.FileVisitResult;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
                    List<String> args, Map<String, String> environment, String user, boolean offline,
                    boolean buildSlim, boolean buildFull, String slimImage, String fullImage,
                    List<String> slimTags, List<String> fullTags, boolean packageDependencies) {
        Settings(String destination, String base, String mainClass, List<String> jvmFlags,
                 List<String> args, Map<String, String> environment, String user, boolean offline,
                 boolean buildSlim, boolean buildFull, String slimImage, String fullImage,
                 List<String> slimTags, List<String> fullTags) {
            this(destination, base, mainClass, jvmFlags, args, environment, user, offline,
                    buildSlim, buildFull, slimImage, fullImage, slimTags, fullTags, true);
        }

        Settings(String destination, String base, String mainClass, List<String> jvmFlags,
                 List<String> args, Map<String, String> environment, String user, boolean offline) {
            this(destination, base, mainClass, jvmFlags, args, environment, user, offline,
                    true, true, null, null, List.of(), List.of());
        }
    }

    record Variant(String variant, ImageReference name, Set<String> tags) {}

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
        List<Variant> variants = imageNames(settings, target);
        baseBuilder(settings.base);
        List<String> entrypoint = entrypoint(runtime.artifact(), settings.mainClass, settings.jvmFlags);
        if (settings.user == null || settings.user.isBlank()) throw new IllegalArgumentException("Container user must not be empty");
        new RuntimeBuilder(runtime, log).validateJdk("build");
        Platform platform = platform(runtime.jdkHome().resolve("bin/java"), System.getProperty("os.name"), System.getProperty("os.arch"));
        FileEntriesLayer application = applicationLayer(runtime.artifact(),
                settings.packageDependencies ? runtime.dependencies() : List.of());
        List<RuntimeBuilder.Config> configs = new ArrayList<>();
        for (Variant variant : variants) {
            RuntimeBuilder.Config config = variant.variant.equals("slim") ? runtime : fullConfig(runtime);
            new RuntimeBuilder(config, log).validateConfiguration("build");
            configs.add(config);
        }
        checkReports(configs);
        Path imageDirectory = Path.of(runtime.buildDirectory()).toAbsolutePath().normalize().resolve("slim-jre-images");
        List<Path> protectedPaths = new ArrayList<>(List.of(runtime.artifact(), runtime.jdkHome()));
        for (RuntimeBuilder.Config config : configs) {
            protectedPaths.addAll(List.of(config.output(), config.report(), config.jsonReport()));
        }
        if (settings.base.startsWith("tar://")) protectedPaths.add(Path.of(settings.base.substring("tar://".length())));
        Set<Path> disabledTars = new HashSet<>();
        if (!settings.buildSlim) disabledTars.add(imageDirectory.resolve("slim.tar"));
        if (!settings.buildFull) disabledTars.add(imageDirectory.resolve("full.tar"));
        checkImageDirectory(imageDirectory, protectedPaths, runtime.dependencies(), disabledTars);
        log.warn("Base-image libc and native libraries are not verified. Match the base to the selected JDK: "
                + "Alpine needs a musl JDK, not glibc. Supply required native libraries in fromImage "
                + "and test each enabled image; see docs/docker.md#runtime-and-platform-compatibility");
        Files.createDirectories(imageDirectory);
        for (int i = 0; i < variants.size(); i++) {
            RuntimeBuilder.Config config = configs.get(i);
            Variant selected = variants.get(i);
            String variant = selected.variant;
            new RuntimeBuilder(config, log).run("build");
            JibContainerBuilder builder = container(config.output(), application, entrypoint, platform);
            Path stagedTar = imageDirectory.resolve("." + variant + "-" + UUID.randomUUID() + ".tar");
            try {
                if (target == Target.TAR) Files.createFile(stagedTar);
                Containerizer containerizer = switch (target) {
                    case REGISTRY -> Containerizer.to(registry(selected.name));
                    case DOCKER -> Containerizer.to(DockerDaemonImage.named(selected.name));
                    case TAR -> Containerizer.to(TarImage.at(stagedTar).named(selected.name));
                };
                for (String tag : selected.tags) containerizer.withAdditionalTag(tag);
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
            log.info("Built " + variant + " image: " + selected.name.toStringWithQualifier()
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
        ImageReference reference = destinationReference(destination);
        List<ImageReference> result = new ArrayList<>();
        for (String variant : List.of("slim", "full")) result.add(suffixed(reference, variant));
        return result;
    }

    static List<Variant> imageNames(Settings settings, Target target) throws Exception {
        if (!settings.buildSlim && !settings.buildFull) {
            throw new IllegalArgumentException("At least one of slimjre.buildSlim and slimjre.buildFull must be true");
        }
        List<Variant> result = new ArrayList<>();
        Set<String> references = new HashSet<>();
        Set<String> serializedReferences = new HashSet<>();
        for (String variant : List.of("slim", "full")) {
            boolean slim = variant.equals("slim");
            if (!(slim ? settings.buildSlim : settings.buildFull)) continue;
            String explicit = slim ? settings.slimImage : settings.fullImage;
            ImageReference name;
            if (explicit != null && !explicit.isBlank()) {
                name = destinationReference(explicit);
            } else {
                if (settings.destination == null || settings.destination.isBlank()) {
                    throw new IllegalArgumentException("slimjre.to.image is required for " + target
                            + " unless slimjre." + variant + ".image is set for the enabled variant");
                }
                name = suffixed(destinationReference(settings.destination), variant);
            }
            Set<String> tags = new LinkedHashSet<>();
            List<String> aliases = slim ? settings.slimTags : settings.fullTags;
            if (aliases != null) {
                for (String tag : aliases) {
                    if (tag == null || !ImageReference.isValidTag(tag)) {
                        throw new IllegalArgumentException("Invalid " + variant + " image alias tag: " + tag);
                    }
                    tags.add(tag);
                }
            }
            tags.remove(name.getTag().orElse("latest"));
            Set<String> allTags = new LinkedHashSet<>(tags);
            allTags.add(name.getTag().orElse("latest"));
            for (String tag : allTags) {
                String identity = registryIdentity(name, tag);
                String serialized = name.withQualifier(tag).toStringWithQualifier();
                if (!references.add(identity)
                        || (target != Target.REGISTRY && !serializedReferences.add(serialized))) {
                    throw new IllegalArgumentException("Slim and full image tags overlap: " + serialized);
                }
            }
            result.add(new Variant(variant, name, tags));
        }
        return result;
    }

    private static String registryIdentity(ImageReference reference, String tag) {
        String registry = reference.getRegistry().toLowerCase(Locale.ROOT);
        String repository = reference.getRepository();
        // Jib normalizes docker.io's host after parsing, too late to add its library/ prefix.
        if (Set.of("docker.io", "registry-1.docker.io", "index.docker.io", "registry.hub.docker.com").contains(registry)) {
            registry = "registry-1.docker.io";
            if (!repository.contains("/")) repository = "library/" + repository;
        }
        return registry + "/" + repository + ":" + tag;
    }

    private static ImageReference destinationReference(String destination) throws Exception {
        ImageReference reference = ImageReference.parse(destination);
        if (reference.isScratch() || reference.getDigest().isPresent()) {
            throw new IllegalArgumentException("Destination must be an image name with a tag, not scratch or a digest");
        }
        return reference;
    }

    private static ImageReference suffixed(ImageReference reference, String variant) {
        String tag = reference.getTag().orElse("latest") + "-" + variant;
        if (!ImageReference.isValidTag(tag)) throw new IllegalArgumentException("Invalid suffixed image tag: " + tag);
        return reference.withQualifier(tag);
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
            throw new IllegalArgumentException("Container goals require a Linux host and Linux JDK; "
                    + "run Maven in Linux or a Linux build container with a matching JDK");
        }
        String arch = switch (architecture.toLowerCase(Locale.ROOT)) {
            case "amd64", "x86_64" -> "amd64";
            case "aarch64", "arm64" -> "arm64";
            default -> throw new IllegalArgumentException("Unsupported container architecture: " + architecture
                    + "; use a Linux amd64 or arm64 build host and matching JDK/base image");
        };
        byte[] header;
        try (var in = Files.newInputStream(java)) { header = in.readNBytes(20); }
        if (header.length != 20 || header[0] != 0x7f || header[1] != 'E' || header[2] != 'L'
                || header[3] != 'F' || header[4] != 2 || header[5] != 1 || (header[7] != 0 && header[7] != 3)
                || Byte.toUnsignedInt(header[18]) != (arch.equals("amd64") ? 62 : 183) || header[19] != 0) {
            throw new IllegalArgumentException("Selected JDK java must be a Linux ELF executable matching host architecture " + arch
                    + ": " + java + "; select a Linux " + arch + " JDK using slimjre.jdkHome or a Maven JDK toolchain");
        }
        return new Platform(arch, "linux");
    }

    static RuntimeBuilder.Config fullConfig(RuntimeBuilder.Config slim) throws IOException {
        List<String> modules;
        try (var paths = Files.list(slim.jdkHome().resolve("jmods"))) {
            modules = paths.filter(p -> fileName(p).endsWith(".jmod"))
                    .map(p -> fileName(p).replaceFirst("\\.jmod$", "")).sorted().toList();
        }
        if (modules.isEmpty()) throw new IOException("Selected JDK contains no jmods: " + slim.jdkHome()
                + "; install a full JDK 17+ with jmods and select it using slimjre.jdkHome or a Maven JDK toolchain");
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

    private static void checkImageDirectory(Path directory, List<Path> protectedPaths, List<File> dependencies,
                                            Set<Path> disabledTars) throws IOException {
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
            Files.walkFileTree(directory, new SimpleFileVisitor<>() {
                @Override public FileVisitResult preVisitDirectory(Path path, BasicFileAttributes attributes) {
                    return disabledTars.contains(path) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }

                @Override public FileVisitResult visitFile(Path path, BasicFileAttributes attributes) throws IOException {
                    if (disabledTars.contains(path)) return FileVisitResult.CONTINUE;
                    if (Files.isSymbolicLink(path)) throw new IOException("Image output contains a symbolic link: " + path);
                    if (Files.isRegularFile(path)) {
                        for (Path input : inputs) {
                            if (Files.exists(input) && Files.isSameFile(path, input)) {
                                throw new IOException("Image output overlaps an input: " + path);
                            }
                        }
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        }
    }

    private static void checkReports(List<RuntimeBuilder.Config> configs) throws IOException {
        List<Path> reports = new ArrayList<>();
        for (RuntimeBuilder.Config config : configs) reports.addAll(List.of(config.report(), config.jsonReport()));
        for (int i = 0; i < reports.size(); i++) {
            Path report = RuntimeBuilder.canonical(reports.get(i));
            for (Path output : configs.stream().map(RuntimeBuilder.Config::output).toList()) {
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
