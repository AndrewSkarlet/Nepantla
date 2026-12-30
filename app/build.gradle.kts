import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// ---------- Firma AndrewDev ----------
// En la PC: archivo keystore.properties en la raíz del proyecto (NO se sube a Git).
// En GitHub Actions: los secretos FIRMA_* (el flujo crea el archivo .jks al vuelo).
// Si no hay ninguno de los dos, se usa la firma de depuración de siempre.
val firmaLocal = Properties().apply {
    // Se busca en la raíz del proyecto o dentro de la carpeta app
    val archivo = listOf(rootProject.file("keystore.properties"), file("keystore.properties")).firstOrNull { it.exists() }
    archivo?.inputStream()?.use { load(it) }
}
fun datoFirma(clave: String, variable: String): String? =
    firmaLocal.getProperty(clave) ?: System.getenv(variable)?.takeIf { it.isNotBlank() }
val archivoFirma = datoFirma("archivo", "FIRMA_ARCHIVO")?.let { file(it) }?.takeIf { it.exists() }

// Commit actual (vacío si git no está disponible, p. ej. en una PC sin git en el PATH)
val commitGit: String = runCatching {
    providers.exec {
        commandLine("git", "rev-parse", "--short", "HEAD")
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim()
}.getOrDefault("")

android {
    namespace = "com.project.nepantla"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.project.nepantla"
        minSdk = 26
        targetSdk = 37
        // Qué número sube con cada cambio: docs/ESTADO-versiones.md. versionCode nunca baja, o Android no instala la APK encima
        versionCode = 36
        versionName = "0.34.1 Beta"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Commit de git con el que se compiló (va en los informes de diagnóstico)
        buildConfigField("String", "COMMIT_GIT", "\"$commitGit\"")
        // Versión de la interfaz (se sube a mano con cada entrega de cambios visuales)
        buildConfigField("String", "VERSION_INTERFAZ", "\"0.38.2\"")
    }

    signingConfigs {
        if (archivoFirma != null) {
            create("andrewdev") {
                storeFile = archivoFirma
                storePassword = datoFirma("clave", "FIRMA_CLAVE")
                keyAlias = datoFirma("alias", "FIRMA_ALIAS")
                keyPassword = datoFirma("claveAlias", "FIRMA_CLAVE_ALIAS")
            }
        }
    }

    buildTypes {
        // Con la firma AndrewDev, debug y rápida se pueden instalar una encima de
        // la otra y actualizar sin desinstalar (se conservan favoritos y ajustes)
        debug {
            signingConfigs.findByName("andrewdev")?.let { signingConfig = it }
        }
        release {
            signingConfigs.findByName("andrewdev")?.let { signingConfig = it }
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**", "org.bouncycastle.**", "com.google.zxing.**")
            }
        }
        // "Rápida": igual de optimizada que release (R8, sin depuración), pero firmada
        // con la llave de depuración para poder instalarla directo. Es la que se siente
        // fluida; la debug es solo para buscar errores.
        create("rapida") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.findByName("andrewdev") ?: signingConfigs.getByName("debug")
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
        buildConfig = true
        // IAvisoDac: lo que se le pide al servicio de Shizuku
        aidl = true
    }
    // Pruebas unitarias en la PC: las clases de Android devuelven valores vacíos
    // en vez de fallar (las pruebas solo tocan lógica pura y org.json real)
    testOptions {
        unitTests.isReturnDefaultValues = true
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
    // Media3 solo para la sesión, la notificación y la interfaz Player (trae media3-common).
    // ExoPlayer se retiró en 0.13.0: Nepantla Core es el único motor.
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
    // Entre teléfonos: emparejar con un código corto (J-PAKE). Solo se usa eso; R8 quita el resto (packageScope)
    implementation("org.bouncycastle:bcprov-jdk18on:1.87")
    // El QR para emparejar: dibujarlo, y leerlo si la cámara del teléfono no abre el enlace
    implementation("com.google.zxing:core:3.6.0")
    // Avisarle a Android que el DAC volvió, con el permiso de adb (AvisoDac). Opcional: sin Shizuku, se reconecta el cable
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    testImplementation(libs.junit)
    // Certificados para las pruebas de la conexión en la PC (en el teléfono los hace Android)
    testImplementation("org.bouncycastle:bcpkix-jdk18on:1.87")
    testImplementation("org.json:json:20240303") // org.json real (el de android.jar es un esqueleto)
    // SQLite real en la PC para probar el SQL de los ecualizadores guardados (0.16.0)
    testImplementation("org.xerial:sqlite-jdbc:3.55.0.0")
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}

// Todo lo que entra al APK (también lo que traen las librerías), para que LicenciasTest compruebe que tiene su licencia.
// De release: la de depuración agrega herramientas que no se reparten
tasks.withType<Test>().configureEach {
    val modulos = configurations.getByName("releaseRuntimeClasspath").incoming.resolutionResult.rootComponent.map { raiz ->
        val vistos = sortedSetOf<String>()
        val porVer = ArrayDeque(listOf(raiz))
        while (porVer.isNotEmpty()) {
            porVer.removeFirst().dependencies.filterIsInstance<org.gradle.api.artifacts.result.ResolvedDependencyResult>().forEach { d ->
                val m = d.selected.moduleVersion
                if (m != null && vistos.add("${m.group}:${m.name}:${m.version}")) porVer.add(d.selected)
            }
        }
        vistos.joinToString(",")
    }
    inputs.property("modulosDelApk", modulos)
    doFirst { (this as Test).systemProperty("nepantla.modulos", modulos.get()) }
    // Que GitHub diga qué faltó, y no solo en qué línea
    testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

// ---------- Motor Nepantla en la PC ----------
// Si la PC tiene Rust y cargo-ndk instalados, Android Studio compila el motor
// (carpeta motor/) antes de cada compilación de la app y lo mete al APK.
// Sin Rust, se omite y la app no puede reproducir (avisa «motor no disponible»).
val cargoNdk = File(System.getProperty("user.home"), ".cargo/bin")
    .let { File(it, "cargo-ndk.exe").exists() || File(it, "cargo-ndk").exists() }
val enGitHub = System.getenv("CI") != null
val compilarMotor = tasks.register<Exec>("compilarMotor") {
    group = "nepantla"
    description = "Compila el motor de audio en Rust para el teléfono (arm64)"
    workingDir = rootProject.file("motor")
    commandLine(
        "cargo", "ndk", "-t", "arm64-v8a", "-P", "26",
        "-o", file("src/main/jniLibs").absolutePath, "build", "--release"
    )
    enabled = cargoNdk && !enGitHub
    // El NDK más nuevo instalado desde el SDK Manager de Android Studio
    val sdk = Properties().apply {
        rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
    }.getProperty("sdk.dir")
    val ndk = System.getenv("ANDROID_NDK_HOME")?.let(::File)?.takeIf { it.isDirectory }
        ?: File(sdk ?: "", "ndk").listFiles()?.filter { it.isDirectory }?.maxByOrNull { it.name }
    ndk?.let { environment("ANDROID_NDK_HOME", it.absolutePath) }
    // libopus (opusic-sys) se compila con CMake: el del SDK Manager (trae Ninja). Con Ninja
    // como generador; sin eso, en Windows CMake intenta Visual Studio y falla con el NDK.
    val cmakeSdk = File(sdk ?: "", "cmake").listFiles()?.filter { File(it, "bin").isDirectory }?.maxByOrNull { it.name }
    val ruta = System.getenv("PATH") ?: ""
    val cmakeEnRuta = ruta.split(File.pathSeparator).any { File(it, "cmake").exists() || File(it, "cmake.exe").exists() }
    cmakeSdk?.let {
        environment("PATH", File(it, "bin").absolutePath + File.pathSeparator + ruta)
        environment("CMAKE_GENERATOR", "Ninja")
    }
    // Un error claro antes de que falle «opusic-sys» sin explicar qué falta (ver README)
    // Sin cpal/Oboe ya no hace falta libc++_shared.so; cargo ndk no borra la que dejó una
    // compilación anterior en jniLibs (fuera de git), y entraría al APK
    val libcxxVieja = file("src/main/jniLibs/arm64-v8a/libc++_shared.so")
    doFirst {
        libcxxVieja.delete()
        val faltan = buildList {
            if (ndk == null) add("el NDK de Android (SDK Manager › SDK Tools › NDK (Side by side), o ANDROID_NDK_HOME)")
            if (cmakeSdk == null && !cmakeEnRuta) add("CMake 3.22 o más nuevo (SDK Manager › SDK Tools › CMake, o en el PATH)")
        }
        if (faltan.isNotEmpty()) {
            throw GradleException("Para compilar el motor Nepantla (Rust) falta: " + faltan.joinToString("; ") +
                ". Requisitos completos en el README (sección «Compilar en la PC»).")
        }
    }
}
tasks.named("preBuild") { dependsOn(compilarMotor) }
