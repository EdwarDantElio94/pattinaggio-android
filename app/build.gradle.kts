plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "it.pattinaggio.android"
    compileSdk = 34

    defaultConfig {
        applicationId = "it.pattinaggio.android"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1-misura-modelli"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(project(":core"))
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.19.2")
}
