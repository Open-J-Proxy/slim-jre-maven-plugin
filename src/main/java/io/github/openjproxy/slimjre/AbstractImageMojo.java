package io.github.openjproxy.slimjre;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.io.File;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.Parameter;

/** Shared configuration for the paired application images. */
public abstract class AbstractImageMojo extends AbstractSlimJreMojo {
    /** Destination template; the tag receives -slim and -full suffixes.
     * Registry builds require this template or an explicit image name for each enabled variant. */
    @Parameter(property = "slimjre.to.image")
    protected String toImage;

    /** Build the slim runtime and image. */
    @Parameter(property = "slimjre.buildSlim", defaultValue = "true")
    protected boolean buildSlim = true;

    /** Build the full runtime and image. */
    @Parameter(property = "slimjre.buildFull", defaultValue = "true")
    protected boolean buildFull = true;

    /** Optional JDK home for the full image. It may omit jmods and must match jdkHome for build inputs. */
    @Parameter(property = "slimjre.fullJdkHome")
    protected File fullJdkHome;

    /** Omit jmods from the full image by default; set false to retain them for JDK tooling. */
    @Parameter(property = "slimjre.omitJmodsFromFull")
    protected Boolean omitJmodsFromFull;

    /** Compatibility alias for omitJmodsFromFull. */
    @Parameter(property = "slimjre.excludeJmodsFromFull")
    protected Boolean excludeJmodsFromFull;

    /** Exact slim image reference, overriding the generated destination. */
    @Parameter(property = "slimjre.slim.image")
    protected String slimImage;

    /** Exact full image reference, overriding the generated destination. */
    @Parameter(property = "slimjre.full.image")
    protected String fullImage;

    /** Additional bare tags in the slim image repository. */
    @Parameter(property = "slimjre.slim.tags")
    protected List<String> slimTags = new ArrayList<>();

    /** Additional bare tags in the full image repository. */
    @Parameter(property = "slimjre.full.tags")
    protected List<String> fullTags = new ArrayList<>();

    /** Linux base image supplying libc and other native runtime dependencies, but no Java runtime. */
    @Parameter(property = "slimjre.from.image", required = true)
    protected String fromImage;

    /** Application main class. Defaults to Main-Class from the application manifest. */
    @Parameter(property = "slimjre.mainClass")
    protected String mainClass;

    /** JVM options, each supplied as one argument without shell interpretation. */
    @Parameter
    protected List<String> jvmFlags = new ArrayList<>();

    /** Application arguments, each supplied as one argument without shell interpretation. */
    @Parameter
    protected List<String> args = new ArrayList<>();

    /** Container environment variables. */
    @Parameter
    protected Map<String, String> environment = Map.of();

    /** Container user and optional group. */
    @Parameter(property = "slimjre.user", defaultValue = "65532:65532")
    protected String user;

    /** Include analyzed dependency JARs in the application image. */
    @Parameter(property = "slimjre.packageDependencies", defaultValue = "false")
    protected boolean packageDependencies;

    /** External JARs copied to the classpath independently of dependency analysis. */
    @Parameter
    protected List<File> externalDependencies = new ArrayList<>();

    /** Directory of external JARs copied to the classpath. */
    @Parameter(property = "slimjre.externalDependenciesDirectory")
    protected File externalDependenciesDirectory;

    /** Application archive path in the image. */
    @Parameter(property = "slimjre.applicationJarPath", defaultValue = "/app/app.jar")
    protected String applicationJarPath = "/app/app.jar";

    /** Container working directory. */
    @Parameter(property = "slimjre.workingDirectory", defaultValue = "/app")
    protected String workingDirectory = "/app";

    /** Application launch mode: auto, jar, or classpath. */
    @Parameter(property = "slimjre.launcher", defaultValue = "auto")
    protected String launcher = "auto";

    /** Permissions on the application archive's containing directory. */
    @Parameter(property = "slimjre.applicationDirectoryPermissions", defaultValue = "755")
    protected String applicationDirectoryPermissions = "755";

    /** Owner of the application archive's containing directory and files. */
    @Parameter(property = "slimjre.applicationDirectoryOwnership")
    protected String applicationDirectoryOwnership;

    /** Additional files or directory trees to copy into the image. */
    @Parameter
    protected List<ImageFile> files = new ArrayList<>();

    /** Empty directories intended as runtime mount targets. */
    @Parameter
    protected List<String> mounts = new ArrayList<>();

    protected void buildImages(ImageBuilder.Target target) throws MojoExecutionException {
        try {
            String destination = toImage;
            if ((destination == null || destination.isBlank()) && target != ImageBuilder.Target.REGISTRY) {
                destination = project.getArtifactId() + ":" + project.getVersion();
            }
            ImageBuilder.Settings settings = new ImageBuilder.Settings(destination, fromImage, mainClass,
                    jvmFlags, args, environment, user, session != null && session.isOffline(),
                    buildSlim, buildFull, slimImage, fullImage, slimTags, fullTags, packageDependencies,
                    applicationJarPath, workingDirectory, launcher, applicationDirectoryPermissions,
                    applicationDirectoryOwnership, files, mounts, externalDependencies,
                    externalDependenciesDirectory == null ? null : externalDependenciesDirectory.toPath(),
                    projectDependencies(),
                    fullJdkHome == null ? null : fullJdkHome.toPath(),
                    omitJmodsFromFull());
            ImageBuilder.imageNames(settings, target);
            if (fromImage == null || fromImage.isBlank()) {
                throw new IllegalArgumentException("slimjre.from.image is required; choose a base compatible with the selected JDK");
            }
            new ImageBuilder(runtimeConfig(), settings, getLog()).build(target);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MojoExecutionException("Slim JRE image build interrupted", e);
        } catch (Exception e) {
            throw new MojoExecutionException("Slim JRE images: " + e.getMessage(), e);
        }
    }

    boolean omitJmodsFromFull() {
        return omitJmodsFromFull != null ? omitJmodsFromFull
                : excludeJmodsFromFull != null ? excludeJmodsFromFull : true;
    }

    private List<File> projectDependencies() {
        List<File> dependencies = new ArrayList<>();
        for (var artifact : project.getArtifacts()) {
            File file = artifact.getFile();
            if (file != null && file.isFile() && file.getName().endsWith(".jar")) dependencies.add(file);
        }
        return dependencies;
    }
}
