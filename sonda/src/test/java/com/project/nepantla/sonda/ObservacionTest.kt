package com.project.nepantla.sonda

import com.project.nepantla.sonda.informe.Nombres
import com.project.nepantla.sonda.pruebas.AppObservada
import com.project.nepantla.sonda.pruebas.ExtractorHilos
import com.project.nepantla.sonda.pruebas.Observacion
import com.project.nepantla.sonda.pruebas.Observador
import com.project.nepantla.sonda.pruebas.RefSesion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * «Observar otra app». El texto de ejemplo (observacion_g8_poweramp.txt) son bloques reales de un
 * dumpsys del G8 con Poweramp sonando en DIRECT a 96 kHz, más una línea de audio_policy (su I/O
 * handle → direct_pcm) y dos lecturas de tinymix, como los junta la Sonda en cada muestra.
 */
class ObservacionTest {
    private val g8 = javaClass.getResource("/dumpsys/observacion_g8_poweramp.txt")!!.readText()
    private val moto = javaClass.getResource("/dumpsys/flinger_moto.txt")!!.readText()
    private val poweramp = AppObservada("com.maxmpz.audioplayer", "Poweramp", 10185)

    @Test
    fun sesionesGlobales() {
        val refs = ExtractorHilos.sesionesGlobales(g8)
        assertEquals(8, refs.size)
        assertTrue(RefSesion(241, 3965, 10185, "com.maxmpz.audioplayer") in refs)
        // La misma sesión también la tiene audioserver: no por eso es de otra app
        assertTrue(refs.any { it.sesion == 241 && it.nombre == "audioserver" })
        assertTrue(ExtractorHilos.sesionesGlobales("sin tabla").isEmpty())
    }

    @Test
    fun columnasDelTrack() {
        val direct = ExtractorHilos.hilos(g8).first { it.nombre == "AudioOut_7D" }
        val t = direct.tracks.single()
        assertEquals(241, t.sesion)
        assertEquals(3965, t.cliente)
        assertNull(t.uid) // el G8 solo muestra el pid
        assertEquals("73", t.columnas["id"])
        assertEquals("yes", t.columnas["activo"])
        assertEquals("A", t.columnas["estado"])
        assertEquals("0x000", t.columnas["flags"])
        assertEquals("00000003", t.columnas["formato"])
        assertEquals("96000", t.columnas["tasa"])
        assertEquals("1", t.columnas["usage"])
        assertEquals("0", t.columnas["contenido"])
        // Fila de un track fast ("F1") en el MIXER
        val fast = ExtractorHilos.hilos(g8).first { it.nombre == "AudioOut_D" }.tracks.first { it.columnas["tipo"] == "F1" }
        assertEquals("no", fast.columnas["activo"])
    }

    @Test
    fun observaLosTracksDeLaApp() {
        val m = Observador.analizar(3, 3_000, 120, true, g8, poweramp, leerEss = true)
        assertEquals(listOf(241), m.sesionesApp)
        val t = m.tracks.single()
        assertEquals("sesion", t.coincidencia)
        assertEquals("DIRECT", t.hilo.tipo)
        assertEquals("AudioOut_7D", t.hilo.nombre)
        assertEquals("direct_pcm", t.hilo.mixPort) // por el I/O handle 125 en audio_policy
        assertEquals(96000, t.tasa)
        assertEquals("PCM_32_BIT", t.formato)
        assertEquals(true, t.activo)
        assertEquals("DIRECT AudioOut_7D (direct_pcm) · HAL 96000 Hz PCM_32_BIT", t.ruta)
        assertEquals("Hifi", m.ess!!.estadoChip)
        val json = t.toJson().getJSONObject("track")
        assertEquals("MEDIA", json.getString("usage"))
        assertEquals("UNKNOWN", json.getString("contenido"))
        // Sin ESS en nivel 2
        assertNull(Observador.analizar(0, 0, 100, true, g8, poweramp, leerEss = false).ess)
        // Otra app: nada
        assertTrue(Observador.analizar(0, 0, 100, true, g8, AppObservada("x.y", "X", 99999), false).tracks.isEmpty())
    }

    @Test
    fun formatoNuevoPorUid() {
        // En el Moto el track trae Client(pid/uid): se encuentra por uid, sin tabla de sesiones
        val m = Observador.analizar(0, 0, 100, true, moto, AppObservada("com.project.nepantla", "Nepantla", 10513), false)
        val t = m.tracks.single()
        assertEquals("uid", t.coincidencia)
        assertEquals(10513, t.track.uid)
        assertEquals(7449, t.track.sesion)
        assertEquals("MIXER", t.hilo.tipo)
        assertEquals(384000, t.tasa)
    }

    @Test
    fun resumenDeVariasMuestras() {
        val muestras = (0 until 3).map { Observador.analizar(it, it * 1000L, 100, true, g8, poweramp, true) }
        val o = Observacion(poweramp, 1000, muestras)
        assertEquals(3, o.conTrackActivo)
        assertEquals(mapOf("DIRECT AudioOut_7D (direct_pcm) · HAL 96000 Hz PCM_32_BIT" to 3), o.rutas)
        assertEquals(mapOf("96000 Hz PCM_32_BIT · MEDIA / UNKNOWN · flags 0x000" to 3), o.pedidos)
        assertEquals(mapOf("Hifi" to 3), o.estadosEss)
        val json = o.toJson(4)
        assertEquals("observacion/e4/m02.txt", json.getJSONArray("muestras").getJSONObject(2).getString("zip"))
        assertEquals(3, json.getJSONObject("resumen").getInt("conTrackActivo"))
    }

    @Test
    fun nombresDeLosCodigos() {
        assertEquals("PCM_FLOAT", Nombres.formatoAudio("00000005"))
        assertEquals("PCM_24_BIT_PACKED", Nombres.formatoAudio("00000006"))
        assertEquals("0x1000000", Nombres.formatoAudio("01000000"))
        assertEquals("ASSISTANCE_SONIFICATION", Nombres.usoAudio("d"))
        assertEquals("MUSIC", Nombres.contenidoAudio("2"))
        assertNull(Nombres.usoAudio(null))
    }
}
