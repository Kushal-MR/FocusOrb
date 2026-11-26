// Milestone 0 feasibility spike — throwaway. Answers "is my Health Connect
// data good enough for the plan?" before any real sync code is written.
// Separate applicationId, so it installs next to FocusOrb and never touches it.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.kushal.focusorb.spike"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.kushal.focusorb.spike"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(libs.health.connect.client)
    implementation(libs.work.runtime.ktx)
    implementation(libs.core.ktx)
    implementation(libs.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.ui)
    implementation(libs.material3)
    testImplementation(libs.junit)
}
