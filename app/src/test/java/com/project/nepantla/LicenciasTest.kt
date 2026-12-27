package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// Que cada pieza de la app lleve su licencia, y que no se queden viejas. Si algo falla: python3 tools/licencias/generar.py
class LicenciasTest {
    private val carpeta = File("src/main/assets/$CARPETA_LICENCIAS")
    private val componentes = leerComponentes(File(carpeta, "indice.json").readText())
    private fun texto(nombre: String) = File(carpeta, "textos/${componentes.single { it.nombre == nombre }.texto}").readText()

    @Test
    fun cadaComponenteTieneSuTextoYSuEnlace() {
        componentes.forEach { c ->
            assertTrue(c.nombre, File(carpeta, "textos/${c.texto}").readText().length > 400)
            assertTrue(c.nombre, Regex("https?://.+").matches(c.codigo))
        }
        val usados = componentes.map { it.texto }.toSet()
        assertEquals(usados, File(carpeta, "textos").list()!!.toSet())
        // Las claves de las filas de la pantalla no se repiten
        assertEquals(componentes.size, componentes.map { it.nombre to it.version }.toSet().size)
    }

    // Todo lo de Kotlin y Android que entra al APK, también lo que traen otras. La lista la pasa app/build.gradle.kts
    @Test
    fun loDeAndroidEstaCubierto() {
        val delApk = System.getProperty("nepantla.modulos").orEmpty().split(',').filter { it.isNotEmpty() }.map { it.substringBeforeLast(':') }
        assertTrue("Gradle no pasó la lista", delApk.size > 20)
        val cubiertos = componentes.flatMap { it.modulos }
        fun cubre(c: String, m: String) = m == c || m.startsWith("$c:") || m.startsWith("$c.")
        val sin = delApk.filterNot { m -> cubiertos.any { cubre(it, m) } }
        val sobran = cubiertos.filterNot { c -> delApk.any { cubre(c, it) } }
        assertTrue("Sin licencia: $sin. Ya no van en la app: $sobran", sin.isEmpty() && sobran.isEmpty())
    }

    @Test
    fun lasPiezasDelMotorSonLasDeCargo() {
        val lock = File("../motor/Cargo.lock").readText().split("[[package]]").drop(1).associate { b ->
            fun dato(k: String) = Regex("""(?m)^$k = "(.*)"""").find(b)?.groupValues?.get(1)
            (dato("name")!! to dato("version")!!) to dato("source")
        }
        val conPaquete = componentes.filter { it.paquete != null }
        assertTrue(conPaquete.size > 40)
        conPaquete.forEach { assertTrue("${it.paquete} ${it.version} ya no está en Cargo.lock", (it.paquete to it.version) in lock) }
        // Las que pide el motor, con todas sus versiones: rubato sale dos veces. Cuiclatl es nuestra y Andrew aún no escoge su licencia
        val cargo = File("../motor/Cargo.toml").readText()
        val pedidas = (cargo.substringAfter("[dependencies]").substringBefore("\n[") + cargo.substringAfter("\"android\")'.dependencies]").substringBefore("\n["))
            .lines().mapNotNull { Regex("""^([\w-]+) = """).find(it)?.groupValues?.get(1) }.toSet() - setOf("symphonia", "nepantla-codecs", "nepantla-cuiclatl")
        assertTrue("$pedidas", "libc" in pedidas && "rubato" in pedidas)
        pedidas.forEach { p -> assertTrue("Falta $p", conPaquete.any { it.paquete == p }) }
        // Y el código de Symphonia y de Nepantla Codecs es el del commit que se compila
        mapOf("Symphonia" to "symphonia", "Nepantla Codecs" to "nepantla-codecs").forEach { (nombre, paquete) ->
            val commit = lock.entries.single { it.key.first == paquete }.value!!.substringAfterLast('#')
            assertTrue(nombre, componentes.single { it.nombre == nombre }.codigo.endsWith("/tree/$commit"))
        }
    }

    @Test
    fun estaLoQuePideCadaLicencia() {
        assertTrue("GNU LESSER GENERAL PUBLIC LICENSE" in texto("libsoxr") && "robs@users.sourceforge.net" in texto("libsoxr") && "OOURA" in texto("libsoxr"))
        assertTrue("Mozilla Public License" in texto("Symphonia") && "Mozilla Public License" in texto("Nepantla Codecs"))
        assertTrue("David Bryant" in texto("WavPack") && "Matthew T. Ashland" in texto("ape-decoder"))
        assertTrue("Xiph.Org" in texto("libopus (opusic-sys)") && "Musepack Development Team" in texto("libmpcdec") && "PacketVideo" in texto("opencore-amr"))
        assertTrue(CON_CODIGO_OBLIGATORIO.all { n -> componentes.any { it.nombre == n } })
        // Lo que exige dar el código es justo lo que sale en Código fuente
        assertEquals(CON_CODIGO_OBLIGATORIO.toSet(), componentes.filter { "MPL" in it.licencia || "GPL" in it.licencia }.map { it.nombre }.toSet())
    }

    @Test
    fun elEnlaceDeLibsoxrEsElDeEstaCompilacion() {
        val soxr = componentes.single { it.nombre == "libsoxr" }
        assertEquals("https://github.com/AndrewSkarlet/Nepantla/tree/abc1234/motor/terceros/soxr", enlaceDeCodigo(soxr, "abc1234"))
        assertEquals("https://github.com/AndrewSkarlet/Nepantla/tree/main/motor/terceros/soxr", enlaceDeCodigo(soxr, ""))
    }

    @Test
    fun losParrafosNoPierdenPalabras() {
        fun palabras(t: String) = t.split(Regex("\\s+")).filter { it.isNotEmpty() }
        File(carpeta, "textos").listFiles()!!.forEach { f -> assertEquals(f.name, palabras(f.readText()), palabras(parrafosDeLicencia(f.readText()).joinToString("\n"))) }
        val largo = "Permission is hereby granted, free of charge, to any person obtaining a copy"
        assertEquals(listOf("MIT License\nCopyright (c) 2020 Alguien", "$largo of this"), parrafosDeLicencia("MIT License\nCopyright (c) 2020 Alguien\n\n$largo\n  of this\n"))
    }

    @Test
    fun losNombresSeLeenBien() {
        assertEquals("MIT o Apache 2.0", nombreDeLicencia("MIT OR Apache-2.0"))
        assertEquals("LGPL 2.1 o posterior", nombreDeLicencia("LGPL-2.1-or-later"))
        assertEquals("Apache 2.0 con la excepción de LLVM", nombreDeLicencia("Apache-2.0 WITH LLVM-exception"))
    }

    // Cada permiso que pide la app y que Android le pregunta a la persona se explica
    @Test
    fun laPoliticaExplicaLosPermisos() {
        val manifiesto = File("src/main/AndroidManifest.xml").readText()
        val pedidos = Regex("""<uses-permission android:name="android\.permission\.(\w+)"""").findAll(manifiesto).map { it.groupValues[1] }
            .filterNot { it.startsWith("FOREGROUND_SERVICE") }.toSet()
        val explicados = mapOf(
            "READ_MEDIA_AUDIO" to "Música y audio", "READ_EXTERNAL_STORAGE" to "Música y audio", "READ_MEDIA_VIDEO" to "Vídeos", "CAMERA" to "Cámara",
            "POST_NOTIFICATIONS" to "Notificaciones", "ACCESS_LOCAL_NETWORK" to "red local", "INTERNET" to "Internet"
        )
        // Sin nada que contar: no dan acceso a ningún dato
        val internos = setOf("ACCESS_NETWORK_STATE", "CHANGE_NETWORK_STATE", "CHANGE_WIFI_MULTICAST_STATE", "WAKE_LOCK", "VIBRATE")
        assertEquals("Un permiso nuevo se explica en PRIVACIDAD", explicados.keys + internos, pedidos)
        val permisos = PRIVACIDAD.toMap().getValue("Permisos").joinToString("\n")
        explicados.values.forEach { assertTrue(it, it in permisos) }
    }

    // Ni un hueco por llenar, ni una viñeta o un título sin texto
    @Test
    fun laPoliticaEstaCompleta() {
        assertEquals(PRIVACIDAD.size, PRIVACIDAD.map { it.first }.toSet().size)
        PRIVACIDAD.forEach { (titulo, parrafos) ->
            assertTrue(titulo, parrafos.isNotEmpty() && parrafos.none { it.removePrefix("- ").isBlank() || '[' in it || "null" in it })
        }
        assertTrue("Contacto: $CORREO_PRIVACIDAD" in PRIVACIDAD.toMap().getValue("Tus derechos y contacto"))
    }
}
