plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.kineticcar.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.kineticcar.app.preview574.test165"
        minSdk = 26
        targetSdk = 35
        versionCode = 12
        versionName = "5.7.9-android-release-test165"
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
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.mockito:mockito-core:5.14.2")
    implementation("androidx.webkit:webkit:1.12.1")
}
