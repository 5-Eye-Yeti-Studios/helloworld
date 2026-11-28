plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// 2D rigs for 5IY Pocket (and the Builder, which makes them from 3D models): the .5rig format,
// posing, keys and in-betweens, and the 3D → 2D rig maker. Not part of the music app.
android {
    namespace = "app.foxbox.rig"
    compileSdk = 36
    defaultConfig { minSdk = 29 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
