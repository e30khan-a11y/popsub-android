plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val ciKeystorePath: String? = System.getenv("POPSUB_KEYSTORE_PATH")
val ciKeystorePass: String? = System.getenv("KEYSTORE_PASSWORD")
val ciKeyAlias: String? = System.getenv("KEY_ALIAS")
val ciKeyPass: String? = System.getenv("KEY_PASSWORD")
val hasCiSigning = !ciKeystorePath.isNullOrBlank() &&
    !ciKeystorePass.isNullOrBlank() &&
    !ciKeyAlias.isNullOrBlank() &&
    !ciKeyPass.isNullOrBlank() &&
    file(ciKeystorePath).exists()

android {
    namespace = "com.popsub.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.auraecosystem.subtitle"
        minSdk = 26
        targetSdk = 35
        versionCode = 25
        versionName = "1.6.2"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasCiSigning) {
            create("popsub") {
                storeFile = file(ciKeystorePath!!)
                storePassword = ciKeystorePass
                storeType = "PKCS12"
                keyAlias = ciKeyAlias
                keyPassword = ciKeyPass
            }
        }
    }

    buildTypes {
        debug {
            if (hasCiSigning) {
                signingConfig = signingConfigs.getByName("popsub")
            }
        }
        release {
            isMinifyEnabled = false
            if (hasCiSigning) {
                signingConfig = signingConfigs.getByName("popsub")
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

    buildFeatures {
        viewBinding = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.android.billingclient:billing-ktx:7.0.0")
}
