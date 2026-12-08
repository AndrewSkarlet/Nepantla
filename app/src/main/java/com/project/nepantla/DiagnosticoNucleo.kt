package com.project.nepantla

import org.json.JSONArray
import org.json.JSONObject

// ---------- Diagnóstico de reproducción: piezas puras ----------
//
// Sin dependencias de Android (solo org.json): se prueban con pruebas unitarias
// en la PC. El pegamento con Android vive en DiagnosticoReproduccion.kt.
//
// Regla de oro: cada dato dice de qué motor viene. Lo que un motor no informa
// queda en null («No disponible» en pantalla); nunca se rellena con el otro.

enum class NivelDiag { INFO, ADVERTENCIA, ERROR }

// Quién produjo el evento
enum class OrigenDiag { APP, SISTEMA, NEPANTLA_CORE, EXOPLAYER }

class EventoDiag(
    val tMs: Long,               // ms desde que empezó la grabación (reloj monotónico)
    val categoria: String,       // REPRODUCCION, SALIDA, DECODIFICADOR, MOTOR, DISPOSITIVO…
    val nivel: NivelDiag,
    val codigo: String,
    val descripcion: String,
    val origen: OrigenDiag,
    val datos: JSONObject? = null
) {
    fun aJson(): JSONObject = JSONObject().apply {
        put("t_ms", tMs)
        put("categoria", categoria)
        put("nivel", nivel.name)
        put("origen", origen.name)
        put("codigo", codigo)
        put("descripcion", descripcion)
        if (datos != null) put("datos", datos)
    }
}

// Cola acotada entre quien produce eventos (hilo principal / reproductor) y el
// escritor (hilo propio). Poner nunca bloquea ni crece sin límite:
//  - con espacio, entra;
//  - llena, una advertencia o un error desplaza al evento informativo más viejo;
//  - si no hay a quién desplazar, el evento se descarta y se cuenta.
class ColaDiagnostico(private val capacidad: Int) {
    private val cola = ArrayDeque<EventoDiag>(capacidad)
    var descartados = 0L
        private set
    var descartadosGraves = 0L // advertencias o errores que no cupieron
        private set
    var desplazados = 0L       // informativos sacados para hacer lugar a uno grave
        private set

    @Synchronized
    fun poner(e: EventoDiag): Boolean {
        if (cola.size < capacidad) { cola.addLast(e); return true }
        if (e.nivel != NivelDiag.INFO) {
            val i = cola.indexOfFirst { it.nivel == NivelDiag.INFO }
            if (i >= 0) {
                cola.removeAt(i)
                desplazados++
                cola.addLast(e)
                return true
            }
            descartadosGraves++
        }
        descartados++
        return false
    }

    @Synchronized
    fun sacarTodo(): List<EventoDiag> {
        if (cola.isEmpty()) return emptyList()
        val lista = cola.toList()
        cola.clear()
        return lista
    }

    @Synchronized
    fun tamano() = cola.size
}

// ---------- Instantánea técnica (lo que muestra el panel) ----------

// Lo que ExoPlayer informa por sus APIs (AnalyticsListener). Todo puede faltar.
data class DatosExo(
    val contenedorMime: String? = null,
    val codecMime: String? = null,
    val codecs: String? = null,
    val frecuenciaHz: Int? = null,
    val canales: Int? = null,
    val codificacionPcm: Int? = null,   // Format.pcmEncoding (solo PCM crudo)
    val bitrate: Int? = null,
    val decodificador: String? = null,
    // AudioSink.AudioTrackConfig (lo que ExoPlayer usó al crear el AudioTrack)
    val pistaCodificacion: Int? = null,
    val pistaFrecuenciaHz: Int? = null,
    val pistaMascaraCanales: Int? = null,
    val pistaBuferBytes: Int? = null,
    val pistaOffload: Boolean? = null,
    val pistaTunneling: Boolean? = null,
    val subdesbordamientos: Long = 0,
    val erroresSalida: Long = 0,
    val erroresCodec: Long = 0
)

object InstantaneaAudio {
    const val MOTOR_NEPANTLA = "NEPANTLA_CORE"
    const val MOTOR_EXOPLAYER = "EXOPLAYER"

    private fun n(v: Any?): Any = v ?: JSONObject.NULL

    // Bits y nombre de los ENCODING_* de Android/Media3 (los mismos números)
    fun bitsDeCodificacion(c: Int?): Int? = when (c) {
        2 -> 16; 3 -> 8; 4 -> 32; 21 -> 24; 22 -> 32
        0x10000000 or 2 -> 16; 0x10000000 or 21 -> 24; 0x10000000 or 22 -> 32
        else -> null
    }

    fun nombreCodificacion(c: Int?): String? = when (c) {
        null -> null
        2 -> "PCM 16 bits"; 3 -> "PCM 8 bits"; 4 -> "PCM flotante 32 bits"
        21 -> "PCM 24 bits"; 22 -> "PCM 32 bits"
        5 -> "AC3"; 6 -> "E-AC3"; 7 -> "DTS"; 9 -> "AAC LC"; 13 -> "DOLBY TrueHD"; 18 -> "E-AC3 JOC"
        else -> "Codificación $c"
    }

    // Instantánea con lo que informa Nepantla Core (foto = MotorNepantla.estado())
    fun desdeNepantla(
        foto: JSONObject?,
        versionInterfaz: String,
        commit: String?,
        nombreDispositivo: (Int) -> String? = { null }
    ): JSONObject {
        val origen = foto?.optJSONObject("origen")
        val pcm = foto?.optJSONObject("pcm")
        val rem = foto?.optJSONObject("remuestreo")
        val sal = foto?.optJSONObject("salida")
        val dec = foto?.optJSONObject("decodificador")
        val solicitado = rem?.optJSONObject("solicitado")
        val tipoSolicitado = solicitado?.textoONulo("tipo")
        val activo = rem?.textoONulo("estado") == "ACTIVO"
        val dispositivoId = sal?.largoONulo("dispositivo_id")?.toInt()
        return JSONObject().apply {
            put("motor_activo", MOTOR_NEPANTLA)
            put("sesion_motor", n(foto?.largoONulo("sesion")))
            put("estado_motor", n(foto?.textoONulo("estado")))
            put("archivo", JSONObject().apply {
                put("contenedor", n(origen?.textoONulo("contenedor")))
                put("codec", n(origen?.textoONulo("codec")))
                put("frecuencia_hz", n(origen?.largoONulo("frecuencia")))
                put("bits", n(origen?.largoONulo("bits")))
                put("canales", n(origen?.largoONulo("canales")))
                put("duracion_ms", n(origen?.largoONulo("duracion_ms") ?: foto?.largoONulo("duracion_ms")))
                put("formato_muestra", n(origen?.textoONulo("formato_muestra")))
            })
            put("decodificador", JSONObject().apply {
                put("nombre", n(dec?.textoONulo("nombre")))
                put("version", n(dec?.textoONulo("version")))
                put("codec", n(origen?.textoONulo("codec")))
                put("formato_pcm", n(origen?.textoONulo("conversion_pcm")))
                put("precision_interna", n(pcm?.textoONulo("precision_procesamiento")))
            })
            put("motor", JSONObject().apply {
                put("nombre", "Nepantla Core")
                put("version", n(foto?.textoONulo("version_motor")))
                put("version_interfaz", versionInterfaz)
                put("commit", n(commit?.ifEmpty { null }))
            })
            put("remuestreador", JSONObject().apply {
                put("solicitado", n(tipoSolicitado))
                put("activo", if (rem == null) JSONObject.NULL else activo)
                put("estado", n(rem?.textoONulo("estado")))
                put("algoritmo", n(if (tipoSolicitado == null || tipoSolicitado == "NINGUNO") null else rem?.textoONulo("descripcion")))
                put("calidad", n(solicitado?.textoONulo("calidad")))
                put("fase", n(solicitado?.textoONulo("fase")))
                put("filtro_empinado", if (solicitado == null || !solicitado.has("empinado")) JSONObject.NULL else solicitado.optBoolean("empinado"))
                put("entrada_hz", n(rem?.largoONulo("entrada_hz")))
                put("salida_hz", n(rem?.largoONulo("salida_hz")))
                put("motor_interno", n(rem?.textoONulo("motor")))
                put("nota", n(rem?.textoONulo("nota")))
            })
            put("salida", JSONObject().apply {
                put("backend", n(sal?.textoONulo("backend")))
                put("dispositivo", n(dispositivoId?.let { id -> nombreDispositivo(id)?.let { "$it (id $id)" } ?: "id $id" }))
                put("frecuencia_solicitada_hz", n(sal?.largoONulo("frecuencia_solicitada")))
                put("frecuencia_aceptada_hz", n(sal?.largoONulo("frecuencia_aceptada")))
                put("formato_solicitado", n(sal?.textoONulo("formato_solicitado")))
                put("formato_aceptado", n(sal?.textoONulo("formato_aceptado")))
                put("canales", n(sal?.largoONulo("canales_aceptados")))
                put("modo", n(sal?.textoONulo("modo_compartido")))
                put("exclusivo_pedido", if (foto == null || foto.isNull("exclusivo_pedido")) JSONObject.NULL else foto.optBoolean("exclusivo_pedido"))
                put("exclusivo_real", n(sal?.textoONulo("modo_compartido")?.let { it == "EXCLUSIVO" }))
                put("rafaga_frames", n(sal?.largoONulo("frames_por_rafaga")))
                put("capacidad_bufer_frames", n(sal?.largoONulo("capacidad_bufer_frames")))
                put("latencia_estimada_ms", n(sal?.decimalONulo("latencia_estimada_ms")))
                put("modo_rendimiento", n(sal?.textoONulo("modo_rendimiento")))
            })
        }
    }

    // Instantánea con lo que informa ExoPlayer. Lo que su API no da queda en null.
    fun desdeExo(d: DatosExo, versionMedia3: String, versionInterfaz: String, commit: String?, duracionMs: Long?): JSONObject {
        val canalesPista = d.pistaMascaraCanales?.let { Integer.bitCount(it) }?.takeIf { it > 0 }
        val bitsPista = bitsDeCodificacion(d.pistaCodificacion)
        // Frames del búfer: solo se puede calcular si la salida es PCM (bytes por frame conocidos)
        val buferFrames = if (d.pistaBuferBytes != null && bitsPista != null && canalesPista != null)
            d.pistaBuferBytes / (bitsPista / 8 * canalesPista) else null
        val latencia = if (buferFrames != null && d.pistaFrecuenciaHz != null && d.pistaFrecuenciaHz > 0)
            buferFrames * 1000.0 / d.pistaFrecuenciaHz else null
        return JSONObject().apply {
            put("motor_activo", MOTOR_EXOPLAYER)
            put("archivo", JSONObject().apply {
                put("contenedor", n(d.contenedorMime))
                put("codec", n(d.codecMime))
                put("frecuencia_hz", n(d.frecuenciaHz))
                put("bits", n(bitsDeCodificacion(d.codificacionPcm)))
                put("canales", n(d.canales))
                put("duracion_ms", n(duracionMs))
                put("bitrate", n(d.bitrate))
            })
            put("decodificador", JSONObject().apply {
                put("nombre", n(d.decodificador))
                put("version", JSONObject.NULL) // ExoPlayer no informa la versión del códec
                put("codec", n(d.codecs ?: d.codecMime))
                put("formato_pcm", n(nombreCodificacion(d.pistaCodificacion)))
            })
            put("motor", JSONObject().apply {
                put("nombre", "ExoPlayer (Media3)")
                put("version", versionMedia3)
                put("version_interfaz", versionInterfaz)
                put("commit", n(commit?.ifEmpty { null }))
            })
            // ExoPlayer no expone un remuestreador propio para la frecuencia de salida
            put("remuestreador", JSONObject().apply {
                listOf("solicitado", "activo", "estado", "algoritmo", "calidad", "fase", "filtro_empinado",
                    "entrada_hz", "salida_hz", "motor_interno").forEach { put(it, JSONObject.NULL) }
                put("nota", "ExoPlayer no informa remuestreo")
            })
            put("salida", JSONObject().apply {
                put("backend", if (d.pistaCodificacion != null) "AudioTrack (ExoPlayer)" else JSONObject.NULL)
                put("dispositivo", JSONObject.NULL)
                put("frecuencia_solicitada_hz", n(d.pistaFrecuenciaHz))
                put("frecuencia_aceptada_hz", JSONObject.NULL)
                put("formato_solicitado", n(nombreCodificacion(d.pistaCodificacion)))
                put("formato_aceptado", JSONObject.NULL)
                put("canales", n(canalesPista))
                put("modo", JSONObject.NULL)
                put("exclusivo_pedido", JSONObject.NULL)
                put("exclusivo_real", JSONObject.NULL)
                put("rafaga_frames", JSONObject.NULL)
                put("capacidad_bufer_frames", n(buferFrames))
                put("latencia_estimada_ms", n(latencia))
                put("offload", n(d.pistaOffload))
                put("tunneling", n(d.pistaTunneling))
            })
            put("estadisticas", JSONObject().apply {
                put("subdesbordamientos", d.subdesbordamientos)
                put("errores_salida", d.erroresSalida)
                put("errores_codec", d.erroresCodec)
            })
        }
    }
}

// ---------- Informe de una grabación ----------

object InformeReproduccion {
    // Evoluciona el esquema 3 del Laboratorio: mismas secciones de app/dispositivo,
    // más instantáneas y una línea de tiempo de eventos.
    const val VERSION_ESQUEMA = 4
    const val TIPO = "NEPANTLA_DIAGNOSTICO_REPRODUCCION"
    const val EXTENSION = "nadreport"

    // Arma el informe final. Las líneas de eventos son JSON de una línea (lo que
    // el escritor fue guardando); una línea rota se cuenta y se omite.
    fun ensamblar(
        encabezado: JSONObject,
        instantaneaInicial: JSONObject?,
        lineasEventos: Sequence<String>,
        instantaneaFinal: JSONObject?,
        estadisticasGrabacion: JSONObject
    ): JSONObject {
        val eventos = JSONArray()
        var rotas = 0
        val porNivel = mutableMapOf<String, Int>()
        lineasEventos.forEach { linea ->
            if (linea.isBlank()) return@forEach
            val e = runCatching { JSONObject(linea) }.getOrNull()
            if (e == null) { rotas++; return@forEach }
            eventos.put(e)
            val nivel = e.optString("nivel")
            porNivel[nivel] = (porNivel[nivel] ?: 0) + 1
        }
        return JSONObject().apply {
            put("schema_version", VERSION_ESQUEMA)
            put("tipo", TIPO)
            val claves = encabezado.keys()
            while (claves.hasNext()) { val k = claves.next(); put(k, encabezado.get(k)) }
            put("instantanea_inicial", instantaneaInicial ?: JSONObject.NULL)
            put("instantanea_final", instantaneaFinal ?: JSONObject.NULL)
            put("estadisticas_grabacion", JSONObject(estadisticasGrabacion.toString()).apply {
                put("eventos_guardados", eventos.length())
                put("lineas_ilegibles", rotas)
                put("eventos_info", porNivel["INFO"] ?: 0)
                put("eventos_advertencia", porNivel["ADVERTENCIA"] ?: 0)
                put("eventos_error", porNivel["ERROR"] ?: 0)
            })
            put("eventos", eventos)
        }
    }

    // Copia para compartir: sin títulos, artistas ni nombres de archivo salvo que se pida.
    // Todo lo identificable vive en objetos "cancion", así que basta con vaciarlos.
    fun paraCompartir(original: JSONObject, incluirNombres: Boolean): JSONObject {
        val copia = JSONObject(original.toString())
        if (!incluirNombres) ocultarCanciones(copia)
        copia.optJSONObject("privacidad")?.put("nombres_incluidos", incluirNombres)
        return copia
    }

    private fun ocultarCanciones(o: Any?) {
        when (o) {
            is JSONObject -> {
                val claves = o.keys().asSequence().toList()
                claves.forEach { k ->
                    val v = o.opt(k)
                    if (k == "cancion" && v is JSONObject) o.put(k, JSONObject().put("oculta", true))
                    else ocultarCanciones(v)
                }
            }
            is JSONArray -> for (i in 0 until o.length()) ocultarCanciones(o.opt(i))
        }
    }

    // Texto legible del informe
    fun aTexto(j: JSONObject): String = buildString {
        appendLine("NEPANTLA · DIAGNÓSTICO DE REPRODUCCIÓN")
        appendLine("Esquema ${j.optInt("schema_version")} · inicio ${j.optString("inicio")} · fin ${j.optString("fin")}")
        j.optJSONObject("aplicacion")?.let {
            appendLine("App ${it.optString("version")} · Interfaz ${it.optString("version_interfaz")} · Motor ${it.optString("version_motor", "?")} · commit ${it.optString("commit_git", "?")}")
        }
        j.optJSONObject("dispositivo")?.let {
            appendLine("${it.optString("fabricante")} ${it.optString("modelo")} · Android ${it.optString("android")} (SDK ${it.optInt("sdk")})")
        }
        appendLine("Motor al empezar: ${j.optString("motor_inicial")}")
        j.optJSONObject("estadisticas_grabacion")?.let {
            appendLine("Duración ${it.optLong("duracion_ms")} ms · eventos ${it.optInt("eventos_guardados")} (" +
                "${it.optInt("eventos_error")} errores, ${it.optInt("eventos_advertencia")} advertencias) · " +
                "descartados ${it.optLong("eventos_descartados")}")
        }
        appendLine()
        listOf("instantanea_inicial" to "Al empezar", "instantanea_final" to "Al terminar").forEach { (clave, titulo) ->
            val i = j.optJSONObject(clave) ?: return@forEach
            appendLine("== $titulo (${i.optString("motor_activo")}) ==")
            listOf("archivo", "decodificador", "motor", "remuestreador", "salida").forEach { s ->
                i.optJSONObject(s)?.let { o ->
                    append("$s: ")
                    appendLine(o.keys().asSequence().joinToString(" · ") { k -> "$k=${if (o.isNull(k)) "No disponible" else o.opt(k)}" })
                }
            }
            appendLine()
        }
        j.optJSONArray("eventos")?.let { e ->
            appendLine("== Eventos (${e.length()}) ==")
            for (x in 0 until e.length()) e.getJSONObject(x).let {
                appendLine("${it.optLong("t_ms").toString().padStart(8)} ms  ${it.optString("nivel").padEnd(11)} ${it.optString("origen").padEnd(13)} ${it.optString("categoria").padEnd(13)} ${it.optString("codigo")}: ${it.optString("descripcion")}")
            }
        }
    }
}
