import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure

/** For the Android library modules of the module plan, with locked dependencies. */
class AndroidLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("com.android.library")
        extensions.configure<LibraryExtension> { androidDefaults() }
        dependencyLocking.lockAllConfigurations()
        // Minimum versions of build-tool libraries that the Android lint tool pulls in; the same list as in
        // app/build.gradle.kts (lint also runs on each library when the app is linted).
        val minimumVersions = mapOf(
            "org.bouncycastle:bcprov-jdk18on" to "1.86",
            "org.bouncycastle:bcpkix-jdk18on" to "1.86",
            "com.google.guava:guava" to "33.7.2-jre",
            "org.apache.commons:commons-lang3" to "3.18.0",
            "org.apache.httpcomponents:httpclient" to "4.5.14",
        )
        configurations.matching { it.name == "androidLintTool" }.configureEach {
            minimumVersions.forEach { (module, version) ->
                dependencyConstraints.add(target.dependencies.constraints.create("$module:$version"))
            }
        }
    }
}
