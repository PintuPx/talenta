import java.util.Properties

plugins {
    id("talenta.android.application")
    id("talenta.compose")
    alias(libs.plugins.kotlin.serialization)
    id("talenta.hilt")
}

// Release signing is read from <project>/keystore.properties, which is git-ignored.
// See README.md -> "Release signing". Without it, release builds are produced unsigned.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.homebudget.app"
    defaultConfig {
        applicationId = providers.gradleProperty("APP_ID").get()
        // Google Play requires API 36+ for new apps and updates since 31 Aug 2026.
        targetSdk = 36
        versionCode = providers.gradleProperty("APP_VERSION_CODE").get().toInt()
        versionName = providers.gradleProperty("APP_VERSION_NAME").get()
        resValue("string", "app_name", providers.gradleProperty("APP_NAME").get())
        val issuesUrl = providers.gradleProperty("ISSUES_URL").getOrElse("").trim()
        require(issuesUrl.isEmpty() || issuesUrl.startsWith("https://")) { "ISSUES_URL must be an https URL" }
        buildConfigField("String", "ISSUES_URL", "\"$issuesUrl\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (keystoreProps.containsKey("storeFile")) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }

    // Test helpers shared with :core:data, where the repositories and their tests live.
    sourceSets.getByName("test").kotlin.directories.add("../core/data/src/sharedTest/java")

    buildFeatures {
        resValues = true
        buildConfig = true
    }

    testOptions {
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

// Tests moved with their code to the :core modules; the app's test command still runs them.
tasks.matching { it.name == "testDebugUnitTest" }.configureEach {
    dependsOn(":core:domain:test", ":core:data:testDebugUnitTest", ":core:ui:testDebugUnitTest")
}
tasks.matching { it.name == "connectedDebugAndroidTest" }.configureEach {
    dependsOn(":core:data:connectedDebugAndroidTest")
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:domain"))
    implementation(project(":core:ui"))
    implementation(project(":core:data"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.reorderable)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    implementation(libs.androidx.hilt.viewmodel.compose)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.androidx.biometric)

    // JVM tests (run on this machine, including Robolectric-based Room and Compose tests)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)

    // Instrumented tests (require an emulator or device)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
}

dependencyLocking {
    lockAllConfigurations()
}

// Minimum versions of build-tool libraries that the Android lint tool pulls in. Keep in step with
// the same list in the root build.gradle.kts; remove an entry once lint itself resolves that
// version or newer.
val lintToolMinimumVersions = mapOf(
    "org.bouncycastle:bcprov-jdk18on" to "1.86",
    "org.bouncycastle:bcpkix-jdk18on" to "1.86",
    "com.google.guava:guava" to "33.7.2-jre",
    "org.apache.commons:commons-lang3" to "3.18.0",
    "org.apache.httpcomponents:httpclient" to "4.5.14",
)
configurations.matching { it.name == "androidLintTool" }.configureEach {
    lintToolMinimumVersions.forEach { (module, version) ->
        dependencyConstraints.add(project.dependencies.constraints.create("$module:$version"))
    }
}
