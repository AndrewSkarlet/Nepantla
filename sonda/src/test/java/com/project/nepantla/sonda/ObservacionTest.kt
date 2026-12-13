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

    /** Líneas reales de audio_policy con Poweramp sonando (policy_g8_pa2.txt, filtradas con el mismo grep -A3). */
    private val clientesPa2 = javaClass.getResource("/dumpsys/policy_clientes_g8_pa2.txt")!!.readText()

    @Test
    fun clientesDeAudioPolicy() {
        val clientes = ExtractorHilos.clientesPolitica(clientesPa2)
        // 3 del sistema bajo «primary output» y Poweramp bajo direct_pcm (su repetición en «activos» no cuenta)
        assertEquals(listOf(25, 28, 75, 78), clientes.map { it.portId })
        val pa = clientes.last()
        assertEquals(473, pa.sesion)
        assertEquals(10185, pa.uid)
        assertEquals("Active", pa.estado)
        assertEquals("PCM_32_BIT", pa.formato)
        assertEquals(96000, pa.tasa)
        assertEquals("UNKNOWN", pa.contenido)
        assertEquals("MEDIA", pa.uso)
        assertEquals("INVALID", pa.fuente)
        assertEquals("0x0", pa.flagsAtributos)
        assertEquals(3, pa.stream)
        assertEquals(listOf("AUDIO_OUTPUT_FLAG_DIRECT"), pa.flagsPedidas)
        assertEquals(133, pa.ioHandle)
        assertEquals("direct_pcm", pa.mixPort)
        // Un sonido del sistema pide FAST y va al primary output
        assertEquals(listOf("AUDIO_OUTPUT_FLAG_FAST"), clientes.first().flagsPedidas)
        assertEquals("primary output", clientes.first().mixPort)
    }

    @Test
    fun clienteConDispositivoPreferido() {
        // Con setPreferredDevice/setDeviceId, audio_policy agrega una línea antes de "Stream:" (G8, Android 14)
        val texto = """
              4. Port ID: 77; I/O handle: 133; IOProfile name:deep_buffer; Latency: 62; 0x0008 (AUDIO_OUTPUT_FLAG_DEEP_BUFFER)
                  1. Port ID: 1700; Session ID: 14513; uid 10195; State: Active
                     AUDIO_FORMAT_PCM_32_BIT; 96000; Channel mask: 0x3
                     Attributes: { Content type: AUDIO_CONTENT_TYPE_UNKNOWN Usage: AUDIO_USAGE_MEDIA Source: AUDIO_SOURCE_DEFAULT Flags: 0x800 Tags:  }
                     Preferred Device Port ID: 247;
                     Stream: 3; Flags: 00000000; Refcount: 1
                  2. Port ID: 1701; Session ID: 14521; uid 10195; State: Active
                     AUDIO_FORMAT_PCM_16_BIT; 48000; Channel mask: 0x3
        """.trimIndent()
        val (a, b) = ExtractorHilos.clientesPolitica(texto)
        assertEquals(3, a.stream)
        assertEquals("00000000", a.flagsPedidasCrudas())
        assertTrue(a.flagsPedidas.isEmpty())
        assertEquals("deep_buffer", a.mixPort)
        // El siguiente cliente no le presta su línea "Stream:" al anterior ni al revés
        assertNull(b.stream)
        assertEquals(48000, b.tasa)
    }

    private fun com.project.nepantla.sonda.pruebas.ClientePolitica.flagsPedidasCrudas() = flagsCrudas

    @Test
    fun flagsDeSalida() {
        assertEquals(emptyList<String>(), ExtractorHilos.nombresFlagsSalida("00000000"))
        assertEquals(listOf("AUDIO_OUTPUT_FLAG_DIRECT", "AUDIO_OUTPUT_FLAG_DEEP_BUFFER"), ExtractorHilos.nombresFlagsSalida("00000009"))
        assertEquals(listOf("AUDIO_OUTPUT_FLAG_FAST", "AUDIO_OUTPUT_FLAG_RAW"), ExtractorHilos.nombresFlagsSalida("104"))
        assertEquals(listOf("0x800"), ExtractorHilos.nombresFlagsSalida("800"))
    }

    @Test
    fun observacionConClientesDeLaApp() {
        // Captura de una muestra: flinger + marca + líneas de audio_policy con los clientes
        val captura = g8.substringBefore(ExtractorHilos.MARCA_POLITICA) + ExtractorHilos.MARCA_POLITICA + "\n" + clientesPa2
        val m = Observador.analizar(0, 0, 100, true, captura, poweramp, leerEss = false)
        val c = m.clientes.single()
        assertEquals(listOf("AUDIO_OUTPUT_FLAG_DIRECT"), c.flagsPedidas)
        val o = Observacion(poweramp, 1000, listOf(m))
        assertEquals(
            mapOf("flags DIRECT · MEDIA / UNKNOWN · stream 3 · 96000 Hz PCM_32_BIT · direct_pcm" to 1),
            o.pedidosPolitica,
        )
        val json = o.toJson(1).getJSONArray("muestras").getJSONObject(0).getJSONArray("clientesPolitica").getJSONObject(0)
        assertEquals("00000001", json.getString("flagsPedidasCrudas"))
    }

    /** Ejecutor falso: la captura número [lenta] se alarga hasta el tope y queda incompleta. */
    private class EjecutorFalso(val texto: String, val lenta: Int) : com.project.nepantla.sonda.acceso.EjecutorShell {
        override val nivel = com.project.nepantla.sonda.acceso.NivelAcceso.ROOT
        var llamadas = 0
        override fun ejecutar(comando: String, topeMs: Long): com.project.nepantla.sonda.acceso.ResultadoComando {
            val n = llamadas++
            return if (n == lenta) {
                Thread.sleep(topeMs)
                com.project.nepantla.sonda.acceso.ResultadoComando(texto.take(200), topeMs, false)
            } else com.project.nepantla.sonda.acceso.ResultadoComando(texto, 1, true)
        }
    }

    @Test
    fun relojTopeYCorte() {
        // A escala: intervalo 100 ms, 2 s en total (20 intervalos), tope 250 ms por captura
        val ej = EjecutorFalso(g8, lenta = 3)
        val inicio = System.nanoTime()
        val o = Observador.observar(ej, poweramp, false, { _, _, _ -> }, { false },
            intervaloMs = 100, duracionMs = 2_000, topeMs = 250)
        val ms = (System.nanoTime() - inicio) / 1_000_000
        assertTrue("duró $ms ms", ms in 1_900..2_400)
        assertEquals(20, o.muestrasEsperadas)
        // La captura del intervalo 3 se alargó: queda incompleta y los intervalos 4 y 5 no tienen muestra
        assertEquals(listOf(3), o.incompletas)
        val indices = o.muestras.map { it.indice }
        assertTrue(3 in indices && 4 !in indices && 5 !in indices && 6 in indices)
        assertEquals(18, o.muestras.size)
        assertTrue(o.muestras.all { it.tMs < 2_000 })
        val json = o.toJson(1).getJSONObject("resumen")
        assertEquals(20, json.getInt("muestrasEsperadas"))
        assertEquals(3, json.getJSONArray("incompletas").getInt(0))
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
