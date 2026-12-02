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
            for (String goal : new String[]{"analyse", "build", "validate"}) {
                var mojo = Pattern.compile("<mojo>\\s*<goal>" + goal + "</goal>.*?</mojo>", Pattern.DOTALL)
                        .matcher(descriptor);
                assertTrue(mojo.find(), goal);
                assertTrue(mojo.group().contains("<failOnMissingDependencies implementation=\"boolean\" default-value=\"false\">"
                        + "${slimjre.failOnMissingDependencies}</failOnMissingDependencies>"), goal);
            }
        }
    }
}
