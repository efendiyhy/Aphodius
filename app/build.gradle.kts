plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val vName = (project.findProperty("versionName") as String?) ?: "1.0.0"
val vCode = (project.findProperty("versionCode") as String?)?.toInt() ?: 1

// Varian "hd" (tablet & Android TV): antarmuka PC (windows/renderer) dipakai apa adanya, android.js disisipkan.
val rendererAssets = tasks.register<Copy>("rendererAssets") {
    from(rootProject.file("windows/renderer"))
    into(layout.buildDirectory.dir("renderer"))
    filesMatching("index.html") {
        filter { it.replace("<script src=\"vendor/hls.min.js\"></script>", "<script src=\"android.js\"></script><script src=\"vendor/hls.min.js\"></script>") }
    }
}

android {
    namespace = "id.sengkuni.aphodius"
    compileSdk = 34

    defaultConfig {
        applicationId = "id.sengkuni.aphodius"
        minSdk = 26
        targetSdk = 34
        versionCode = vCode
        versionName = vName
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        create("release") {
            storeFile = rootProject.file("signing/aphodius.jks")
            storePassword = "aphodius-release"
            keyAlias = "aphodius"
            keyPassword = "aphodius-release"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }

    flavorDimensions += "ui"
    productFlavors {
        create("phone") { dimension = "ui" }
        create("tv") {
            dimension = "ui"
            applicationId = "id.sengkuni.aphodius.tv"   // Aphodius TV: antarmuka TV native, tanpa WebView (aman untuk TV box lama)
        }
        create("hd") {
            dimension = "ui"
            applicationId = "id.sengkuni.aphodius.tablet"   // sama dengan rilis HD 1.20.0, jadi bisa diperbarui di atasnya
        }
    }
    sourceSets["hd"].assets.srcDirs("src/hd/assets", layout.buildDirectory.dir("renderer"))

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint { abortOnError = false; checkReleaseBuilds = false }
    buildFeatures { compose = true; buildConfig = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

tasks.named("preBuild") { dependsOn(rendererAssets) }

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.media3:media3-exoplayer:1.3.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.3.1")
    implementation("androidx.media3:media3-ui:1.3.1")
    implementation("io.coil-kt:coil-compose:2.6.0")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("io.github.webrtc-sdk:android:144.7559.15")
}
