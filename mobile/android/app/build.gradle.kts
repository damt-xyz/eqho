plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val eqhoVersionCode = 48
val eqhoVersionName = "0.2.2"

// Goes up with every test build and starts at 1 again with every new version name. Only debug builds
// show it, as 0.2.2.10.
val eqhoInternalBuild = 20

base {
    archivesName.set("eqho-android-v$eqhoVersionName")
}

android {
    namespace = "xyz.damt.eqho"
    compileSdk = 36

    defaultConfig {
        applicationId = "xyz.damt.eqho"
        minSdk = 29
        targetSdk = 36
        versionCode = eqhoVersionCode
        versionName = eqhoVersionName

        buildConfigField("String", "PRIVACY_URL", "\"https://eqho.damt.xyz/privacy/\"")
    }

    flavorDimensions += "distribution"

    productFlavors {
        create("play") {
            dimension = "distribution"
            val posthogKey = System.getenv("EQHO_POSTHOG_KEY")?.trim().orEmpty()
            val playEdition = System.getenv("EQHO_EDITION")?.trim().takeUnless { it.isNullOrEmpty() } ?: "play"
            fun esc(v: String): String = v.replace("\\", "\\\\").replace("\"", "\\\"")
            buildConfigField("boolean", "IS_FOSS", "false")
            // Only the multilingual ggml model can run on the GPU, and this edition does not offer it.
            buildConfigField("boolean", "HAS_GPU", "false")
            buildConfigField("String", "EDITION", "\"${esc(playEdition)}\"")
            buildConfigField("String", "POSTHOG_KEY", "\"${esc(posthogKey)}\"")
            buildConfigField("String", "ANALYTICS_HOST", "\"https://eu.i.posthog.com\"")
        }
        create("foss") {
            dimension = "distribution"
            buildConfigField("boolean", "IS_FOSS", "true")
            buildConfigField("boolean", "HAS_GPU", "true")
            buildConfigField("String", "EDITION", "\"foss\"")
            buildConfigField("String", "POSTHOG_KEY", "\"\"")
            // No address either: this edition has nowhere to send anything.
            buildConfigField("String", "ANALYTICS_HOST", "\"\"")
        }
    }

    signingConfigs {
        val keystorePath = System.getenv("EQHO_UPLOAD_KEYSTORE_PATH")?.trim().orEmpty()
        val storePass = System.getenv("EQHO_UPLOAD_STORE_PASSWORD").orEmpty()
        val alias = System.getenv("EQHO_UPLOAD_KEY_ALIAS")?.trim().orEmpty()
        val keyPass = System.getenv("EQHO_UPLOAD_KEY_PASSWORD").orEmpty()
        if (keystorePath.isNotEmpty() && storePass.isNotEmpty() && alias.isNotEmpty() && keyPass.isNotEmpty()) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = storePass
                keyAlias = alias
                keyPassword = keyPass
            }
        }
    }

    // eqho-android-v0.2.0.23-play-debug.apk, so test builds can be told apart.
    applicationVariants.all {
        if (buildType.name == "debug") {
            outputs.all {
                (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl).outputFileName =
                    "eqho-android-v$eqhoVersionName.$eqhoInternalBuild-$flavorName-debug.apk"
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = ".$eqhoInternalBuild-debug"
            ndk {
                abiFilters.addAll(listOf("arm64-v8a", "x86_64"))
            }
        }
        release {
            signingConfigs.findByName("release")?.let { signingConfig = it }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            ndk {
                abiFilters.add("arm64-v8a")
                debugSymbolLevel = "SYMBOL_TABLE"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }

    lint {
        abortOnError = true
        disable += setOf("GradleDependency", "AndroidGradlePluginVersion")
    }
}

androidComponents {
    // 31 MB that the Play edition cannot use (see HAS_GPU above).
    onVariants(selector().withFlavor("distribution" to "play")) { variant ->
        variant.packaging.jniLibs.excludes.add("**/libggml-vulkan.so")
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.savedstate.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.coroutines.android)
    "playImplementation"(libs.play.billing.ktx)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)

    implementation(libs.jna.aar) {
        artifact {
            type = "aar"
        }
    }

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    debugImplementation(libs.compose.ui.tooling)
}
