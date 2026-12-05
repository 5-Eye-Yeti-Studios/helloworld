plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// The drawing board (from 5IY Pocket): brushes, shapes, pictures, lasso and magic lasso, layers, any
// canvas size, frame-by-frame animation with onion skins, export, 4K assets, and in Pocket rigs, 3D
// models, faces and voice-overs. 5 Eye Yeti's notebook uses it with the rigs and 3D left out.
android {
    namespace = "app.foxbox.board"
    compileSdk = 36
    defaultConfig { minSdk = 29 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    api(project(":kit"))
    api(project(":rig"))
}
