plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "zw.co.nevimark.aviatorzim"
    compileSdk = 35
    flavorDimensions += "edition"
    productFlavors {
        create("recorder") {
            dimension = "edition"
            applicationId = "zw.co.nevimark.aviatorzim"
            versionName = "3.1-recorder"
        }
        create("analysis") {
            dimension = "edition"
            applicationId = "zw.co.nevimark.aviatorzim.analysis"
            versionName = "3.1-analysis"
        }
    }
    defaultConfig {
        minSdk = 26
        targetSdk = 35
        versionCode = 4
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
