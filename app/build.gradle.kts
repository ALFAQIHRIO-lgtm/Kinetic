plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.gms.google-services")
}
android {
    namespace = "com.kineticcar.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.kineticcar.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 16
        versionName = "V6.0.0"
    }
    signingConfigs {
        val stableStorePath = System.getenv("KINETIC_ANDROID_KEYSTORE_PATH")
        val stableStorePassword = System.getenv("KINETIC_ANDROID_KEYSTORE_PASSWORD")
        val stableKeyAlias = System.getenv("KINETIC_ANDROID_KEY_ALIAS")
        val stableKeyPassword = System.getenv("KINETIC_ANDROID_KEY_PASSWORD")
        if (!stableStorePath.isNullOrBlank() &&
            !stableStorePassword.isNullOrBlank() &&
            !stableKeyAlias.isNullOrBlank() &&
            !stableKeyPassword.isNullOrBlank()
        ) {
            create("stableSigning") {
                storeFile = file(stableStorePath)
                storePassword = stableStorePassword
                keyAlias = stableKeyAlias
                keyPassword = stableKeyPassword
            }
        }
    }

    buildTypes {
        getByName("debug") {
            // Keep PR/device-test builds installable alongside the production app.
            // This package is already registered in google-services.json for Firebase.
            applicationId = "com.kineticcar.app.preview574.test165"
            if (signingConfigs.findByName("stableSigning") != null) {
                signingConfig = signingConfigs.getByName("stableSigning")
            }
        }
        getByName("release") {
            isDebuggable = false
            isMinifyEnabled = false
            if (signingConfigs.findByName("stableSigning") != null) {
                signingConfig = signingConfigs.getByName("stableSigning")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests.all {
            // Robolectric downloads Android framework jars outside Gradle dependency resolution.
            // Use Google's Maven Central mirror to avoid intermittent direct Maven Central failures in CI.
            it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
            it.systemProperty("robolectric.dependency.repo.id", "google-maven-central")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.mockito:mockito-core:5.14.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation(platform("com.google.firebase:firebase-bom:34.7.0"))
    implementation("com.google.firebase:firebase-messaging")
}
