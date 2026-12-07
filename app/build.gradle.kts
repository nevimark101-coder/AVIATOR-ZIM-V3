plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "zw.co.nevimark.aviatorzim"
    compileSdk = 35
    defaultConfig {
        applicationId = "zw.co.nevimark.aviatorzim.analysis"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "3.0-analysis"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")
}
