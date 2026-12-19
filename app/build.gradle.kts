plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.likha.ide"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "dev.likha.ide"
        minSdk = 24
        targetSdk = 35
        versionCode = 2
        versionName = "1.0.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        // Public community key for side-loaded release APKs. The same key is bundled for the
        // on-device ApkBuilder, the CI release job, and the in-app updater, so release installs
        // can upgrade each other. Use your own keystore for a Play Store or private build.
        create("community") {
            storeFile = file("src/main/assets/keystore/likha-community.p12")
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
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        buildConfig = true
        viewBinding = true
    }
    packaging {
        resources {
            excludes += setOf("META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/DEPENDENCIES")
        }
    }
    lint {
        abortOnError = true
        checkReleaseBuilds = false
    }
}

// Copies the standalone runner APK into the IDE's assets so the on-device builder can
// clone, inject a project and re-sign it without needing an SDK on the phone.
val runnerAssetsDir = layout.buildDirectory.dir("generated/runnerAssets")
val bundleRunnerApk by tasks.registering {
    group = "build"
    description = "Bundles the prebuilt Likha Runner APK as an app asset"
    dependsOn(":runner:assembleDebug")
    val runnerApk = rootProject.layout.projectDirectory.file("runner/build/outputs/apk/debug/runner-debug.apk")
    val outputDir = runnerAssetsDir
    inputs.file(runnerApk)
    outputs.dir(outputDir)
    doLast {
        val dest = outputDir.get().asFile.resolve("runner")
        dest.mkdirs()
        copy {
            from(runnerApk.asFile)
            into(dest)
            rename { "likha-runner.apk" }
        }
    }
}
android.sourceSets.getByName("main").assets.srcDir(runnerAssetsDir)
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("Assets") }.configureEach {
    dependsOn(bundleRunnerApk)
}
tasks.named("preBuild") {
    dependsOn(bundleRunnerApk)
}

dependencies {
    implementation(project(":core-lua"))
    implementation(project(":core-editor"))
    implementation(project(":core-terminal"))
    implementation(project(":core-workspace"))
    implementation(project(":core-builder"))
    implementation(project(":core-mcp"))

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.activity:activity-ktx:1.10.0")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("com.google.zxing:core:3.5.3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
