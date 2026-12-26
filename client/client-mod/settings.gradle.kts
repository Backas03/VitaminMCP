pluginManagement {
    repositories {
        maven("https://maven.fabricmc.net/") { name = "Fabric" }
        mavenCentral()
        gradlePluginPortal()
    }
}

rootProject.name = "vitaminmcp-client"

val versions = file("versions").listFiles { entry -> entry.resolve("gradle.properties").isFile }
    .orEmpty()
    .map { it.name }
    .sorted()

val chosen = providers.environmentVariable("CLIENT_VERSIONS").orNull.orEmpty()
    .split(",")
    .map { it.trim() }
    .filter { it.isNotEmpty() }

(chosen - versions.toSet()).let { unknown ->
    if (unknown.isNotEmpty()) {
        throw GradleException("CLIENT_VERSIONS names no version folder: ${unknown.joinToString()}")
    }
}

if (chosen.isNotEmpty()) {
    logger.lifecycle("CLIENT_VERSIONS leaves only ${chosen.joinToString()}")
}

versions
    .filter { chosen.isEmpty() || it in chosen }
    .forEach { version ->
        include(version)
        project(":$version").projectDir = file("versions/$version")
    }
