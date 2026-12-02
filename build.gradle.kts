import groovy.json.JsonSlurper
import java.net.URI
import java.security.MessageDigest
import me.drownek.plugwright.local.LocalMode

plugins {
    id("pocketshulker-conventions")
    alias(libs.plugins.run.paper)
    alias(libs.plugins.plugwright)
}

// A test-only companion plugin for the live-server tests: counts items, inspects boxes, forces
// situations. Built into its own jar and staged onto the test server. Never shipped.
val e2ePlugin: SourceSet = sourceSets.create("e2ePlugin")

// Mockito instruments classes through an agent. Attaching it at runtime is deprecated and
// prints a JVM warning on every run, so it is passed to the test JVM up front instead.
val mockitoAgent: Configuration = configurations.create("mockitoAgent")

dependencies {
    mockitoAgent(libs.mockito.core) {
        isTransitive = false
    }
    compileOnly(libs.paper.api)
    // compileOnly is not on the test runtime classpath; a test touching Bukkit types fails at
    // discovery without this.
    testCompileOnly(libs.paper.api)
    testRuntimeOnly(libs.paper.api)
    // Only for Bukkit interfaces too large to fake by hand, such as Inventory.
    testImplementation(libs.mockito.core)

    "e2ePluginCompileOnly"(libs.paper.api)
    "e2ePluginCompileOnly"(libs.annotations)
}

val pluginJarName = "PocketShulker-${project.version}.jar"

tasks {
    jar {
        archiveFileName.set(pluginJarName)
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

    test {
        jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-javaagent:${mockitoAgent.asPath}") })
        // Mockito's inline mock maker appends to the bootstrap classpath, which makes the JVM
        // warn that class-data sharing is limited. Sharing only speeds up startup; turning it off
        // for the test JVM keeps the output clean.
        jvmArgs("-Xshare:off")
    }
}

val e2ePluginJar = tasks.register<Jar>("e2ePluginJar") {
    from(e2ePlugin.output)
    archiveFileName.set("PocketShulkerTest.jar")
    destinationDirectory.set(layout.buildDirectory.dir("e2e"))
}

/*
 * Live-server tests: a real Paper 26.3 server with the plugin installed, driven by bots.
 *
 *     TEST_TIMEOUT=90000 ./gradlew plugwrightTestLocal                      every spec
 *     TEST_TIMEOUT=90000 ./gradlew plugwrightTestLocal -PtestFiles=basics   one file
 *     ./gradlew plugwrightRunServerLocal                                    the server alone
 *     ./gradlew plugwrightCleanLocal                                        wipe its data
 *
 * Never wired into test, check or build: it downloads a server and takes minutes.
 *
 * The bots speak 26.1, the newest protocol the bot library knows; ViaVersion and ViaBackwards on
 * the server translate. The arrangement, and the two fixes below, come from Families.
 */
plugwright {
    testsDir.set(file("src/test/e2e"))

    environments {
        create("local", LocalMode) {
            minecraftVersion.set(libs.versions.minecraft.get())
            // Records agreement to the Minecraft EULA (https://aka.ms/MinecraftEULA).
            acceptEula.set(true)

            // Not the defaults, nor Families' 25765/25775: another project's test server may be
            // running on this machine, and two servers on one port fail like test failures do.
            port.set(25865)
            rconPort.set(25875)

            // The plugin under test and the companion are staged below, as built.
            useExternalPluginsOnly.set(true)

            downloadPlugins {
                val via = libs.versions.viaversion.get()
                val viaBackwards = libs.versions.viabackwards.get()
                url("https://hangarcdn.papermc.io/plugins/ViaVersion/ViaVersion/versions/$via/PAPER/ViaVersion-$via.jar")
                url("https://hangarcdn.papermc.io/plugins/ViaVersion/ViaBackwards/versions/$viaBackwards/PAPER/ViaBackwards-$viaBackwards.jar")
            }

            writeFiles {
                file("plugins/PocketShulker.jar", layout.buildDirectory.file("libs/$pluginJarName").get().asFile)
                file("plugins/PocketShulkerTest.jar", layout.buildDirectory.file("e2e/PocketShulkerTest.jar").get().asFile)
            }

            plugins {
                local("bots-26-1")
            }
        }
    }
}

// Plugwright registers its tasks late, so match by name instead of tasks.named(...).
tasks.matching { it.name == "plugwrightProvisionLocal" }.configureEach {
    dependsOn(tasks.jar, e2ePluginJar)
}

/*
 * Crash and stop tests: a crash (`pst halt`) or a real `stop` with a box open, then a restart.
 * Plugwright cannot restart its server inside a run, so a script drives the same staged server
 * directory instead. Run it after plugwrightTestLocal has run at least once, which writes the
 * server's configuration and world.
 *
 *     ./gradlew crashTest
 *
 * Like the live tests, never wired into build.
 */
tasks.register<Exec>("crashTest") {
    group = "verification"
    description = "Crashes and stops the live test server with a box open, and checks the restart."
    dependsOn("plugwrightProvisionLocal", "plugwrightCompileTests")
    workingDir = file("src/test/e2e")
    commandLine("node", "crash/crash-test.mjs")
    val launcher = javaToolchains.launcherFor {
        languageVersion.set(JavaLanguageVersion.of(libs.versions.java.get().toInt()))
    }
    doFirst {
        environment("JAVA", launcher.get().executablePath.asFile.absolutePath)
        check(file("src/test/e2e/generated/local/run/server.properties").exists()) {
            "Run ./gradlew plugwrightTestLocal once first: it writes the test server's configuration."
        }
    }
}

// Two things plugwright 3.0.0 gets wrong for this server, put right before every start.
tasks.matching { it.name == "plugwrightTestLocal" || it.name == "plugwrightRunServerLocal" || it.name == "crashTest" }.configureEach {
    val runDir = layout.projectDirectory.dir("src/test/e2e/generated/local/run")
    val minecraft = libs.versions.minecraft.get()
    val paperBuild = libs.versions.plugwright.paper.build.get()
    val paperSha256 = libs.versions.plugwright.paper.sha256.get()

    doFirst {
        // 1. It downloads the oldest build of a version, an alpha for 26.3. The build named in
        //    the catalog replaces it, checked against its sha256. The build number is kept
        //    beside the jar so the download happens once per build.
        val marker = runDir.file(".paper-build").asFile
        if (!marker.exists() || marker.readText() != paperBuild) {
            val build = JsonSlurper().parse(
                URI("https://fill.papermc.io/v3/projects/paper/versions/$minecraft/builds/$paperBuild").toURL()
            ) as Map<*, *>
            val download = ((build["downloads"] as Map<*, *>)["server:default"] as Map<*, *>)["url"] as String
            logger.lifecycle("Replacing the test server with Paper $minecraft build $paperBuild")

            val fetched = temporaryDir.resolve("paper-$minecraft-$paperBuild.jar")
            URI(download).toURL().openStream().use { input ->
                fetched.outputStream().use { output -> input.copyTo(output) }
            }
            val sha256 = MessageDigest.getInstance("SHA-256").digest(fetched.readBytes())
                .joinToString("") { "%02x".format(it) }
            check(sha256 == paperSha256) {
                "Paper $minecraft build $paperBuild has sha256 $sha256, not the $paperSha256 in the version catalog."
            }
            fetched.copyTo(runDir.file("server.jar").asFile, overwrite = true)
            marker.writeText(paperBuild)
        }

        // 2. Paper 26.3 turns the whitelist on in the server.properties it writes, and the bots
        //    are strangers with new names every run. Plugwright has no setting for it. Also
        //    room for the scale test's 150 players; the default is twenty.
        val properties = runDir.file("server.properties").asFile
        if (properties.exists()) {
            val overrides = mapOf("white-list" to "false", "enforce-whitelist" to "false", "max-players" to "200")
            val kept = properties.readLines().filterNot { line -> overrides.keys.any { line.startsWith("$it=") } }
            properties.writeText((kept + overrides.map { (key, value) -> "$key=$value" }).joinToString("\n", postfix = "\n"))
        }
    }
}
