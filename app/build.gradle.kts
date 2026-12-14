plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "app.yejian.english"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "app.yejian.english"
        minSdk = 26
        targetSdk = 36
        versionCode = 12
        versionName = "1.0.12"
    }

    // 可选 release 签名：传入 -PyejianReleaseKeystore=<keystore 路径>（配套 -PyejianReleaseStorePassword / -PyejianReleaseKeyAlias / -PyejianReleaseKeyPassword）时创建 release 签名配置；
    // 未传 property 时保持原有回退 debug 签名，保证默认构建仍可正常求值。
    // 回退 debug 签名仅供本地调试，不可上架/正式分发。
    val releaseKeystorePath = (project.findProperty("yejianReleaseKeystore") as String?)?.takeIf { it.isNotBlank() }
    val releaseSigning = releaseKeystorePath?.let { path ->
        signingConfigs.create("release") {
            storeFile = project.file(path)
            storePassword = project.findProperty("yejianReleaseStorePassword")?.toString()
            keyAlias = project.findProperty("yejianReleaseKeyAlias")?.toString()
            keyPassword = project.findProperty("yejianReleaseKeyPassword")?.toString()
        }
    }

    buildTypes {
        release {
            // R8：Compose 在未优化的 APK 里有大量 lambda / 内联开销，开启后滚动与启动明显更流畅、体积更小。
            // 不混淆（-dontobfuscate，见 proguard-rules.pro），只做代码优化与裁剪，降低反射 / 序列化风险。
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = releaseSigning ?: signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }

    packaging {
        dex { useLegacyPackaging = true }
    }

    testOptions {
        unitTests.all { it.useJUnitPlatform() }
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.savedstate)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    debugImplementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.okhttp)
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(platform(libs.junit.bom))
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation("com.squareup.okhttp3:mockwebserver3:5.5.1")
    testImplementation("org.xerial:sqlite-jdbc:3.41.2.2")
    // 截图：Robolectric 在 JVM 上渲染 Compose（不需要模拟器）
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation("junit:junit:4.13.2")
    testRuntimeOnly("org.junit.vintage:junit-vintage-engine")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test:core:1.7.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
