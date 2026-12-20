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
import com.google.cloud.tools.jib.api.buildplan.FileEntry;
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
import java.time.Instant;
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
                    List<String> slimTags, List<String> fullTags, boolean packageDependencies,
                    String applicationJarPath, String workingDirectory, String launcher,
                    String applicationDirectoryPermissions, String applicationDirectoryOwnership,
                    List<ImageFile> files, List<String> mounts, List<File> externalDependencies,
                    Path externalDependenciesDirectory, List<File> projectDependencies,
                    Path fullJdkHome, boolean omitJmodsFromFull) {
        Settings(String destination, String base, String mainClass, List<String> jvmFlags,
                 List<String> args, Map<String, String> environment, String user, boolean offline,
                 boolean buildSlim, boolean buildFull, String slimImage, String fullImage,
                 List<String> slimTags, List<String> fullTags) {
            this(destination, base, mainClass, jvmFlags, args, environment, user, offline,
                    buildSlim, buildFull, slimImage, fullImage, slimTags, fullTags, false);
        }

        Settings(String destination, String base, String mainClass, List<String> jvmFlags,
                 List<String> args, Map<String, String> environment, String user, boolean offline,
                 boolean buildSlim, boolean buildFull, String slimImage, String fullImage,
                 List<String> slimTags, List<String> fullTags, boolean packageDependencies) {
            this(destination, base, mainClass, jvmFlags, args, environment, user, offline, buildSlim,
                    buildFull, slimImage, fullImage, slimTags, fullTags, packageDependencies,
                    "/app/app.jar", "/app", "auto", "755", null, List.of(), List.of(), List.of(), null,
                    null, null, false);
        }

        Settings(String destination, String base, String mainClass, List<String> jvmFlags,
                 List<String> args, Map<String, String> environment, String user, boolean offline) {
            this(destination, base, mainClass, jvmFlags, args, environment, user, offline,
                    true, true, null, null, List.of(), List.of(), false);
        }

        Settings(String destination, String base, String mainClass, List<String> jvmFlags,
                 List<String> args, Map<String, String> environment, String user, boolean offline,
                 boolean buildSlim, boolean buildFull, String slimImage, String fullImage,
                 List<String> slimTags, List<String> fullTags, boolean packageDependencies,
                 String applicationJarPath, String workingDirectory, String launcher,
                 String applicationDirectoryPermissions, String applicationDirectoryOwnership,
                 List<ImageFile> files, List<String> mounts, List<File> externalDependencies,
                 Path externalDependenciesDirectory) {
            this(destination, base, mainClass, jvmFlags, args, environment, user, offline, buildSlim,
                    buildFull, slimImage, fullImage, slimTags, fullTags, packageDependencies,
                    applicationJarPath, workingDirectory, launcher, applicationDirectoryPermissions,
                    applicationDirectoryOwnership, files, mounts, externalDependencies,
                    externalDependenciesDirectory, null, null, false);
        }

        Settings(String destination, String base, String mainClass, List<String> jvmFlags,
                 List<String> args, Map<String, String> environment, String user, boolean offline,
                 boolean buildSlim, boolean buildFull, String slimImage, String fullImage,
                 List<String> slimTags, List<String> fullTags, boolean packageDependencies,
                 String applicationJarPath, String workingDirectory, String launcher,
                 String applicationDirectoryPermissions, String applicationDirectoryOwnership,
                 List<ImageFile> files, List<String> mounts, List<File> externalDependencies,
                 Path externalDependenciesDirectory, List<File> projectDependencies) {
            this(destination, base, mainClass, jvmFlags, args, environment, user, offline, buildSlim,
                    buildFull, slimImage, fullImage, slimTags, fullTags, packageDependencies,
                    applicationJarPath, workingDirectory, launcher, applicationDirectoryPermissions,
                    applicationDirectoryOwnership, files, mounts, externalDependencies,
                    externalDependenciesDirectory, projectDependencies, null, false);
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
        String jarPath = value(settings.applicationJarPath, "/app/app.jar");
        String workdir = value(settings.workingDirectory, "/app");
        String appParent = parentPath(jarPath);
        String dependencyDirectory = appParent.equals("/") ? "/libs" : appParent + "/libs";
        validateImageConfiguration(jarPath, workdir, dependencyDirectory);
        List<String> entrypoint = entrypoint(runtime.artifact(), settings.mainClass, settings.jvmFlags,
                jarPath, settings.launcher, dependencyDirectory);
        if (settings.user == null || settings.user.isBlank()) throw new IllegalArgumentException("Container user must not be empty");
        new RuntimeBuilder(runtime, log).validateJdk("build", settings.buildSlim);
        Path fullJdk = settings.fullJdkHome == null
                ? runtime.jdkHome()
                : settings.fullJdkHome.toRealPath();
        if (settings.buildFull) validateFullJdk(runtime.jdkHome(), fullJdk);
        Platform platform = platform(fullJdk.resolve("bin/java"), System.getProperty("os.name"), System.getProperty("os.arch"));
        List<File> dependencies = new ArrayList<>();
        if (settings.packageDependencies) {
            dependencies.addAll(settings.projectDependencies == null
                    ? runtime.dependencies() : settings.projectDependencies);
        }
        if (settings.externalDependencies != null) dependencies.addAll(settings.externalDependencies);
        if (settings.externalDependenciesDirectory != null) {
            Path externalDirectory = settings.externalDependenciesDirectory;
            if (Files.isSymbolicLink(externalDirectory) || !Files.isDirectory(externalDirectory)) {
                throw new IOException("External dependencies path must be a non-symlink directory: " + externalDirectory);
            }
            try (var paths = Files.list(externalDirectory)) {
                paths.filter(path -> Files.isRegularFile(path) && path.toString().endsWith(".jar"))
                        .sorted().map(Path::toFile).forEach(dependencies::add);
            }
        }
        String appOwner = value(settings.applicationDirectoryOwnership, settings.user);
        FileEntriesLayer application = applicationLayer(runtime.artifact(), dependencies, jarPath,
                dependencyDirectory, workdir, value(settings.applicationDirectoryPermissions, "755"),
                appOwner, settings.files, settings.mounts);
        List<RuntimeBuilder.Config> configs = variants.stream().filter(v -> v.variant.equals("slim"))
                .map(ignored -> runtime).toList();
        if (settings.buildSlim) new RuntimeBuilder(runtime, log).validateConfiguration("build");
        checkReports(configs);
        Path imageDirectory = Path.of(runtime.buildDirectory()).toAbsolutePath().normalize().resolve("slim-jre-images");
        List<Path> protectedPaths = new ArrayList<>(List.of(runtime.artifact(), runtime.jdkHome()));
        if (settings.fullJdkHome != null) protectedPaths.add(settings.fullJdkHome);
        protectedPaths.addAll(List.of(runtime.output(), runtime.report(), runtime.jsonReport()));
        if (settings.base.startsWith("tar://")) protectedPaths.add(Path.of(settings.base.substring("tar://".length())));
        Set<Path> disabledTars = new HashSet<>();
        if (!settings.buildSlim) disabledTars.add(imageDirectory.resolve("slim.tar"));
        if (!settings.buildFull) disabledTars.add(imageDirectory.resolve("full.tar"));
        checkImageDirectory(imageDirectory, protectedPaths, dependencies, disabledTars);
        log.warn("Base-image libc and native libraries are not verified. Match the base to the selected JDK: "
                + "Alpine needs a musl JDK, not glibc. Supply required native libraries in fromImage "
                + "and test each enabled image; see docs/docker.md#runtime-and-platform-compatibility");
        Files.createDirectories(imageDirectory);
        for (int i = 0; i < variants.size(); i++) {
            Variant selected = variants.get(i);
            String variant = selected.variant;
            Path imageRuntime;
            if (variant.equals("slim")) {
                new RuntimeBuilder(runtime, log).run("build");
                imageRuntime = runtime.output();
            } else {
                imageRuntime = settings.fullJdkHome == null ? runtime.jdkHome() : settings.fullJdkHome.toRealPath();
            }
            JibContainerBuilder builder = container(imageRuntime, application, entrypoint, platform,
                    workdir, variant.equals("full"));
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
        return container(runtimeDirectory, application, entrypoint, platform,
                value(settings.workingDirectory, "/app"));
    }

    JibContainerBuilder container(Path runtimeDirectory, FileEntriesLayer application,
                                  List<String> entrypoint, Platform platform, String workingDirectory) throws Exception {
        return container(runtimeDirectory, application, entrypoint, platform, workingDirectory, false);
    }

    JibContainerBuilder container(Path runtimeDirectory, FileEntriesLayer application,
                                  List<String> entrypoint, Platform platform, String workingDirectory,
                                  boolean fullJdk) throws Exception {
        Map<String, String> env = new LinkedHashMap<>();
        env.put("JAVA_HOME", "/opt/java");
        env.put("PATH", "/opt/java/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin");
        env.putAll(settings.environment);
        Set<AbsoluteUnixPath> volumes = new LinkedHashSet<>();
        if (settings.mounts != null) {
            for (String mount : settings.mounts) volumes.add(AbsoluteUnixPath.get(safeImagePath(mount, "mount path")));
        }
        return baseBuilder(settings.base)
                .setPlatforms(Set.of(platform))
                .addFileEntriesLayer(runtimeLayer(runtimeDirectory, fullJdk, settings.omitJmodsFromFull && fullJdk))
                .addFileEntriesLayer(application)
                .setVolumes(volumes)
                .setEntrypoint(entrypoint)
                .setProgramArguments(settings.args)
                .setEnvironment(env)
                .setUser(settings.user)
                .setWorkingDirectory(AbsoluteUnixPath.get(workingDirectory));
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
        return entrypoint(artifact, configuredMain, flags, "/app/app.jar", "auto", "/app/libs");
    }

    static List<String> entrypoint(Path artifact, String configuredMain, List<String> flags,
                                   String applicationJar, String configuredLauncher,
                                   String dependencyDirectory) throws IOException {
        String main = configuredMain;
        String manifestMain;
        boolean boot;
        try (JarFile jar = new JarFile(artifact.toFile())) {
            var manifest = jar.getManifest();
            manifestMain = manifest == null ? null : manifest.getMainAttributes().getValue("Main-Class");
            if (main == null || main.isBlank()) main = manifestMain;
            boot = jar.stream().anyMatch(e -> e.getName().startsWith("BOOT-INF/"));
        }
        String launcher = value(configuredLauncher, "auto").toLowerCase(Locale.ROOT);
        if (!Set.of("auto", "jar", "classpath").contains(launcher)) {
            throw new IllegalArgumentException("slimjre.launcher must be one of auto, jar, or classpath");
        }
        boolean jar = launcher.equals("jar") || (launcher.equals("auto") && boot);
        if (boot && !jar) throw new IllegalArgumentException("Spring Boot archives must use launcher=jar or auto");
        if (!jar && (main == null || main.isBlank())) {
            throw new IllegalArgumentException("Classpath launcher requires a Main-Class; configure slimjre.mainClass");
        }
        if (jar && (manifestMain == null || manifestMain.isBlank())) {
            throw new IllegalArgumentException("java -jar requires a Main-Class in the application manifest");
        }
        if (jar && configuredMain != null && !configuredMain.isBlank() && !configuredMain.equals(manifestMain)) {
            throw new IllegalArgumentException("launcher=jar uses the manifest Main-Class; remove or correct slimjre.mainClass");
        }
        List<String> result = new ArrayList<>(List.of("/opt/java/bin/java"));
        result.addAll(flags);
        if (jar) {
            if (boot && configuredMain != null && !configuredMain.isBlank()) {
                throw new IllegalArgumentException("Spring Boot archives use their manifest launcher; do not set slimjre.mainClass");
            }
            result.addAll(List.of("-jar", applicationJar));
        } else {
            result.addAll(List.of("-cp", applicationJar + ":" + dependencyDirectory + "/*", main));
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

    private static void validateFullJdk(Path buildJdk, Path fullJdk) throws IOException {
        if (!Files.isDirectory(fullJdk)) {
            throw new IOException("Full JDK home not found: " + fullJdk
                    + "; select an existing JDK with slimjre.fullJdkHome");
        }
        Path java = fullJdk.resolve("bin/java");
        if (Files.isSymbolicLink(java)) java = java.toRealPath();
        if (!Files.isRegularFile(java) || !Files.isExecutable(java)) {
            throw new IOException("Full JDK java executable not found or not executable: " + java
                    + "; select a matching JDK with slimjre.fullJdkHome");
        }
        if (Files.isSameFile(buildJdk, fullJdk)) return;
        Map<String, String> buildRelease = readRelease(buildJdk);
        Map<String, String> fullRelease = readRelease(fullJdk);
        for (String key : List.of("JAVA_VERSION", "JAVA_RUNTIME_VERSION", "OS_ARCH", "LIBC", "LIBC_TYPE")) {
            String left = buildRelease.get(key);
            String right = fullRelease.get(key);
            if (left != null && right != null && !left.equals(right)) {
                throw new IOException("Full JDK does not match build JDK " + key + ": "
                        + left + " != " + right + "; use matching JDK version, architecture, and libc");
            }
        }
    }

    private static Map<String, String> readRelease(Path jdk) throws IOException {
        Map<String, String> result = new LinkedHashMap<>();
        Path release = jdk.resolve("release");
        if (!Files.isRegularFile(release)) return result;
        for (String line : Files.readAllLines(release)) {
            int separator = line.indexOf('=');
            if (separator <= 0) continue;
            String key = line.substring(0, separator).trim();
            String value = line.substring(separator + 1).trim();
            if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                value = value.substring(1, value.length() - 1);
            }
            result.put(key, value);
        }
        return result;
    }

    static FileEntriesLayer applicationLayer(Path artifact, List<File> dependencies) throws Exception {
        return applicationLayer(artifact, dependencies, "/app/app.jar", "/app/libs", "/app");
    }

    static FileEntriesLayer applicationLayer(Path artifact, List<File> dependencies, String applicationJar,
                                             String dependencyDirectory, String workingDirectory) throws Exception {
        return applicationLayer(artifact, dependencies, applicationJar, dependencyDirectory, workingDirectory,
                "755", "65532:65532", List.of(), List.of());
    }

    static FileEntriesLayer applicationLayer(Path artifact, List<File> dependencies, String applicationJar,
                                             String dependencyDirectory, String workingDirectory,
                                             String appPermissions, String appOwnership,
                                             List<ImageFile> configuredFiles, List<String> mounts) throws Exception {
        validateImageConfiguration(applicationJar, workingDirectory, dependencyDirectory);
        validatePermissions(appPermissions);
        validateOwnership(appOwnership);
        Set<String> fileDestinations = new HashSet<>();
        Set<String> configuredRoots = new HashSet<>();
        Set<String> mountPaths = new HashSet<>();
        if (mounts != null) {
            for (String mount : mounts) {
                String path = safeImagePath(mount, "mount path");
                if (!mountPaths.add(path)) throw new IllegalArgumentException("Duplicate mount path: " + path);
                if (overlaps(path, "/opt/java")) {
                    throw new IllegalArgumentException("Mount path overlaps the Java runtime: " + path);
                }
                if (overlaps(path, applicationJar) || overlaps(path, dependencyDirectory)) {
                    throw new IllegalArgumentException("Mount path overlaps application files: " + path);
                }
            }
            for (String first : mountPaths) for (String second : mountPaths) {
                if (!first.equals(second) && overlaps(first, second)) {
                    throw new IllegalArgumentException("Nested mount paths are not supported: " + first + " and " + second);
                }
            }
        }
        var layer = FileEntriesLayer.builder().setName("application");
        Path sourceDirectory = artifact.toAbsolutePath().normalize().getParent();
        Map<String, DirectoryMetadata> directories = new TreeMap<>();
        addDirectory(directories, parentPath(applicationJar), appPermissions, appOwnership);
        addDirectory(directories, dependencyDirectory, "755", appOwnership);
        addDirectory(directories, workingDirectory, "755", appOwnership);
        for (String path : mountPaths) addDirectory(directories, path, "755", appOwnership);
        List<ImageEntry> fileEntries = new ArrayList<>();
        addUnique(fileDestinations, applicationJar, "application JAR");
        addEntry(fileEntries, artifact, applicationJar, "644", appOwnership);
        Map<String, Path> jars = new TreeMap<>();
        Set<String> dependencyHashes = new HashSet<>();
        for (File dependency : dependencies.stream().filter(java.util.Objects::nonNull)
                .sorted(Comparator.comparing(File::getAbsolutePath)).toList()) {
            Path original = dependency.toPath();
            if (Files.isSymbolicLink(original) || !Files.isRegularFile(original)
                    || !fileName(original).toLowerCase(Locale.ROOT).endsWith(".jar")) {
                throw new IOException("External dependency must be a regular JAR file: " + original);
            }
            Path file = original.toRealPath();
            if (Files.isSameFile(file, artifact)) continue;
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (var in = Files.newInputStream(file)) {
                byte[] buffer = new byte[65536];
                int count;
                while ((count = in.read(buffer)) != -1) digest.update(buffer, 0, count);
            }
            String hash = HexFormat.of().formatHex(digest.digest());
            if (!dependencyHashes.add(hash)) continue;
            String name = hash + "-" + fileName(file).replaceAll("[^A-Za-z0-9._-]", "_");
            jars.putIfAbsent(name, file);
        }
        for (var entry : jars.entrySet()) {
            String path = dependencyDirectory + "/" + entry.getKey();
            if (mountPaths.stream().anyMatch(mount -> overlaps(path, mount))) {
                throw new IllegalArgumentException("Mount path overlaps packaged dependencies: " + path);
            }
            if (directories.containsKey(path)) throw new IllegalArgumentException("Image path collision: " + path);
            addUnique(fileDestinations, path, "packaged dependency");
            addEntry(fileEntries, entry.getValue(), path, "644", appOwnership);
        }
        if (configuredFiles != null) {
            for (ImageFile configured : configuredFiles) addConfiguredFile(fileEntries, directories,
                    fileDestinations, configuredRoots, mountPaths, sourceDirectory, configured, appOwnership,
                    applicationJar, dependencyDirectory);
        }
        for (var entry : directories.entrySet()) {
            layer.addEntry(new FileEntry(sourceDirectory, AbsoluteUnixPath.get(entry.getKey()),
                    FilePermissions.fromOctalString(entry.getValue().permissions), Instant.EPOCH,
                    entry.getValue().ownership));
        }
        for (ImageEntry entry : fileEntries) {
            layer.addEntry(new FileEntry(entry.source, AbsoluteUnixPath.get(entry.destination),
                    FilePermissions.fromOctalString(entry.permissions), Instant.EPOCH, entry.ownership));
        }
        return layer.build();
    }

    private static void addConfiguredFile(List<ImageEntry> fileEntries, Map<String, DirectoryMetadata> directories,
                                          Set<String> fileDestinations, Set<String> configuredRoots,
                                          Set<String> mounts, Path sourceDirectory,
                                          ImageFile configured, String defaultOwnership, String applicationJar,
                                          String dependencyDirectory) throws Exception {
        if (configured == null || configured.getSource() == null) {
            throw new IllegalArgumentException("Every image file requires a source");
        }
        Path source = configured.getSource().toPath();
        if (Files.isSymbolicLink(source)) throw new IOException("Image file source must not be a symbolic link: " + source);
        if (!Files.exists(source)) throw new IOException("Image file source not found: " + source);
        source = source.toRealPath();
        boolean directory = Files.isDirectory(source);
        if (!directory && !Files.isRegularFile(source)) {
            throw new IOException("Image file source must be a regular file or directory: " + source);
        }
        String destination = safeImagePath(configured.getDestination(), "file destination");
        String filePermissions = value(configured.getFilePermissions(), "644");
        String directoryPermissions = value(configured.getDirectoryPermissions(), "755");
        String ownership = value(configured.getOwnership(), defaultOwnership);
        validatePermissions(filePermissions);
        validatePermissions(directoryPermissions);
        validateOwnership(ownership);
        if (overlaps(destination, "/opt/java")) {
            throw new IllegalArgumentException("Image file destination overlaps the Java runtime: " + destination);
        }
        if (directory) {
            if (!configuredRoots.add(destination)) throw new IllegalArgumentException("Duplicate image directory destination: " + destination);
            if (destination.equals(applicationJar) || destination.startsWith(applicationJar + "/")) {
                throw new IllegalArgumentException("Image directory destination overlaps the application JAR: " + destination);
            }
            if (fileDestinations.contains(destination)) throw new IllegalArgumentException("Image path collision: " + destination);
            addDirectory(directories, destination, directoryPermissions, ownership);
            directories.put(destination, new DirectoryMetadata(directoryPermissions, ownership));
            try (var paths = Files.walk(source)) {
                for (Path child : paths.sorted().toList()) {
                    if (Files.isSymbolicLink(child)) {
                        throw new IOException("Image directory contains a symbolic link: " + child);
                    }
                    String target = child.equals(source) ? destination
                            : destination + "/" + source.relativize(child).toString().replace(File.separatorChar, '/');
                    if (Files.isDirectory(child)) {
                        if (fileDestinations.contains(target)) throw new IllegalArgumentException("Image path collision: " + target);
                        addDirectory(directories, target, directoryPermissions, ownership);
                        directories.put(target, new DirectoryMetadata(directoryPermissions, ownership));
                    } else if (Files.isRegularFile(child)) {
                        validateConfiguredFileTarget(target, fileDestinations, directories, mounts,
                                applicationJar, dependencyDirectory);
                        addEntry(fileEntries, child, target, filePermissions, ownership);
                    } else {
                        throw new IOException("Unsupported image file source: " + child);
                    }
                }
            }
        } else {
            validateConfiguredFileTarget(destination, fileDestinations, directories, mounts,
                    applicationJar, dependencyDirectory);
            addDirectory(directories, parentPath(destination), "755", ownership);
            addEntry(fileEntries, source, destination, filePermissions, ownership);
        }
    }

    private static void validateConfiguredFileTarget(String target, Set<String> fileDestinations,
                                                     Map<String, DirectoryMetadata> directories,
                                                     Set<String> mounts, String applicationJar,
                                                     String dependencyDirectory) {
        if (directories.containsKey(target) || fileDestinations.contains(target)) {
            throw new IllegalArgumentException("Image path collision: " + target);
        }
        if (overlaps(target, applicationJar) || overlaps(target, dependencyDirectory)) {
            throw new IllegalArgumentException("Image file destination overlaps application files: " + target);
        }
        if (mounts.stream().anyMatch(mount -> overlaps(target, mount))) {
            throw new IllegalArgumentException("Image file destination overlaps a runtime mount: " + target);
        }
        fileDestinations.add(target);
    }

    private static void addEntry(List<ImageEntry> entries, Path source, String destination,
                                 String permissions, String ownership) {
        entries.add(new ImageEntry(source.toAbsolutePath().normalize(), destination, permissions, ownership));
    }

    private static void addDirectory(Map<String, DirectoryMetadata> directories, String path,
                                     String permissions, String ownership) {
        if (path.equals("/")) return;
        directories.putIfAbsent(path, new DirectoryMetadata(permissions, ownership));
    }

    private static void addUnique(Set<String> destinations, String path, String description) {
        if (!destinations.add(path)) throw new IllegalArgumentException("Image path collision for " + description + ": " + path);
    }

    private static void validateImageConfiguration(String applicationJar, String workingDirectory,
                                                   String dependencyDirectory) {
        String jar = safeImagePath(applicationJar, "application JAR path");
        String workdir = safeImagePath(workingDirectory, "working directory");
        String libs = safeImagePath(dependencyDirectory, "dependency path");
        if (overlaps(jar, "/opt/java") || overlaps(libs, "/opt/java") || overlaps(workdir, "/opt/java")) {
            throw new IllegalArgumentException("Application paths must not overlap /opt/java");
        }
        if (workdir.equals(jar) || workdir.startsWith(jar + "/")) {
            throw new IllegalArgumentException("Working directory must not overlap the application JAR path");
        }
        if (overlaps(jar, libs)) throw new IllegalArgumentException("Application JAR and dependency paths overlap");
    }

    private static String safeImagePath(String path, String description) {
        if (path == null || !path.startsWith("/") || path.equals("/") || path.contains("\\")
                || path.indexOf('\0') >= 0 || path.endsWith("/")) {
            throw new IllegalArgumentException("Unsafe " + description + ": " + path + "; use a normalized absolute Unix path");
        }
        for (String part : path.substring(1).split("/", -1)) {
            if (part.isBlank() || part.equals(".") || part.equals("..")) {
                throw new IllegalArgumentException("Unsafe " + description + ": " + path + "; use a normalized absolute Unix path");
            }
        }
        return path;
    }

    private static boolean overlaps(String first, String second) {
        return first.equals(second) || first.startsWith(second + "/") || second.startsWith(first + "/");
    }

    private static void validatePermissions(String permissions) {
        if (permissions == null || !permissions.matches("[0-7]{3,4}")) {
            throw new IllegalArgumentException("Permissions must be a three- or four-digit octal mode: " + permissions);
        }
        FilePermissions.fromOctalString(permissions);
    }

    private static void validateOwnership(String ownership) {
        if (ownership == null || !ownership.matches("[A-Za-z0-9._-]+(?::[A-Za-z0-9._-]+)?")) {
            throw new IllegalArgumentException("Ownership must be a user or user:group value: " + ownership);
        }
    }

    private static String parentPath(String path) {
        int slash = path.lastIndexOf('/');
        return slash == 0 ? "/" : path.substring(0, slash);
    }

    private static String value(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private record DirectoryMetadata(String permissions, String ownership) {}
    private record ImageEntry(Path source, String destination, String permissions, String ownership) {}

    static FileEntriesLayer runtimeLayer(Path runtime) throws IOException {
        return runtimeLayer(runtime, false);
    }

    static FileEntriesLayer runtimeLayer(Path runtime, boolean allowExternalFileLinks) throws IOException {
        return runtimeLayer(runtime, allowExternalFileLinks, false);
    }

    static FileEntriesLayer runtimeLayer(Path runtime, boolean allowExternalFileLinks,
                                         boolean omitJmods) throws IOException {
        Path root = runtime.toRealPath();
        var layer = FileEntriesLayer.builder().setName("java-runtime");
        addRuntime(layer, root, root, AbsoluteUnixPath.get("/opt/java"), new HashSet<>(), allowExternalFileLinks, omitJmods);
        return layer.build();
    }

    private static void addRuntimeSymlink(FileEntriesLayer.Builder layer, Path source, Path root,
                                          AbsoluteUnixPath destination,
                                          boolean allowExternalFileLinks,
                                          boolean omitJmods) throws IOException {
        Path linkTarget = Files.readSymbolicLink(source);
        boolean absoluteLink = linkTarget.isAbsolute();
        Path target;
        if (linkTarget.isAbsolute()) {
            target = linkTarget.normalize();
            if (!target.startsWith(root)) {
                if (allowExternalFileLinks) {
                    Path real;
                    try {
                        real = target.toRealPath();
                    } catch (java.nio.file.NoSuchFileException e) {
                        if (fileName(source).equals("src.zip")) return;
                        throw e;
                    }
                    if (!Files.isSymbolicLink(real) && Files.isRegularFile(real)) {
                        layer.addEntry(real, destination,
                                FilePermissions.fromOctalString(Files.isExecutable(real) ? "755" : "644"));
                        return;
                    }
                }
                throw new IOException("Runtime symlink escapes runtime directory: " + source);
            }
        } else {
            target = source.getParent().resolve(linkTarget);
            if (!target.startsWith(root)) {
                throw new IOException("Runtime symlink escapes runtime directory: " + source);
            }
        }

        Path real;
        try {
            real = target.toRealPath();
        } catch (java.nio.file.NoSuchFileException e) {
            if (allowExternalFileLinks && fileName(source).equals("src.zip")) return;
            throw new IOException("Dangling runtime symlink: " + source, e);
        } catch (java.nio.file.FileSystemLoopException e) {
            throw new IOException("Cyclic runtime symlink: " + source, e);
        }
        if (!real.startsWith(root)) {
            if (allowExternalFileLinks && Files.isRegularFile(real)) {
                layer.addEntry(real, destination,
                        FilePermissions.fromOctalString(Files.isExecutable(real) ? "755" : "644"));
                return;
            }
            throw new IOException("Runtime symlink escapes runtime directory: " + source);
        }
        if (omitJmods) {
            Path jmods = root.resolve("jmods");
            if (Files.exists(jmods)) {
                if (real.startsWith(jmods.toRealPath())) return;
            }
        }
        boolean directory = Files.isDirectory(real, LinkOption.NOFOLLOW_LINKS);
        if (!directory && !Files.isRegularFile(real, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Unsupported runtime symlink target: " + source);
        }
        if (absoluteLink) {
            layer.addEntry(real, destination,
                    FilePermissions.fromOctalString(directory || Files.isExecutable(real) ? "755" : "755"));
            return;
        }
        layer.addEntry(source, destination,
                FilePermissions.fromOctalString(directory || Files.isExecutable(real) ? "755" : "755"));
    }

    private static void addRuntime(FileEntriesLayer.Builder layer, Path source, Path root,
                                   AbsoluteUnixPath destination, Set<Path> ancestors,
                                   boolean allowExternalFileLinks, boolean omitJmods) throws IOException {
        if (omitJmods && source.toAbsolutePath().normalize().equals(root.resolve("jmods").toAbsolutePath().normalize())) {
            return;
        }
        if (Files.isSymbolicLink(source)) {
            addRuntimeSymlink(layer, source, root, destination, allowExternalFileLinks, omitJmods);
            return;
        }
        Path real;
        try {
            real = source.toRealPath();
        } catch (java.nio.file.NoSuchFileException e) {
            if (allowExternalFileLinks && fileName(source).equals("src.zip")) return;
            throw e;
        }
        if (!real.startsWith(root)) {
            if (allowExternalFileLinks && Files.isRegularFile(real)) {
                layer.addEntry(real, destination, FilePermissions.fromOctalString(Files.isExecutable(real) ? "755" : "644"));
                return;
            }
            // Some distro JDKs link optional documentation outside the toolchain.
            if (allowExternalFileLinks && fileName(source).equals("docs") && Files.isDirectory(real)) return;
            throw new IOException("Runtime symlink escapes runtime directory: " + source);
        }
        boolean directory = Files.isDirectory(real);
        if (!directory && !Files.isRegularFile(real)) throw new IOException("Unsupported runtime file: " + source);
        layer.addEntry(real, destination, FilePermissions.fromOctalString(directory || Files.isExecutable(real) ? "755" : "644"));
        if (directory) {
            if (!ancestors.add(real)) throw new IOException("Cyclic runtime symlink: " + source);
            try (var paths = Files.list(real)) {
                for (Path child : paths.sorted(Comparator.comparing(ImageBuilder::fileName)).toList()) {
                    if (fileName(child).startsWith(".slim-jre-")) continue;
                    addRuntime(layer, child, root, destination.resolve(fileName(child)), ancestors,
                            allowExternalFileLinks, omitJmods);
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
