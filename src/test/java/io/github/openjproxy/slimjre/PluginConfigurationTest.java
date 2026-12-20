package io.github.openjproxy.slimjre;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class PluginConfigurationTest {
    @Test void generatedGoalsIgnoreMissingDependenciesByDefault() throws Exception {
        try (var in = getClass().getResourceAsStream("/META-INF/maven/plugin.xml")) {
            assertNotNull(in);
            String descriptor = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            for (String goal : new String[]{"analyse", "build", "dockerBuild", "buildTar", "runtime", "validate"}) {
                var mojo = Pattern.compile("<mojo>\\s*<goal>" + goal + "</goal>.*?</mojo>", Pattern.DOTALL)
                        .matcher(descriptor);
                assertTrue(mojo.find(), goal);
                assertTrue(mojo.group().contains("<failOnMissingDependencies implementation=\"boolean\" default-value=\"false\">"
                        + "${slimjre.failOnMissingDependencies}</failOnMissingDependencies>"), goal);
                if (java.util.List.of("build", "dockerBuild", "buildTar").contains(goal)) {
                    assertFalse(mojo.group().contains("<executePhase>"), goal);
                    assertTrue(mojo.group().contains("<phase>package</phase>"), goal);
                    assertTrue(mojo.group().contains("<fromImage implementation=\"java.lang.String\">${slimjre.from.image}</fromImage>"), goal);
                    assertTrue(Pattern.compile("<parameter>\\s*<name>fromImage</name>.*?<required>true</required>",
                            Pattern.DOTALL).matcher(mojo.group()).find(), goal);
                    assertTrue(mojo.group().contains("65532:65532"), goal);
                    assertTrue(mojo.group().contains("<packageDependencies implementation=\"boolean\" default-value=\"false\">"
                            + "${slimjre.packageDependencies}</packageDependencies>"), goal);
                    for (String parameter : java.util.List.of("applicationJarPath", "workingDirectory",
                            "launcher", "applicationDirectoryPermissions", "applicationDirectoryOwnership",
                            "externalDependencies", "externalDependenciesDirectory", "files", "mounts")) {
                        assertTrue(mojo.group().contains("<name>" + parameter + "</name>"), parameter);
                    }
                    for (String variant : java.util.List.of("Slim", "Full")) {
                        assertTrue(mojo.group().contains("<build" + variant
                                + " implementation=\"boolean\" default-value=\"true\">${slimjre.build"
                                + variant + "}</build" + variant + ">"), goal);
                        String lower = variant.toLowerCase(java.util.Locale.ROOT);
                        assertTrue(mojo.group().contains("<" + lower
                                + "Image implementation=\"java.lang.String\">${slimjre." + lower
                                + ".image}</" + lower + "Image>"), goal);
                        assertTrue(mojo.group().contains("<" + lower
                                + "Tags implementation=\"java.util.List\">${slimjre." + lower
                                + ".tags}</" + lower + "Tags>"), goal);
                    }
                }
            }
        }
    }
}
