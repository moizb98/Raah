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
    namespace = "app.raah.probe"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.raah.probe"
        minSdk = 26
        targetSdk = 30
        versionCode = buildNumber
        versionName = "0.1.$buildNumber"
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

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { buildConfig = true }

    lint {
        // targetSdk 30 is deliberate: it matches the head unit, and Raah is not for the Play Store.
        disable += setOf("ExpiredTargetSdkVersion", "OldTargetApi")
        textReport = true
        abortOnError = true
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

// No app libraries at all: only the Android system and the Kotlin standard library.
dependencies {
    testImplementation("junit:junit:4.13.2")
}
