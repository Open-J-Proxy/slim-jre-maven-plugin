package io.github.openjproxy.slimjre;

import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.ResolutionScope;

/** Load the packaged application's slim and full runtime images into Docker. */
@Mojo(name = "dockerBuild", defaultPhase = LifecyclePhase.PACKAGE, requiresDependencyResolution = ResolutionScope.RUNTIME, threadSafe = true)
public class DockerBuildMojo extends AbstractImageMojo {
    @Override public void execute() throws MojoExecutionException { buildImages(ImageBuilder.Target.DOCKER); }
}
