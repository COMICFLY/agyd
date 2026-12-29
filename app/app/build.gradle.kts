plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "io.github.comicfly.agyd"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        val ciVersionName = System.getenv("AGYD_VERSION_NAME")
            ?.trim()
            ?.removePrefix("v")
            ?.removePrefix("V")
            ?.takeIf { it.isNotEmpty() }
        applicationId = "io.github.comicfly.agyd"
        minSdk = 31
        targetSdk = 36
        versionCode = 10101
        versionName = ciVersionName ?: "1.1.0-debug.2"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        create("release") {
            val storeFilePath = System.getenv("AGYD_SIGNING_STORE_FILE")
            if (!storeFilePath.isNullOrBlank()) {
                storeFile = file(storeFilePath)
                storePassword = System.getenv("AGYD_SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("AGYD_SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("AGYD_SIGNING_KEY_PASSWORD")
            }
        }
        create("coexist") {
            val debugStorePath = System.getenv("AGYD_DEBUG_SIGNING_STORE_FILE")
            if (!debugStorePath.isNullOrBlank()) {
                storeFile = file(debugStorePath)
                storePassword = System.getenv("AGYD_DEBUG_SIGNING_STORE_PASSWORD") ?: "android"
                keyAlias = System.getenv("AGYD_DEBUG_SIGNING_KEY_ALIAS") ?: "androiddebugkey"
                keyPassword = System.getenv("AGYD_DEBUG_SIGNING_KEY_PASSWORD") ?: "android"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            val hasSigning = !System.getenv("AGYD_SIGNING_STORE_FILE").isNullOrBlank()
            if (hasSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        create("coexist") {
            initWith(getByName("release"))
            applicationIdSuffix = ".debug"
            matchingFallbacks += listOf("release")
            val hasCustomDebugSigning = !System.getenv("AGYD_DEBUG_SIGNING_STORE_FILE").isNullOrBlank()
            signingConfig = if (hasCustomDebugSigning) {
                signingConfigs.getByName("coexist")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        debug {
            applicationIdSuffix = ".debug"
            if (System.getenv("AGYD_VERSION_NAME").isNullOrBlank()) {
                versionNameSuffix = "-debug"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    kotlin {
        jvmToolchain(21)
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.browser)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.miuix.ui)
    implementation(libs.miuix.glass)
    implementation(libs.miuix.blur)
    implementation(libs.miuix.preference)
    implementation(libs.miuix.icons.symbol)
    implementation(libs.miuix.nav)
    implementation(libs.liquid.glass.backdrop)

    implementation(libs.libsu.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
