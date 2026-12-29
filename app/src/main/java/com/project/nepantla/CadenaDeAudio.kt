package com.project.nepantla

import java.util.Locale
import org.json.JSONObject

// ---------- Cadena de audio: por dónde pasa la canción, del archivo a la salida (Andrew, 29 dic 2026) ----------
//
// Reemplaza la lista larga de «Diagnóstico de reproducción»: un renglón por paso, con un solo dato, y lo técnico al tocarlo. Aquí solo se
// arma lo que se dice, sin Android, para poder probarlo; lo dibuja PanelDiagnostico.kt.

class BloqueTecnico(val titulo: String?, val filas: List<Pair<String, String>>, val nota: String? = null)

// `trabaja`: el paso cambia la música o la lleva. false = está apagado o no hace falta
class PasoDeCadena(val clave: String, val nombre: String, val dato: String, val trabaja: Boolean, detalles: List<BloqueTecnico>) {
    // Lo que no se sabe no se repite renglón por renglón: simplemente no sale
    val detalles = detalles.map { b -> BloqueTecnico(b.titulo, b.filas.filter { it.second != NO_DISPONIBLE }, b.nota) }.filter { it.filas.isNotEmpty() }
}

private val SESION_TERMINADA = setOf("COMPLETADO", "DETENIDO", "ERROR_FATAL")

// Core conserva la foto de la última sesión: terminada, ya no hay nada pasando por ahí
internal fun haySonido(i: JSONObject): Boolean =
    i.optJSONObject("archivo")?.largoONulo("frecuencia_hz") != null && i.textoONulo("estado_motor") !in SESION_TERMINADA

// El orden es el de Core, no uno supuesto (motor/src/sesion.rs, y «Dónde va» en ECUALIZADOR.md): los canales y ReplayGain se aplican antes de
// convertir la frecuencia; después van la velocidad, el ecualizador, el crossfeed, los efectos y el limitador.
// Los cuatro que casi siempre se buscan salen también apagados; los demás, solo si hacen algo
internal fun pasosDeCadena(i: JSONObject): List<PasoDeCadena> {
    val salida = pasoDelAparato(i)
    if (!haySonido(i)) return listOfNotNull(salida)
    val arc = i.optJSONObject("archivo")
    val dec = i.optJSONObject("decodificador")
    val rem = i.optJSONObject("remuestreador")
    val sal = i.optJSONObject("salida")
    val pro = i.optJSONObject("proceso")
    fun junto(vararg partes: String?) = partes.filterNotNull().joinToString(" · ").ifEmpty { NO_DISPONIBLE }

    return listOfNotNull(
        PasoDeCadena(
            "archivo", "Archivo", junto(arc?.textoONulo("codec")?.let(::codecCorto), khz(arc, "frecuencia_hz"), arc?.largoONulo("bits")?.let { "$it bits" }), true,
            listOf(
                BloqueTecnico(null, listOf("Contenedor" to texto(arc, "contenedor"), "Códec" to texto(arc, "codec"), "Canales" to texto(arc, "canales"), "Muestras" to texto(arc, "formato_muestra"))),
                BloqueTecnico("Decodificador", listOf("Nombre" to texto(dec, "nombre"), "Versión" to texto(dec, "version"), "Formato PCM" to texto(dec, "formato_pcm"), "Precisión interna" to texto(dec, "precision_interna")))
            )
        ),
        if (pro?.optBoolean("a_estereo") == true) PasoDeCadena(
            "canales", "Canales", (arc?.largoONulo("canales")?.let { "$it → " } ?: "") + "estéreo", true,
            listOf(BloqueTecnico(null, listOf("Mezcla" to "ITU-R BS.775")))
        ) else null,
        pro?.optJSONObject("ganancia").let { g ->
            val db = g?.decimalONulo("ganancia_db")
            val puesta = gananciaActiva(g) && db != null
            PasoDeCadena(
                "volumen", "Volumen parejo", when {
                    puesta -> "ReplayGain " + decibeles(db!!)
                    // Encendido, pero esta canción no trae la medida y todavía no se le ha hecho
                    g?.textoONulo("origen") == "NINGUNO" -> "Sin medir todavía"
                    else -> "Apagado"
                }, puesta && db != 0.0,
                if (!puesta) emptyList() else listOf(BloqueTecnico(null, listOf(
                    "Modo" to texto(g, "modo"), "De dónde sale" to texto(g, "origen"), "Referencia" to texto(g, "referencia_lufs", " LUFS"), "Bajada para no saturar" to siNo(g, "limitada_por_pico")
                )))
            )
        },
        run {
            val activo = rem?.optBoolean("activo") == true
            PasoDeCadena(
                "remuestreador", "Remuestreador", if (!activo) "No hace falta" else khz(rem, "entrada_hz").orEmpty().removeSuffix(" kHz") + " → " + khz(rem, "salida_hz").orEmpty(), activo,
                listOf(BloqueTecnico(null, listOf(
                    "Solicitado" to texto(rem, "solicitado"), "Algoritmo" to texto(rem, "algoritmo"), "Calidad" to texto(rem, "calidad"), "Fase" to texto(rem, "fase"),
                    "Filtro empinado" to siNo(rem, "filtro_empinado"), "Entrada" to hz(rem, "entrada_hz"), "Salida" to hz(rem, "salida_hz"),
                    "Margen" to (pro?.decimalONulo("margen_db")?.let(::decibeles) ?: NO_DISPONIBLE), "Motor interno" to texto(rem, "motor_interno")
                ), rem?.textoONulo("nota")))
            )
        },
        i.optJSONObject("velocidad_y_tono")?.let { t ->
            val tono = t.decimalONulo("tono") ?: 0.0
            PasoDeCadena(
                "velocidad", "Velocidad y tono", junto(textoVelocidad(t.optDouble("velocidad", 1.0).toFloat()), if (tono != 0.0) textoSemitonos(tono.toFloat()) else null), true,
                listOf(BloqueTecnico(null, listOf("Mantiene el tono" to siNo(t, "mantener_tono"), "Con qué" to "Signalsmith Stretch", "Rapidez" to texto(t, "veces_tiempo_real", " veces el tiempo real"))))
            )
        },
        pro?.optJSONObject("ecualizador").let { e ->
            val encendido = e?.optBoolean("activo") == true
            val plano = e?.optBoolean("plano", true) != false
            PasoDeCadena(
                "ecualizador", "Ecualizador",
                if (!encendido) "Apagado" else if (plano) "Plano" else (if (e?.textoONulo("modo") == "GRAFICO") "Gráfico" else "Paramétrico") + " · ${e?.largoONulo("bandas") ?: 0} bandas",
                encendido && !plano,
                if (!encendido) emptyList() else listOf(BloqueTecnico(null, listOf(
                    "De quién es" to if (e?.textoONulo("origen") == "PISTA") "De esta canción, su álbum o su lista" else "Global",
                    "Baja antes, para no saturar" to (e?.decimalONulo("preamp_total_db")?.let(::decibeles) ?: NO_DISPONIBLE)
                )))
            )
        },
        pro?.textoONulo("crossfeed")?.let { PasoDeCadena("crossfeed", "Crossfeed", it.replaceFirstChar(Char::uppercase), true, emptyList()) },
        pro?.textoONulo("efectos")?.let { PasoDeCadena("efectos", "Efectos", it.replaceFirstChar(Char::uppercase), true, emptyList()) },
        // Está puesto siempre que algo puede pasarse del tope, y casi nunca tiene que bajar nada: solo cuenta si lo hizo
        if (pro?.optBoolean("limitador") == true) {
            val bajadas = pro.largoONulo("muestras_limitadas") ?: 0
            PasoDeCadena(
                "limitador", "Limitador", if (bajadas > 0) "Suavizó picos" else "Sin picos que bajar", bajadas > 0,
                listOf(BloqueTecnico(null, listOf("Muestras suavizadas" to "$bajadas")))
            )
        } else null,
        PasoDeCadena(
            "salida", "Salida", junto(sal?.textoONulo("backend")?.let(::nombreDeBackend), textoFormatoCorto(sal?.textoONulo("formato_aceptado"))), true,
            listOf(BloqueTecnico(null, listOf(
                "Frecuencia solicitada" to hz(sal, "frecuencia_solicitada_hz"), "Frecuencia aceptada" to hz(sal, "frecuencia_aceptada_hz"),
                "Formato solicitado" to texto(sal, "formato_solicitado"), "Formato aceptado" to texto(sal, "formato_aceptado"), "Canales" to texto(sal, "canales"),
                "Compartido o exclusivo" to texto(sal, "modo"), "Ráfaga" to texto(sal, "rafaga_frames", " frames"), "Capacidad del búfer" to texto(sal, "capacidad_bufer_frames", " frames"),
                "Latencia (estimación)" to latencia(sal)
            )))
        ),
        salida
    )
}

// La bocina, los audífonos o el DAC. Se sabe también sin nada sonando
private fun pasoDelAparato(i: JSONObject): PasoDeCadena? {
    val sal = i.optJSONObject("salida")
    val flujo = i.optJSONObject("hardware")
    val sondeo = i.optJSONObject("hardware_sondeo")
    val perfil = i.optJSONObject("perfil_salida")
    val nombre = (perfil?.textoONulo("salida") ?: sal?.textoONulo("dispositivo") ?: sondeo?.textoONulo("dispositivo"))?.substringBefore(" · ")?.substringBefore(" (id") ?: return null
    // Directo por USB no hay mezclador de Android: el DAC recibe lo que Core entrega
    val directo = sal?.textoONulo("backend") == BACKEND_USB && haySonido(i)
    val frecuencia = if (directo) khz(sal, "frecuencia_aceptada_hz") else khz(flujo, "frecuencia_hz") ?: khz(sondeo, "frecuencia_hz")
    val formato = if (directo) sal?.textoONulo("formato_aceptado") else flujo?.textoONulo("formato") ?: perfil?.textoONulo("formato") ?: sondeo?.textoONulo("formato")
    return PasoDeCadena(
        "aparato", nombre, listOfNotNull(frecuencia, textoFormatoCorto(formato)).joinToString(" · ").ifEmpty { NO_DISPONIBLE }, true,
        listOf(
            BloqueTecnico("Hardware (flujo que suena)", filasHardware(flujo), "Lo que Android entrega al controlador de audio del dispositivo; lo que recibe el DAC no se puede leer. Desde Android 14."),
            BloqueTecnico("Hardware (sondeo)", filasHardware(sondeo), "Un flujo aparte que se abre al cambiar de dispositivo: puede ir por otro mezclador."),
            BloqueTecnico("Perfil de la salida", filasPerfilSalida(perfil), "Si el flujo y el sondeo no coinciden manda el flujo, desde la siguiente vez que se abre la salida.")
        )
    )
}

// Lo que no es un paso del sonido: la versión de Core y cómo se pasó de una canción a otra
internal fun masDatosDeCadena(i: JSONObject): PasoDeCadena {
    val mot = i.optJSONObject("motor")
    val tr = i.optJSONObject("transiciones")
    return PasoDeCadena("mas", "Motor y cambio de canción", "", true, listOf(
        BloqueTecnico("Motor", listOf("Nombre" to texto(mot, "nombre"), "Versión" to texto(mot, "version"), "Versión de la interfaz" to texto(mot, "version_interfaz"), "Commit" to texto(mot, "commit"))),
        BloqueTecnico("Transición entre pistas", listOf(
            "Pista siguiente" to when (tr?.textoONulo("siguiente")) {
                null -> NO_DISPONIBLE
                "LISTA" -> "Preparada" + (tr.largoONulo("ms_preparacion")?.let { " en $it ms" } ?: "")
                "PREPARANDO" -> "Preparando"
                "FALLIDA" -> "No se pudo preparar"
                else -> "Ninguna"
            },
            "Última transición" to (textoUltimaTransicion(tr) ?: NO_DISPONIBLE),
            "Bit-perfect (sin remuestreo ni EQ)" to siNo(tr, "ultima_bit_perfecta"),
            "Encoder delay / padding" to when (tr?.textoONulo("metadatos_gapless")) {
                null -> NO_DISPONIBLE
                "DECLARADOS_POR_EL_CONTENEDOR" -> "${tr.largoONulo("retardo_codificador_frames") ?: 0} / ${tr.largoONulo("relleno_codificador_frames") ?: 0} frames (se recortan)"
                else -> "El archivo no los declara"
            }
        ))
    ))
}

// true solo si Core dice que no cambió nada hasta el DAC. null = no se sabe, o no hay nada sonando
internal fun llegaIntacta(i: JSONObject): Boolean? =
    if (!haySonido(i)) null else i.optJSONObject("proceso")?.optJSONArray("cambios")?.let { it.length() == 0 }

private fun codecCorto(codec: String): String = codec.uppercase(Locale.ROOT).let { if (it.startsWith("PCM_")) "PCM" else it }

private fun nombreDeBackend(b: String): String = when {
    b == BACKEND_USB -> "USB directo"
    b == "AUDIOTRACK" -> "AudioTrack"
    b.startsWith("AAUDIO") -> "AAudio"
    else -> b
}

private fun decibeles(db: Double): String = String.format(Locale.US, "%+.1f dB", db).replace('-', '−')

private fun khz(o: JSONObject?, clave: String): String? = o?.largoONulo(clave)?.takeIf { it > 0 }?.let { textoKhz(it.toInt()) }

// ---------- Formato de valores (null = «No disponible», nunca 0) ----------

internal const val NO_DISPONIBLE = "No disponible"

internal fun texto(o: JSONObject?, clave: String, unidad: String = ""): String =
    if (o == null || o.isNull(clave)) NO_DISPONIBLE else o.opt(clave)?.toString() + unidad

internal fun siNo(o: JSONObject?, clave: String): String =
    if (o == null || o.isNull(clave)) NO_DISPONIBLE else if (o.optBoolean(clave)) "Sí" else "No"

internal fun hz(o: JSONObject?, clave: String): String =
    o?.largoONulo(clave)?.takeIf { it > 0 }?.let { "${textoKhz(it.toInt())} ($it Hz)" } ?: NO_DISPONIBLE

private fun latencia(o: JSONObject?): String =
    o?.decimalONulo("latencia_estimada_ms")?.let { String.format(Locale.US, "≈ %.1f ms", it) } ?: NO_DISPONIBLE
