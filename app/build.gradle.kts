plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.tapagent"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.tapagent"
        minSdk = 31
        targetSdk = 35
        versionCode = 10
        versionName = "0.1.9"
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Imzalama: ortam değişkenleri ya da keystore.properties verilirse release imzalanır.
            val storeFile = (System.getenv("TAPAGENT_KEYSTORE") ?: "")
            if (storeFile.isNotBlank() && file(storeFile).exists()) {
                signingConfig = signingConfigs.create("release") {
                    this.storeFile = file(storeFile)
                    storePassword = System.getenv("TAPAGENT_KEYSTORE_PASSWORD")
                    keyAlias = System.getenv("TAPAGENT_KEY_ALIAS") ?: "tapagent"
                    keyPassword = System.getenv("TAPAGENT_KEY_PASSWORD") ?: System.getenv("TAPAGENT_KEYSTORE_PASSWORD")
                }
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
