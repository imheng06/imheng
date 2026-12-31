import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Not in the repository: whoever has this key can publish updates of the app. Without it, builds are signed for testing only.
val signing = Properties().apply {
    rootProject.file("signing.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}

android {
    namespace = "com.imheng.screencoach"
    compileSdk = 35
    // The one build that is tested is also the one that is installed.
    testBuildType = "release"

    defaultConfig {
        applicationId = "com.imheng.screencoach"
        minSdk = 29
        targetSdk = 34
        versionCode = 10
        versionName = "3.3"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // The address of the user's own relay (see the folder "relay"), so that they need not enter it. Without the secret key.
        buildConfigField("String", "RELAY", "\"${signing.getProperty("relay", "")}\"")
        // A quick Claude model for calls, which makes the user wait less and uses less of their limit. Empty: their usual one.
        buildConfigField("String", "MODEL", "\"${signing.getProperty("model", "")}\"")
    }
    signingConfigs {
        create("release") {
            if (signing.isNotEmpty()) {
                storeFile = file(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (signing.isEmpty) "debug" else "release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { buildConfig = true }
    // The app is in English. This also leaves out the translations of the libraries.
    androidResources { localeFilters += "en" }
    lint { abortOnError = true }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    testImplementation("junit:junit:4.13.2")

    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
