import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.muyun.yunyin.tv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.muyun.yunyin.tv"
        // 需求：Android 4.4（API 19）及以上。UI 全部用 View 体系，播放器用 ExoPlayer2。
        // Android 4.0-4.3（API 14-18）不再支持，详见 README。
        minSdk = 19
        targetSdk = 35
        versionCode = 530
        versionName = "5.3.0"

        vectorDrawables { useSupportLibrary = true }
        multiDexEnabled = true

        buildConfigField("String", "UPDATE_REPO", "\"zy2270561173/qqmusic-relay\"")
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // 部分依赖（ExoPlayer/Guava）用到 Java 8 集合 API，旧设备需要脱糖
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/DEPENDENCIES",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
                "/META-INF/*.kotlin_module"
            )
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.addAll(
            "-opt-in=kotlin.RequiresOptIn"
        )
    }
}

dependencies {
    // AndroidX（appcompat 1.6.x 仍支持 API 14）
    implementation("androidx.multidex:multidex:2.0.1")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("androidx.core:core-ktx:1.12.0")

    // 播放：ExoPlayer2（API 16+）
    implementation("com.google.android.exoplayer:exoplayer-core:2.19.1")
    implementation("com.google.android.exoplayer:exoplayer-ui:2.19.1")

    // 网络：OkHttp 3.14 + Retrofit 2.9（兼容老设备，不使用 OkHttp 4）
    implementation("com.squareup.okhttp3:okhttp:3.12.13")
    implementation("com.squareup.okhttp3:logging-interceptor:3.12.13")
    implementation("com.squareup.retrofit2:retrofit:2.6.2")

    // Android 4.4 自带 Provider 默认不启用 TLS 1.2；内置 Conscrypt 提供现代 TLS（HTTPS 中转必需）
    implementation("org.conscrypt:conscrypt-android:2.5.2")

    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // 图片：Glide 4（API 14+）
    implementation("com.github.bumptech.glide:glide:4.16.0")

    // 二维码（纯 Java，无 Android 依赖）
    implementation("com.google.zxing:core:3.5.3")

    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}

