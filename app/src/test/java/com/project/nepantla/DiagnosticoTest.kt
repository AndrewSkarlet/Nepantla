package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicLong

// Pruebas de la lógica pura: preferencias del motor, cola del diagnóstico,
// instantáneas por motor e informe de grabación. Corren en la PC (sin teléfono).
class PreferenciasMotorTest {
    @Test
    fun nepantla_core_es_el_motor_predeterminado() {
        assertEquals(MotorReproduccion.NEPANTLA, MotorReproduccion.desdeClave(null))
        assertEquals(MotorReproduccion.NEPANTLA, MotorReproduccion.desdeClave("valor_raro"))
    }

    @Test
    fun exoplayer_sigue_disponible_y_se_conserva() {
        assertEquals(MotorReproduccion.EXOPLAYER, MotorReproduccion.desdeClave(MotorReproduccion.EXOPLAYER.clave))
        assertEquals(MotorReproduccion.NEPANTLA, MotorReproduccion.desdeClave(MotorReproduccion.NEPANTLA.clave))
    }

    @Test
    fun remuestreo_predeterminado_es_soxr_muy_alta_fase_lineal() {
        val r = leerRemuestreo(null, null, null, false)
        assertEquals(MotorNepantla.TipoRemuestreo.SOXR, r.tipo)
        assertEquals(MotorNepantla.CalidadSoxr.MUY_ALTA, r.calidad)
        assertEquals(MotorNepantla.FaseSoxr.LINEAL, r.fase)
        assertFalse(r.empinado)
        val json = JSONObject(r.aJson())
        assertEquals("SOXR", json.getString("tipo"))
        assertEquals("MUY_ALTA", json.getString("calidad"))
        assertEquals("LINEAL", json.getString("fase"))
    }

    @Test
    fun remuestreo_guardado_se_respeta_y_lo_invalido_toma_el_predeterminado() {
        val r = leerRemuestreo("RUBATO_FFT", "ALTA", "MINIMA", true)
        assertEquals(MotorNepantla.TipoRemuestreo.RUBATO_FFT, r.tipo)
        assertEquals(MotorNepantla.CalidadSoxr.ALTA, r.calidad)
        assertEquals(MotorNepantla.FaseSoxr.MINIMA, r.fase)
        assertTrue(r.empinado)
        val malo = leerRemuestreo("NO_EXISTE", "X", "Y", false)
        assertEquals(REMUESTREO_PREDETERMINADO, malo)
    }
}

class ColaDiagnosticoTest {
    private fun ev(nivel: NivelDiag, t: Long = 0) = EventoDiag(t, "PRUEBA", nivel, "C", "d", OrigenDiag.APP)

    @Test
    fun nunca_pasa_de_su_capacidad_y_cuenta_descartes() {
        val cola = ColaDiagnostico(3)
        repeat(5) { cola.poner(ev(NivelDiag.INFO)) }
        assertEquals(3, cola.tamano())
        assertEquals(2, cola.descartados)
    }

    @Test
    fun un_error_desplaza_al_informativo_mas_viejo() {
        val cola = ColaDiagnostico(2)
        cola.poner(ev(NivelDiag.INFO, 1))
        cola.poner(ev(NivelDiag.INFO, 2))
        assertTrue(cola.poner(ev(NivelDiag.ERROR, 3)))
        val lista = cola.sacarTodo()
        assertEquals(listOf(2L, 3L), lista.map { it.tMs })
        assertEquals(1, cola.desplazados)
        assertEquals(0, cola.descartados)
    }

    @Test
    fun errores_que_no_caben_se_cuentan_aparte() {
        val cola = ColaDiagnostico(1)
        cola.poner(ev(NivelDiag.ERROR))
        assertFalse(cola.poner(ev(NivelDiag.ERROR)))
        assertEquals(1, cola.descartadosGraves)
        assertEquals(1, cola.descartados)
    }

    @Test
    fun sacar_vacia_la_cola_y_conserva_el_orden() {
        val cola = ColaDiagnostico(10)
        (1L..4L).forEach { cola.poner(ev(NivelDiag.INFO, it)) }
        assertEquals(listOf(1L, 2L, 3L, 4L), cola.sacarTodo().map { it.tMs })
        assertEquals(0, cola.tamano())
        assertTrue(cola.sacarTodo().isEmpty())
    }

    @Test
    fun varios_hilos_a_la_vez_no_pierden_la_cuenta() {
        val cola = ColaDiagnostico(500)
        val aceptados = AtomicLong()
        val listo = CountDownLatch(4)
        repeat(4) {
            Thread {
                repeat(1000) { if (cola.poner(ev(NivelDiag.INFO))) aceptados.incrementAndGet() }
                listo.countDown()
            }.start()
        }
        // Un "escritor" vaciando mientras tanto
        var sacados = 0L
        while (listo.count > 0) sacados += cola.sacarTodo().size
        listo.await()
        sacados += cola.sacarTodo().size
        assertEquals(4000L, aceptados.get() + cola.descartados)
        assertEquals(aceptados.get(), sacados)
    }
}

class InstantaneaAudioTest {
    private val fotoNepantla = JSONObject("""
        {"sesion": 7, "estado": "REPRODUCIENDO", "version_motor": "0.3.3", "exclusivo_pedido": false,
         "decodificador": {"nombre": "Symphonia", "version": "0.6.1"},
         "origen": {"contenedor": "M4A", "codec": "alac", "frecuencia": 44100, "bits": 16, "canales": 2,
                    "duracion_ms": 215000, "conversion_pcm": "S16 → F32", "formato_muestra": "S16"},
         "pcm": {"precision_procesamiento": "F32"},
         "remuestreo": {"solicitado": {"tipo": "SOXR", "calidad": "MUY_ALTA", "fase": "LINEAL", "empinado": false},
                        "descripcion": "SoXr Muy alta · fase lineal", "estado": "ACTIVO", "motor": "libsoxr cr64",
                        "entrada_hz": 44100, "salida_hz": 48000},
         "salida": {"backend": "AAUDIO", "dispositivo_id": 3, "frecuencia_solicitada": 48000, "frecuencia_aceptada": 48000,
                    "formato_solicitado": "F32", "formato_aceptado": "F32", "canales_aceptados": 2,
                    "modo_compartido": "COMPARTIDO", "frames_por_rafaga": 480, "capacidad_bufer_frames": 3840,
                    "latencia_estimada_ms": 80.0}}
    """.trimIndent())

    @Test
    fun nepantla_toma_los_datos_del_motor() {
        val i = InstantaneaAudio.desdeNepantla(fotoNepantla, "0.9.0", "abc123") { if (it == 3) "BOCINA_INTERNA" else null }
        assertEquals(InstantaneaAudio.MOTOR_NEPANTLA, i.getString("motor_activo"))
        assertEquals("alac", i.getJSONObject("archivo").getString("codec"))
        assertEquals(16, i.getJSONObject("archivo").getInt("bits"))
        assertEquals("0.6.1", i.getJSONObject("decodificador").getString("version"))
        assertEquals("0.3.3", i.getJSONObject("motor").getString("version"))
        val rem = i.getJSONObject("remuestreador")
        assertTrue(rem.getBoolean("activo"))
        assertEquals("MUY_ALTA", rem.getString("calidad"))
        assertEquals(48000, rem.getInt("salida_hz"))
        val sal = i.getJSONObject("salida")
        assertEquals("BOCINA_INTERNA (id 3)", sal.getString("dispositivo"))
        assertFalse(sal.getBoolean("exclusivo_real"))
        assertEquals(480, sal.getInt("rafaga_frames"))
    }

    @Test
    fun sin_datos_del_motor_todo_queda_no_disponible_nunca_cero() {
        val i = InstantaneaAudio.desdeNepantla(null, "0.9.0", "")
        val archivo = i.getJSONObject("archivo")
        assertTrue(archivo.isNull("frecuencia_hz"))
        assertTrue(archivo.isNull("bits"))
        assertTrue(i.getJSONObject("salida").isNull("frecuencia_aceptada_hz"))
        assertTrue(i.getJSONObject("remuestreador").isNull("activo"))
        assertTrue(i.getJSONObject("motor").isNull("commit"))
    }

    @Test
    fun exoplayer_sin_informacion_no_inventa_ni_toma_datos_del_otro_motor() {
        val i = InstantaneaAudio.desdeExo(DatosExo(), "1.11.1", "0.9.0", "abc", null)
        assertEquals(InstantaneaAudio.MOTOR_EXOPLAYER, i.getString("motor_activo"))
        assertEquals("ExoPlayer (Media3)", i.getJSONObject("motor").getString("nombre"))
        assertFalse(i.has("sesion_motor")) // dato exclusivo de Nepantla Core
        val rem = i.getJSONObject("remuestreador")
        listOf("solicitado", "activo", "algoritmo", "calidad", "fase", "entrada_hz", "salida_hz", "motor_interno")
            .forEach { assertTrue("$it debe ser null", rem.isNull(it)) }
        val sal = i.getJSONObject("salida")
        listOf("backend", "dispositivo", "frecuencia_aceptada_hz", "modo", "exclusivo_real", "rafaga_frames", "capacidad_bufer_frames", "latencia_estimada_ms")
            .forEach { assertTrue("$it debe ser null", sal.isNull(it)) }
    }

    @Test
    fun exoplayer_con_audiotrack_calcula_bufer_y_latencia() {
        val d = DatosExo(
            codecMime = "audio/flac", frecuenciaHz = 96000, canales = 2, decodificador = "c2.android.flac.decoder",
            pistaCodificacion = 2, pistaFrecuenciaHz = 48000, pistaMascaraCanales = 0b1100, pistaBuferBytes = 19200
        )
        val i = InstantaneaAudio.desdeExo(d, "1.11.1", "0.9.0", null, 1000L)
        val sal = i.getJSONObject("salida")
        assertEquals("AudioTrack (ExoPlayer)", sal.getString("backend"))
        assertEquals(2, sal.getInt("canales"))
        assertEquals(4800, sal.getInt("capacidad_bufer_frames")) // 19200 / (2 bytes × 2 canales)
        assertEquals(100.0, sal.getDouble("latencia_estimada_ms"), 0.001)
        assertEquals("PCM 16 bits", sal.getString("formato_solicitado"))
        assertTrue(i.getJSONObject("archivo").isNull("bits")) // FLAC comprimido: ExoPlayer no lo informa
    }
}

class InformeReproduccionTest {
    private val encabezado = JSONObject().apply {
        put("inicio", "2026-12-07T10:00:00.000-06:00")
        put("fin", "2026-12-07T10:01:00.000-06:00")
        put("motor_inicial", "NEPANTLA_CORE")
        put("privacidad", JSONObject().put("nombres_incluidos", true))
        put("cancion_inicial", JSONObject().put("cancion", JSONObject().put("titulo", "Secreto").put("archivo", "secreto.flac")))
    }

    private fun linea(t: Long, nivel: NivelDiag, codigo: String, datos: JSONObject? = null) =
        EventoDiag(t, "REPRODUCCION", nivel, codigo, "x", OrigenDiag.APP, datos).aJson().toString()

    @Test
    fun el_informe_es_json_valido_con_esquema_y_eventos_en_orden() {
        val lineas = sequenceOf(
            linea(0, NivelDiag.INFO, "GRABACION_INICIADA"),
            linea(120, NivelDiag.INFO, "PAUSA"),
            linea(450, NivelDiag.INFO, "REANUDAR"),
            linea(900, NivelDiag.INFO, "BUSQUEDA"),
            linea(1500, NivelDiag.ADVERTENCIA, "SUBDESBORDAMIENTO"),
            linea(2000, NivelDiag.ERROR, "ERROR_SALIDA"),
            linea(2600, NivelDiag.INFO, "GRABACION_DETENIDA")
        )
        val informe = InformeReproduccion.ensamblar(encabezado, JSONObject().put("motor_activo", "NEPANTLA_CORE"), lineas, null, JSONObject().put("eventos_descartados", 0))
        val texto = informe.toString()
        val releido = JSONObject(texto) // vuelve a leerse sin errores
        assertEquals(InformeReproduccion.VERSION_ESQUEMA, releido.getInt("schema_version"))
        assertEquals(InformeReproduccion.TIPO, releido.getString("tipo"))
        val eventos = releido.getJSONArray("eventos")
        assertEquals(7, eventos.length())
        val tiempos = (0 until eventos.length()).map { eventos.getJSONObject(it).getLong("t_ms") }
        assertEquals(tiempos.sorted(), tiempos)
        val est = releido.getJSONObject("estadisticas_grabacion")
        assertEquals(1, est.getInt("eventos_error"))
        assertEquals(1, est.getInt("eventos_advertencia"))
        assertTrue(releido.isNull("instantanea_final"))
    }

    @Test
    fun lineas_danadas_se_cuentan_y_no_rompen_el_informe() {
        val lineas = sequenceOf(linea(0, NivelDiag.INFO, "A"), "{roto", "", "no es json", linea(5, NivelDiag.INFO, "B"))
        val informe = InformeReproduccion.ensamblar(encabezado, null, lineas, null, JSONObject())
        assertEquals(2, informe.getJSONArray("eventos").length())
        assertEquals(2, informe.getJSONObject("estadisticas_grabacion").getInt("lineas_ilegibles"))
    }

    @Test
    fun exportar_sin_nombres_quita_titulos_y_archivos_en_todas_partes() {
        val conCancion = JSONObject().put("cancion", JSONObject().put("titulo", "Secreto").put("archivo", "secreto.flac"))
        val informe = InformeReproduccion.ensamblar(encabezado, null, sequenceOf(linea(10, NivelDiag.INFO, "CAMBIO_CANCION", conCancion)), null, JSONObject())
        val publico = InformeReproduccion.paraCompartir(informe, incluirNombres = false).toString()
        assertFalse(publico.contains("Secreto"))
        assertFalse(publico.contains("secreto.flac"))
        assertTrue(publico.contains("\"oculta\":true"))
        val completo = InformeReproduccion.paraCompartir(informe, incluirNombres = true).toString()
        assertTrue(completo.contains("Secreto"))
        // El original no cambia
        assertTrue(informe.toString().contains("Secreto"))
    }

    @Test
    fun el_texto_legible_marca_lo_no_disponible() {
        val inicial = InstantaneaAudio.desdeExo(DatosExo(), "1.11.1", "0.9.0", null, null)
        val informe = InformeReproduccion.ensamblar(encabezado, inicial, emptySequence(), null, JSONObject())
        val texto = InformeReproduccion.aTexto(informe)
        assertTrue(texto.contains("EXOPLAYER"))
        assertTrue(texto.contains("No disponible"))
    }
}

class DiagnosticoSinGrabarTest {
    @Test
    fun sin_grabacion_registrar_no_hace_nada_ni_falla() {
        assertFalse(DiagnosticoReproduccion.activo)
        repeat(10_000) {
            DiagnosticoReproduccion.registrar("PRUEBA", NivelDiag.ERROR, "X", "no debe guardarse")
        }
        assertFalse(DiagnosticoReproduccion.activo)
        assertFalse(DiagnosticoReproduccion.grabando)
    }
}
