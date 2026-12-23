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
        manifestPlaceholders["yejianLabel"] = "@string/app_name"
        minSdk = 26
        targetSdk = 36
        versionCode = 34
        versionName = "1.0.34"
    }

    val wordDrawPreview = providers.gradleProperty("wordDrawPreview").orNull == "true"
    buildTypes {
        if (providers.gradleProperty("levelReviewPreview").orNull == "true") {
            getByName("debug") {
                applicationIdSuffix = ".agent34"
                manifestPlaceholders["yejianLabel"] = "页间·AI 对话导入体验"
                versionNameSuffix = "-import-preview"
            }
        }
        if (wordDrawPreview) {
            getByName("debug") {
                applicationIdSuffix = ".drawpreview"
                versionNameSuffix = "-draw-preview"
            }
        }
        release {
            // R8：Compose 在未优化的 APK 里有大量 lambda / 内联开销，开启后滚动与启动明显更流畅、体积更小。
            // 不混淆（-dontobfuscate，见 proguard-rules.pro），只做代码优化与裁剪，降低反射 / 序列化风险。
            isMinifyEnabled = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true; buildConfig = true }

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
    implementation("androidx.work:work-runtime-ktx:2.10.1")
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
    implementation(libs.compose.ui.tooling.preview)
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
