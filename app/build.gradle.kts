plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

android {
    namespace = "app.bag.messenger"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.bag.messenger"
        minSdk = 26
        targetSdk = 35
        // Retain supported phones and emulators; exclude obsolete JNA architectures.
        ndk { abiFilters += setOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86") }
        versionCode = 36
        versionName = "0.9.17"
        // Встроенный сервер BAG. Менять адрес можно в Настройки → Сервер (для опытных)
        buildConfigField("String", "DEFAULT_SERVER", "\"wss://bag.al29bag.site:8443\"")
        // Публичный STUN нужен только для обнаружения внешнего адреса; медиа идёт напрямую между устройствами
        buildConfigField("String", "STUN_URL", "\"stun:stun.l.google.com:19302\"")
    }

    // Постоянный ключ подписи (из секретов CI): обновления из приложения ставятся только поверх версий с тем же ключом
    val ksPath = System.getenv("BAG_KEYSTORE")
    if (ksPath != null) {
        signingConfigs {
            create("bag") {
                storeFile = file(ksPath)
                storePassword = System.getenv("BAG_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("BAG_KEY_ALIAS") ?: "bag"
                keyPassword = System.getenv("BAG_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            if (ksPath != null) signingConfig = signingConfigs.getByName("bag")
        }
        release {
            if (ksPath != null) signingConfig = signingConfigs.getByName("bag")
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    implementation(libs.zxing.core)
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation(libs.code.scanner)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    // Activity Result requires Fragment >= 1.3; older transitives still pulled 1.1.
    implementation("androidx.fragment:fragment:1.8.9")
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.navigation.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.okhttp)
    implementation("net.java.dev.jna:jna:5.18.1@aar")
    implementation("com.alphacephei:vosk-android:0.3.75")
    implementation(libs.webrtc)
    implementation(libs.haze)
    implementation(libs.backdrop)
    implementation(libs.haze.materials)
    implementation("androidx.camera:camera-core:1.4.1")
    implementation("androidx.camera:camera-camera2:1.4.1")
    implementation("androidx.camera:camera-lifecycle:1.4.1")
    implementation("androidx.camera:camera-video:1.4.1")
    implementation("androidx.camera:camera-view:1.4.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

// Push-уведомления (FCM) включаются, когда рядом лежит google-services.json из Firebase Console; без него приложение собирается как раньше
if (file("google-services.json").exists()) apply(plugin = "com.google.gms.google-services")
