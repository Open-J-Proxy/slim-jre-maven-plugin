package io.github.openjproxy.slimjre;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.Parameter;

/** Shared configuration for the paired application images. */
public abstract class AbstractImageMojo extends AbstractSlimJreMojo {
    /** Destination name; the tag receives -slim and -full suffixes. Required for registry builds. */
    @Parameter(property = "slimjre.to.image")
    protected String toImage;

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

    protected void buildImages(ImageBuilder.Target target) throws MojoExecutionException {
        try {
            String destination = toImage;
            if (destination == null || destination.isBlank()) {
                if (target == ImageBuilder.Target.REGISTRY) {
                    throw new IllegalArgumentException("slimjre.to.image is required for build (registry publication)");
                }
                destination = project.getArtifactId() + ":" + project.getVersion();
            }
            if (fromImage == null || fromImage.isBlank()) {
                throw new IllegalArgumentException("slimjre.from.image is required; choose a base compatible with the selected JDK");
            }
            ImageBuilder.Settings settings = new ImageBuilder.Settings(destination, fromImage, mainClass,
                    jvmFlags, args, environment, user, session != null && session.isOffline());
            new ImageBuilder(runtimeConfig(), settings, getLog()).build(target);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MojoExecutionException("Slim JRE image build interrupted", e);
        } catch (Exception e) {
            throw new MojoExecutionException("Slim JRE images: " + e.getMessage(), e);
        }
    }
}
