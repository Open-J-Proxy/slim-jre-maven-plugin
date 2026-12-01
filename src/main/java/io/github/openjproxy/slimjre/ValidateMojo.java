package io.github.openjproxy.slimjre;

import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.ResolutionScope;

/** Validate an existing runtime; running the application is opt-in. */
@Mojo(name = "validate", requiresDependencyResolution = ResolutionScope.RUNTIME, threadSafe = true)
public class ValidateMojo extends AbstractSlimJreMojo {
    @Override public void execute() throws MojoExecutionException { run("validate"); }
}
