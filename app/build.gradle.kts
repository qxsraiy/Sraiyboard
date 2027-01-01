plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "cn.xtay.sraiy.board"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "cn.xtay.sraiy.board"
        minSdk = 26
        targetSdk = 37
        versionCode = 6
        versionName = "1.1.4"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            val ksPath = System.getenv("SRAIYBOARD_KEYSTORE") ?: "../../Sraiy1/app/sraiysha1"
            storeFile = file(ksPath)
            storePassword = System.getenv("SRAIY_STORE_PASS")
            keyAlias = "sraiy"
            keyPassword = System.getenv("SRAIY_KEY_PASS")
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    compileOnly("io.github.libxposed:api:102.0.0")
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}
