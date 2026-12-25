// The rules of the app (money, budgets, repeating entries, reports, bill parsing, backup format). Pure Kotlin: no Android.
plugins {
    id("talenta.kotlin.library")
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    implementation(project(":core:model"))
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)
}

// Full stack traces of failed tests in the build log, so a CI failure shows its cause.
tasks.withType<Test>().configureEach {
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
