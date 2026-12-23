import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Single source of truth: read APP_VERSION from pc/server/version.py
val pcVersionFile = rootProject.file("../pc/server/version.py")
if (!pcVersionFile.isFile) {
    throw GradleException("Missing version source file: ${pcVersionFile.absolutePath}")
}
val pcVersionMatch = Regex("""APP_VERSION\s*=\s*"(\d+)\.(\d+)\.(\d+)"""")
    .find(pcVersionFile.readText(Charsets.UTF_8))
    ?: throw GradleException("Could not parse APP_VERSION from ${pcVersionFile.absolutePath}")
val (vMajor, vMinor, vPatch) = pcVersionMatch.destructured
val vMinorInt = vMinor.toInt()
val vPatchInt = vPatch.toInt()
if (vMinorInt >= 100 || vPatchInt >= 100) {
    throw GradleException("APP_VERSION minor/patch must be < 100 for versionCode encoding: $vMajor.$vMinor.$vPatch")
}
val veloVersionName = "$vMajor.$vMinor.$vPatch"
val veloVersionCode = vMajor.toInt() * 10000 + vMinorInt * 100 + vPatchInt

android {
    namespace = "com.velodeck.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.velodeck.app"
        minSdk = 26
        targetSdk = 35
        versionCode = veloVersionCode
        versionName = veloVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            val propsFile = rootProject.file("keystore.properties")
            if (propsFile.isFile) {
                val props = Properties().apply { FileInputStream(propsFile).use { load(it) } }
                storeFile = file(props.getProperty("storeFile"))
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (rootProject.file("keystore.properties").isFile) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.04.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.9")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")

    val cameraxVersion = "1.4.2"
    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")
    implementation("com.google.zxing:core:3.5.3")

    testImplementation("junit:junit:4.13.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
