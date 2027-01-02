plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The signing key is never in the repository. GitHub Actions passes it in from its secrets.
val keystorePath: String? = System.getenv("RAAH_KEYSTORE_FILE")
val keystorePassword: String? = System.getenv("RAAH_KEYSTORE_PASSWORD")
val canSign = !keystorePath.isNullOrEmpty() && !keystorePassword.isNullOrEmpty()
val buildNumber = System.getenv("RAAH_BUILD_NUMBER")?.toIntOrNull() ?: 1

android {
    namespace = "app.raah.home"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.raah.home"
        minSdk = 26
        targetSdk = 30
        versionCode = buildNumber
        versionName = "0.2.$buildNumber"
    }

    signingConfigs {
        if (canSign) {
            create("raah") {
                storeFile = file(keystorePath!!)
                storePassword = keystorePassword
                keyAlias = "raah"
                keyPassword = keystorePassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (canSign) signingConfig = signingConfigs.getByName("raah")
        }
    }

    // The map is read straight out of the APK, which works only if it is stored there uncompressed.
    androidResources { noCompress += listOf("map", "pcm") }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions.unitTests.isIncludeAndroidResources = true
    // Robolectric downloads its Android by itself. The reason for this address is in settings.gradle.kts.
    testOptions.unitTests.all { it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2/") }

    lint {
        // targetSdk 30 is deliberate: Raah is for one head unit, not for the Play Store.
        disable += setOf("ExpiredTargetSdkVersion", "OldTargetApi")
        textReport = true
        abortOnError = true
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

// No app libraries at all: only the Android system and the Kotlin standard library.
// Robolectric is used only on the build computer, to draw and check the real screens without a device.
dependencies {
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation("junit:junit:4.13.2")
}
