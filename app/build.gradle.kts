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

    // La libreria si trova in src/main/arm64-v8a/libqemu.so.
    // Impostando src/main come root, "arm64-v8a" viene riconosciuta
    // correttamente come cartella ABI da Android Gradle Plugin.
    sourceSets {
        getByName("main") {
            jniLibs.srcDir("src/main")
        }
    }

    // QEMU viene avviato come processo esterno: estrai le librerie native su disco.
    packaging {
        jniLibs {
            useLegacyPackaging = true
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
