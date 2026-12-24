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
    private fun ev(nivel: NivelDiag, t: Long = 0) = EventoDiag(t, "PRUEBA", nivel, "C", "d", OrigenDiag.APLICACION)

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
        EventoDiag(t, "REPRODUCCION", nivel, codigo, "x", OrigenDiag.APLICACION, datos).aJson().toString()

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
        val inicial = InstantaneaAudio.desdeNepantla(null, "0.9.0", null)
        val informe = InformeReproduccion.ensamblar(encabezado, inicial, emptySequence(), null, JSONObject())
        val texto = InformeReproduccion.aTexto(informe)
        assertTrue(texto.contains("NEPANTLA_CORE"))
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

// ---------- Esquema 5: origen, motor, sesión y pista ----------
class EsquemaEventosTest {
    @Test
    fun cada_evento_lleva_origen_motor_sesion_pista_y_tiempo() {
        val e = EventoDiag(1234, "REPRODUCCION", NivelDiag.INFO, "SEEK_USUARIO", "x", OrigenDiag.USUARIO,
            JSONObject().put("desde_ms", 1), motor = MotoresDiag.NEPANTLA, sesion = 7, pista = "42").aJson()
        assertEquals(1234, e.getLong("t_ms"))
        assertEquals("USUARIO", e.getString("origen"))
        assertEquals("NEPANTLA_CORE", e.getString("motor"))
        assertEquals(7, e.getLong("sesion"))
        assertEquals("42", e.getString("pista"))
        assertEquals("INFO", e.getString("nivel"))
        assertEquals("SEEK_USUARIO", e.getString("codigo"))
        assertEquals(1, e.getJSONObject("datos").getInt("desde_ms"))
        // Lo que no aplica queda en null (no se inventa)
        val sinContexto = EventoDiag(0, "GRABACION", NivelDiag.INFO, "X", "x", OrigenDiag.APLICACION).aJson()
        assertTrue(sinContexto.isNull("motor") && sinContexto.isNull("sesion") && sinContexto.isNull("pista"))
    }

    @Test
    fun informes_del_esquema_4_se_migran_sin_inventar() {
        val v4 = JSONObject().apply {
            put("schema_version", 4)
            put("motor_inicial", "NEPANTLA_CORE")
            put("eventos", org.json.JSONArray().apply {
                put(JSONObject().put("t_ms", 1).put("origen", "APP").put("codigo", "PAUSA")
                    .put("datos", JSONObject().put("cancion", JSONObject().put("media_id", "9"))))
                put(JSONObject().put("t_ms", 2).put("origen", "NEPANTLA_CORE").put("codigo", "SUBDESBORDAMIENTO_BUFER")
                    .put("datos", JSONObject().put("sesion_motor", 5)))
                put(JSONObject().put("t_ms", 3).put("origen", "EXOPLAYER").put("codigo", "FORMATO_ENTRADA"))
                put(JSONObject().put("t_ms", 4).put("origen", "SISTEMA").put("codigo", "DISPOSITIVO_CONECTADO"))
            })
        }
        val v5 = InformeReproduccion.migrar(v4)
        assertEquals(InformeReproduccion.VERSION_ESQUEMA, v5.getInt("schema_version"))
        assertEquals(4, v5.getInt("migrado_desde"))
        val e = v5.getJSONArray("eventos")
        // "APP" no decía si fue el usuario: queda APLICACION, no USUARIO
        assertEquals("APLICACION", e.getJSONObject(0).getString("origen"))
        assertEquals("9", e.getJSONObject(0).getString("pista"))
        assertEquals("MOTOR", e.getJSONObject(1).getString("origen"))
        assertEquals("NEPANTLA_CORE", e.getJSONObject(1).getString("motor"))
        assertEquals(5, e.getJSONObject(1).getLong("sesion"))
        assertEquals("EXOPLAYER", e.getJSONObject(2).getString("motor"))
        assertEquals("SISTEMA", e.getJSONObject(3).getString("origen"))
        assertTrue(e.getJSONObject(3).isNull("motor"))
        assertEquals("APP", e.getJSONObject(0).getString("origen_v4"))
        // El original no se toca y migrar uno al día no hace nada
        assertEquals("APP", v4.getJSONArray("eventos").getJSONObject(0).getString("origen"))
        assertTrue(InformeReproduccion.migrar(v5) === v5)
    }

    // 0.13.0: un informe del esquema 5 pasa al 6 sin cambiar sus eventos (ni los de ExoPlayer)
    @Test
    fun informes_del_esquema_5_pasan_al_6_sin_tocar_los_eventos() {
        val v5 = JSONObject().apply {
            put("schema_version", 5)
            put("eventos", org.json.JSONArray().put(JSONObject().put("t_ms", 1).put("origen", "MOTOR").put("motor", "EXOPLAYER").put("codigo", "X")))
        }
        val v6 = InformeReproduccion.migrar(v5)
        assertEquals(6, v6.getInt("schema_version"))
        assertEquals(5, v6.getInt("migrado_desde"))
        val e = v6.getJSONArray("eventos").getJSONObject(0)
        assertEquals("MOTOR", e.getString("origen"))
        assertEquals("EXOPLAYER", e.getString("motor"))
        assertFalse(e.has("origen_v4"))
    }
}

class AtribucionEventosTest {
    @Test
    fun cambios_de_pista_del_usuario_y_automaticos_no_se_confunden() {
        assertEquals(Atribucion("CAMBIO_PISTA_USUARIO", OrigenDiag.USUARIO, "SALTO_PEDIDO"), AtribucionEventos.cambioDePista(2, null))
        assertEquals(OrigenDiag.AUTOMATICO, AtribucionEventos.cambioDePista(1, null).origen)
        assertEquals("REPETICION_AUTOMATICA", AtribucionEventos.cambioDePista(0, null).codigo)
        // Media3 informa SEEK (2) cuando el reproductor salta una pista que falló: la marca interna manda
        val salto = AtribucionEventos.cambioDePista(2, TransicionInterna("SALTO_POR_ERROR", "SALTO_AUTOMATICO_POR_ERROR", OrigenDiag.AUTOMATICO))
        assertEquals("SALTO_AUTOMATICO_POR_ERROR", salto.codigo)
        assertEquals(OrigenDiag.AUTOMATICO, salto.origen)
        // Gapless hecho por el motor
        assertEquals(OrigenDiag.AUTOMATICO, AtribucionEventos.cambioDePista(2, TransicionInterna("TRANSICION_DEL_MOTOR", "CAMBIO_PISTA_AUTOMATICO", OrigenDiag.AUTOMATICO)).origen)
        // Cambio de motor: la cola la transfiere la app
        assertEquals(OrigenDiag.APLICACION, AtribucionEventos.cambioDePista(3, TransicionInterna("CAMBIO_DE_MOTOR", "COLA_TRANSFERIDA", OrigenDiag.APLICACION)).origen)
    }

    @Test
    fun pausas_del_sistema_no_se_atribuyen_al_usuario() {
        assertEquals("PAUSA_USUARIO", AtribucionEventos.playWhenReady(false, 1).codigo)
        assertEquals("REANUDACION_USUARIO", AtribucionEventos.playWhenReady(true, 1).codigo)
        assertEquals("PAUSA_SISTEMA", AtribucionEventos.playWhenReady(false, 2).codigo) // foco
        assertEquals("PAUSA_SISTEMA", AtribucionEventos.playWhenReady(false, 3).codigo) // audífonos
        assertEquals("PAUSA_AUTOMATICA", AtribucionEventos.playWhenReady(false, 5).codigo) // fin de cola
        assertEquals(OrigenDiag.USUARIO, AtribucionEventos.playWhenReady(true, 4).origen) // control remoto
    }

    @Test
    fun busqueda_solo_dentro_de_la_misma_cancion_y_sin_duplicar() {
        assertEquals("SEEK_USUARIO", AtribucionEventos.busqueda(1, mismaCancion = true, interna = null)?.codigo)
        assertEquals(null, AtribucionEventos.busqueda(1, mismaCancion = false, interna = null)) // ya es cambio de pista
        assertEquals(null, AtribucionEventos.busqueda(0, mismaCancion = true, interna = null))  // transición automática
        assertEquals(OrigenDiag.AUTOMATICO, AtribucionEventos.busqueda(1, true, TransicionInterna("X", "Y", OrigenDiag.AUTOMATICO))?.origen)
    }
}

class PoliticaErroresTest {
    @Test
    fun cada_causa_tiene_su_recuperacion() {
        assertEquals(AccionRecuperacion.SALTO_DE_PISTA, PoliticaErrores.decidir(CausasError.CODEC_NO_SOPORTADO, 0))
        // De otro teléfono (Nepantla Red): un corte de Wi-Fi suele volver. Un archivo malo, no
        assertEquals(AccionRecuperacion.REINTENTO, PoliticaErrores.decidir(CausasError.ERROR_LECTURA, 3, porLaRed = true))
        assertEquals(AccionRecuperacion.SALTO_DE_PISTA, PoliticaErrores.decidir(CausasError.ERROR_LECTURA, 4, porLaRed = true))
        assertEquals(AccionRecuperacion.SALTO_DE_PISTA, PoliticaErrores.decidir(CausasError.ARCHIVO_CORRUPTO, 0, porLaRed = true))
        assertEquals(AccionRecuperacion.SALTO_DE_PISTA, PoliticaErrores.decidir(CausasError.ERROR_INICIALIZACION_DECODIFICADOR, 0))
        assertEquals(AccionRecuperacion.SALTO_DE_PISTA, PoliticaErrores.decidir(CausasError.ARCHIVO_CORRUPTO, 0))
        assertEquals(AccionRecuperacion.SALTO_DE_PISTA, PoliticaErrores.decidir(CausasError.ERROR_DECODIFICACION, 0))
        // Lectura: un solo reintento
        assertEquals(AccionRecuperacion.REINTENTO, PoliticaErrores.decidir(CausasError.ERROR_LECTURA, 0))
        assertEquals(AccionRecuperacion.SALTO_DE_PISTA, PoliticaErrores.decidir(CausasError.ERROR_LECTURA, 1))
        // Salida: no es culpa de la pista
        assertEquals(AccionRecuperacion.REABRIR_SALIDA, PoliticaErrores.decidir(CausasError.ERROR_SALIDA_AUDIO, 0))
    }

    // 0.20.0: el motor agrupa el archivo cortado en la categoría ARCHIVO_CORRUPTO; la app lo muestra
    // como incompleto. Uno dañado de verdad sigue siendo corrupto
    @Test
    fun un_archivo_cortado_se_muestra_como_incompleto() {
        fun error(codigo: String) = JSONObject().put("codigo", codigo).put("categoria", "ARCHIVO_CORRUPTO").put("fase", "DECODIFICACION")
        assertEquals("ARCHIVO_INCOMPLETO", CausasError.de(error("ARCHIVO_INCOMPLETO")))
        assertEquals("ARCHIVO_CORRUPTO", CausasError.de(error("ARCHIVO_CORRUPTO")))
        assertEquals("ARCHIVO_CORRUPTO", CausasError.de(error("SIN_PISTA_DE_AUDIO")))
        assertEquals("DESCONOCIDO", CausasError.de(JSONObject()))
        // Como antes: ninguno de los dos cuenta como pista fallida si ya sonó lo legible
        assertTrue(CausasError.sonoLoLegible("ARCHIVO_INCOMPLETO") && CausasError.sonoLoLegible("ARCHIVO_CORRUPTO"))
        assertFalse(CausasError.sonoLoLegible("ERROR_DECODIFICACION"))
    }

    private fun lineal(total: Int) = { i: Int -> (i + 1).takeIf { it < total } }
    private fun circular(total: Int) = { i: Int -> (i + 1) % total }

    @Test
    fun la_cola_salta_las_que_fallaron_y_nunca_se_detiene_por_contar_errores() {
        // 10 pistas, fallaron la 1 a la 8: desde la 0 sigue la 9
        assertEquals(9, PoliticaErrores.siguienteSinFallar(0, 10, (1..8).toSet(), lineal(10)))
        // Sin fallas: la siguiente normal
        assertEquals(1, PoliticaErrores.siguienteSinFallar(0, 10, emptySet(), lineal(10)))
        // Fin natural de la cola
        assertEquals(null, PoliticaErrores.siguienteSinFallar(9, 10, emptySet(), lineal(10)))
    }

    @Test
    fun repetir_todo_con_todas_fallando_termina_sin_ciclo_infinito() {
        assertEquals(null, PoliticaErrores.siguienteSinFallar(0, 5, (0..4).toSet(), circular(5)))
        // Con una que sí sirve, la encuentra dando la vuelta
        assertEquals(0, PoliticaErrores.siguienteSinFallar(3, 5, setOf(1, 2, 4), circular(5)))
    }

    // 0.22.0: «anterior» con una pista dañada sigue hacia atrás
    private val atras: (Int) -> Int? = { i -> (i - 1).takeIf { it >= 0 } }
    private fun atrasCircular(n: Int): (Int) -> Int? = { i -> (i - 1 + n) % n }

    @Test
    fun anterior_con_una_o_varias_danadas_sigue_hacia_atras() {
        // Se venía de la 3; la 2 está dañada: suena la 1
        assertEquals(1 to true, PoliticaErrores.trasFallarHaciaAtras(2, 4, setOf(2), atras, lineal(4)))
        // La 2 y la 1 dañadas: la 0
        assertEquals(0 to true, PoliticaErrores.trasFallarHaciaAtras(2, 4, setOf(2, 1), atras, lineal(4)))
    }

    @Test
    fun anterior_con_la_primera_danada_vuelve_una_vez_hacia_adelante() {
        // La 0 dañada, se venía de la 1: vuelve a la 1, ya hacia adelante
        assertEquals(1 to false, PoliticaErrores.trasFallarHaciaAtras(0, 3, setOf(0), atras, lineal(3)))
        // Si esa también falla, se sigue hacia adelante (no se regresa a la 0)
        assertEquals(2, PoliticaErrores.siguienteSinFallar(1, 3, setOf(0, 1), lineal(3)))
        // Repetir todo: antes de la primera va la última
        assertEquals(2 to true, PoliticaErrores.trasFallarHaciaAtras(0, 3, setOf(0), atrasCircular(3), circular(3)))
    }

    @Test
    fun anterior_con_todas_danadas_termina_sin_bucle() {
        assertEquals(null, PoliticaErrores.trasFallarHaciaAtras(1, 3, setOf(0, 1, 2), atras, lineal(3)))
        assertEquals(null, PoliticaErrores.trasFallarHaciaAtras(1, 3, setOf(0, 1, 2), atrasCircular(3), circular(3)))
        // Simulación entera: cada falla se apunta y se pide la que toca; cada pista se intenta una vez
        for (circular in listOf(false, true)) for (buenas in listOf(emptySet(), setOf(0), setOf(3), setOf(4))) {
            val fallidas = mutableSetOf<Int>()
            var i: Int? = 2
            var haciaAtras = true
            var intentos = 0
            while (i != null && i !in buenas) {
                assertTrue("la $i se intentó dos veces", fallidas.add(i))
                assertTrue(++intentos <= 5)
                val siguiente = if (circular) circular(5) else lineal(5)
                i = if (haciaAtras) PoliticaErrores.trasFallarHaciaAtras(i, 5, fallidas, if (circular) atrasCircular(5) else atras, siguiente)
                    ?.also { haciaAtras = it.second }?.first
                else PoliticaErrores.siguienteSinFallar(i, 5, fallidas, siguiente)
            }
            assertEquals(buenas.firstOrNull(), i)
        }
    }

    @Test
    fun solo_anterior_va_hacia_atras() {
        assertTrue(esOrdenAnterior(androidx.media3.common.Player.COMMAND_SEEK_TO_PREVIOUS))
        assertTrue(esOrdenAnterior(androidx.media3.common.Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM))
        assertFalse(esOrdenAnterior(androidx.media3.common.Player.COMMAND_SEEK_TO_NEXT))
        assertFalse(esOrdenAnterior(androidx.media3.common.Player.COMMAND_SEEK_TO_MEDIA_ITEM))
    }

}

class InstantaneaTransicionesTest {
    @Test
    fun nepantla_informa_la_ultima_transicion_y_los_metadatos_gapless() {
        val foto = JSONObject("""
            {"siguiente": {"estado": "LISTA", "token": 8, "ms_preparacion": 14},
             "transiciones": [{"tipo": "GAPLESS", "continuidad": "CONTINUA", "bit_perfecta": true, "subdesbordamientos_motor_durante": 0}],
             "gapless_pista": {"metadatos_gapless": "DECLARADOS_POR_EL_CONTENEDOR", "retardo_codificador_frames": 576, "relleno_codificador_frames": 1600}}
        """.trimIndent())
        val t = InstantaneaAudio.desdeNepantla(foto, "0.9.1", null).getJSONObject("transiciones")
        assertEquals("LISTA", t.getString("siguiente"))
        assertEquals(14, t.getInt("ms_preparacion"))
        assertEquals("GAPLESS", t.getString("ultima_tipo"))
        assertEquals("CONTINUA", t.getString("ultima_continuidad"))
        assertTrue(t.getBoolean("ultima_bit_perfecta"))
        assertTrue(t.isNull("ultima_corte_ms"))
        assertEquals(576, t.getInt("retardo_codificador_frames"))
    }

}
