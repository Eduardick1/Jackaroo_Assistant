plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.jackaroo.screencatch"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.jackaroo.screencatch"
        minSdk = 26
        targetSdk = 34
        versionCode = 10
        versionName = "1.9"
    }

    // Local, self-instrumenting APK. Frames are streamed into its private storage after installation.
    if (providers.gradleProperty("replay").isPresent) {
        buildTypes.getByName("debug") { applicationIdSuffix = ".replay" }
        sourceSets.getByName("debug") {
            java.srcDir("src/replay/java")
            manifest.srcFile("src/replay/AndroidManifest.xml")
        }
    }

    buildFeatures {
        viewBinding = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

    kotlinOptions {
        jvmTarget = "1.8"
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    testImplementation("junit:junit:4.13.2")
}
