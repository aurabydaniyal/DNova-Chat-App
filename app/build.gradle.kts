plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.example.dnova"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.dnova"
        minSdk = 24
        targetSdk = 36
        versionCode = 2
        versionName = "1.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        javaCompileOptions {
            annotationProcessorOptions {
                arguments["room.schemaLocation"] = "$projectDir/schemas"
                arguments["room.incremental"] = "true"
            }
        }
    }

    buildFeatures {
        buildConfig = true
        viewBinding = true
    }

    buildTypes {
        debug {
            buildConfigField("String", "API_BASE_URL", "\"https://dnova-endpoints.vercel.app\"")
            buildConfigField("int", "DEFAULT_P2P_PORT", "47890")
            buildConfigField("long", "MAX_FILE_TRANSFER_BYTES", "104857600L")
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "src/main/keepRules/rules.keep"
            )
            buildConfigField("String", "API_BASE_URL", "\"https://dnova-endpoints.vercel.app\"")
            buildConfigField("int", "DEFAULT_P2P_PORT", "47890")
            buildConfigField("long", "MAX_FILE_TRANSFER_BYTES", "104857600L")
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    implementation(libs.activity.ktx)
    implementation(libs.appcompat)
    implementation(libs.constraintlayout)
    implementation(libs.material)
    implementation(libs.fragment)
    implementation(libs.recyclerview)
    implementation(libs.swiperefreshlayout)
    implementation(libs.core.splashscreen)

    implementation(libs.lifecycle.viewmodel)
    implementation(libs.lifecycle.livedata)
    implementation(libs.lifecycle.process)

    implementation(libs.room.runtime)
    annotationProcessor(libs.room.compiler)

    implementation(libs.okhttp)
    implementation(libs.gson)

    // Genuine WireGuard GoBackend + Android VpnService userspace tunnel
    implementation(libs.wireguard.tunnel)

    testImplementation(libs.junit)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.robolectric)
    testImplementation(libs.test.core)
    testImplementation(libs.room.testing)

    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.ext.junit)
}
