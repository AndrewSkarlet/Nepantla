plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.chaquo.python")
}

// Tu firma. Si no pones una, se usa la de depuración, que cambia en cada PC: para actualizar habría que desinstalar
val firma = System.getenv("FIRMA_ARCHIVO")?.let { file(it) }?.takeIf { it.exists() }

android {
    namespace = "com.project.nepantla.descargador"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        // En tu extensión, el tuyo: dos apps no pueden tener el mismo
        applicationId = "com.project.nepantla.descargador"
        // Desde Android 10 se guarda en Descargas sin pedir permiso
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0 Beta"
        // Cada procesador lleva su copia de Python. Los teléfonos de hoy son arm64; el emulador de una PC, x86_64
        ndk { abiFilters += providers.gradleProperty("procesador").getOrElse("arm64-v8a") }
    }

    signingConfigs {
        if (firma != null) create("propia") {
            storeFile = firma
            storePassword = System.getenv("FIRMA_CLAVE")
            keyAlias = System.getenv("FIRMA_ALIAS")
            keyPassword = System.getenv("FIRMA_CLAVE_ALIAS")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("propia") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures { compose = true }
    // QuickJS es un programa, no una biblioteca: tiene que quedar como archivo en el teléfono para poder ejecutarse
    packaging { jniLibs { useLegacyPackaging = true } }
}

chaquopy {
    defaultConfig {
        version = "3.13"
        pip { install("-r", "requirements.txt") }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.02.01"))
    implementation("androidx.activity:activity-compose:1.8.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.core:core-ktx:1.10.1")
}
