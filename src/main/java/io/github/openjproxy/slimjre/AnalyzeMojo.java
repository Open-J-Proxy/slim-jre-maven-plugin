package io.github.openjproxy.slimjre;

import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.ResolutionScope;

/** Analyze the application without creating a runtime. */
@Mojo(name = "analyse", defaultPhase = LifecyclePhase.PACKAGE, requiresDependencyResolution = ResolutionScope.RUNTIME, threadSafe = true)
public class AnalyzeMojo extends AbstractSlimJreMojo {
    @Override public void execute() throws MojoExecutionException { run("analyse"); }
}
