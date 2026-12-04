plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.dagger.hilt.android")
    id("com.google.devtools.ksp")
}

android {
    namespace = "npc.bug.launcher"
    compileSdk = 35

    defaultConfig {
        applicationId = "npc.bug.launcher"
        minSdk = 29   // Android 10 (Q) — 目标兼容 10~16
        targetSdk = 35 // Android 15（SDK 35）；Android 16 发布后升 targetSdk
        versionCode = 1
        versionName = "1.0.0"
    }

    buildFeatures {
        compose = true
        aidl = true // Shizuku UserService：IVirtualDisplayService.aidl
        buildConfig = true // DEBUG 门控的调试接收器（DebugBridge）
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    androidResources {
        noCompress.add(".bundle")
        noCompress.add(".glb")
        noCompress.add(".ktx")
        noCompress.add(".usdz")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
}

dependencies {
    // PICO Spatial SDK BOM
    implementation(platform("com.pico.spatial:bom:6.0.0"))
    implementation("com.pico.spatial.core:core")
    implementation("com.pico.spatial.ui:platform")
    implementation("com.pico.spatial.ui:foundation")
    implementation("com.pico.spatial.ui:design")

    // Exclude conflicting Compose dependencies (PICO uses modified versions)
    configurations.all {
        resolutionStrategy {
            exclude(group = "androidx.compose.ui", module = "ui")
            exclude(group = "androidx.compose.ui", module = "ui-graphics")
            exclude(group = "androidx.compose.ui", module = "ui-text")
            exclude(group = "androidx.compose.foundation", module = "foundation")
        }
    }

    // AndroidX
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    // Material Components (provides XML theme Theme.Material3 for the manifest)
    implementation("com.google.android.material:material:1.12.0")

    // Compose (UI core modules excluded above — provided by PICO Spatial SDK; material3 + icons still from AndroidX)
    implementation("androidx.compose.material3:material3:1.3.1")
    implementation("androidx.compose.material:material-icons-extended:1.7.5")
    implementation("androidx.navigation:navigation-compose:2.8.5")

    // Hilt
    implementation("com.google.dagger:hilt-android:2.48")
    implementation("androidx.compose.foundation:foundation:1.12.0")
    ksp("com.google.dagger:hilt-android-compiler:2.48")
    implementation("androidx.hilt:hilt-navigation-compose:1.2.0")

    // Room
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")

    // DataStore
    implementation("androidx.datastore:datastore-preferences:1.0.0")

    // Shizuku（以 shell uid 启动 VirtualDisplay 服务的兜底方案）
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    // Testing
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
}
