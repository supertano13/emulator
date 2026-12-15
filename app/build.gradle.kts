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

    // Il repository conserva libqemu.so in questa cartella: registrala come
    // directory di librerie native affinché venga inclusa nell'APK.
    sourceSets {
        getByName("main") {
            jniLibs.srcDir("src/main/arm64-v8a")
        }
    }

    // Serve per avere i .so estratti su disco: QEMU viene eseguito come processo.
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
