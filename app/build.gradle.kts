plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.project.nepantla"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.project.nepantla"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
        // "Rápida": igual de optimizada que release (R8, sin depuración), pero firmada
        // con la llave de depuración para poder instalarla directo. Es la que se siente
        // fluida; la debug es solo para buscar errores.
        create("rapida") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            matchingFallbacks += listOf("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-session:1.11.1")
    // Formas Material Expressive (galleta, trébol, flor...) y sus transformaciones
    implementation("androidx.graphics:graphics-shapes:1.0.1")
    // Extrae los colores de las portadas para pintar la interfaz
    implementation("androidx.palette:palette-ktx:1.0.0")
    // Utilidades de color de Material You (HCT, esquemas dinámicos, Score) para el
    // motor de color opcional "HCT"
    implementation("com.google.android.material:material:1.12.0")
    // Instala al abrir los perfiles precompilados que ya traen Compose y AndroidX:
    // menos tirones en los primeros segundos
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    // Desenfoque real de lo que hay detrás (mini reproductor de vidrio esmerilado)
    implementation("dev.chrisbanes.haze:haze:1.7.2")
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}