plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.aryanpoonacha.empireearth"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.aryanpoonacha.empireearth"
        minSdk = 29
        // 28 on purpose: the game runs from the app's data directory under proot, and Android only lets apps
        // that target 28 or lower execute files there (the same reason Termux targets 28).
        targetSdk = 28
        versionCode = 6
        versionName = "1.0.3"
        ndk { abiFilters += "arm64-v8a" }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "PACKS_URL", "\"https://ee-android.pages.dev/v1/\"")
    }

    signingConfigs {
        create("release") {
            // Supplied by the person publishing a release; the keystore never enters Git.
            System.getenv("EE_KEYSTORE")?.let {
                storeFile = file(it)
                storePassword = System.getenv("EE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("EE_KEY_ALIAS") ?: "empire-earth"
                keyPassword = System.getenv("EE_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        // Beside the released app, so tests never touch its packs or saves.
        debug { applicationIdSuffix = ".perf" }
        release {
            isMinifyEnabled = false
            signingConfig = if (System.getenv("EE_KEYSTORE") != null) signingConfigs["release"] else signingConfigs["debug"]
        }
    }

    // The GPU driver that tools/gpu/build.sh writes (not in Git). Without it the app draws on the CPU.
    sourceSets["main"].jniLibs.srcDir("gpu/jni")
    sourceSets["main"].assets.srcDir("gpu/assets")

    buildFeatures { buildConfig = true }
    packaging { jniLibs { useLegacyPackaging = true } }   // proot and its loader must exist as real files
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint {
        abortOnError = true
        disable += "ExpiredTargetSdkVersion"
        fatal += setOf("NewApi", "InlinedApi")
    }
    testOptions { unitTests.isReturnDefaultValues = true }
}

tasks.matching { it.name == "mergeReleaseJniLibFolders" }.configureEach {
    doFirst {
        val libraries = listOf("libEGL_mesa", "libgallium-26.3.3", "libvulkan_freedreno", "libgpu-probe").map { "jni/arm64-v8a/$it.so" }
        for (path in libraries + "assets/licences/mesa.txt")
            check(file("gpu/$path").length() > 0) { "app/gpu/$path is missing: run tools/gpu/build.sh first (docs/RELEASING.md)" }
    }
}

dependencies {
    implementation("com.github.luben:zstd-jni:1.5.6-9@aar")
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.github.luben:zstd-jni:1.5.6-9")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
