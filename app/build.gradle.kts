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

// 高德 Key 改为 App 内设置页运行时配置，APK 不再注入 Key
// 版本与 Release tag(v1.0.<构建号>) 统一，修复检查更新误报
val buildNumber = (System.getenv("BUILD_NUMBER") ?: "1").toIntOrNull() ?: 1
val appVersionName = "1.0.$buildNumber"
val keystorePath = secret("KEYSTORE_FILE")
val keystorePassword = secret("KEYSTORE_PASSWORD")
val keyAliasName = secret("KEY_ALIAS").ifBlank { "ridemap" }
// 该 keystore 的 storePassword 与 keyPassword 相同；Secret 缺失时回退到 storePassword
val signKeyPassword = secret("KEY_PASSWORD").ifBlank { keystorePassword }
val hasReleaseKeystore = keystorePath.isNotBlank() && rootProject.file(keystorePath).exists()

logger.lifecycle("Signing diag: keystoreFile=${keystorePath.isNotBlank()} storePw=${keystorePassword.isNotBlank()} alias=${keyAliasName.isNotBlank()} keyPw=${signKeyPassword.isNotBlank()}")

android {
    namespace = "com.hello.ridemap"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.hello.ridemap"
        minSdk = 24
        targetSdk = 35
        versionCode = buildNumber
        versionName = appVersionName

        // 仅保留 arm64-v8a：现代真机均支持，显著减小 APK 体积
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        create("release") {
            storeFile = rootProject.file(keystorePath)
            storePassword = keystorePassword
            keyAlias = keyAliasName
            keyPassword = signKeyPassword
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
            signingConfig = signingConfigs.getByName("release")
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

    // APK 文件名带版本号，如 RideMap-v1.0.9.apk
    applicationVariants.all {
        outputs.all {
            val output = this as com.android.build.gradle.internal.api.BaseVariantOutputImpl
            output.outputFileName = "RideMap-v$appVersionName.apk"
        }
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
