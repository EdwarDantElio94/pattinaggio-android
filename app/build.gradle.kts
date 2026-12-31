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
        val build = (project.findProperty("buildNumber") as String?)?.toIntOrNull() ?: 5
        versionCode = build
        versionName = "0.5-beta.$build"
    }

    // Chiave di firma fissa (arriva da un segreto di GitHub, mai dal repository):
    // senza la stessa firma Android non permette di aggiornare l'app.
    val keystoreFile = System.getenv("KEYSTORE_FILE")
    signingConfigs {
        if (keystoreFile != null) {
            create("stabile") {
                storeFile = file(keystoreFile)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = "pattinaggio"
                keyPassword = System.getenv("KEYSTORE_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (keystoreFile != null) signingConfigs.getByName("stabile") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    androidResources {
        noCompress += "onnx"
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(project(":core"))
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.19.2")
}
