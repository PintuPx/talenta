buildscript {
    configurations.classpath {
        resolutionStrategy.activateDependencyLocking()
        // Minimum versions of build-tool libraries that the Android Gradle Plugin pulls in.
        // Keep in step with the same list in app/build.gradle.kts; remove an entry once the
        // plugin itself resolves that version or newer.
        val minimumVersions = mapOf(
            "org.bouncycastle:bcprov-jdk18on" to "1.86",
            "org.bouncycastle:bcpkix-jdk18on" to "1.86",
            "com.google.guava:guava" to "33.7.2-jre",
            "org.bitbucket.b_c:jose4j" to "0.9.6",
            "org.jdom:jdom2" to "2.0.6.1",
            "org.apache.commons:commons-lang3" to "3.18.0",
            "org.apache.httpcomponents:httpclient" to "4.5.14",
        )
        minimumVersions.forEach { (module, version) ->
            dependencyConstraints.add(project.dependencies.constraints.create("$module:$version"))
        }
    }
}

// Top-level build file. Plugins are declared here (not applied) so every module resolves the same versions.
// AGP 9 provides built-in Kotlin support, so org.jetbrains.kotlin.android is intentionally NOT used.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.room) apply false
}
