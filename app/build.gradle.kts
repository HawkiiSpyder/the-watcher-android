import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.hawkii.jevwatcher"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.hawkii.jevwatcher"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            // Ship lean arm64-v8a binary (~40 MB instead of 79 MB multi-ABI)
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        create("release") {
            val ksPropsFile = rootProject.file("keystore.properties")
            val ksProps = Properties()
            if (ksPropsFile.exists()) {
                ksPropsFile.inputStream().use { ksProps.load(it) }
            }
            val ksPath = ksProps.getProperty("storeFile") ?: "jev-release.jks"
            val ks = rootProject.file(ksPath)
            val sPass = System.getenv("JEV_KEYSTORE_PASS") ?: ksProps.getProperty("storePassword")
            val kPass = System.getenv("JEV_KEY_PASS") ?: ksProps.getProperty("keyPassword")
            if (ks.exists() && !sPass.isNullOrBlank() && !kPass.isNullOrBlank()) {
                storeFile = ks
                storePassword = sPass
                keyAlias = ksProps.getProperty("keyAlias") ?: "jevwatcher"
                keyPassword = kPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            val relSign = signingConfigs.getByName("release")
            if (relSign.storeFile != null && relSign.storeFile!!.exists()) {
                signingConfig = relSign
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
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

    androidResources {
        noCompress += listOf("onnx")
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Local on-device NudeNet 320n.onnx runtime (100% offline)
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")

    // Local on-device OCR (100% offline bundled Latin model)
    implementation("com.google.mlkit:text-recognition:16.0.1")

    testImplementation("junit:junit:4.13.2")
}

