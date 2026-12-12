import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val keystoreProps = Properties().apply {
    val propsFile = rootProject.file("keystore.properties")
    if (propsFile.exists()) propsFile.reader(Charsets.UTF_8).use { load(it) }
}

fun signingProp(name: String, env: String): String? =
    keystoreProps.getProperty(name) ?: System.getenv(env)

android {
    namespace = "com.yc.limitreminder"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.yc.limitreminder"
        minSdk = 26
        targetSdk = 33
        versionCode = 9
        versionName = "1.0.9"
    }

    signingConfigs {
        create("self") {
            storeFile = file(signingProp("storeFile", "KEYSTORE_FILE") ?: "keystore-missing.jks")
            storePassword = signingProp("storePassword", "KEYSTORE_PASSWORD")
            keyAlias = signingProp("keyAlias", "KEY_ALIAS")
            keyPassword = signingProp("keyPassword", "KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("self")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:aidl:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
