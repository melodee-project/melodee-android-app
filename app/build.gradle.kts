plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// Release builds take their version from the release workflow (tag or dispatch input) so a
// published APK matches its release. Local builds keep the checked-in starter version.
val melodeeVersionName = providers.gradleProperty("melodee.versionName").orNull
val melodeeVersionCode = providers.gradleProperty("melodee.versionCode").orNull?.toIntOrNull()

// Release signing is opt-in: CI injects the keystore path and credentials as environment
// variables, while a local build without them still produces the unsigned companion APK used
// by the regular verification workflow. The keystore never enters the repository.
val releaseKeystorePath = providers.environmentVariable("MELODEE_KEYSTORE_FILE").orNull
val releaseKeystore = releaseKeystorePath?.let(::file)
if (releaseKeystore != null && !releaseKeystore.exists()) {
    throw GradleException("MELODEE_KEYSTORE_FILE points to a missing file: $releaseKeystore")
}

android {
    namespace = "org.melodee.android"
    compileSdk = 37
    compileSdkMinor = 1
    defaultConfig {
        applicationId = "org.melodee.android"
        minSdk = 29
        targetSdk = 37
        versionCode = melodeeVersionCode ?: 20261204
        versionName = melodeeVersionName ?: "2026.12.4"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = providers.environmentVariable("MELODEE_KEYSTORE_PASSWORD").orNull
                keyAlias = providers.environmentVariable("MELODEE_KEY_ALIAS").orNull
                keyPassword = providers.environmentVariable("MELODEE_KEY_PASSWORD").orNull
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (releaseKeystore != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        jniLibs {
            // These prebuilt libraries ship without usable debug symbols. Declaring
            // the exception keeps AGP from attempting and reporting a failed strip.
            keepDebugSymbols += setOf(
                "**/libandroidx.graphics.path.so",
                "**/libdatastore_shared_counter.so",
            )
        }
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
    sourceSets { getByName("androidTest").assets.directories += "$projectDir/schemas" }
    lint { abortOnError = true }
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.icons.extended)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.robolectric)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(libs.androidx.room.testing)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
