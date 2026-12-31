plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

/**
 * CLOSED TEST SWITCH. While true, every build (the Play bundle too) has the full version unlocked, so beta testers never
 * meet the paywall, and the version name ends in "-beta". Before the production release: set it to false, raise
 * versionCode, rebuild, and upload that bundle. Every phone that ran a tester build keeps Full for life, add-ons to
 * come included (Entitlements.tester); new players meet the free limits and the upgrade.
 */
val CLOSED_TEST = true


// Release signing comes from environment variables (or ~/.gradle/gradle.properties),
// never from files in this repository. Without them, release builds are signed
// with the included test key so they can still be installed for testing.
fun secret(name: String): String? = System.getenv(name) ?: (project.findProperty(name) as String?)
val uploadStore = secret("FOXBOX_UPLOAD_STORE_FILE")?.let { file(it) }?.takeIf { it.exists() }

android {
    namespace = "app.foxbox"
    compileSdk = 36

    defaultConfig {
        // the package name Google Play has for this app: it can never change once a build is uploaded
        applicationId = "com.FiveEyeYetiStudios.Leshy_groove_studio"
        minSdk = 29
        targetSdk = 36
        versionCode = 24
        versionName = if (CLOSED_TEST) "1.9.3-beta" else "1.9.3"
        externalNativeBuild { cmake { arguments += listOf("-DANDROID_STL=c++_static", "-DFOXBOX_WHISPER=ON") } }
        // Full is unlocked for everyone in two kinds of build: the beta check's screenshot runs (`-PbetaCheck`),
        // and the closed test on Google Play while CLOSED_TEST (top of this file) is true.
        resValue("bool", "beta_unlock", if (CLOSED_TEST || project.hasProperty("betaCheck")) "true" else "false")
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file("foxbox-debug.keystore")
            storePassword = "foxbox"
            keyAlias = "foxbox"
            keyPassword = "foxbox"
        }
        if (uploadStore != null) {
            create("upload") {
                storeFile = uploadStore
                storePassword = secret("FOXBOX_UPLOAD_STORE_PASSWORD")
                keyAlias = secret("FOXBOX_UPLOAD_KEY_ALIAS")
                keyPassword = secret("FOXBOX_UPLOAD_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Android vitals: native (audio engine, whisper) crash stacks in Play Console read as function names, not
            // addresses. The symbols ride in the bundle; Play keeps them and they never reach phones. (R8's mapping for
            // the Kotlin side is put in the bundle automatically.)
            ndk { debugSymbolLevel = "FULL" }
            signingConfig = signingConfigs.findByName("upload") ?: signingConfigs.getByName("debug")
        }
    }

    externalNativeBuild {
        cmake { path = file("src/main/cpp/CMakeLists.txt") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    packaging {
        jniLibs { useLegacyPackaging = false }
    }
}

dependencies {
    // The sound core (engines, sequencer, flowers) shared with the iOS app.
    implementation(project(":shared"))
    // The interface kit, the radio and the notebook (shared with 5IY Pocket and the game).
    implementation(project(":kit"))
    // the drawing board (pictures, lasso, layers, frame-by-frame animation) for the notebook's sketches
    implementation(project(":board"))
    // Jamming over the internet: the WebSocket to the relay.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Installs the baseline profile (src/main/baseline-prof.txt) so the sound code is compiled ahead of time,
    // not interpreted while the phone warms up to it: fewer glitches in the first minutes after installing.
    implementation("androidx.profileinstaller:profileinstaller:1.3.1")
    // Google Play Billing: the one-time Full and Library unlocks (no subscriptions, no ads)
    implementation("com.android.billingclient:billing:8.0.0")
    // Not used directly: Google Play services (under ML Kit's handwriting recognizer) pulls in androidx.fragment 1.1.0,
    // which Play Console flags as outdated. Asking for a current version here lifts the whole app onto it.
    implementation("androidx.fragment:fragment:1.8.6")
}
