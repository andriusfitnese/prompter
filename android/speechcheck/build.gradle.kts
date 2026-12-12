// Runs the real Vosk recogniser (desktop build) on synthesised speech and checks
// that the voice follower tracks it. CI generates the audio with espeak-ng; without
// it (or the model) the test is skipped.
plugins {
    id("org.jetbrains.kotlin.jvm")
}

kotlin { jvmToolchain(17) }

dependencies {
    testImplementation(project(":core"))
    testImplementation("com.alphacephei:vosk:0.3.45")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

tasks.test {
    listOf("SPEECH_MODEL", "SPEECH_WAV_DIR").forEach { key ->
        System.getenv(key)?.let { environment(key, it) }
    }
    testLogging { events("passed", "failed", "skipped"); showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
