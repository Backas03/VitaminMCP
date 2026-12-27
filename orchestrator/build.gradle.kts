plugins {
    id("vitaminmcp.java-conventions")
    id("vitaminmcp.module-rules")
}

dependencies {
    api(project(":contract"))

    implementation("com.fasterxml.jackson.core:jackson-databind:2.17.2")
}

tasks.test {
    val systemTests = "vitaminmcp.systemTests"
    listOf(
        systemTests,
        "vitaminmcp.liveServer",
        "vitaminmcp.agentJar",
        "vitaminmcp.paperCache",
    ).forEach { key ->
        providers.systemProperty(key).orNull?.let { systemProperty(key, it) }
    }
    if (!providers.systemProperty("vitaminmcp.liveServer").isPresent) {
        environment.remove("VITAMINMCP_HOME")
    }
    if (providers.systemProperty(systemTests).isPresent) {
        val needed = listOfNotNull(
            "DetachedStartTest",
            "NetworkDriveTest".takeIf { System.getProperty("os.name").startsWith("Windows") },
        ).map { "moe.vitamin.minecraft.mcp.orchestrator.client.$it" }
        val ran = mutableSetOf<String>()
        val skipped = mutableSetOf<String>()
        outputs.upToDateWhen { false }
        outputs.doNotCacheIf("system tests have to run") { true }
        addTestListener(object : TestListener {
            override fun beforeSuite(suite: TestDescriptor) = Unit
            override fun afterSuite(suite: TestDescriptor, result: TestResult) = Unit
            override fun beforeTest(test: TestDescriptor) = Unit
            override fun afterTest(test: TestDescriptor, result: TestResult) {
                val seen = if (result.resultType == TestResult.ResultType.SKIPPED) skipped else ran
                seen += test.className.orEmpty()
            }
        })
        doLast {
            val left = needed.filter { it !in ran || it in skipped }
            if (!dryRun.get() && left.isNotEmpty()) {
                throw GradleException("$systemTests is set, but these did not run: ${left.joinToString()}")
            }
        }
    }
    testLogging { showStandardStreams = true }
}
