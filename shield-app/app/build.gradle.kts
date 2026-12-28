import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Endpoint and app key for the MuleHunter Shield Worker. Kept out of source control in shield.properties (see README).
val shield = Properties().apply {
    val f = rootProject.file("shield.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
// A Gradle property wins over the file, e.g. -Pshield.apiUrl=http://127.0.0.1:8799 for a local `wrangler dev` (debug builds only allow loopback cleartext).
fun shieldProp(key: String, default: String = "") = ((findProperty("shield.$key") as String?) ?: shield.getProperty(key) ?: default).replace("\"", "")

android {
    namespace = "xyz.mulegraph.shield"
    compileSdk = 37

    defaultConfig {
        applicationId = "xyz.mulegraph.shield"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        buildConfigField("String", "SHIELD_API_URL", "\"${shieldProp("apiUrl")}\"")
        buildConfigField("String", "SHIELD_APP_KEY", "\"${shieldProp("appKey")}\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests.all { test ->
            (test as org.gradle.api.tasks.testing.Test).jvmArgs("--enable-native-access=ALL-UNNAMED", "--add-opens=java.base/java.lang=ALL-UNNAMED")
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.work.runtime.ktx)

    testImplementation(libs.junit)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
