// Plain Kotlin, no Android: the logic shared in spirit with web/js/core.
plugins {
    id("org.jetbrains.kotlin.jvm")
}

kotlin { jvmToolchain(17) }

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

tasks.test {
    // the same JSON cases the web app's tests use
    systemProperty("vectors", rootProject.file("../shared/test-vectors").absolutePath)
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
