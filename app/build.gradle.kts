plugins {
    id("com.android.application")
}

android {
    namespace = "io.github.nulldrf.bellerophon"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.nulldrf.bellerophon"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    compileOnly("io.github.libxposed:api:102.0.0")
}
