import com.android.build.api.dsl.ApplicationExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension

buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        classpath("com.android.tools.build:gradle:8.13.1")
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.2.10")
    }
}

apply(plugin = "com.android.application")
apply(plugin = "org.jetbrains.kotlin.android")

configure<ApplicationExtension> {
    namespace = "com.livingroom.player"
    compileSdk = 36

    defaultConfig {
        applicationId = "ai.stella.androidtv.player"
        minSdk = 31
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    androidResources {
        noCompress += "onnx"
    }
}

configure<KotlinAndroidProjectExtension> {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    add("implementation", files("third-party/libvlc/libvlc-lgpl.aar"))
    add("implementation", "androidx.media3:media3-inspector-frame:1.10.1")
    add("implementation", "androidx.media3:media3-exoplayer:1.10.1")
    add("implementation", "com.microsoft.onnxruntime:onnxruntime-android:1.22.0")
    add("implementation", "com.hierynomus:smbj:0.14.0")
    add("implementation", "androidx.work:work-runtime:2.10.5")
    add("implementation", "com.squareup.okhttp3:okhttp-android:5.2.1")
}
