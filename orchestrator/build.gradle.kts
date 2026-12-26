plugins {
    id("vitaminmcp.java-conventions")
    id("vitaminmcp.module-rules")
}

dependencies {
    api(project(":contract"))

    implementation("com.fasterxml.jackson.core:jackson-databind:2.17.2")
}

tasks.test {
    listOf(
        "vitaminmcp.liveServer",
        "vitaminmcp.agentJar",
        "vitaminmcp.paperCache",
    ).forEach { key ->
        providers.systemProperty(key).orNull?.let { systemProperty(key, it) }
    }
    if (!providers.systemProperty("vitaminmcp.liveServer").isPresent) {
        environment.remove("VITAMINMCP_HOME")
    }
    testLogging { showStandardStreams = true }
}
