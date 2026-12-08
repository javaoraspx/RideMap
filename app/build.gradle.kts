import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
}

// Secrets are injected by GitHub Actions into local.properties.
// For local builds, put the same keys in local.properties (git-ignored).
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun secret(key: String): String =
    System.getenv(key)?.takeIf { it.isNotBlank() }
        ?: localProps.getProperty(key)?.takeIf { it.isNotBlank() }
        ?: project.findProperty(key)?.toString()?.takeIf { it.isNotBlank() }
        ?: ""

val amapKey = secret("AMAP_KEY")
val keystorePath = secret("KEYSTORE_FILE")
val keystorePassword = secret("KEYSTORE_PASSWORD")
val keyAliasName = secret("KEY_ALIAS").ifBlank { "ridemap" }
// 该 keystore 的 storePassword 与 keyPassword 相同；Secret 缺失时回退到 storePassword
val keyPassword = secret("KEY_PASSWORD").ifBlank { keystorePassword }
val hasReleaseKeystore = keystorePath.isNotBlank() && rootProject.file(keystorePath).exists()

logger.lifecycle("Signing diag: keystoreFile=${keystorePath.isNotBlank()} storePw=${keystorePassword.isNotBlank()} alias=${keyAliasName.isNotBlank()} keyPw=${keyPassword.isNotBlank()}")

android {
    namespace = "com.hello.ridemap"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.hello.ridemap"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        // 高德 10.x+ 仅提供 armeabi-v7a / arm64-v8a
        ndk {
            abiFilters += listOf("armeabi-v7a", "arm64-v8a")
        }

        manifestPlaceholders["AMAP_KEY"] = amapKey
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = rootProject.file(keystorePath)
                storePassword = keystorePassword
                keyAlias = keyAliasName
                keyPassword = keyPassword
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseKeystore) signingConfig = signingConfigs.getByName("release")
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
        viewBinding = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.coordinatorlayout:coordinatorlayout:1.2.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.fragment:fragment-ktx:1.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-livedata-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // 高德导航合包：内含 3D 地图 + 定位 + 搜索，禁止再单独引入 3dmap/search/location
    implementation("com.amap.api:navi-3dmap-location-search:11.3.100_3dmap11.3.100_loc11.3.101_sea9.8.1")
}
