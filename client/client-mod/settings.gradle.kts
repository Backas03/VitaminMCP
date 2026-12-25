pluginManagement {
    repositories {
        maven("https://maven.fabricmc.net/") { name = "Fabric" }
        mavenCentral()
        gradlePluginPortal()
    }
}

rootProject.name = "vitaminmcp-client"

file("versions").listFiles { entry -> entry.resolve("gradle.properties").isFile }
    .orEmpty()
    .map { it.name }
    .sorted()
    .forEach { version ->
        include(version)
        project(":$version").projectDir = file("versions/$version")
    }
