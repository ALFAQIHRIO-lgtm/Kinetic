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
        versionCode = 1
        versionName = "5.7.1-android-preview"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-messaging")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.mockito:mockito-core:5.14.2")
    implementation("androidx.webkit:webkit:1.12.1")
}
