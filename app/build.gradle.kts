plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.winemu"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.winemu"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
        ndk { abiFilters += "arm64-v8a" }
    }

    // src/main contiene la directory ABI arm64-v8a e anche gli assets.
    // La directory assets viene esclusa sotto, così solo arm64-v8a viene
    // trattata come directory di librerie native.
    sourceSets {
        getByName("main") {
            jniLibs.srcDir("src/main")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            excludes += setOf("assets/**")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
}
