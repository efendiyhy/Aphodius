plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val vName = (project.findProperty("versionName") as String?) ?: "1.0.0"
val vCode = (project.findProperty("versionCode") as String?)?.toInt() ?: 1

// Antarmuka PC (windows/renderer) dipakai apa adanya; android.js disisipkan sebelum skrip aplikasi.
val renderer = tasks.register<Copy>("rendererAssets") {
    from(rootProject.file("windows/renderer"))
    into(layout.buildDirectory.dir("renderer"))
    filesMatching("index.html") {
        filter { it.replace("<script src=\"vendor/hls.min.js\"></script>", "<script src=\"android.js\"></script><script src=\"vendor/hls.min.js\"></script>") }
    }
}

android {
    namespace = "id.sengkuni.aphodius.tablet"
    compileSdk = 34
    defaultConfig {
        applicationId = "id.sengkuni.aphodius.tablet"
        minSdk = 26
        targetSdk = 34
        versionCode = vCode
        versionName = vName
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
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }
    sourceSets["main"].assets.srcDirs("src/main/assets", layout.buildDirectory.dir("renderer"))
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { buildConfig = true }
    lint { abortOnError = false; checkReleaseBuilds = false }
}
tasks.named("preBuild") { dependsOn(renderer) }

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
}
