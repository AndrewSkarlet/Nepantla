import java.util.Properties

// Nepantla Sonda: herramienta aparte que mapea el audio del teléfono y genera un informe.
// No reproduce música ni sonido audible y no depende de :app ni de Core (motor/).

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val versionSonda = "0.1.0"

// ---------- Firma AndrewDev (la misma de :app) ----------
// En la PC: keystore.properties en la raíz del proyecto, en app/ o en sonda/ (NO se sube a Git).
// En GitHub Actions: los secretos FIRMA_* (el flujo crea el archivo .jks al vuelo).
// Si no hay ninguno de los dos, se usa la firma de depuración.
val archivoPropiedadesFirma = listOf(
    rootProject.file("keystore.properties"),
    rootProject.file("app/keystore.properties"),
    file("keystore.properties"),
).firstOrNull { it.exists() }
val firmaLocal = Properties().apply {
    archivoPropiedadesFirma?.inputStream()?.use { load(it) }
}
fun datoFirma(clave: String, variable: String): String? =
    firmaLocal.getProperty(clave) ?: System.getenv(variable)?.takeIf { it.isNotBlank() }
val archivoFirma: File? = datoFirma("archivo", "FIRMA_ARCHIVO")?.let { ruta ->
    // Ruta absoluta tal cual; si es relativa, junto a keystore.properties, luego app/ y la raíz
    val directa = File(ruta)
    if (directa.isAbsolute) directa else listOfNotNull(
        archivoPropiedadesFirma?.parentFile?.let { File(it, ruta) },
        rootProject.file("app/$ruta"),
        rootProject.file(ruta),
    ).firstOrNull { it.exists() }
}?.takeIf { it.exists() }

// Commit actual (vacío si git no está disponible)
val commitGit: String = runCatching {
    providers.exec {
        commandLine("git", "rev-parse", "--short", "HEAD")
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim()
}.getOrDefault("")

// NDK y CMake: el más nuevo instalado en el SDK (en la PC y en GitHub Actions).
// Así no se descarga una versión fija que no esté instalada.
val dirSdk: File? = (Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}.getProperty("sdk.dir") ?: System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT"))
    ?.let(::File)?.takeIf { it.isDirectory }
fun versionMasNueva(sub: String): String? =
    File(dirSdk ?: File(""), sub).listFiles()?.filter { it.isDirectory }
        ?.map { it.name }?.filter { n -> n.first().isDigit() }
        ?.maxWithOrNull(compareBy<String>({ it.split('.').getOrNull(0)?.toIntOrNull() ?: 0 },
            { it.split('.').getOrNull(1)?.toIntOrNull() ?: 0 },
            { it.split('.').getOrNull(2)?.toIntOrNull() ?: 0 }))
val ndkInstalado = versionMasNueva("ndk")
val cmakeInstalado = versionMasNueva("cmake")

android {
    namespace = "com.project.nepantla.sonda"
    compileSdk {
        version = release(37)
    }
    ndkInstalado?.let { ndkVersion = it }

    defaultConfig {
        applicationId = "com.project.nepantla.sonda"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = versionSonda

        buildConfigField("String", "VERSION_SONDA", "\"$versionSonda\"")
        buildConfigField("String", "COMMIT_GIT", "\"$commitGit\"")

        ndk {
            // El G8 y el Moto son arm64; x86_64 para el emulador
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++17", "-Wall")
            }
        }

    }

    // AAudio (JNI pequeño): sonda_aaudio.cpp
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            cmakeInstalado?.let { version = it }
        }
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
        debug {
            signingConfigs.findByName("andrewdev")?.let { signingConfig = it }
        }
        release {
            signingConfigs.findByName("andrewdev")?.let { signingConfig = it }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true
    }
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
    // Nivel 2: comandos como shell (dumpsys) a través de Shizuku (UserService)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    testImplementation(libs.junit)
    testImplementation("org.json:json:20240303") // org.json real (el de android.jar es un esqueleto)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
