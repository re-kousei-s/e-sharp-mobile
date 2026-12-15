import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 開発用の接続先の初期値は、Git に入れない local.properties の esharp.serverUrl から読む
val devServerUrl: String = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}.getProperty("esharp.serverUrl", "")

android {
    namespace = "dev.esharp.camera"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "dev.esharp.camera" // 仮の ID。配布前に正式なものにする
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        debug {
            // 開発中の接続先（技術検証のサーバーの、スマホ向けの公開ドメイン）
            buildConfigField("String", "DEFAULT_SERVER_URL", "\"$devServerUrl\"")
            buildConfigField("boolean", "DEV_OPTIONS", "true")
        }
        release {
            buildConfigField("String", "DEFAULT_SERVER_URL", "\"\"")
            buildConfigField("boolean", "DEV_OPTIONS", "false")
        }
        // 検証用の最適化ビルド。設定項目は debug と同じで、CPU（電池）の消費は release に近い
        create("field") {
            initWith(getByName("debug"))
            isDebuggable = false
            matchingFallbacks += "release"
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        // JVM のテストでは android.util.Log などが使えないので、呼ばれたら何もしないようにする
        unitTests.isReturnDefaultValues = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-service:2.11.1")

    implementation("androidx.camera:camera-core:1.7.0")
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("androidx.camera:camera-view:1.7.0")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // JVM のテストでは Android の org.json が使えない
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
