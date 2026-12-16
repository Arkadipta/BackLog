plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    // Navigation's type-safe routes (ui/Routes.kt).
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.backlog.app"
    compileSdk {
        version = release(libs.versions.androidCompileSdk.get().toInt()) {
            minorApiLevel = libs.versions.androidCompileSdkMinor.get().toInt()
        }
    }

    defaultConfig {
        applicationId = "com.backlog.app"
        minSdk = libs.versions.androidMinSdk.get().toInt()
        targetSdk = libs.versions.androidTargetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        compose = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
}

dependencies {
    implementation(project(":shared"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.kotlinx.serialization.core)
    implementation(libs.markdown.renderer.m3)
    implementation(libs.androidx.work.runtime)
    implementation(libs.play.services.code.scanner)
    implementation(libs.glance.appwidget)
    // Glance @Previews of the widgets (5.23): the annotation, and what Android Studio draws them with.
    implementation(libs.glance.preview)
    debugImplementation(libs.glance.appwidget.preview)
    constraints {
        implementation(libs.androidx.fragment) { because("play-services-base asks for 1.0.0; registerForActivityResult needs 1.3.0 or later") }
    }
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit4)

    // Instrumented tests run on an emulator only: connectedAndroidTest
    // uninstalls the app afterwards, and its database goes with it.
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.okhttp.mockwebserver)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
