import java.util.Properties

plugins {
    id("com.android.application")
}

val local = Properties().apply {
    rootProject.file("local.properties").inputStream().use(::load)
}

android {
    namespace = "app.stationalarm"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "app.stationalarm"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"

        // Empty key means the app uses OpenStreetMap only.
        val mapsKey = local.getProperty("GOOGLE_MAPS_API_KEY", "").trim()
        buildConfigField("String", "MAPS_API_KEY", "\"$mapsKey\"") // For the search
        manifestPlaceholders["MAPS_API_KEY"] = mapsKey // For the map
    }

    // One signing key for debug and release, so the Google key restriction (package + SHA-1) fits both.
    signingConfigs {
        create("station") {
            storeFile = rootProject.file("station-alarm.jks")
            storePassword = local.getProperty("SIGNING_PASSWORD")
            keyAlias = "station-alarm"
            keyPassword = local.getProperty("SIGNING_PASSWORD")
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("station")
        }
        release {
            signingConfig = signingConfigs.getByName("station")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    // One small APK per phone type: 64-bit, and 32-bit for some budget phones.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = false
        }
    }

    buildFeatures {
        buildConfig = true
        viewBinding = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        disable += "LogNotTimber" // The free map brings Timber along. This app does not use it.
    }

    // Lets the tests run the service and the screens on the Mac, without a phone.
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.maxParallelForks = 3 }
    }
}

dependencies {
    implementation("com.google.android.gms:play-services-location:21.4.0")
    implementation("com.google.android.gms:play-services-maps:20.1.0")
    // The free map. The OpenGL version, because the default one needs Vulkan.
    implementation("org.maplibre.gl:android-sdk-opengl:13.8.1")
    implementation("com.google.android.material:material:1.14.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
}
