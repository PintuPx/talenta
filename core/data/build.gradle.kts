// Database, repositories, settings, backup, bill OCR and photos, sync and network guard. Depends on the domain, never on the UI or :app.
plugins {
    id("talenta.android.library")
    alias(libs.plugins.kotlin.serialization)
    id("talenta.hilt")
    alias(libs.plugins.room)
}

android {
    namespace = "com.homebudget.app.core.data"

    defaultConfig {
        // The app version the family member list records; the same values :app is built with.
        buildConfigField("int", "VERSION_CODE", providers.gradleProperty("APP_VERSION_CODE").get())
        buildConfigField("String", "VERSION_NAME", "\"${providers.gradleProperty("APP_VERSION_NAME").get()}\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        buildConfig = true
    }

    sourceSets.getByName("test").kotlin.directories.add("src/sharedTest/java")

    testOptions {
        targetSdk = 36
        unitTests {
            isIncludeAndroidResources = true
            // Full stack traces of failed tests in the build log, so a CI failure shows its cause.
            all {
                it.testLogging {
                    events("failed")
                    exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                }
            }
        }
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:domain"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    // On-device bill text recognition. Bundled model: works offline, nothing is downloaded.
    implementation(libs.mlkit.text.recognition)
    implementation(libs.androidx.exifinterface)
    implementation(libs.play.services.auth)
    implementation(libs.kotlinx.coroutines.play.services)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.robolectric)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.room.testing)
}
