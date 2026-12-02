package io.github.openjproxy.slimjre;

import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.ResolutionScope;

/** Publish the packaged application's slim and full runtime images to a registry. */
@Mojo(name = "build", defaultPhase = LifecyclePhase.PACKAGE, requiresDependencyResolution = ResolutionScope.RUNTIME, threadSafe = true)
public class BuildMojo extends AbstractImageMojo {
    @Override public void execute() throws MojoExecutionException { buildImages(ImageBuilder.Target.REGISTRY); }
}
