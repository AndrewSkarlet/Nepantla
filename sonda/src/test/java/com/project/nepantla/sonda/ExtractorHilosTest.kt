package com.project.nepantla.sonda

import com.project.nepantla.sonda.pruebas.ExtractorHilos
import com.project.nepantla.sonda.pruebas.Veredicto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * El texto de ejemplo (src/test/resources/dumpsys/flinger_g8.txt) son bloques reales de
 * "dumpsys media.audio_flinger" del LG G8 (un MIXER y un DIRECT a 384 kHz), más un hilo MMAP
 * y uno DUPLICATING con el formato de AOSP.
 */
class ExtractorHilosTest {
    private val dump = javaClass.getResource("/dumpsys/flinger_g8.txt")!!.readText()

    @Test
    fun todosLosHilosDeSalida() {
        val hilos = ExtractorHilos.hilos(dump)
        assertEquals(listOf("AudioOut_D", "AudioOut_10D", "AudioMmapOut_25", "AudioOut_2A"), hilos.map { it.nombre })
        assertEquals(listOf("MIXER", "DIRECT", "MMAP_PLAYBACK", "DUPLICATING"), hilos.map { it.tipo })
    }

    @Test
    fun hiloDirectPorSesion() {
        val h = ExtractorHilos.buscar(dump, sesion = 833, pid = null)!!
        assertEquals("AudioOut_10D", h.nombre)
        assertEquals("DIRECT", h.tipo)
        assertEquals("sesion", h.coincidencia)
        assertEquals(384000, h.tasa)
        assertEquals("AUDIO_FORMAT_PCM_32_BIT", h.formatoHal)
        assertEquals(2, h.canales)
        assertEquals(15360, h.framesHal)
        assertEquals(269, h.ioHandle)
        assertEquals(false, h.standby)
        assertEquals(listOf("AUDIO_OUTPUT_FLAG_DIRECT", "AUDIO_OUTPUT_FLAG_DEEP_BUFFER"), h.flagsHal)
        assertEquals("0x8 (AUDIO_DEVICE_OUT_WIRED_HEADPHONE)", h.dispositivos)
        assertEquals(Veredicto.DIRECTO, Veredicto.de(true, h, null))
        // "Frames written" del hilo (el del «Hal stream dump», más indentado, no cuenta)
        assertEquals(16957440L, h.framesEscritos)
    }

    @Test
    fun hiloMixerConTracksNormalesYFast() {
        val mixer = ExtractorHilos.hilos(dump).first { it.nombre == "AudioOut_D" }
        // Fila "F1" (fast) y filas "S" (normales): las tres sesiones, sin las del "Local log"
        assertEquals(listOf(89, 65, 841), mixer.tracks.map { it.sesion })
        assertEquals(listOf(4131, 1645, 2219), mixer.tracks.map { it.cliente })
        assertEquals(48000, mixer.tasa)
        assertEquals("AUDIO_FORMAT_PCM_16_BIT", mixer.formatoHal)
        assertEquals(listOf("AUDIO_OUTPUT_FLAG_PRIMARY", "AUDIO_OUTPUT_FLAG_FAST"), mixer.flagsHal)
        val h = ExtractorHilos.buscar(dump, sesion = 841, pid = null)!!
        assertEquals("AudioOut_D", h.nombre)
        assertEquals(Veredicto.MEZCLADOR, Veredicto.de(true, h, null))
    }

    @Test
    fun noConfundeElLocalLogNiLosEfectos() {
        val direct = ExtractorHilos.hilos(dump).first { it.nombre == "AudioOut_10D" }
        // Una sola fila real; el "AT::add" del Local log y la tabla de efectos (Session 00833) no cuentan
        assertEquals(listOf(833), direct.tracks.map { it.sesion })
        // Las sesiones 785 y 809 solo aparecen en el Local log del MIXER
        assertTrue(dump.contains(" 785 ") && dump.contains(" 809 "))
        assertFalse(ExtractorHilos.hilos(dump).any { h -> h.tracks.any { it.sesion == 785 || it.sesion == 809 } })
    }

    @Test
    fun mmapPorSesionYPorPid() {
        val porSesion = ExtractorHilos.buscar(dump, sesion = 905, pid = null)!!
        assertEquals("AudioMmapOut_25", porSesion.nombre)
        assertEquals(Veredicto.MMAP, Veredicto.de(true, porSesion, "EXCLUSIVE"))
        assertTrue("AUDIO_OUTPUT_FLAG_MMAP_NOIRQ" in porSesion.flagsHal)
        // Sin sesión conocida: por el pid del cliente (el primer hilo con un track de ese pid)
        val porPid = ExtractorHilos.buscar(dump, sesion = 999, pid = 7445)!!
        assertEquals("pid", porPid.coincidencia)
        assertEquals("AudioOut_10D", porPid.nombre)
    }

    @Test
    fun mmapCompartidoSinSesionNiPid() {
        // El cliente de un MMAP compartido es el servicio AAudio: se toma el hilo MMAP activo
        val h = ExtractorHilos.buscar(dump, sesion = 12345, pid = 1)!!
        assertEquals("mmap_activo", h.coincidencia)
        assertEquals("MMAP_PLAYBACK", h.tipo)
    }

    @Test
    fun formatoAntiguoYFlagsNone() {
        val dup = ExtractorHilos.hilos(dump).first { it.nombre == "AudioOut_2A" }
        assertEquals("0x80 (AUDIO_DEVICE_OUT_BLUETOOTH_A2DP)", dup.dispositivos) // "Output device:" (singular)
        assertTrue(dup.flagsHal.isEmpty())
        assertTrue(dup.tracks.isEmpty())
        assertEquals(true, dup.standby)
    }

    @Test
    fun veredictosSinHilo() {
        assertEquals(Veredicto.NO_ABRIO, Veredicto.de(false, null, null))
        assertEquals(Veredicto.MMAP_PROBABLE, Veredicto.de(true, null, "EXCLUSIVE"))
        assertEquals(Veredicto.SIN_DATOS, Veredicto.de(true, null, "SHARED"))
        assertFalse(Veredicto.MEZCLADOR in Veredicto.SIN_MEZCLADOR)
    }

    /** Formato más nuevo (Moto): "Client(pid/uid)", cabecera del Local log y "Historical Thread Log". */
    @Test
    fun formatoMotoConPidUidYHistorial() {
        val moto = javaClass.getResource("/dumpsys/flinger_moto.txt")!!.readText()
        val hilos = ExtractorHilos.hilos(moto)
        // Los hilos del historial (ya cerrados) no cuentan
        assertEquals(listOf("AudioOut_D"), hilos.map { it.nombre })
        val mixer = hilos.single()
        assertEquals(listOf(7449, 0), mixer.tracks.map { it.sesion })
        assertEquals(listOf(15067, 1594), mixer.tracks.map { it.cliente })
        // Un stream a 384 kHz que el Moto atiende con el mezclador a 48 kHz
        val h = ExtractorHilos.buscar(moto, sesion = 7449, pid = null)!!
        assertEquals("MIXER", h.tipo)
        assertEquals(48000, h.tasa)
        assertEquals(Veredicto.MEZCLADOR, Veredicto.de(true, h, "SHARED"))
        assertEquals(h, ExtractorHilos.buscar(moto, sesion = null, pid = 15067)!!.copy(coincidencia = "sesion"))
        // Sesiones que solo están en el Local log (tracks ya quitados)
        assertNull(ExtractorHilos.buscar(moto, sesion = 1153, pid = 13975))
    }

    @Test
    fun textoVacioOSinHilos() {
        assertTrue(ExtractorHilos.hilos("").isEmpty())
        assertNull(ExtractorHilos.buscar("Can't find service: media.audio_flinger", 1, 1))
    }
}
