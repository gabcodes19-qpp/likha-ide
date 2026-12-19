plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.likha.runner"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "dev.likha.runner"
        minSdk = 24
        targetSdk = 35
        versionCode = 2
        versionName = "1.0.1"
    }

    signingConfigs {
        create("community") {
            storeFile = rootProject.file("app/src/main/assets/keystore/likha-community.p12")
            storePassword = "likha-community"
            keyAlias = "likha"
            keyPassword = "likha-community"
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("community")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    packaging {
        resources {
            excludes += setOf("META-INF/LICENSE*", "META-INF/NOTICE*")
        }
        jniLibs {
            // The on-device builder re-zips this host APK; legacy packaging keeps the extracted
            // native libraries loadable without relying on 16 KB zip-entry alignment surviving.
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation(project(":core-lua"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
}
