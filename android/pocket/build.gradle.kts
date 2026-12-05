plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 5IY Pocket: the radio and the notebook from 5 Eye Yeti, on their own.
fun secret(name: String): String? = System.getenv(name) ?: (project.findProperty(name) as String?)
val uploadStore = secret("FOXBOX_UPLOAD_STORE_FILE")?.let { file(it) }?.takeIf { it.exists() }

android {
    namespace = "app.foxbox.pocket"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.fiveiy.pocket"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        // whisper.cpp (speech to words, for lip sync) is built for phones (arm64) and the emulator (x86_64)
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        externalNativeBuild { cmake { arguments += listOf("-DANDROID_STL=c++_static") } }
    }

    externalNativeBuild {
        cmake { path = file("src/main/cpp/CMakeLists.txt") }
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file("../app/foxbox-debug.keystore")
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
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("upload") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(project(":kit"))
    // 2D rigs (made from 3D models in 5IY Builder): the format, posing, keys and the mannequin
    implementation(project(":rig"))
    // the drawing board (pictures, lasso, layers, frame-by-frame animation) for the notebook's sketches
    implementation(project(":board"))
}
