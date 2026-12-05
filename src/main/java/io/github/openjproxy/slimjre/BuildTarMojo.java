package io.github.openjproxy.slimjre;

import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.ResolutionScope;

/** Write slim and full runnable image tar archives for the packaged application. */
@Mojo(name = "buildTar", defaultPhase = LifecyclePhase.PACKAGE, requiresDependencyResolution = ResolutionScope.RUNTIME, threadSafe = true)
public class BuildTarMojo extends AbstractImageMojo {
    @Override public void execute() throws MojoExecutionException { buildImages(ImageBuilder.Target.TAR); }
}
