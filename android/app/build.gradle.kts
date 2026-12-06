import groovy.json.JsonSlurper
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The app follows the repo's release, rather than keeping a second version
// number that can drift from it.
val packageJson = JsonSlurper().parse(rootProject.file("../package.json")) as Map<*, *>
val beaconVersion = packageJson["version"] as String
val versionParts = beaconVersion.split(".").map { part ->
    part.takeWhile(Char::isDigit).toIntOrNull() ?: 0
}
val beaconVersionCode =
    versionParts.getOrElse(0) { 0 } * 10000 +
        versionParts.getOrElse(1) { 0 } * 100 +
        versionParts.getOrElse(2) { 0 }

// Set by the release workflow. A local debug build needs none of them.
val releaseKeystore = System.getenv("ANDROID_KEYSTORE_PATH")

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.ugurcana.beacon"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.ugurcana.beacon"
        minSdk = 26
        targetSdk = 35
        versionCode = beaconVersionCode
        versionName = beaconVersion
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (releaseKeystore != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    lint {
        abortOnError = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // 1.9.x is the newest Media3 line that still builds against SDK 35.
    val media3 = "1.9.4"
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-session:$media3")

    testImplementation("junit:junit:4.13.2")
    // Android's org.json is a stub in JVM unit tests; this supplies the real
    // implementation there. The app itself keeps using the platform's copy.
    testImplementation("org.json:json:20240303")
}
