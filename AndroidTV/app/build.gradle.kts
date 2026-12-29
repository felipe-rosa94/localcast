import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.localcast.tv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.localcast.tv"
        minSdk = 24
        targetSdk = 35
        versionCode = 7
        versionName = "0.3.4"
    }

    val keystoreFile = rootProject.file("keystore.properties")
    if (keystoreFile.exists()) {
        val props = Properties().apply { keystoreFile.inputStream().use { load(it) } }
        signingConfigs {
            create("release") {
                storeFile = file(props.getProperty("storeFile"))
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            }
        }
    }

    flavorDimensions += "device"
    productFlavors {
        create("padrao") {
            dimension = "device"
            buildConfigField("boolean", "BYTE_BUFFER_DECODER", "false")
            buildConfigField("boolean", "UPDATES_ENABLED", "true")
            buildConfigField("boolean", "STATS_LOG", "false")
            buildConfigField("boolean", "DECOUPLE_AV_SYNC", "false")
        }
        create("projetor") {
            dimension = "device"
            applicationIdSuffix = ".projetor"
            versionNameSuffix = "-projetor"
            ndk { abiFilters += "armeabi-v7a" }
            buildConfigField("boolean", "BYTE_BUFFER_DECODER", "true")
            buildConfigField("boolean", "UPDATES_ENABLED", "false")
            buildConfigField("boolean", "STATS_LOG", "true")
            buildConfigField("boolean", "DECOUPLE_AV_SYNC", "true")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfigs.findByName("release")?.let { signingConfig = it }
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
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.tv.material)
    implementation(libs.java.websocket)
    implementation(libs.stream.webrtc)
}
