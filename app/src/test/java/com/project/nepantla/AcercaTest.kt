package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// Interfaz 1.2.0 #17: Acerca de
class AcercaTest {
    @Test
    fun laVersionDeSymphoniaEsLaDelMotor() {
        val cargo = File("../motor/Cargo.toml").readText()
        assertTrue(Regex("""symphonia = \{ version = "${Regex.escape(VERSION_SYMPHONIA)}"""").containsMatchIn(cargo))
        // El repositorio oficial en ese commit, o la publicada sin nada más. Nunca un fork
        val fijados = cargo.substringAfter("[patch.crates-io]", "").substringBefore("\n[").lines().filter { it.startsWith("symphonia") }
        val esperados = COMMIT_SYMPHONIA?.let { commit ->
            listOf("symphonia", "symphonia-core").map { Regex("$it = \\{ git = \"https://github.com/pdeljanov/Symphonia\", rev = \"$commit[0-9a-f]{33}\" \\}") }
        }.orEmpty()
        assertEquals(esperados.size, fijados.size)
        assertTrue(esperados.zip(fijados).all { (forma, linea) -> forma.matches(linea) })
    }

    // Lo que dice «Acerca de» es lo que de verdad se compila
    @Test
    fun lasVersionesDelEcosistemaSonLasDelMotor() {
        assertEquals(setOf(VERSION_CODECS), enCargoLock("nepantla-codecs"))
        assertEquals(setOf(VERSION_CUICLATL), enCargoLock("nepantla-cuiclatl"))
    }

    @Test
    fun lasVersionesExternasSonLasQueSeUsan() {
        val dicha = (CREDITOS_INTERFAZ + CREDITOS_MOTOR).associate { it.nombre to it.version }
        val mal = mutableListOf<String>()
        fun comparar(nombre: String, usadas: Set<String>) { if (dicha.getValue(nombre) !in usadas) mal += "$nombre dice ${dicha[nombre]} y se usa $usadas" }

        mapOf("ape-decoder" to "ape-decoder", "Rubato y audioadapter" to "rubato", "ebur128" to "ebur128", "rusty-chromaprint" to "rusty-chromaprint")
            .forEach { (nombre, paquete) -> comparar(nombre, enCargoLock(paquete)) }
        // Lo que se compila desde motor/terceros
        val componentes = leerComponentes(File("src/main/assets/$CARPETA_LICENCIAS/indice.json").readText())
        listOf("libsoxr", "WavPack", "Signalsmith Stretch").forEach { n -> comparar(n, setOfNotNull(componentes.single { it.nombre == n }.version)) }
        // libopus va dentro de opusic-sys, que lleva otro número: si sube, se mira cuál trae (opus/package_version)
        assertEquals(setOf("0.7.9"), enCargoLock("opusic-sys"))

        comparar("Kotlin", setOf(Regex("""(?m)^kotlin = "(.+)"""").find(File("../gradle/libs.versions.toml").readText())!!.groupValues[1]))
        // La que eligió Gradle, que puede ser más nueva que la pedida. La lista la pasa app/build.gradle.kts
        val delApk = System.getProperty("nepantla.modulos").orEmpty().split(',').filter { it.isNotEmpty() }
            .groupBy({ it.substringBeforeLast(':') }, { it.substringAfterLast(':') })
        mapOf(
            "Jetpack Compose" to "androidx.compose:compose-bom", "Media3 Session" to "androidx.media3:media3-session",
            "Material Components" to "com.google.android.material:material", "Haze, de Chris Banes" to "dev.chrisbanes.haze:haze",
            "Bouncy Castle" to "org.bouncycastle:bcprov-jdk18on", "ZXing" to "com.google.zxing:core", "Shizuku API" to "dev.rikka.shizuku:api"
        ).forEach { (nombre, modulo) -> comparar(nombre, delApk[modulo].orEmpty().toSet()) }
        assertTrue(mal.joinToString("\n"), mal.isEmpty())
    }

    // Cada parte sube por su lado, y lo último de cada una está en Novedades
    @Test
    fun lasNovedadesEmpiezanPorLasVersionesDeHoy() {
        val motor = Regex("""(?m)^version = "(.+)"""").find(File("../motor/Cargo.toml").readText())!!.groupValues[1]
        fun ultima(parte: String) = NOVEDADES.first { it.first.startsWith("$parte ") }.first
        assertEquals("Nepantla ${BuildConfig.VERSION_NAME}", ultima("Nepantla"))
        assertEquals("Interfaz ${BuildConfig.VERSION_INTERFAZ}", ultima("Interfaz"))
        assertEquals("Motor $motor", ultima("Motor"))
    }

    // El de fuera de la app cuenta también la versión de hoy, y arriba de todas
    @Test
    fun elRegistroDeCambiosEmpiezaPorLaVersionDeHoy() {
        val primera = File("../CHANGELOG.md").readLines().first { it.startsWith("## ") }
        assertEquals("## " + BuildConfig.VERSION_NAME.substringBefore(' '), primera)
    }

    // Una APK con un número menor que el de la instalada no se deja instalar encima
    @Test
    fun elNumeroInternoNoBaja() = assertTrue(BuildConfig.VERSION_CODE >= 3)

    private fun enCargoLock(paquete: String): Set<String> =
        Regex("""name = "${Regex.escape(paquete)}"\nversion = "(.+)"""").findAll(File("../motor/Cargo.lock").readText().replace("\r\n", "\n"))
            .map { it.groupValues[1] }.toSet()

    @Test
    fun losCreditosIncluyenLoQuePideCadaLicencia() {
        val todos = (CREDITOS_INTERFAZ + CREDITOS_MOTOR).associate { it.nombre to it.licencia }
        assertEquals("MIT", todos["Signalsmith Stretch"])
        assertEquals("LGPL 2.1", todos["libsoxr"])
        assertEquals("MPL 2.0", todos["Symphonia"])
        assertEquals(CREDITOS_INTERFAZ.size + CREDITOS_MOTOR.size, todos.size) // sin repetidos
    }

    @Test
    fun losDatosDelEquipoNoLlevanNadaPersonal() {
        assertEquals("Nepantla 1.2.0 · Motor 0.28.0 · Interfaz 1.2.0 · LG G8 · Android 14", datosDelEquipo("1.2.0", "0.28.0", "1.2.0", "LG G8", "14"))
        assertTrue("no disponible" in datosDelEquipo("1", null, "1", "x", "14"))
    }
}
