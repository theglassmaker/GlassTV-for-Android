plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.glasstv.launcher"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.glasstv.launcher"
        minSdk = 26
        targetSdk = 35
        versionCode = 21
        versionName = "1.0"
    }

    buildTypes {
        release {
            // R8 matters more on a TV box than a phone: the Streamer's CPU is weak.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signed with the debug key so the release APK installs straight
            // onto the TV without setting up a keystore first.
            signingConfig = signingConfigs.getByName("debug")
        }
        // Debug's signing without debug's brakes, same as GlassCast's "fast".
        // Build Variants → app → fast. Judge smoothness here, never in debug.
        create("fast") {
            initWith(getByName("debug"))
            isDebuggable = false
            matchingFallbacks += listOf("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    // Has Android compile GlassTV ahead of time (src/main/baseline-prof.txt), so the first minute isn't the slow one.
    implementation(libs.androidx.profileinstaller)
}
