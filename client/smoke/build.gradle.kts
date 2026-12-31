plugins {
    java
}

repositories {
    mavenCentral()
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

dependencies {
    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release = 21
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Werror"))
}

val testPack = layout.projectDirectory.dir("../test-pack")
val specFile = testPack.file("marker-spec.json").asFile
val formatsFile = testPack.file("pack-formats.json").asFile
val fixtures = layout.projectDirectory.dir("../../contract/src/test/resources/client-wire").asFile
val brokenPacks = testPack.dir("broken").asFile
val menuFile = layout.projectDirectory.file("../test-plugin/src/main/resources/menu.json").asFile
val packFile = testPack.file("build/vitaminmcp-marker.zip").asFile

fun forwarded(name: String): String? =
    providers.gradleProperty(name).orElse(providers.systemProperty(name)).orNull

tasks.test {
    useJUnitPlatform()
    maxParallelForks = forwarded("test.forks")?.toInt() ?: 2
    systemProperty("smoke.spec", specFile.absolutePath)
    systemProperty("smoke.formats", formatsFile.absolutePath)
    systemProperty("smoke.fixtures", fixtures.absolutePath)
    systemProperty("smoke.broken", brokenPacks.absolutePath)
    systemProperty("smoke.menu", menuFile.absolutePath)
    inputs.files(specFile, formatsFile, menuFile)
    inputs.dir(fixtures)
    inputs.dir(brokenPacks)
    testLogging {
        events("failed", "skipped")
    }
}

val pack by tasks.registering(JavaExec::class) {
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "moe.vitamin.minecraft.mcp.smoke.PackMain"
    args(specFile.absolutePath, formatsFile.absolutePath, packFile.absolutePath)
}

tasks.register<JavaExec>("judge") {
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "moe.vitamin.minecraft.mcp.smoke.JudgeMain"
    args(specFile.absolutePath)
    forwarded("dir")?.let { args(rootDir.resolve(it).absolutePath) }
}

fun smokeProperties(): Map<String, String> = buildMap {
    put("smoke.spec", specFile.absolutePath)
    put("smoke.broken", brokenPacks.absolutePath)
    put("smoke.menu", menuFile.absolutePath)
    put("marker.pack", packFile.absolutePath)
    listOf(
        "mc", "shots", "checks", "commands", "eula",
        "marker.server", "marker.out", "marker.pack",
        "server.jar", "server.dir", "server.java", "client.dir", "client.java.home",
        "mcp.jar", "agent.jar", "velocity.jar", "bungee.jar", "test.plugin.jar",
        "launcher", "mod.jars", "runner.script", "npm.package", "windows.medium",
        "ffmpeg"
    ).forEach { name -> forwarded(name)?.let { put(name, it) } }
}

val smokeMain = "moe.vitamin.minecraft.mcp.smoke.SmokeMain"

tasks.register<JavaExec>("smoke") {
    dependsOn(pack)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = smokeMain
    systemProperties(smokeProperties())
}

tasks.register("smokeArguments") {
    dependsOn(pack)
    val classpath = sourceSets.main.get().runtimeClasspath
    val properties = smokeProperties()
    val target = forwarded("arguments.file")
    doLast {
        fun quoted(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        val lines = listOf("-cp", quoted(classpath.asPath)) +
            properties.map { (name, value) -> quoted("-D$name=$value") } + smokeMain
        File(target ?: error("-Parguments.file names no file")).writeText(lines.joinToString("\n", postfix = "\n"))
    }
}
