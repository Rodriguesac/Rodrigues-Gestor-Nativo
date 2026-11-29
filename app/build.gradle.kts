plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.gms.google-services")
}

android {
    namespace = "com.rodrigues.gestor"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.rodrigues.gestor"
        minSdk = 23
        targetSdk = 36
        versionCode = 26
        versionName = "3.4.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
    }

    val permanentKey = System.getenv("GESTOR_SIGNING_KEYSTORE_PATH")
    val permanentPassword = System.getenv("GESTOR_SIGNING_PASSWORD")
    if (!permanentKey.isNullOrBlank() && !permanentPassword.isNullOrBlank()) {
        signingConfigs.create("permanent") {
            storeFile = file(permanentKey)
            storePassword = permanentPassword
            keyAlias = "rac-gestor"
            keyPassword = permanentPassword
            storeType = "PKCS12"
        }
    }
    buildTypes {
        release {
            if (signingConfigs.findByName("permanent") != null) signingConfig = signingConfigs.getByName("permanent")
            isMinifyEnabled = false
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

    buildFeatures {
        buildConfig = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-ktx:1.12.4")
    // Compatibilidade da API de permissões: mantém lint de release ativo.
    implementation("androidx.fragment:fragment:1.8.9")
    implementation("androidx.webkit:webkit:1.14.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.alphacephei:vosk-android:0.3.75")

    implementation(platform("com.google.firebase:firebase-bom:34.17.0"))
    implementation("com.google.firebase:firebase-firestore")
    implementation("com.google.firebase:firebase-messaging")
    implementation("com.google.firebase:firebase-auth")
}
