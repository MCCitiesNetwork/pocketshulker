plugins {
    id("pocketshulker-conventions")
    alias(libs.plugins.run.paper)
}

dependencies {
    compileOnly(libs.paper.api)
    // compileOnly is not on the test runtime classpath; a test touching Bukkit types fails at
    // discovery without this.
    testCompileOnly(libs.paper.api)
    testRuntimeOnly(libs.paper.api)
    // Only for Bukkit interfaces too large to fake by hand, such as Inventory.
    testImplementation(libs.mockito.core)
}

tasks {
    jar {
        archiveFileName.set("PocketShulker-${project.version}.jar")
    }

    processResources {
        val projectVersion = version
        // Declared as an input so a version change re-expands the descriptor.
        inputs.property("version", projectVersion)
        filesMatching("paper-plugin.yml") {
            expand("version" to projectVersion)
        }
    }

    runServer {
        minecraftVersion(libs.versions.minecraft.get())
    }
}
