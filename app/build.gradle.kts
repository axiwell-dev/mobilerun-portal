plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.jetbrains.kotlin.android)
}

android {
    namespace = "com.mobilerun.portal"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.mobilerun.portal"
        minSdk = 26
        targetSdk = 34
        versionCode = (project.findProperty("versionCode") as String).toInt()
        versionName = project.findProperty("versionName") as String

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        setProperty("archivesBaseName", "$applicationId-$versionName")

        val updateFeedUrl =
            (project.findProperty("updateFeedUrl") as String?)
                ?: "https://github.com/droidrun/mobilerun-portal/releases/latest/download/latest.json"
        // Fiona local-only hardening: these are build-time flags, not UI settings.
        // Re-enabling any surface requires editing this file and rebuilding.
        buildConfigField("boolean", "FIONA_LOCAL_ONLY", "true")
        buildConfigField("boolean", "ENABLE_CLOUD_REVERSE", "false")
        buildConfigField("boolean", "ENABLE_WEBRTC", "false")
        buildConfigField("boolean", "ENABLE_SMS_GATEWAY", "false")
        buildConfigField("boolean", "ENABLE_FILE_ENDPOINTS", "false")
        buildConfigField("boolean", "ENABLE_APK_INSTALL_FROM_URL", "false")
        buildConfigField(
            "String",
            "UPDATE_FEED_URL",
            "\"${updateFeedUrl.replace("\\", "\\\\").replace("\"", "\\\"")}\"",
        )
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    androidResources {
        generateLocaleConfig = true
    }

    signingConfigs {
        create("release") {
            storeFile = file(System.getenv("DROIDRUN_KEYSTORE_PATH") ?: "/dev/null")
            storePassword = System.getenv("DROIDRUN_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("DROIDRUN_KEYSTORE_KEY_ALIAS")
            keyPassword = System.getenv("DROIDRUN_KEYSTORE_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    // Fiona local agent: llama.cpp on-device inference (JNI/NDK).
    // arm64 only (Redmi Note 14); requires NDK + CMake at build time.
    ndkVersion = "26.1.10909125"
    defaultConfig {
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
        externalNativeBuild {
            cmake {
                cppFlags += "-O3"
            }
        }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions {
        jvmTarget = "1.8"
    }
    packaging {
        jniLibs {
            // Text-to-speech needs only MediaPipe's audio library, and Phonon runs on arm64 phones only.
            excludes += setOf(
                "**/libmediapipe_tasks_jni.so",
                "**/armeabi-v7a/libmediapipe_tasks_audio_jni.so",
                "**/x86/libmediapipe_tasks_audio_jni.so",
                "**/x86_64/libmediapipe_tasks_audio_jni.so",
            )
        }
    }
}

dependencies {

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.swiperefreshlayout)
    implementation(libs.java.websocket)
    implementation(libs.webrtc)
    implementation(libs.okhttp)
    implementation(libs.zxing.core)
    implementation(libs.mediapipe.tasks.audio)
    testImplementation(libs.junit)
    testImplementation(libs.json)
    testImplementation(libs.mockk)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
