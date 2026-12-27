import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import net.fabricmc.loom.api.LoomGradleExtensionAPI
import net.fabricmc.loom.task.prod.ClientProductionRunTask
import org.gradle.process.ExecSpec

plugins {
    id("net.fabricmc.fabric-loom") version "1.20.2" apply false
    id("net.fabricmc.fabric-loom-remap") version "1.20.2" apply false
}

abstract class MarkerClientTask @Inject constructor() : ClientProductionRunTask() {

    @get:Input
    abstract val home: Property<String>

    override fun configureProgramArgs(exec: ExecSpec) {
        super.configureProgramArgs(exec)
        exec.environment("VITAMINMCP_HOME", home.get())
    }
}

val sharedSource = layout.projectDirectory.dir("shared/src")
val groupsDirectory = layout.projectDirectory.dir("groups")
val contractSource = layout.projectDirectory.dir("../../contract/src")
val contractPackage = "moe/vitamin/minecraft/mcp/contract"
val markerSpec = layout.projectDirectory.file("../test-pack/marker-spec.json").asFile
val versionRules = layout.projectDirectory.file("../../build-logic/src/main/kotlin/vitaminmcp.java-conventions.gradle.kts")
val releaseVersion = Regex("^version = \"(.+)\"", RegexOption.MULTILINE)
    .find(providers.fileContents(versionRules).asText.get())?.groupValues?.get(1)
    ?: throw GradleException("${versionRules.asFile} names no version")

val checkOverlays = tasks.register("checkOverlays") {
    group = "verification"
    description = "Fails when one file has equal copies in shared, a group or a version."
    val root = layout.projectDirectory.asFile
    val layers = files(sharedSource) + files(listOf("groups", "versions").flatMap { folder ->
        root.resolve(folder).listFiles().orEmpty().map { it.resolve("src") }.filter { it.isDirectory }
    })
    inputs.files(layers).withPathSensitivity(PathSensitivity.RELATIVE)
    doLast {
        val copies = layers.files.sorted()
            .flatMap { layer -> layer.walk().filter { it.isFile }.map { it.relativeTo(layer).invariantSeparatorsPath to it } }
            .groupBy({ it.first }, { it.second })
            .values.flatMap { files -> files.groupBy { it.readText().replace("\r\n", "\n") }.values }
            .filter { it.size > 1 }
        if (copies.isNotEmpty()) {
            throw GradleException("Equal copies of one file; keep it once, in a folder under groups:\n"
                + copies.joinToString("\n") { files -> files.joinToString(" = ") { it.relativeTo(root).invariantSeparatorsPath } })
        }
    }
}

subprojects {
    val minecraftVersion = name
    val javaRelease = property("client.java").toString().toInt()
    val obfuscated = property("client.obfuscated").toString().toBoolean()
    val loaderVersion = property("fabric.loader.version").toString()

    apply(plugin = if (obfuscated) "net.fabricmc.fabric-loom-remap" else "net.fabricmc.fabric-loom")

    group = "moe.vitamin.minecraft.mcp"
    version = releaseVersion

    extensions.configure<BasePluginExtension> {
        archivesName = "vitaminmcp-client-mod-$minecraftVersion"
    }

    tasks.withType<AbstractArchiveTask>().configureEach {
        archiveVersion = ""
    }

    extensions.configure<JavaPluginExtension> {
        toolchain.languageVersion = JavaLanguageVersion.of(javaRelease)
    }

    dependencies {
        "minecraft"("com.mojang:minecraft:$minecraftVersion")
        if (obfuscated) {
            "mappings"(project.extensions.getByType<LoomGradleExtensionAPI>().officialMojangMappings())
        }
        val loaderScope = if (obfuscated) "modImplementation" else "implementation"
        loaderScope("net.fabricmc:fabric-loader:$loaderVersion")

        "testImplementation"("net.fabricmc:fabric-loader-junit:$loaderVersion")
        "testImplementation"(platform("org.junit:junit-bom:5.11.4"))
        "testImplementation"("org.junit.jupiter:junit-jupiter")
        "testRuntimeOnly"("org.junit.platform:junit-platform-launcher")
    }

    val groups = findProperty("client.groups")?.toString().orEmpty()
        .split(",").map { it.trim() }.filter { it.isNotEmpty() }
        .map { group ->
            groupsDirectory.dir("$group/src").asFile.also {
                if (!it.isDirectory) {
                    throw GradleException("versions/$minecraftVersion names the group $group, and groups/$group/src is not there")
                }
            }
        }
    val layers = listOf(sharedSource.asFile) + groups + file("src")

    fun overlay(sources: SourceDirectorySet, kind: String) {
        val roots = layers.map { it.resolve(kind) }
        sources.setSrcDirs(roots)
        sources.exclude { element ->
            val last = roots.lastOrNull { it.resolve(element.path).isFile }
            last != null && !element.isDirectory && !element.file.startsWith(last)
        }
    }

    extensions.configure<SourceSetContainer> {
        named("main") {
            overlay(java, "main/java")
            val contractRoot = contractSource.dir("main/java").asFile
            java.srcDir(contractRoot)
            java.exclude { element ->
                !element.isDirectory
                    && element.file.startsWith(contractRoot)
                    && !element.path.startsWith("$contractPackage/client/")
                    && element.path != "$contractPackage/LocalHandshake.java"
            }
            overlay(resources, "main/resources")
        }
        named("test") {
            overlay(java, "test/java")
        }
    }

    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.release = javaRelease
        options.compilerArgs.addAll(listOf("-Xlint:all", "-parameters"))
    }

    tasks.named<ProcessResources>("processResources") {
        val values = mapOf(
            "version" to project.version.toString(),
            "minecraft" to minecraftVersion,
            "java" to javaRelease.toString(),
            "loader" to loaderVersion,
            "mixins" to JsonOutput.toJson(layers.flatMap { layer ->
                layer.resolve("main/resources").list().orEmpty().filter { it.endsWith(".mixins.json") }
            }.distinct().sorted()),
        )
        inputs.properties(values)
        filesMatching(listOf("fabric.mod.json", "vitaminmcp-client*.mixins.json")) { expand(values) }
    }

    tasks.withType<Test>().configureEach {
        dependsOn(checkOverlays)
        useJUnitPlatform()
        val fixtures = contractSource.dir("test/resources/client-wire")
        inputs.dir(fixtures).withPathSensitivity(PathSensitivity.RELATIVE)
        systemProperty("client.wire.fixtures", fixtures.asFile.path)
        systemProperty("client.minecraft.version", minecraftVersion)
        workingDir = temporaryDir
        environment("VITAMINMCP_HOME", temporaryDir.resolve("home").path)
        systemProperty("user.home", temporaryDir.resolve("user").path)
    }

    fun marker(name: String): Provider<String> =
        providers.gradleProperty("marker.$name").orElse(providers.systemProperty("marker.$name"))

    val runDirectory = layout.projectDirectory.dir(marker("run").orElse("run").map { name ->
        if (!name.matches(Regex("[A-Za-z0-9_][A-Za-z0-9_-]*")) || name in setOf("src", "build")) {
            throw GradleException("-Pmarker.run=$name is not a run directory name; use letters, digits, - and _")
        }
        name
    })

    val prepareMarkerClient = tasks.register("prepareMarkerClient") {
        group = "marker"
        description = "Writes options.txt and the mod config, and copies the marker pack into the run directory."
        doLast {
            val missing = listOf("server", "home").filter { marker(it).orNull.isNullOrBlank() }
            if (missing.isNotEmpty()) {
                throw GradleException("markerClient needs ${missing.joinToString { "-Pmarker.$it=..." }}")
            }
            val spec = JsonSlurper().parse(markerSpec) as Map<*, *>
            val packName = (spec["pack"] as Map<*, *>)["file"].toString()
            val options = (spec["clientOptions"] as Map<*, *>)["values"] as Map<*, *>
            val pack = marker("pack").orNull?.ifBlank { null }
            val packs = JsonOutput.toJson(listOf("vanilla") + if (pack == null) listOf() else listOf("file/$packName"))

            val run = runDirectory.get().asFile
            run.resolve("resourcepacks").mkdirs()
            if (pack != null) {
                rootProject.file(pack).copyTo(run.resolve("resourcepacks/$packName"), overwrite = true)
            }
            val config = run.resolve("config/vitaminmcp-client.properties")
            config.parentFile.mkdirs()
            config.delete()
            marker("allowed").orNull?.let { config.writeText("allowed-servers=$it\n") }
            run.resolve("options.txt").writeText(
                options.entries.joinToString("\n", postfix = "\n") { "${it.key}:${it.value}" }
                    + "resourcePacks:$packs\n"
            )
        }
    }

    val markerClient = tasks.register<MarkerClientTask>("markerClient") {
        group = "marker"
        description = "Starts a client that joins marker.server with the harness open and runs until it is told to quit."
        dependsOn(prepareMarkerClient)
        runDir = runDirectory
        useXVFB = false
        jvmArgs.add("-Xmx2G")
        jvmArgs.add("-Dvitaminmcp.client.harness=true")
        home = marker("home").map { rootProject.file(it).absolutePath }
        programArgs.addAll(marker("username").orElse(provider {
            val spec = JsonSlurper().parse(markerSpec) as Map<*, *>
            (spec["server"] as Map<*, *>)["username"].toString()
        }).map { listOf("--username", it) })
        programArgs.addAll(marker("server").map { listOf("--quickPlayMultiplayer", it) })
    }

    tasks.register("downloadMarkerClient") {
        group = "marker"
        description = "Fetches and builds everything markerClient runs, without starting it."
        dependsOn("downloadAssets")
        mustRunAfter(rootProject.subprojects.map { "${it.path}:downloadAssets" })
        val needed = files(provider { markerClient.get().inputs.files })
        inputs.files(needed)
        doLast { logger.lifecycle("${needed.files.size} files ready") }
    }
}
