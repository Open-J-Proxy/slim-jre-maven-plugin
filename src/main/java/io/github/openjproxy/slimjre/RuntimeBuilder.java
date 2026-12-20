package io.github.openjproxy.slimjre;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.apache.maven.plugin.logging.Log;

/** Performs bounded analysis and publishes only fully generated images. */
final class RuntimeBuilder {
    record Config(Path artifact, Path jdkHome, Path output, Path report, Path jsonReport, String buildDirectory,
                  List<File> dependencies, List<String> add, List<String> exclude,
                  boolean ignoreMissing, long timeout, boolean cache, boolean validate, int compression,
                  boolean stripDebug, boolean excludeManPages, boolean excludeHeaderFiles, boolean bindServices,
                  boolean validateApplication, List<String> applicationArguments, Map<String, String> applicationEnvironment) {}

    private static final Object JVM_LOCK = new Object();
    private static final long MAX_EXTRACTED = 1024L * 1024 * 1024;
    private static final int MAX_ENTRIES = 100_000;
    private static final int MAX_OUTPUT = 4 * 1024 * 1024;
    private static final Pattern MODULE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)*");
    private static final Pattern MODULE_DESCRIPTOR = Pattern.compile("(?:META-INF/versions/[0-9]+/)?module-info\\.class");
    private final Config c;
    private final Log log;
    private final Path output;
    private final Path report;
    private final Path jsonReport;
    private final Path build;
    private final Path jdk;
    private final Path artifact;

    RuntimeBuilder(Config c, Log log) throws IOException {
        this.c = c;
        this.log = log;
        output = canonical(c.output);
        report = canonical(c.report);
        jsonReport = canonical(c.jsonReport);
        build = canonical(Path.of(c.buildDirectory));
        jdk = canonical(c.jdkHome);
        artifact = canonical(c.artifact);
    }

    void run(String goal) throws Exception {
        validateConfiguration(goal);
        Set<String> add = modules(c.add);
        Set<String> exclude = modules(c.exclude);
        Files.createDirectories(build);
        Files.createDirectories(java.util.Objects.requireNonNull(output.getParent()));
        Path lockPath = output.resolveSibling("." + output.getFileName() + ".slim-jre.lock");
        synchronized (JVM_LOCK) {
            try (FileChannel channel = FileChannel.open(lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 FileLock ignored = channel.lock()) {
                if (Files.isSymbolicLink(output)) throw new IOException("Output directory must not be a symbolic link: " + output);
                if (goal.equals("validate")) {
                    validateImage(output, exclude, Set.of(), null);
                    if (c.validateApplication) validateApplication(output);
                    log.info("Validated slim JRE: " + output);
                } else execute(goal.equals("build"), add, exclude);
            }
        }
    }

    void validateConfiguration(String goal) throws IOException {
        if (c.timeout <= 0 || c.compression < 0 || c.compression > 2) {
            throw new IllegalArgumentException("timeoutSeconds must be positive and compression must be 0, 1, or 2");
        }
        if (!goal.equals("validate") && !Files.isRegularFile(artifact)) throw new IOException("Application artifact not found: " + artifact);
        if (!goal.equals("validate")) validateJdk(goal);
        if (output.getParent() == null || output.equals(build) || build.startsWith(output)
                || artifact.startsWith(output) || jdk.startsWith(output) || report.startsWith(output)
                || jsonReport.startsWith(output) || report.equals(jsonReport)
                || report.equals(artifact) || jsonReport.equals(artifact)
                || report.startsWith(jdk) || jsonReport.startsWith(jdk)
                ) {
            throw new IOException("Unsafe output directory: " + output);
        }
        if (Files.isSymbolicLink(c.output.toAbsolutePath().normalize())) throw new IOException("Output directory must not be a symbolic link");
        if (goal.equals("build") && Files.exists(output, LinkOption.NOFOLLOW_LINKS)
                && !Files.isRegularFile(output.resolve(".slim-jre-cache"))) {
            throw new IOException("Refusing to replace unmarked output directory: " + output);
        }
        for (File file : c.dependencies) {
            Path dependency = canonical(file.toPath());
            if (dependency.startsWith(output) || sameFile(dependency, report) || sameFile(dependency, jsonReport)) {
                throw new IOException("Output or report overlaps a dependency: " + dependency);
            }
        }
        if (sameFile(report, jsonReport)) throw new IOException("Text and JSON reports overlap");
        checkReport(report);
        checkReport(jsonReport);
        modules(c.add);
        modules(c.exclude);
    }

    void validateJdk(String goal) throws IOException {
        validateJdk(goal, true);
    }

    void validateJdk(String goal, boolean requireJmods) throws IOException {
        if (!requireJmods) {
            tool("java");
            return;
        }
        Path jmods = jdk.resolve("jmods");
        if (Files.isSymbolicLink(jmods) || !Files.isDirectory(jmods)) {
            throw new IOException("JDK jmods directory not found: " + jdk
                    + "; install a full JDK 17+ with jmods and select it using slimjre.jdkHome or a Maven JDK toolchain");
        }
        List<Path> modules;
        try (Stream<Path> paths = Files.list(jmods)) {
            modules = paths.filter(path -> {
                Path name = path.getFileName();
                return name != null && name.toString().endsWith(".jmod");
            }).sorted().toList();
        }
        if (modules.isEmpty()) {
            throw new IOException("JDK jmods directory contains no module files: " + jmods
                    + "; install a full JDK 17+ with jmods from the selected JDK distribution");
        }
        for (Path module : modules) {
            if (Files.isSymbolicLink(module) || !module.toRealPath().startsWith(jdk)) {
                throw new IOException("JDK module file must belong to the selected JDK: " + module
                        + "; do not mix jmods from another version, architecture, or libc build");
            }
        }
        tool("java");
        tool("jdeps");
        if (goal.equals("build")) tool("jlink");
    }

    private void execute(boolean generate, Set<String> add, Set<String> exclude) throws Exception {
        Path work = build.resolve("slim-jre-work-" + UUID.randomUUID());
        Path staged = output.resolveSibling("." + output.getFileName() + ".stage-" + UUID.randomUUID());
        try {
            Files.createDirectories(work);
            String version = command(List.of(tool("jdeps").toString(), "--version"));
            int major = majorVersion(version.trim());
            if (major < 17) throw new IOException("Selected JDK must be version 17 or newer: " + version.trim());
            List<Path> inputs = prepare(work);
            List<Path> dependencies = new ArrayList<>();
            for (File file : c.dependencies) dependencies.add(file.toPath().toAbsolutePath().normalize());
            Collections.sort(dependencies);
            String key = fingerprint(inputs, dependencies, add, exclude, major);
            Path marker = output.resolve(".slim-jre-cache");
            List<String> markerLines = Files.isRegularFile(marker) ? Files.readAllLines(marker) : List.of();
            if (generate && c.cache && !c.ignoreMissing && markerLines.size() >= 2 && markerLines.get(0).equals(key)) {
                boolean valid = false;
                try {
                    Path integrity = output.resolve(".slim-jre-integrity");
                    if (!Files.isRegularFile(integrity) || !Files.readString(integrity).trim().equals(imageFingerprint(output))) {
                        throw new IOException("Image integrity check failed");
                    }
                    validateImage(output, exclude, Set.of(markerLines.get(1).split(",")), version.trim());
                    valid = true;
                } catch (Exception e) {
                    log.warn("Cached runtime failed validation; rebuilding: " + e.getMessage());
                }
                if (valid) {
                    if (c.validateApplication) validateApplication(output);
                    log.info("Slim JRE cache hit: " + output);
                    writeReports("Cache hit\nJDK: " + version.trim() + "\nModules: " + markerLines.get(1)
                            + "\nRuntime: " + output + "\n", version.trim(), Set.of(markerLines.get(1).split(",")), true);
                    return;
                }
            }
            Map<Path, Path> analysisCopies = new java.util.HashMap<>();
            for (List<Path> paths : List.of(inputs, dependencies)) {
                for (int i = 0; i < paths.size(); i++) {
                    Path input = paths.get(i);
                    Path copy = analysisCopies.get(input);
                    if (copy == null) {
                        copy = classpathInput(work, input);
                        analysisCopies.put(input, copy);
                    }
                    paths.set(i, copy);
                }
            }
            List<String> args = new ArrayList<>(List.of(tool("jdeps").toString(), "--multi-release",
                    Integer.toString(major), "--print-module-deps"));
            if (c.ignoreMissing) {
                args.add("--ignore-missing-deps");
                log.warn("Missing dependencies are ignored; the resulting module list may be incomplete.");
            }
            List<Path> classpath = new ArrayList<>(dependencies);
            classpath.addAll(inputs.subList(1, inputs.size()));
            if (!classpath.isEmpty()) {
                args.add("--class-path");
                args.add(String.join(File.pathSeparator, classpath.stream().map(Path::toString).toList()));
            }
            for (Path input : inputs) args.add(input.toString());
            for (Path dependency : dependencies) args.add(dependency.toString());
            String missingOutput = "";
            if (c.ignoreMissing) {
                List<String> diagnostic = new ArrayList<>(args);
                diagnostic.remove("--ignore-missing-deps");
                diagnostic.set(diagnostic.indexOf("--print-module-deps"), "--missing-deps");
                missingOutput = jdeps(work, diagnostic);
                if (!missingOutput.isBlank()) log.warn("Unresolved dependencies:\n" + missingOutput);
            }
            String analysis = jdeps(work, args);
            for (String line : analysis.split("\\R")) {
                if (line.toLowerCase(java.util.Locale.ROOT).contains("warning")) log.warn(line);
            }
            TreeSet<String> selected = parseModules(analysis);
            selected.addAll(add);
            selected.add("java.base");
            Set<String> conflict = new TreeSet<>(selected);
            conflict.retainAll(exclude);
            if (!conflict.isEmpty()) throw new IOException("Excluded modules are required or explicitly added: " + conflict);
            String closureOutput = command(List.of(tool("java").toString(), "--limit-modules",
                    String.join(",", selected), "--list-modules"));
            Set<String> closure = moduleNames(closureOutput);
            conflict = new TreeSet<>(closure);
            conflict.retainAll(exclude);
            if (!conflict.isEmpty()) throw new IOException("Excluded modules are required transitively: " + conflict);
            String reportText = "JDK: " + version.trim() + "\nArtifact: " + artifact + "\nModules: "
                    + String.join(",", selected) + "\nExcluded: " + String.join(",", exclude)
                    + "\nIgnore missing dependencies: " + c.ignoreMissing + "\nMissing dependency diagnostics:\n"
                    + missingOutput + "\njdeps output:\n" + analysis;
            if (!generate) {
                writeReports(reportText, version.trim(), selected, false);
                log.info("Detected modules: " + String.join(",", selected));
                return;
            }
            String compression = major >= 21
                    ? (c.compression == 0 ? "zip-0" : c.compression == 2 ? "zip-6" : "1")
                    : Integer.toString(c.compression);
            List<String> link = new ArrayList<>(List.of(tool("jlink").toString(), "--module-path", jdk.resolve("jmods").toString(),
                    "--add-modules", String.join(",", selected), "--compress=" + compression, "--output", staged.toString()));
            if (c.stripDebug) link.add("--strip-debug");
            if (c.excludeHeaderFiles) link.add("--no-header-files");
            if (c.excludeManPages) link.add("--no-man-pages");
            if (c.bindServices) link.add("--bind-services");
            String linkOutput = command(link);
            if (c.validate || !exclude.isEmpty()) validateImage(staged, exclude, selected, version.trim());
            if (c.validateApplication) validateApplication(staged);
            Files.writeString(staged.resolve(".slim-jre-cache"), key + "\n" + String.join(",", selected) + "\n");
            Files.writeString(staged.resolve(".slim-jre-integrity"), imageFingerprint(staged) + "\n");
            publish(staged);
            writeReports(reportText + "\njlink output:\n" + linkOutput + "\nRuntime: " + output + "\n", version.trim(), selected, false);
            log.info("Created slim JRE: " + output);
        } finally {
            delete(work);
            delete(staged);
        }
    }

    private List<Path> prepare(Path work) throws IOException {
        List<Path> result = new ArrayList<>();
        try (ZipFile zip = new ZipFile(artifact.toFile())) {
            boolean boot = zip.stream().anyMatch(e -> e.getName().startsWith("BOOT-INF/classes/"));
            if (!boot) {
                result.add(artifact);
                return result;
            }
            Path classes = work.resolve("classes");
            Path libs = work.resolve("lib");
            Files.createDirectories(classes);
            Files.createDirectories(libs);
            result.add(classes);
            long total = 0;
            int count = 0;
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (++count > MAX_ENTRIES) throw new IOException("Archive has too many entries");
                String name = entry.getName();
                if (name.startsWith("/") || name.contains("\\") || List.of(name.split("/", -1)).contains("..")) {
                    throw new IOException("Unsafe archive entry: " + name);
                }
                if (entry.isDirectory()) continue;
                Path dest;
                if (name.startsWith("BOOT-INF/classes/")) {
                    if (MODULE_DESCRIPTOR.matcher(name.substring("BOOT-INF/classes/".length())).matches()) continue;
                    dest = classes.resolve(name.substring("BOOT-INF/classes/".length())).normalize();
                    if (!dest.startsWith(classes)) throw new IOException("Unsafe archive entry: " + name);
                } else if (name.startsWith("BOOT-INF/lib/") && name.endsWith(".jar")) {
                    dest = libs.resolve(name.substring("BOOT-INF/lib/".length())).normalize();
                    if (!dest.startsWith(libs)) throw new IOException("Unsafe archive entry: " + name);
                    result.add(dest);
                } else continue;
                if (Files.exists(dest)) throw new IOException("Duplicate archive entry: " + name);
                Files.createDirectories(java.util.Objects.requireNonNull(dest.getParent()));
                try (InputStream in = zip.getInputStream(entry); var out = Files.newOutputStream(dest, StandardOpenOption.CREATE_NEW)) {
                    byte[] buffer = new byte[16384];
                    int n;
                    while ((n = in.read(buffer)) != -1) {
                        total += n;
                        if (total > MAX_EXTRACTED) throw new IOException("Archive exceeds extraction limit");
                        out.write(buffer, 0, n);
                    }
                }
            }
            result.subList(1, result.size()).sort(null);
            return result;
        }
    }

    private Path classpathInput(Path work, Path input) throws IOException {
        if (Files.isDirectory(input)) return input;
        try (ZipFile zip = new ZipFile(input.toFile())) {
            if (zip.stream().noneMatch(entry -> MODULE_DESCRIPTOR.matcher(entry.getName()).matches())) return input;
            if (zip.size() > MAX_ENTRIES) throw new IOException("Archive has too many entries: " + input);
            // jdeps resolves descriptors in input JARs even when their dependencies are on the classpath.
            Path copy = Files.createTempFile(work, "classpath-", ".jar");
            try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(copy))) {
                long total = 0;
                var entries = zip.entries();
                byte[] buffer = new byte[16384];
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    if (MODULE_DESCRIPTOR.matcher(entry.getName()).matches()) continue;
                    out.putNextEntry(new ZipEntry(entry.getName()));
                    try (InputStream in = zip.getInputStream(entry)) {
                        int n;
                        while ((n = in.read(buffer)) != -1) {
                            total += n;
                            if (total > MAX_EXTRACTED) throw new IOException("Archive exceeds extraction limit: " + input);
                            out.write(buffer, 0, n);
                        }
                    }
                    out.closeEntry();
                }
            }
            return copy;
        }
    }

    private String fingerprint(List<Path> inputs, List<Path> dependencies, Set<String> add, Set<String> exclude, int major) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        update(digest, "slim-jre-0.1.0-classpath-v1:" + major + ":" + add + ":" + exclude + ":" + c.ignoreMissing + ":" + c.compression
                + ":" + c.stripDebug + ":" + c.excludeManPages + ":" + c.excludeHeaderFiles + ":" + c.bindServices);
        hashFile(digest, artifact);
        for (Path dependency : dependencies) hashFile(digest, dependency);
        hashFile(digest, tool("jdeps"));
        hashFile(digest, tool("jlink"));
        hashFile(digest, tool("java"));
        if (Files.isRegularFile(jdk.resolve("release"))) hashFile(digest, jdk.resolve("release"));
        try (Stream<Path> paths = Files.list(jdk.resolve("jmods"))) {
            for (Path path : paths.filter(p -> p.toString().endsWith(".jmod")).sorted().toList()) hashFile(digest, path);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static void hashFile(MessageDigest digest, Path file) throws IOException {
        update(digest, java.util.Objects.requireNonNull(file.getFileName()).toString());
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) digest.update(buf, 0, n);
        }
    }

        private static String imageFingerprint(Path image) throws Exception {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (Stream<Path> paths = Files.walk(image)) {
                for (Path path : paths.filter(p -> !p.equals(image)).sorted().toList()) {
                    String name = image.relativize(path).toString().replace(File.separatorChar, '/');
                    if (name.equals(".slim-jre-cache") || name.equals(".slim-jre-integrity")) continue;
                    update(digest, name);
                    if (Files.isSymbolicLink(path)) {
                        update(digest, "link:" + Files.readSymbolicLink(path));
                    } else if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                        update(digest, "file");
                        hashFile(digest, path);
                    } else if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) update(digest, "directory");
                    else throw new IOException("Unsupported runtime image entry: " + path);
                    if (!Files.isSymbolicLink(path)) {
                        try { update(digest, Files.getPosixFilePermissions(path).stream().map(Enum::name).sorted().toList().toString()); }
                        catch (UnsupportedOperationException ignored) { }
                    }
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        }

        static Path canonical(Path path) throws IOException {
            Path absolute = path.toAbsolutePath().normalize();
            Path parent = absolute;
            while (parent != null && !Files.exists(parent)) parent = parent.getParent();
            if (parent == null) throw new IOException("Cannot resolve path: " + path);
            return parent.toRealPath().resolve(parent.relativize(absolute)).normalize();
        }

        private static boolean sameFile(Path first, Path second) throws IOException {
            return first.equals(second) || (Files.exists(first) && Files.exists(second) && Files.isSameFile(first, second));
        }

        private void checkReport(Path destination) throws IOException {
            if (sameFile(destination, artifact)) throw new IOException("Report overlaps application artifact: " + destination);
            if (!Files.exists(destination) || !Files.isRegularFile(destination)) return;
            if (Files.isDirectory(jdk)) {
                try (Stream<Path> paths = Files.walk(jdk)) {
                    for (Path path : paths.filter(Files::isRegularFile).toList()) {
                        if (Files.isSameFile(destination, path)) throw new IOException("Report overlaps selected JDK: " + destination);
                    }
                }
            }
        }
    private static void update(MessageDigest digest, String value) {
        digest.update(value.getBytes(StandardCharsets.UTF_8));
        digest.update((byte) 0);
    }

    private void validateImage(Path image, Set<String> exclude, Set<String> expected, String version) throws Exception {
        String listed = command(List.of(image.resolve("bin").resolve(executable("java")).toString(), "--list-modules"));
        Set<String> found = moduleNames(listed);
        if (!found.contains("java.base")) throw new IOException("Generated runtime does not contain java.base");
        if (!found.containsAll(expected)) {
            Set<String> missing = new TreeSet<>(expected);
            missing.removeAll(found);
            throw new IOException("Generated runtime is missing modules: " + missing);
        }
        if (version != null && !listed.lines().anyMatch(line -> line.trim().equals("java.base@" + version))) {
            throw new IOException("Generated runtime JDK version differs from selected JDK " + version);
        }
        found.retainAll(exclude);
        if (!found.isEmpty()) throw new IOException("Excluded modules are required transitively: " + found);
    }
    private static Set<String> moduleNames(String listed) {
        Set<String> found = new TreeSet<>();
        for (String line : listed.split("\\R")) {
            String name = line.split("@", 2)[0].trim();
            if (MODULE.matcher(name).matches()) found.add(name);
        }
        return found;
    }

    private void validateApplication(Path image) throws Exception {
        if (!Files.isRegularFile(artifact)) throw new IOException("Application artifact not found: " + artifact);
        List<String> args = new ArrayList<>(List.of(image.resolve("bin").resolve(executable("java")).toString(), "-jar", artifact.toString()));
        if (c.applicationArguments != null) args.addAll(c.applicationArguments);
        String text = command(args, c.applicationEnvironment == null ? Map.of() : c.applicationEnvironment);
        log.info("Application validation succeeded:\n" + text);
    }

    private void publish(Path staged) throws IOException {
        Path backup = output.resolveSibling("." + output.getFileName() + ".backup-" + UUID.randomUUID());
        boolean hadOutput = Files.exists(output, LinkOption.NOFOLLOW_LINKS);
        if (hadOutput && !Files.isRegularFile(output.resolve(".slim-jre-cache"))) {
            throw new IOException("Refusing to replace unmarked output directory: " + output);
        }
        if (hadOutput) move(output, backup);
        try {
            move(staged, output);
        } catch (IOException e) {
            if (hadOutput) {
                try { move(backup, output); } catch (IOException restore) { e.addSuppressed(restore); }
            }
            throw e;
        }
        if (hadOutput) delete(backup);
    }
    private static void move(Path from, Path to) throws IOException {
        try { Files.move(from, to, StandardCopyOption.ATOMIC_MOVE); }
        catch (AtomicMoveNotSupportedException e) { Files.move(from, to); }
    }
    private void writeReports(String text, String version, Set<String> modules, boolean cacheHit) throws IOException {
        String json = "{\n  \"jdk\": \"" + jsonEscape(version) + "\",\n  \"artifact\": \"" + jsonEscape(artifact.toString())
                + "\",\n  \"runtime\": \"" + jsonEscape(output.toString()) + "\",\n  \"modules\": ["
                + String.join(", ", modules.stream().map(m -> "\"" + jsonEscape(m) + "\"").toList())
                + "],\n  \"ignoreMissingDependencies\": " + c.ignoreMissing + ",\n  \"cacheHit\": " + cacheHit
                + ",\n  \"details\": \"" + jsonEscape(text) + "\"\n}\n";
        writeReport(report, text);
        writeReport(jsonReport, json);
    }
    private static String jsonEscape(String value) {
        StringBuilder out = new StringBuilder();
        for (char ch : value.toCharArray()) {
            if (ch == '"' || ch == '\\') out.append('\\').append(ch);
            else if (ch < 32) out.append(String.format("\\u%04x", (int) ch));
            else out.append(ch);
        }
        return out.toString();
    }
    private static void writeReport(Path destination, String text) throws IOException {
        Files.createDirectories(java.util.Objects.requireNonNull(destination.getParent()));
        Path temp = destination.resolveSibling("." + destination.getFileName() + "." + UUID.randomUUID());
        try {
            Files.writeString(temp, text, StandardCharsets.UTF_8);
            try { Files.move(temp, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException e) { Files.move(temp, destination, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(temp); }
    }
    private Path tool(String name) throws IOException {
        Path tool = jdk.resolve("bin").resolve(executable(name));
        if (!Files.isRegularFile(tool) || !Files.isExecutable(tool)) {
            throw new IOException("JDK tool missing or not executable: " + tool
                    + "; install a full JDK 17+ and select it using slimjre.jdkHome or a Maven JDK toolchain; check executable permissions");
        }
        if (!tool.toRealPath().startsWith(jdk)) {
            throw new IOException("JDK tool must belong to the selected JDK: " + tool
                    + "; do not mix executables from another JDK or platform build");
        }
        return tool;
    }
    private static String executable(String name) {
        return System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("windows") ? name + ".exe" : name;
    }
    private String command(List<String> args) throws Exception {
        return command(args, Map.of());
    }

    private String jdeps(Path work, List<String> args) throws Exception {
        Path argfile = work.resolve("jdeps.args");
        List<String> lines = new ArrayList<>();
        lines.add(quoteArg("--module"));
        lines.add(quoteArg("jdk.jdeps/com.sun.tools.jdeps.Main"));
        for (String arg : args.subList(1, args.size())) lines.add(quoteArg(arg));
        var encoding = java.nio.charset.Charset.forName(System.getProperty("native.encoding",
                java.nio.charset.Charset.defaultCharset().name())).newEncoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT);
        try (var writer = new java.io.BufferedWriter(new java.io.OutputStreamWriter(Files.newOutputStream(argfile), encoding))) {
            for (String line : lines) {
                writer.write(line);
                writer.newLine();
            }
        }
        return command(List.of(tool("java").toString(), "@" + argfile));
    }

    private static String quoteArg(String value) {
        StringBuilder out = new StringBuilder("\"");
        for (char ch : value.toCharArray()) {
            switch (ch) {
                case '\\' -> out.append("\\\\");
                case '"' -> out.append("\\\"");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\f' -> out.append("\\f");
                default -> out.append(ch);
            }
        }
        return out.append('"').toString();
    }

    private String command(List<String> args, Map<String, String> environment) throws Exception {
        log.debug("Running " + args);
        ProcessBuilder builder = new ProcessBuilder(args).redirectErrorStream(true);
        builder.environment().putAll(environment);
        Process process = builder.start();
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        boolean[] overflow = {false};
        Thread reader = new Thread(() -> {
            try (InputStream in = process.getInputStream()) {
                byte[] bytes = new byte[8192];
                int n;
                while ((n = in.read(bytes)) != -1) {
                    int remaining = MAX_OUTPUT - buffer.size();
                    if (remaining > 0) buffer.write(bytes, 0, Math.min(n, remaining));
                    if (n > remaining) overflow[0] = true;
                }
            } catch (IOException ignored) { }
        }, "slim-jre-process-reader");
        reader.setDaemon(true);
        reader.start();
        boolean finished;
        try {
            finished = process.waitFor(c.timeout, TimeUnit.SECONDS);
            if (!finished) {
                terminate(process);
            }
            reader.join(TimeUnit.SECONDS.toMillis(5));
            if (reader.isAlive()) {
                throw new IOException("Command output did not close: " + args.get(0));
            }
        } catch (InterruptedException e) {
            terminate(process);
            Thread.currentThread().interrupt();
            throw e;
        }
        String text = buffer.toString(StandardCharsets.UTF_8);
        if (!finished) throw new IOException("Command timed out after " + c.timeout + " seconds: " + args.get(0) + "\n" + text);
        if (overflow[0]) throw new IOException("Command output exceeded limit: " + args.get(0));
        if (process.exitValue() != 0) throw new IOException("Command failed (" + process.exitValue() + "): " + args.get(0) + "\n" + text);
        return text;
    }
    private static void terminate(Process process) {
        List<ProcessHandle> children = process.descendants().toList();
        for (int i = children.size() - 1; i >= 0; i--) children.get(i).destroyForcibly();
        process.destroyForcibly();
    }
    private static TreeSet<String> parseModules(String output) throws IOException {
        TreeSet<String> found = new TreeSet<>();
        for (String line : output.split("\\R")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty() && java.util.Arrays.stream(trimmed.split(",", -1)).allMatch(s -> MODULE.matcher(s).matches())) {
                Collections.addAll(found, trimmed.split(","));
            }
        }
        if (found.isEmpty()) throw new IOException("Could not parse jdeps module list:\n" + output);
        return found;
    }
    static int majorVersion(String version) throws IOException {
        Pattern toolVersion = Pattern.compile(
                "^\\s*(?:openjdk\\s+(?:version\\s+)?)?\"?(\\d+)(?:[._+\\-][A-Za-z0-9._+\\-]*)?\"?\\s*$",
                java.util.regex.Pattern.CASE_INSENSITIVE);
        for (String line : version.split("\\R")) {
            var m = toolVersion.matcher(line);
            if (m.matches()) return Integer.parseInt(m.group(1));
        }
        throw new IOException("Cannot determine JDK version: " + version.trim());
    }
    private static Set<String> modules(List<String> values) {
        Set<String> result = new TreeSet<>();
        if (values != null) for (String value : values) {
            if (value == null || !MODULE.matcher(value.trim()).matches()) throw new IllegalArgumentException("Invalid module name: " + value);
            result.add(value.trim());
        }
        return result;
    }
    private static void delete(Path path) throws IOException {
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return;
        try (Stream<Path> paths = Files.walk(path)) {
            for (Path p : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
        }
    }
}
