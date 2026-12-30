import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// Signing details live OUTSIDE version control. See docs/BUILD.md.
val signing = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "app.mynotes"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.mynotes.personal"
        minSdk = 33
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    // Speech models are read straight from the APK, which only works uncompressed.
    androidResources { localeFilters += listOf("en", "km"); noCompress += listOf("onnx", "ort", "traineddata") }

    signingConfigs {
        if (signing.containsKey("storeFile")) create("release") {
            storeFile = file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
            ndk { abiFilters += "arm64-v8a" }
        }
        // The release build for the emulator: the same optimised code, for its processor, next to the real app.
        create("emulator") { initWith(getByName("release")); applicationIdSuffix = ".emulator"; signingConfig = signingConfigs.getByName("debug"); matchingFallbacks += "release"; ndk { abiFilters.clear(); abiFilters += "x86_64" } }
        debug { applicationIdSuffix = ".debug"; versionNameSuffix = "-debug"; ndk { abiFilters += listOf("arm64-v8a", "x86_64") } }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true; resValues = true }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "2g"
                // The tests with a cloud server share its one account.
                it.maxParallelForks = if (providers.gradleProperty("cloud.url").isPresent) 1 else 3
                it.systemProperty("robolectric.graphicsMode", "NATIVE")
                providers.gradleProperty("shots.dir").orNull?.let { d -> it.systemProperty("shots.dir", d) }
                for (k in listOf("cloud.url", "format.update")) providers.gradleProperty(k).orNull?.let { d -> it.systemProperty(k, d) }
            }
        }
    }
    packaging { resources.excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "DebugProbesKt.bin", "kotlin/**") }
    sourceSets["androidTest"].assets.srcDir("$projectDir/schemas")
    lint { abortOnError = true; checkReleaseBuilds = false }
}

// Shortcuts have to name the app by its full id, which differs between the builds.
androidComponents { onVariants { v -> v.resValues.put(v.makeResValueKey("string", "package_name"), v.applicationId.map { com.android.build.api.variant.ResValue(it) }) } }

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17); optIn.add("androidx.compose.material3.ExperimentalMaterial3Api") } }
ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.core.ktx)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.compose)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.lifecycle.process)
    implementation(libs.navigation)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.datastore)
    implementation(libs.okhttp)
    implementation(libs.serialization)
    implementation(libs.coroutines)
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.video)
    implementation(libs.camera.view)
    implementation(libs.pdfbox)
    implementation(libs.compress)
    implementation(libs.emoji.picker)
    // The emoji picker brings Guava, whose version of ListenableFuture the camera code is then compiled against.
    compileOnly("com.google.guava:guava:31.0.1-jre")
    // Fetched by tools/fetch-libs.sh, which checks its fingerprint.
    implementation(files("libs/sherpa-onnx.aar"))

    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.compose.test)
    debugImplementation(libs.compose.test.manifest)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.compose.test)
    androidTestImplementation(libs.espresso)
}
