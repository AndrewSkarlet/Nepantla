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

// Quién ORIGINÓ el evento (esquema 5). El motor que lo informó va aparte (campo "motor").
//  USUARIO     una acción manual (tocar, notificación, audífonos con botón)
//  SISTEMA     Android: foco de audio, dispositivos que entran o salen
//  MOTOR       lo que el motor de audio observa por sí mismo (subdesbordamientos, errores)
//  AUTOMATICO  operaciones que el reproductor hace solo (gapless, saltar una pista mala)
//  APLICACION  la app y la grabación misma (cambio de motor por ajustes internos, etc.)
enum class OrigenDiag { USUARIO, SISTEMA, MOTOR, AUTOMATICO, APLICACION }

object MotoresDiag {
    const val NEPANTLA = "NEPANTLA_CORE"
    const val EXOPLAYER = "EXOPLAYER"
}

class EventoDiag(
    val tMs: Long,               // ms desde que empezó la grabación (reloj monotónico)
    val categoria: String,       // REPRODUCCION, SALIDA, DECODIFICADOR, MOTOR, DISPOSITIVO…
    val nivel: NivelDiag,
    val codigo: String,
    val descripcion: String,
    val origen: OrigenDiag,
    val datos: JSONObject? = null,
    val motor: String? = null,   // motor activo cuando pasó (null = no aplica)
    val sesion: Long? = null,    // sesión del motor Nepantla, si aplica
    val pista: String? = null    // media_id de la canción a la que se refiere
) {
    fun aJson(): JSONObject = JSONObject().apply {
        put("t_ms", tMs)
        put("origen", origen.name)
        put("motor", motor ?: JSONObject.NULL)
        put("sesion", sesion ?: JSONObject.NULL)
        put("pista", pista ?: JSONObject.NULL)
        put("nivel", nivel.name)
        put("categoria", categoria)
        put("codigo", codigo)
        put("descripcion", descripcion)
        if (datos != null) put("datos", datos)
    }
}

// ---------- Quién originó cada evento del reproductor ----------
// Reglas puras (probadas en la PC). Los números son las constantes de Player de Media3.

// Cambio que el reproductor hizo por su cuenta (gapless, saltar una pista mala, cambio de motor)
class TransicionInterna(val motivo: String, val codigo: String, val origen: OrigenDiag)

data class Atribucion(val codigo: String, val origen: OrigenDiag, val motivo: String)

object AtribucionEventos {
    // Player.MEDIA_ITEM_TRANSITION_REASON_*: 0 REPEAT, 1 AUTO, 2 SEEK, 3 PLAYLIST_CHANGED
    fun cambioDePista(reason: Int, interna: TransicionInterna?): Atribucion = when {
        interna != null -> Atribucion(interna.codigo, interna.origen, interna.motivo)
        reason == 1 -> Atribucion("CAMBIO_PISTA_AUTOMATICO", OrigenDiag.AUTOMATICO, "FIN_DE_CANCION")
        reason == 0 -> Atribucion("REPETICION_AUTOMATICA", OrigenDiag.AUTOMATICO, "REPETIR_CANCION")
        reason == 2 -> Atribucion("CAMBIO_PISTA_USUARIO", OrigenDiag.USUARIO, "SALTO_PEDIDO")
        else -> Atribucion("COLA_REEMPLAZADA", OrigenDiag.USUARIO, "COLA_NUEVA")
    }

    // Player.PLAY_WHEN_READY_CHANGE_REASON_*: 1 USER_REQUEST, 2 AUDIO_FOCUS_LOSS,
    // 3 AUDIO_BECOMING_NOISY, 4 REMOTE, 5 END_OF_MEDIA_ITEM, 6 SUPPRESSED_TOO_LONG
    fun playWhenReady(reproducir: Boolean, reason: Int): Atribucion {
        val (origen, motivo) = when (reason) {
            1 -> OrigenDiag.USUARIO to "USUARIO"
            4 -> OrigenDiag.USUARIO to "CONTROL_REMOTO"
            2 -> OrigenDiag.SISTEMA to "PERDIDA_DE_FOCO"
            3 -> OrigenDiag.SISTEMA to "AUDIFONOS_DESCONECTADOS"
            5 -> OrigenDiag.AUTOMATICO to "FIN_DE_CANCION"
            6 -> OrigenDiag.SISTEMA to "SUPRIMIDO_DEMASIADO"
            else -> OrigenDiag.SISTEMA to "OTRO"
        }
        val sufijo = when (origen) { OrigenDiag.USUARIO -> "USUARIO"; OrigenDiag.SISTEMA -> "SISTEMA"; else -> "AUTOMATICA" }
        return Atribucion((if (reproducir) "REANUDACION_" else "PAUSA_") + sufijo, origen, motivo)
    }

    // Player.DISCONTINUITY_REASON_SEEK = 1. Un salto a otra canción ya es "cambio de pista": null.
    fun busqueda(reason: Int, mismaCancion: Boolean, interna: TransicionInterna?): Atribucion? = when {
        reason != 1 || !mismaCancion -> null
        interna != null -> Atribucion("BUSQUEDA_AUTOMATICA", interna.origen, interna.motivo)
        else -> Atribucion("SEEK_USUARIO", OrigenDiag.USUARIO, "USUARIO")
    }
}

// ---------- Errores de pista: causa y qué hacer ----------

object CausasError {
    const val CODEC_NO_SOPORTADO = "CODEC_NO_SOPORTADO"
    const val ARCHIVO_CORRUPTO = "ARCHIVO_CORRUPTO"
    const val ERROR_LECTURA = "ERROR_LECTURA"
    const val ERROR_INICIALIZACION_DECODIFICADOR = "ERROR_INICIALIZACION_DECODIFICADOR"
    const val ERROR_DECODIFICACION = "ERROR_DECODIFICACION"
    const val ERROR_SALIDA_AUDIO = "ERROR_SALIDA_AUDIO"
    const val DESCONOCIDO = "DESCONOCIDO"

    // Códigos de PlaybackException de Media3 (ExoPlayer) → causa
    fun deExoPlayer(codigo: Int): String = when (codigo) {
        4004, 4005, 3003, 3004 -> CODEC_NO_SOPORTADO   // DECODING_FORMAT_EXCEEDS_CAPABILITIES / _UNSUPPORTED, PARSING_*_UNSUPPORTED
        3001, 3002 -> ARCHIVO_CORRUPTO                  // PARSING_CONTAINER_MALFORMED / MANIFEST_MALFORMED
        in 2000..2999 -> ERROR_LECTURA                  // IO_*
        4001, 4006 -> ERROR_INICIALIZACION_DECODIFICADOR // DECODER_INIT_FAILED / DECODING_RESOURCES_RECLAIMED
        4002, 4003 -> ERROR_DECODIFICACION              // DECODER_QUERY_FAILED / DECODING_FAILED
        in 5000..5999 -> ERROR_SALIDA_AUDIO             // AUDIO_TRACK_*
        else -> DESCONOCIDO
    }
}

// Qué hacer con una pista que falló (reglas acordadas):
//  - códec no soportado, inicialización, decodificación, corrupto → saltar sin reintentos
//  - error de lectura → un único reintento, luego saltar
//  - error de salida → no es culpa de la pista: reabrir la salida
// La cola nunca se detiene por acumular errores; solo si TODAS las restantes fallaron.
enum class AccionRecuperacion { REINTENTO, SALTO_DE_PISTA, REABRIR_SALIDA }

object PoliticaErrores {
    fun decidir(causa: String, intentosPrevios: Int): AccionRecuperacion = when (causa) {
        CausasError.ERROR_SALIDA_AUDIO -> AccionRecuperacion.REABRIR_SALIDA
        CausasError.ERROR_LECTURA -> if (intentosPrevios < 1) AccionRecuperacion.REINTENTO else AccionRecuperacion.SALTO_DE_PISTA
        else -> AccionRecuperacion.SALTO_DE_PISTA
    }

    // Siguiente índice que no haya fallado en esta vuelta. `siguienteDe` es el orden de la
    // cola (repetición/aleatorio). Devuelve null si no hay más o si TODAS las restantes fallaron.
    fun siguienteSinFallar(desde: Int, total: Int, fallidas: Set<Int>, siguienteDe: (Int) -> Int?): Int? {
        var i = desde
        repeat(total) {
            val n = siguienteDe(i) ?: return null
            if (n !in fallidas) return n
            i = n
        }
        return null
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
        val siguiente = foto?.optJSONObject("siguiente")
        val ultima = foto?.optJSONArray("transiciones")?.let { t -> if (t.length() > 0) t.optJSONObject(t.length() - 1) else null }
        val gapless = foto?.optJSONObject("gapless_pista")
        return JSONObject().apply {
            put("motor_activo", MOTOR_NEPANTLA)
            // Gapless: lo que informa el motor de la pista siguiente y de la última transición
            put("transiciones", JSONObject().apply {
                put("siguiente", n(siguiente?.textoONulo("estado")))
                put("ms_preparacion", n(siguiente?.largoONulo("ms_preparacion")))
                put("ultima_tipo", n(ultima?.textoONulo("tipo")))
                put("ultima_continuidad", n(ultima?.textoONulo("continuidad")))
                put("ultima_bit_perfecta", if (ultima == null || !ultima.has("bit_perfecta")) JSONObject.NULL else ultima.optBoolean("bit_perfecta"))
                put("ultima_corte_ms", n(ultima?.largoONulo("corte_medido_ms")))
                put("ultima_subdesbordamientos", n(ultima?.largoONulo("subdesbordamientos_motor_durante")))
                put("metadatos_gapless", n(gapless?.textoONulo("metadatos_gapless")))
                put("retardo_codificador_frames", n(gapless?.largoONulo("retardo_codificador_frames")))
                put("relleno_codificador_frames", n(gapless?.largoONulo("relleno_codificador_frames")))
            })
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
            // ExoPlayer hace gapless por su cuenta (Media3) y no expone estos datos
            put("transiciones", JSONObject().apply {
                listOf("siguiente", "ms_preparacion", "ultima_tipo", "ultima_continuidad", "ultima_bit_perfecta",
                    "ultima_corte_ms", "ultima_subdesbordamientos", "metadatos_gapless",
                    "retardo_codificador_frames", "relleno_codificador_frames").forEach { put(it, JSONObject.NULL) }
                put("nota", "ExoPlayer encadena las pistas por su cuenta y no informa estos datos")
            })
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
    // 5: cada evento lleva origen (USUARIO/SISTEMA/MOTOR/AUTOMATICO/APLICACION), motor,
    //    sesión y pista; los informes de esquema 4 se migran al leerlos (migrar()).
    const val VERSION_ESQUEMA = 5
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

    // Informes viejos (esquema 4) → esquema 5. En el 4, "origen" mezclaba quién lo
    // originó con qué motor lo informó: APP / SISTEMA / NEPANTLA_CORE / EXOPLAYER.
    // No se inventa nada: lo que no se puede saber queda en null.
    fun migrar(original: JSONObject): JSONObject {
        val version = original.optInt("schema_version", VERSION_ESQUEMA)
        if (version >= VERSION_ESQUEMA) return original
        val j = JSONObject(original.toString())
        val motorInicial = j.textoONulo("motor_inicial")
        j.optJSONArray("eventos")?.let { eventos ->
            for (i in 0 until eventos.length()) {
                val e = eventos.optJSONObject(i) ?: continue
                val viejo = e.optString("origen")
                val (origen, motor) = when (viejo) {
                    "NEPANTLA_CORE" -> "MOTOR" to "NEPANTLA_CORE"
                    "EXOPLAYER" -> "MOTOR" to "EXOPLAYER"
                    "SISTEMA" -> "SISTEMA" to null
                    else -> "APLICACION" to null // "APP": no se puede saber si fue el usuario
                }
                e.put("origen", origen)
                e.put("motor", motor ?: JSONObject.NULL)
                e.put("sesion", e.optJSONObject("datos")?.largoONulo("sesion_motor") ?: JSONObject.NULL)
                e.put("pista", e.optJSONObject("datos")?.optJSONObject("cancion")?.textoONulo("media_id") ?: JSONObject.NULL)
                e.put("origen_v4", viejo)
            }
        }
        j.put("schema_version", VERSION_ESQUEMA)
        j.put("migrado_desde", version)
        j.put("nota_migracion", "Esquema $version → $VERSION_ESQUEMA: el origen «APP» quedó como APLICACION porque el esquema $version no distinguía al usuario de las operaciones automáticas" +
            (motorInicial?.let { "; motor inicial $it" } ?: ""))
        return j
    }

    // Copia para compartir: sin títulos, artistas ni nombres de archivo salvo que se pida.
    // Todo lo identificable vive en objetos "cancion", así que basta con vaciarlos.
    fun paraCompartir(original: JSONObject, incluirNombres: Boolean, incluirDispositivos: Boolean = false): JSONObject {
        val base = JSONObject(original.toString())
        // Nombres Bluetooth → «Bluetooth» salvo que se pidan (corrección 5 de 0.12.0)
        val copia = if (incluirDispositivos) base else PrivacidadDispositivos.json(base)
        if (!incluirNombres) ocultarCanciones(copia)
        copia.optJSONObject("privacidad")?.put("nombres_incluidos", incluirNombres)
        copia.optJSONObject("privacidad")?.put("nombres_de_dispositivos_incluidos", incluirDispositivos)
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
        appendLine("Canción al empezar: ${textoCancion(j.optJSONObject("cancion"))}")
        j.optJSONObject("estadisticas_grabacion")?.let {
            appendLine("Duración ${it.optLong("duracion_ms")} ms · eventos ${it.optInt("eventos_guardados")} (" +
                "${it.optInt("eventos_error")} errores, ${it.optInt("eventos_advertencia")} advertencias) · " +
                "descartados ${it.optLong("eventos_descartados")}")
        }
        appendLine()
        listOf("instantanea_inicial" to "Al empezar", "instantanea_final" to "Al terminar").forEach { (clave, titulo) ->
            val i = j.optJSONObject(clave) ?: return@forEach
            appendLine("== $titulo (${i.optString("motor_activo")}) ==")
            listOf("archivo", "decodificador", "motor", "remuestreador", "salida", "transiciones").forEach { s ->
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
                val motor = when (it.optString("motor")) { "NEPANTLA_CORE" -> "Core"; "EXOPLAYER" -> "Exo"; else -> "-" }
                // La canción del evento (cambios de pista, errores…), si la trae
                val cancion = it.optJSONObject("datos")?.optJSONObject("cancion")?.let { c -> " · «${textoCancion(c)}»" } ?: ""
                appendLine("${it.optLong("t_ms").toString().padStart(8)} ms  ${it.optString("nivel").padEnd(11)} ${it.optString("origen").padEnd(10)} ${motor.padEnd(4)} ${it.optString("categoria").padEnd(13)} ${it.optString("codigo")}: ${it.optString("descripcion")}$cancion")
            }
        }
    }
}
