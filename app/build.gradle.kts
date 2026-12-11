plugins { id("com.android.application") }

android {
    namespace = "com.shadowedveer.aegis"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.shadowedveer.aegis"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    signingConfigs {
        create("aegis") {
            storeFile = file(System.getenv("AEGIS_KEYSTORE") ?: "aegis.keystore")
            storePassword = System.getenv("AEGIS_KEY_PASS") ?: ""
            keyAlias = "aegis"
            keyPassword = System.getenv("AEGIS_KEY_PASS") ?: ""
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("aegis")
        }
        debug { signingConfig = signingConfigs.getByName("aegis") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
