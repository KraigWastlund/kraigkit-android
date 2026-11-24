plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    // [A20] What's New's Compose view (`WhatsNewView`); the host wraps it in its own sheet.
    id("org.jetbrains.kotlin.plugin.compose")
}

// App-agnostic shared Android code (KraigKit). See kraigkit/README.md.
android {
    namespace = "com.ktw.kraigkit"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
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
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")

    testImplementation("junit:junit:4.13.2")
}
