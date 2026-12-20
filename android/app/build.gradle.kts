import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val appVersionName: String = Properties()
    .apply { rootProject.file("version.properties").inputStream().use(::load) }
    .getProperty("versionName").trim()
val appVersionCode: Int = appVersionName.split(".").map(String::toInt).let { parts ->
    require(parts.size == 3 && parts[1] < 100 && parts[2] < 100) { "versionName must be major.minor.patch with minor and patch below 100" }
    parts[0] * 10_000 + parts[1] * 100 + parts[2]
}

val localProps = rootProject.file("local.properties").takeIf { it.exists() }
    ?.let { file -> Properties().apply { file.inputStream().use(::load) } }

val localApiUrl: String? = providers.gradleProperty("ysocial.apiUrl").orNull ?: localProps?.getProperty("ysocial.apiUrl")
val updateManifestUrl: String = localProps?.getProperty("ysocial.updateManifestUrl")
    ?: "https://github.com/ysocialoss/platform/releases/download/android-latest/latest.json"
val stagingApiUrl = "https://ysocial.cns-preview.de"

android {
    namespace = "cc.ysocial.android"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "cc.ysocial.android"
        // ../shared needs 24.
        minSdk = 24
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Release signing from android/keystore.properties (gitignored). Without it, release is unsigned.
    val keystoreProps = rootProject.file("keystore.properties").takeIf { it.exists() }
        ?.let { file -> Properties().apply { file.inputStream().use(::load) } }

    signingConfigs {
        create("release") {
            keystoreProps?.let {
                storeFile = file(it.getProperty("storeFile"))
                storePassword = it.getProperty("storePassword").orEmpty()
                keyAlias = it.getProperty("keyAlias")
                keyPassword = it.getProperty("keyPassword").orEmpty()
            }
        }
    }

    buildTypes {
        debug {
            // Same key as release when there is one, so a debug build installs over the release
            // build on a phone (and the other way round) without uninstalling it first.
            if (keystoreProps != null) signingConfig = signingConfigs.getByName("release")
        }
        release {
            if (keystoreProps != null) signingConfig = signingConfigs.getByName("release")
            optimization {
                enable = true
                // Not kotlin.** or kotlinx.**: making them package-private breaks Ktor at startup
                // (IllegalAccessError on kotlin.text.p in release).
                packageScope = setOf("androidx.**")
            }
        }
        create("dev") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            isDebuggable = false
            isProfileable = true
            signingConfig = if (keystoreProps != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
            optimization {
                enable = true
                packageScope = setOf("androidx.**")
            }
        }
    }
    flavorDimensions += "env"
    productFlavors {
        create("prod") {
            dimension = "env"
            isDefault = true
        }
        create("staging") {
            dimension = "env"
            applicationIdSuffix = ".staging"
            versionNameSuffix = "-staging"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

androidComponents {
    onVariants { variant ->
        val staging = variant.flavorName == "staging"
        val apiUrl = when {
            staging -> localApiUrl ?: stagingApiUrl
            variant.buildType == "release" -> "https://ysocial.cc"
            else -> localApiUrl ?: "https://ysocial.cc"
        }
        val manifestUrl = when {
            staging -> ""
            variant.buildType == "release" -> updateManifestUrl
            variant.buildType == "debug" -> localProps?.getProperty("ysocial.debugUpdateManifestUrl").orEmpty()
            else -> ""
        }
        variant.buildConfigFields?.put("API_URL", com.android.build.api.variant.BuildConfigField("String", "\"$apiUrl\"", null))
        variant.buildConfigFields?.put("UPDATE_MANIFEST_URL", com.android.build.api.variant.BuildConfigField("String", "\"$manifestUrl\"", null))
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.process)
    // Avatars. AVIF uploads decode on Android 12+; older versions show the default avatar.
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.coil.gif)
    implementation(libs.coil.svg)
    implementation(libs.telephoto.zoomable.image.coil3)
    implementation(libs.icons.lucide)
    implementation(libs.haze)
    implementation(libs.haze.blur)
    implementation(libs.ysocial.shared)
    implementation(libs.ktor.client.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.browser)
    // Tink's Android build instead: the other brings a second protobuf, which clashes with LiveKit's.
    implementation(libs.unifiedpush.connector) { exclude(group = "com.google.crypto.tink", module = "tink") }
    implementation(libs.tink.android)
    implementation(libs.unifiedpush.fcm)
    implementation(libs.livekit.android)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
