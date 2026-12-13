plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

val envBuildDir = System.getenv("EQHO_ANDROID_BUILD_DIR")?.trim()
if (!envBuildDir.isNullOrEmpty()) {
    layout.buildDirectory.set(file("$envBuildDir/${project.name}"))
    subprojects {
        layout.buildDirectory.set(file("$envBuildDir/${project.name}"))
    }
}
