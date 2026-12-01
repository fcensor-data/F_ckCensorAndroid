plugins {
    id("com.android.application")
}

android {
    namespace = "app.fckcensor.module"
    compileSdk = 34

    defaultConfig {
        applicationId = "app.fckcensor.module"
        minSdk = 26
        targetSdk = 34
        versionCode = 2
        versionName = "0.1.1"
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        release {
            // модуль маленький, а сжатие ломает имена, по которым его находит загрузчик
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    compileOnly("de.robv.android.xposed:api:82")
}
