import com.android.build.api.dsl.CommonExtension
import org.gradle.api.JavaVersion

/** SDK levels and Java version shared by every Android module. */
internal fun CommonExtension.androidDefaults() {
    // Compose BOM 2026.11.01 requires compiling against Android API 37.1.
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    // API 26 (Android 8.0): native java.time, adaptive icons; covers the vast majority of active devices.
    defaultConfig.minSdk = 26
    compileOptions.sourceCompatibility = JavaVersion.VERSION_17
    compileOptions.targetCompatibility = JavaVersion.VERSION_17
}
