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
    // Cortado: lo legible sonó completo. El motor lo agrupa en la categoría ARCHIVO_CORRUPTO
    const val ARCHIVO_INCOMPLETO = "ARCHIVO_INCOMPLETO"
    const val ERROR_LECTURA = "ERROR_LECTURA"
    const val ERROR_INICIALIZACION_DECODIFICADOR = "ERROR_INICIALIZACION_DECODIFICADOR"
    const val ERROR_DECODIFICACION = "ERROR_DECODIFICACION"
    const val ERROR_SALIDA_AUDIO = "ERROR_SALIDA_AUDIO"
    const val DESCONOCIDO = "DESCONOCIDO"

    // Causa de un error de pista del motor: su categoría, salvo el archivo cortado, que se
    // muestra como incompleto y no como corrupto
    fun de(error: JSONObject): String =
        if (error.optString("codigo") == ARCHIVO_INCOMPLETO) ARCHIVO_INCOMPLETO
        else error.optString("categoria", DESCONOCIDO)

    // El archivo se acabó o se dañó a la mitad, pero lo legible ya sonó: es una advertencia y la
    // pista no cuenta como fallida
    fun sonoLoLegible(causa: String): Boolean = causa == ARCHIVO_CORRUPTO || causa == ARCHIVO_INCOMPLETO
}

// Qué hacer con una pista que falló (reglas acordadas):
//  - códec no soportado, inicialización, decodificación, corrupto → saltar sin reintentos
//  - error de lectura → un único reintento, luego saltar
//  - error de salida → no es culpa de la pista: reabrir la salida
// La cola nunca se detiene por acumular errores; solo si TODAS las restantes fallaron.
enum class AccionRecuperacion { REINTENTO, SALTO_DE_PISTA, REABRIR_SALIDA }

object PoliticaErrores {
    // Una canción de otro teléfono (Nepantla Red): un corte de Wi-Fi se ve como un error de lectura, y suele volver
    const val INTENTOS_POR_LA_RED = 4

    fun decidir(causa: String, intentosPrevios: Int, porLaRed: Boolean = false): AccionRecuperacion = when (causa) {
        CausasError.ERROR_SALIDA_AUDIO -> AccionRecuperacion.REABRIR_SALIDA
        CausasError.ERROR_LECTURA -> if (intentosPrevios < (if (porLaRed) INTENTOS_POR_LA_RED else 1)) AccionRecuperacion.REINTENTO else AccionRecuperacion.SALTO_DE_PISTA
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

    // Falló una pista a la que se llegó con «anterior»: se sigue hacia atrás. Si atrás ya no hay
    // ninguna que sirva (la dañada era la primera de la cola), una sola vez hacia adelante: el
    // sentido no vuelve a cambiar, así que no puede quedar en bucle. Devuelve el índice y si se
    // sigue yendo hacia atrás; null = ninguna sirve.
    fun trasFallarHaciaAtras(
        desde: Int, total: Int, fallidas: Set<Int>, anteriorDe: (Int) -> Int?, siguienteDe: (Int) -> Int?
    ): Pair<Int, Boolean>? =
        siguienteSinFallar(desde, total, fallidas, anteriorDe)?.let { it to true }
            ?: siguienteSinFallar(desde, total, fallidas, siguienteDe)?.let { it to false }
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

object InstantaneaAudio {
    const val MOTOR_NEPANTLA = "NEPANTLA_CORE"
    // Solo para leer informes de antes de 0.13.0 (ExoPlayer se retiró)
    const val MOTOR_EXOPLAYER = "EXOPLAYER"

    private fun n(v: Any?): Any = v ?: JSONObject.NULL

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
        val sondeo = foto?.optJSONObject("ultimo_sondeo")
        fun dispositivo(id: Int?) = n(id?.let { nombreDispositivo(it)?.let { nombre -> "$nombre (id $it)" } ?: "id $it" })
        // Lo que usa el hardware según Android 14 o posterior, y con qué modo se abrió el flujo que lo dijo
        fun hardware(h: JSONObject?, flujo: JSONObject?) = JSONObject().apply {
            put("frecuencia_hz", n(h?.largoONulo("frecuencia")))
            put("formato", n(h?.textoONulo("formato")))
            put("canales", n(h?.largoONulo("canales")))
            put("modo_rendimiento", n(flujo?.textoONulo("modo_rendimiento")))
            put("dispositivo", dispositivo(flujo?.largoONulo("dispositivo_id")?.toInt()))
        }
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
                put("ultima_crossfade_ms", n(ultima?.optJSONObject("crossfade")?.largoONulo("ms")))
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
                put("dispositivo", dispositivo(dispositivoId))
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
            // 0.25.0: aparte de lo pedido y lo aceptado. El del flujo que suena y el del sondeo, que va sin
            // baja latencia y puede pasar por otro mezclador
            put("hardware", hardware(sal?.optJSONObject("hardware"), sal))
            put("hardware_sondeo", hardware(sondeo?.optJSONObject("hardware"), sondeo))
            // 0.20.0: solo si la pista que suena es DSD. Tal cual la da el motor (cifras de la pista)
            foto?.optJSONObject("dsd")?.let { put("dsd", it) }
            // 0.23.0: velocidad y tono, y lo que cuestan en este teléfono (solo si están puestos)
            foto?.optJSONObject("tempo")?.takeIf { it.optBoolean("activo") }?.let { put("velocidad_y_tono", it) }
        }
    }
}

// ---------- Informe de una grabación ----------

object InformeReproduccion {
    // Evoluciona el esquema 3 del Laboratorio: mismas secciones de app/dispositivo,
    // más instantáneas y una línea de tiempo de eventos.
    // 5: cada evento lleva origen (USUARIO/SISTEMA/MOTOR/AUTOMATICO/APLICACION), motor,
    //    sesión y pista; los informes de esquema 4 se migran al leerlos (migrar()).
    // 6 (0.13.0): Nepantla Core es el único motor; ya no hay instantáneas ni eventos de
    //    ExoPlayer. Los informes viejos se leen igual (EXOPLAYER sigue reconociéndose).
    const val VERSION_ESQUEMA = 6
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
        // 5 → 6: mismos campos (solo dejó de haber ExoPlayer): nada que cambiar
        if (version == 5) {
            j.put("schema_version", VERSION_ESQUEMA)
            j.put("migrado_desde", version)
            return j
        }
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

    // «dsd: DSD128 · 5644800 Hz → 176400 Hz · modo ligero · f32 · 21.57× tiempo real (mín 14.2×) · …»
    private fun textoDsd(d: JSONObject): String {
        fun v(clave: String, unidad: String = "") = if (d.isNull(clave)) "No disponible" else "${d.opt(clave)}$unidad"
        return "dsd: ${v("tasa")} · ${v("frecuencia_dsd", " Hz")} → ${v("frecuencia_salida", " Hz")} · modo ${v("modo")} · ${v("precision")} · " +
            "tiempo real ${v("factor_tiempo_real_promedio", "×")} (mín ${v("factor_tiempo_real_min", "×")}) · " +
            "subdesbordamientos: motor ${v("subdesbordamientos_motor")}, AAudio ${v("subdesbordamientos_backend")}"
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
            listOf("archivo", "decodificador", "motor", "remuestreador", "salida", "hardware", "hardware_sondeo", "perfil_salida", "transiciones").forEach { s ->
                i.optJSONObject(s)?.let { o ->
                    append("$s: ")
                    appendLine(o.keys().asSequence().joinToString(" · ") { k -> "$k=${if (o.isNull(k)) "No disponible" else o.opt(k)}" })
                }
            }
            i.optJSONObject("dsd")?.let { appendLine(textoDsd(it)) }
            i.optJSONObject("velocidad_y_tono")?.let { appendLine(textoTempo(it)) }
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
