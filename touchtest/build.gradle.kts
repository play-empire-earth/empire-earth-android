plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.aryanpoonacha.empireearth.touchtest"
    compileSdk = 35
    defaultConfig { applicationId = "com.aryanpoonacha.empireearth.touchtest"; minSdk = 29; targetSdk = 35 }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
