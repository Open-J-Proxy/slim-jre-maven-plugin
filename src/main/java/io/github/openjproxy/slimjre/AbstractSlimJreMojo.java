package io.github.openjproxy.slimjre;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.maven.artifact.Artifact;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.Component;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;
import org.apache.maven.toolchain.Toolchain;
import org.apache.maven.toolchain.ToolchainManager;

/** Shared configuration for runtime analysis and generation. */
public abstract class AbstractSlimJreMojo extends AbstractMojo {
    /** Application archive to analyze. Defaults to the project's built artifact. */
    @Parameter(property = "slimjre.artifact", defaultValue = "${project.build.directory}/${project.build.finalName}.jar")
    protected File artifact;

    /** Local JDK home containing jdeps, jlink and jmods. */
    @Parameter(property = "slimjre.jdkHome")
    protected File jdkHome;

    /** Destination directory for the generated runtime. */
    @Parameter(property = "slimjre.outputDirectory", defaultValue = "${project.build.directory}/slim-jre")
    protected File outputDirectory;

    /** Analysis report file. */
    @Parameter(property = "slimjre.reportFile", defaultValue = "${project.build.directory}/slim-jre-report.txt")
    protected File reportFile;

    /** JSON analysis report file. */
    @Parameter(property = "slimjre.jsonReportFile", defaultValue = "${project.build.directory}/slim-jre-report.json")
    protected File jsonReportFile;

    /** Extra JDK modules, for reflection and service loading. */
    @Parameter
    protected List<String> additionalModules = new ArrayList<>();

    /** Modules that must not appear in the generated image. */
    @Parameter
    protected List<String> excludedModules = new ArrayList<>();

    /** Opt in to failing when jdeps detects unresolved dependencies. */
    @Parameter(property = "slimjre.failOnMissingDependencies", defaultValue = "false")
    protected boolean failOnMissingDependencies;

    /** Additional directory containing dependency JARs. */
    @Parameter(property = "slimjre.additionalDependenciesDirectory")
    protected File additionalDependenciesDirectory;

    /** Maximum time in seconds for each external process. */
    @Parameter(property = "slimjre.timeoutSeconds", defaultValue = "120")
    protected long timeoutSeconds;

    /** Reuse a validated image when all inputs match. */
    @Parameter(property = "slimjre.cacheEnabled", defaultValue = "true")
    protected boolean cacheEnabled;

    /** Check the generated image using its java executable. */
    @Parameter(property = "slimjre.validate", defaultValue = "true")
    protected boolean validate;

    /** jlink compression level: 0, 1 or 2. Level 2 uses ZIP compression. */
    @Parameter(property = "slimjre.compression", defaultValue = "2")
    protected int compression;

    /** Remove debug information from the image. */
    @Parameter(property = "slimjre.stripDebug", defaultValue = "true")
    protected boolean stripDebug;

    /** Omit manual pages. */
    @Parameter(property = "slimjre.excludeManPages", defaultValue = "true")
    protected boolean excludeManPages;

    /** Omit C header files. */
    @Parameter(property = "slimjre.excludeHeaderFiles", defaultValue = "true")
    protected boolean excludeHeaderFiles;

    /** Resolve service provider modules. */
    @Parameter(property = "slimjre.bindServices", defaultValue = "false")
    protected boolean bindServices;

    /** Opt in to running java -jar on the application during validation. */
    @Parameter(property = "slimjre.validateApplication", defaultValue = "false")
    protected boolean validateApplication;

    /** Arguments passed to the application when validateApplication is enabled. */
    @Parameter
    protected List<String> applicationArguments = new ArrayList<>();

    /** Environment variables passed to the application when validation is enabled. */
    @Parameter
    protected Map<String, String> applicationEnvironment = Map.of();

    @Parameter(defaultValue = "${project}", readonly = true, required = true)
    protected MavenProject project;

    @Parameter(defaultValue = "${session}", readonly = true, required = true)
    protected MavenSession session;

    @Component
    protected ToolchainManager toolchainManager;

    protected void run(String goal) throws MojoExecutionException {
        try {
            new RuntimeBuilder(runtimeConfig(), getLog()).run(goal);
        } catch (Exception e) {
            throw new MojoExecutionException("Slim JRE: " + e.getMessage(), e);
        }
    }

    protected RuntimeBuilder.Config runtimeConfig() throws Exception {
        List<File> dependencies = new ArrayList<>();
        for (Artifact a : project.getArtifacts()) {
            if (a.getFile() != null && a.getFile().isFile() && a.getFile().getName().endsWith(".jar")) {
                dependencies.add(a.getFile());
            }
        }
        if (additionalDependenciesDirectory != null) {
            if (!additionalDependenciesDirectory.isDirectory()) throw new IllegalArgumentException("Additional dependencies directory not found: " + additionalDependenciesDirectory);
            try (var paths = java.nio.file.Files.list(additionalDependenciesDirectory.toPath())) {
                for (var path : paths.filter(p -> java.nio.file.Files.isRegularFile(p) && p.toString().endsWith(".jar")).sorted().toList()) dependencies.add(path.toFile());
            }
        }
        File selectedJdk = jdkHome;
        if (selectedJdk == null) {
            Toolchain toolchain = toolchainManager == null ? null : toolchainManager.getToolchainFromBuildContext("jdk", session);
            if (toolchain != null) {
                String jlink = toolchain.findTool("jlink");
                if (jlink == null) throw new IllegalArgumentException("Selected JDK toolchain does not provide jlink");
                selectedJdk = new File(jlink).getAbsoluteFile().getParentFile().getParentFile();
            } else selectedJdk = new File(System.getProperty("java.home"));
        }
        return new RuntimeBuilder.Config(artifact.toPath(), selectedJdk.toPath(),
                outputDirectory.toPath(), reportFile.toPath(), jsonReportFile.toPath(), project.getBuild().getDirectory(),
                dependencies, additionalModules, excludedModules, !failOnMissingDependencies, timeoutSeconds,
                cacheEnabled, validate, compression, stripDebug, excludeManPages, excludeHeaderFiles,
                bindServices, validateApplication, applicationArguments, applicationEnvironment);
    }
}
