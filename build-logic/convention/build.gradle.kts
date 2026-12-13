plugins {
    `kotlin-dsl`
}

dependencies {
    // Compile-only: the main build puts the real plugins on the classpath (root build.gradle.kts).
    compileOnly(libs.android.gradle.api)
    compileOnly(libs.kotlin.gradle.plugin)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencyLocking {
    lockAllConfigurations()
}

gradlePlugin {
    plugins {
        register("androidApplication") {
            id = "talenta.android.application"
            implementationClass = "AndroidApplicationConventionPlugin"
        }
        register("androidLibrary") {
            id = "talenta.android.library"
            implementationClass = "AndroidLibraryConventionPlugin"
        }
        register("kotlinLibrary") {
            id = "talenta.kotlin.library"
            implementationClass = "KotlinLibraryConventionPlugin"
        }
        register("compose") {
            id = "talenta.compose"
            implementationClass = "ComposeConventionPlugin"
        }
        register("hilt") {
            id = "talenta.hilt"
            implementationClass = "HiltConventionPlugin"
        }
    }
}
