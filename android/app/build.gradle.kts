plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Release signing comes from environment variables (or ~/.gradle/gradle.properties),
// never from files in this repository. Without them, release builds are signed
// with the included test key so they can still be installed for testing.
fun secret(name: String): String? = System.getenv(name) ?: (project.findProperty(name) as String?)
val uploadStore = secret("FOXBOX_UPLOAD_STORE_FILE")?.let { file(it) }?.takeIf { it.exists() }

android {
    namespace = "app.foxbox"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.foxbox"
        minSdk = 29
        targetSdk = 36
        versionCode = 18
        versionName = "1.7.0"
        externalNativeBuild { cmake { arguments += listOf("-DANDROID_STL=c++_static", "-DFOXBOX_WHISPER=ON") } }
        // The beta check's screenshot runs (`-PbetaCheck`) need every screen, so that build has Full unlocked.
        // Store builds never set it.
        resValue("bool", "beta_unlock", if (project.hasProperty("betaCheck")) "true" else "false")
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
}
