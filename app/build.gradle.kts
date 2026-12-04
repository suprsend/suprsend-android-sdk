import java.util.Properties

plugins {
    id("com.android.application")
    kotlin("android")
}
apply {
    from("$rootDir/ktlint.gradle")
}

// Keys live in app/secrets.properties, which is gitignored (copy secrets.example.properties to create it).
// A missing file or empty value falls back to the SDK's defaults, so the app always builds.
val secrets = Properties().apply {
    val file = file("secrets.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun secret(key: String): String = (secrets.getProperty(key) ?: "").trim().replace("\"", "\\\"")

android {
    compileSdkVersion(Deps.Android.compileSdk)
    buildToolsVersion(Deps.Android.buildToolsVersion)

    defaultConfig {
        applicationId = "${Deps.SDK_PACKAGE_NAME}.android"
        minSdkVersion(Deps.Android.minSdk)
        targetSdkVersion(Deps.Android.targetSdk)
        versionCode = 1
        versionName = "1.0.0"
        multiDexEnabled = true

        buildConfigField("String", "SS_PUBLIC_KEY", "\"${secret("publicKey")}\"")
        buildConfigField("String", "SS_HOST", "\"${secret("host")}\"")
        buildConfigField("String", "SS_TOKEN_BASE_URL", "\"${secret("tokenBaseURL")}\"")
    }
    signingConfigs {
        getByName("debug") {
            storeFile = file("keystore/debug.jks")
            storePassword = "debugdebug"
            keyAlias = "debug"
            keyPassword = "debugdebug"
        }
    }
    buildFeatures {
        viewBinding = true
    }
    buildTypes {
        getByName("release") {
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions {
        jvmTarget = "1.8"
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    // Like the Swift example's local package: always build against this repo's SDK.
    implementation(project(":sdk"))

    implementation("org.jetbrains.kotlin:kotlin-stdlib:${Deps.JetBrains.Kotlin.VERSION}")
    implementation("androidx.appcompat:appcompat:1.3.1")
    implementation("com.google.android.material:material:${Deps.material}")
    implementation("androidx.recyclerview:recyclerview:1.2.1")
    // lifecycleScope for screens. 2.2.0 is the last line built with Kotlin 1.3, which this project uses.
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.2.0")
    implementation("androidx.multidex:multidex:2.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.3.9")
    implementation("com.google.firebase:firebase-messaging:${Deps.Firebase.messaging}")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.10.3")
}

// Push needs your Firebase project's google-services.json in app/. Without it the app still builds and runs;
// push is just not registered (the SDK checks for an initialised FirebaseApp).
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}
