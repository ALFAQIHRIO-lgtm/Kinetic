plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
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
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.mockito:mockito-core:5.14.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    implementation("androidx.webkit:webkit:1.12.1")
}
