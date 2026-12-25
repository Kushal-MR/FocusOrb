plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// Room writes each database version's schema here as JSON. Committed, so a
// later migration can be tested against the exact schema that shipped.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

android {
    namespace = "com.kushal.focusorb"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.kushal.focusorb"
        minSdk = 28
        targetSdk = 36
        versionCode = 3
        versionName = "1.0.2"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            // Optimised and non-debuggable. A debuggable Compose build runs
            // markedly slower — on a 120 Hz phone the app picker missed its
            // 8.3 ms frame budget on ~10% of frames, which reads as 60 fps.
            isMinifyEnabled = true
            isShrinkResources = true
            // Signed with the local debug key so releases install over earlier
            // builds without a separate keystore. Fine for sideloaded APKs;
            // a Play Store build would need a real upload key.
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        // The same app filled with made-up sessions, for judging the design. Its own ID puts it
        // beside the real app with separate data, and its manifest takes away internet access,
        // so nothing fake can reach the real history or the server. See src/demo.
        create("demo") {
            initWith(getByName("release"))
            applicationIdSuffix = ".demo"
            matchingFallbacks += "release"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
    sourceSets.getByName("test").resources.srcDir("../../testdata")
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.core.ktx)
    implementation(libs.lifecycle.runtime.ktx)
    implementation(libs.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.ui)
    implementation(libs.ui.graphics)
    implementation(libs.ui.tooling.preview)
    implementation(libs.material3)
    implementation("com.google.android.gms:play-services-wearable:18.2.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.11.0")
    implementation(libs.health.connect.client)
    implementation(libs.work.runtime.ktx)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    testImplementation(libs.junit)
    // Android's own org.json is only stubs in JVM unit tests; this is the real one.
    testImplementation(libs.org.json)
    androidTestImplementation(libs.room.testing)
    androidTestImplementation(libs.work.testing)
    androidTestImplementation(libs.ext.junit)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.ui.test.junit4)
    debugImplementation(libs.ui.tooling)
    debugImplementation(libs.ui.test.manifest)
}
