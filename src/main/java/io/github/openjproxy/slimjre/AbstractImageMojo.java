package io.github.openjproxy.slimjre;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
    @Parameter(property = "slimjre.packageDependencies", defaultValue = "true")
    protected boolean packageDependencies = true;

    protected void buildImages(ImageBuilder.Target target) throws MojoExecutionException {
        try {
            String destination = toImage;
            if ((destination == null || destination.isBlank()) && target != ImageBuilder.Target.REGISTRY) {
                destination = project.getArtifactId() + ":" + project.getVersion();
            }
            ImageBuilder.Settings settings = new ImageBuilder.Settings(destination, fromImage, mainClass,
                    jvmFlags, args, environment, user, session != null && session.isOffline(),
                    buildSlim, buildFull, slimImage, fullImage, slimTags, fullTags, packageDependencies);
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
}
