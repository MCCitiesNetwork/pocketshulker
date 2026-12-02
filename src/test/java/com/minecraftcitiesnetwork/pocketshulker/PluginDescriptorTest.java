package com.minecraftcitiesnetwork.pocketshulker;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class PluginDescriptorTest {

    private static @NotNull String descriptor() throws IOException {
        try (InputStream stream = PocketShulkerPlugin.class.getResourceAsStream("/paper-plugin.yml")) {
            Assertions.assertNotNull(stream, "paper-plugin.yml is not on the classpath");
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void theDescriptorNamesTheMainClassAndHasItsVersionExpanded() throws IOException {
        String descriptor = descriptor();
        Assertions.assertTrue(descriptor.contains("main: " + PocketShulkerPlugin.class.getName()));
        Assertions.assertFalse(descriptor.contains("${"), "the version placeholder was not expanded");
    }

    @Test
    void theUsePermissionIsDeclaredWithADescriptionAndATrueDefault() throws IOException {
        String descriptor = descriptor();
        Assertions.assertTrue(
                descriptor.matches("(?s).*\n  pocketshulker\\.use:\n    description: [^\n]+\n    default: true\n.*"),
                "pocketshulker.use must be declared with a description and default: true");
    }
}
