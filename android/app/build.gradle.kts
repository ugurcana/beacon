import groovy.json.JsonSlurper
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The app follows the repo's release, rather than keeping a second version
// number that can drift from it.
val packageJson = JsonSlurper().parse(rootProject.file("../package.json")) as Map<*, *>
val beaconVersion = packageJson["version"] as String
val versionParts = beaconVersion.split(".").map { part ->
    part.takeWhile(Char::isDigit).toIntOrNull() ?: 0
}
// Two digits are left free under each release for local test builds
// (BEACON_DEV_BUILD, scripts/android-dev-build.sh): 1.14.10 is 1141000, its
// test builds 1141001-1141099, and 1.14.11 (1141100) installs over all of them.
val beaconDevBuild = System.getenv("BEACON_DEV_BUILD")?.toIntOrNull()?.coerceIn(0, 99) ?: 0
val beaconVersionCode =
    versionParts.getOrElse(0) { 0 } * 1_000_000 +
        versionParts.getOrElse(1) { 0 } * 10_000 +
        versionParts.getOrElse(2) { 0 } * 100 +
        beaconDevBuild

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
        // Test builds can be inspected over adb (chrome://inspect), which is
        // the only window into the page's console on a phone.
        buildConfigField("boolean", "DEV_BUILD", (beaconDevBuild > 0).toString())
        versionName = if (beaconDevBuild > 0) "$beaconVersion-dev$beaconDevBuild" else beaconVersion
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
    implementation("androidx.media3:media3-datasource:$media3")
    implementation("androidx.media3:media3-database:$media3")
    // Google's code scanner: no camera permission, and the scanner itself
    // is downloaded by Play services on first use.
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")

    testImplementation("junit:junit:4.13.2")
    // Android's org.json is a stub in JVM unit tests; this supplies the real
    // implementation there. The app itself keeps using the platform's copy.
    testImplementation("org.json:json:20240303")
}
