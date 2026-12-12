package com.project.nepantla

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.content.ContentUris
import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaLibraryInfo
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

// ---------- Diagnóstico de reproducción (público) ----------
//
// Se abre tocando la etiqueta de formato del reproductor. Muestra lo que informa
// el motor que esté sonando y, bajo demanda, graba una sesión de eventos.
//
// Arquitectura de la grabación:
//   productores (hilo principal: reproductor, ExoPlayer, Android)
//        │  registrar(): O(1), sin E/S, nunca bloquea; si no se graba, no hace nada
//        ▼
//   ColaDiagnostico acotada (prioriza advertencias/errores y cuenta descartes)
//        │  cada 500 ms
//        ▼
//   hilo "nepantla-diagnostico" (prioridad mínima): serializa y escribe JSONL
//        │  al detener
//        ▼
//   informe final (.nadreport, esquema 4) en files/diagnostico_reproduccion
//
// El hilo de audio del motor (Rust) nunca toca nada de esto: los eventos del
// motor se leen de su registro con el sondeo que el reproductor ya hace.
// Cualquier falla del diagnóstico se atrapa aquí y jamás detiene la música.
// No guarda audio, ni rutas: solo título, artista y nombre del archivo, que
// se pueden ocultar al exportar.
object DiagnosticoReproduccion {
    private const val CAPACIDAD_COLA = 2000
    private const val INTERVALO_ESCRITURA_MS = 500L
    private const val CARPETA_PARCIALES = "diagnostico_reproduccion_parcial"

    // Historial propio (no es el del Laboratorio)
    private val almacen = AlmacenInformes("diagnostico_reproduccion", maximo = 40)

    // ---------- Lo que informa ExoPlayer (lo llena OyenteExo en el hilo principal) ----------
    @Volatile var datosExo = DatosExo()
        internal set

    fun reiniciarDatosExo() { datosExo = DatosExo() }

    // ---------- Reproductor actual (lo fija el servicio) ----------
    // Solo se usa en el hilo principal
    var reproductor: Player? = null
    // Duración de la canción actual según el reproductor (se copia en el hilo
    // principal: el Player no se puede consultar desde otros hilos)
    @Volatile var duracionMs: Long? = null
    private var app: Context? = null
    val contextoApp: Context? get() = app

    fun iniciar(context: Context) {
        if (app != null) return
        app = context.applicationContext
        // Si la app se cerró a media grabación, se rescata lo que alcanzó a escribirse
        hilo.execute { runCatching { recuperarParciales(context.applicationContext) } }
    }

    // ---------- Estado visible en la interfaz ----------
    var grabando by mutableStateOf(false)
        private set
    var inicioGrabacion by mutableLongStateOf(0L) // SystemClock.elapsedRealtime()
        private set
    // Cambia cada vez que se guarda o borra un informe (para refrescar la lista)
    var versionHistorial by mutableLongStateOf(0L)
        private set

    private class Grabacion(
        val t0: Long,
        val nombreBase: String,
        val parcial: File,
        val escritor: BufferedWriter,
        val cola: ColaDiagnostico,
        val encabezado: JSONObject
    ) {
        var lineas = 0L
        var fallosEscritura = 0
        val nombres = mutableMapOf<String, String?>() // media_id → nombre de archivo
    }

    @Volatile private var activa: Grabacion? = null
    private val principal = Handler(Looper.getMainLooper())
    private val hilo = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "nepantla-diagnostico").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }
    private var tarea: ScheduledFuture<*>? = null
    // Último evento del registro del motor ya reenviado
    @Volatile private var ultimoEventoMotor = 0L

    // ¿Hay que producir eventos? (barato: una lectura volátil)
    val activo: Boolean get() = activa != null

    // ---------- Productores ----------

    // Canción que suena (media_id) y motor activo: contexto por omisión de cada evento
    @Volatile var mediaIdActual: String? = null

    // El reproductor Nepantla traduce sus tokens de pista a media_id (lo fija él mismo)
    @Volatile var resolverToken: ((Long) -> String?)? = null

    fun motorActivo(): String =
        if (AjustesAudio.motorEfectivo == MotorReproduccion.NEPANTLA) MotoresDiag.NEPANTLA else MotoresDiag.EXOPLAYER

    fun registrar(
        categoria: String,
        nivel: NivelDiag,
        codigo: String,
        descripcion: String,
        origen: OrigenDiag = OrigenDiag.APLICACION,
        datos: JSONObject? = null,
        motor: String? = null,
        sesion: Long? = null,
        pista: String? = null
    ) {
        val g = activa ?: return
        runCatching {
            g.cola.poner(EventoDiag(
                SystemClock.elapsedRealtime() - g.t0, categoria, nivel, codigo, descripcion, origen, datos,
                motor = motor ?: motorActivo(),
                sesion = sesion,
                pista = pista ?: mediaIdActual
            ))
        }
    }

    // ---------- Transiciones que NO pidió el usuario ----------
    // Media3 informa como "SEEK" cualquier cambio de índice que no fue un fin natural, así
    // que el reproductor marca aquí sus cambios internos (gapless, saltar una pista que
    // falló) para que el oyente no los atribuya al usuario.
    @Volatile private var interna: Pair<TransicionInterna, Long>? = null

    fun marcarTransicionInterna(motivo: String, codigo: String = "CAMBIO_PISTA_AUTOMATICO", origen: OrigenDiag = OrigenDiag.AUTOMATICO) {
        interna = TransicionInterna(motivo, codigo, origen) to SystemClock.elapsedRealtime() + 1500
    }

    internal fun verTransicionInterna(): TransicionInterna? =
        interna?.takeIf { SystemClock.elapsedRealtime() <= it.second }?.first

    internal fun tomarTransicionInterna(): TransicionInterna? = verTransicionInterna().also { interna = null }

    // Reenvía los eventos nuevos del registro del motor (lo llama el sondeo del reproductor)
    fun reenviarEventosMotor() {
        if (activa == null) return
        registrarEventosMotor(leerEventosMotor() ?: return)
    }

    // En un hilo de fondo (sondeo del reproductor): pide a Core los eventos nuevos
    fun leerEventosMotor(): JSONArray? = if (activa == null) null else runCatching { MotorNepantla.eventos(ultimoEventoMotor) }.getOrNull()

    // En el hilo principal: los registra (resuelve el token de la pista)
    fun registrarEventosMotor(nuevos: JSONArray) {
        if (activa == null) return
        runCatching {
            for (i in 0 until nuevos.length()) {
                val e = nuevos.getJSONObject(i)
                ultimoEventoMotor = maxOf(ultimoEventoMotor, e.optLong("id"))
                val nivel = when (e.optString("nivel")) {
                    "ERROR" -> NivelDiag.ERROR
                    "ADVERTENCIA" -> NivelDiag.ADVERTENCIA
                    "INFO" -> NivelDiag.INFO
                    else -> null // rastreo y depuración no van al informe público
                } ?: continue
                val codigo = e.optString("codigo")
                // Estos errores los registra el reproductor ya clasificados (causa + acción): no duplicar
                if (codigo in CODIGOS_CLASIFICADOS_POR_LA_APP) continue
                val datos = JSONObject().apply {
                    put("t_motor_ms", e.optLong("t_ms"))
                    if (!e.isNull("pista")) put("token_pista", e.optLong("pista"))
                    e.optJSONObject("datos")?.let { put("motor", it) }
                }
                val token = if (e.isNull("pista")) null else e.optLong("pista")
                registrar(
                    e.optString("modulo"), nivel, codigo, e.optString("descripcion"),
                    origen = if (codigo in CODIGOS_AUTOMATICOS) OrigenDiag.AUTOMATICO else OrigenDiag.MOTOR,
                    datos = datos, motor = MotoresDiag.NEPANTLA, sesion = e.optLong("sesion"),
                    pista = token?.let { t -> resolverToken?.invoke(t) }
                )
            }
        }
    }

    // Operaciones del motor que nadie pidió a mano (gapless)
    private val CODIGOS_AUTOMATICOS = setOf(
        "PREPARACION_PISTA_SIGUIENTE", "PREPARACION_PISTA_COMPLETADA", "PREPARACION_CANCELADA",
        "TRANSICION_INICIADA", "TRANSICION_COMPLETADA", "TRANSICION_FALLIDA",
        "CAMBIO_DECODIFICADOR", "RECONFIGURACION_FORMATO", "REINICIALIZACION_BACKEND"
    )
    private val CODIGOS_CLASIFICADOS_POR_LA_APP = setOf("PISTA_CON_ERROR", "PREPARACION_FALLIDA")

    // Estadísticas de una sesión de Nepantla Core que termina (lo que contó el motor)
    fun resumenSesionNepantla(foto: JSONObject?, motivo: String) {
        if (activa == null || foto == null) return
        runCatching {
            val m = foto.optJSONObject("metricas")
            val sal = m?.optJSONObject("salida")
            val dec = m?.optJSONObject("decodificacion")
            val cie = m?.optJSONObject("cierre")
            val bk = m?.optJSONObject("backend")
            val gen = m?.optJSONObject("general")
            val datos = JSONObject().apply {
                put("sesion_motor", foto.optLong("sesion"))
                put("motivo", motivo)
                put("estado", foto.optString("estado"))
                put("subdesbordamientos_motor", sal?.largoONulo("subdesbordamientos_motor") ?: JSONObject.NULL)
                put("subdesbordamientos_sistema_xrun", bk?.optJSONObject("subdesbordamientos")?.largoONulo("valor") ?: JSONObject.NULL)
                put("frames_descartados", cie?.largoONulo("frames_descartados") ?: JSONObject.NULL)
                put("frames_descartados_busqueda", cie?.largoONulo("frames_descartados_busqueda") ?: JSONObject.NULL)
                put("frames_omitidos_busqueda", cie?.largoONulo("frames_omitidos_busqueda") ?: JSONObject.NULL)
                put("paquetes_danados", dec?.largoONulo("paquetes_danados") ?: JSONObject.NULL)
                put("errores_salida", sal?.largoONulo("errores") ?: JSONObject.NULL)
                put("errores_recuperables", gen?.largoONulo("errores_recuperables") ?: JSONObject.NULL)
                put("errores_fatales", gen?.largoONulo("errores_fatales") ?: JSONObject.NULL)
            }
            val sub = (datos.optLong("subdesbordamientos_motor") + datos.optLong("subdesbordamientos_sistema_xrun"))
            registrar("MOTOR", if (sub > 0) NivelDiag.ADVERTENCIA else NivelDiag.INFO, "RESUMEN_SESION_MOTOR",
                "Sesión ${foto.optLong("sesion")} del motor terminó ($motivo)", OrigenDiag.MOTOR, datos,
                motor = MotoresDiag.NEPANTLA, sesion = foto.optLong("sesion"))
        }
    }

    // ---------- Instantánea del motor que suena ----------

    fun instantanea(context: Context): JSONObject = runCatching {
        if (AjustesAudio.motorEfectivo == MotorReproduccion.NEPANTLA) {
            val am = context.getSystemService(AudioManager::class.java)
            InstantaneaAudio.desdeNepantla(MotorNepantla.estado(), BuildConfig.VERSION_INTERFAZ, BuildConfig.COMMIT_GIT) { id ->
                // Nombre mostrado y tipo («FiiO KA3 · USB_DIADEMA»)
                am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.firstOrNull { it.id == id }?.let { ContextoInforme.describirSalida(it) }
            }
        } else {
            InstantaneaAudio.desdeExo(datosExo, versionMedia3(), BuildConfig.VERSION_INTERFAZ, BuildConfig.COMMIT_GIT, duracionMs)
        }
    }.getOrElse { JSONObject().put("error_instantanea", it.toString()) }

    @OptIn(UnstableApi::class)
    fun versionMedia3(): String = MediaLibraryInfo.VERSION

    private fun cancionDe(item: MediaItem?): JSONObject? = item?.let {
        JSONObject().apply {
            put("titulo", it.mediaMetadata.title?.toString() ?: JSONObject.NULL)
            put("artista", it.mediaMetadata.artist?.toString() ?: JSONObject.NULL)
            put("media_id", it.mediaId)
        }
    }

    // ---------- Grabar ----------

    // Empieza a grabar. Devuelve null si arrancó, o el motivo si no.
    fun empezar(context: Context): String? {
        if (activa != null) return null
        return try {
            val ahora = Date()
            val t0 = SystemClock.elapsedRealtime()
            val nombreBase = "nepantla-reproduccion-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(ahora)
            val dir = File(context.filesDir, CARPETA_PARCIALES).apply { mkdirs() }
            val parcial = File(dir, "$nombreBase.jsonl")
            val motor = AjustesAudio.motorEfectivo
            val encabezado = JSONObject().apply {
                put("inicio", iso(ahora))
                put("zona_horaria", TimeZone.getDefault().id)
                put("aplicacion", JSONObject().apply {
                    put("paquete", context.packageName)
                    put("version", BuildConfig.VERSION_NAME)
                    put("version_interfaz", BuildConfig.VERSION_INTERFAZ)
                    put("codigo_version", BuildConfig.VERSION_CODE)
                    put("tipo_compilacion", BuildConfig.BUILD_TYPE)
                    put("commit_git", BuildConfig.COMMIT_GIT.ifEmpty { JSONObject.NULL })
                    put("version_motor", MotorNepantla.version() ?: JSONObject.NULL)
                    put("version_media3", versionMedia3())
                })
                put("dispositivo", ContextoInforme.datosDispositivo())
                put("audio_android", ContextoInforme.datosAudio(context))
                put("privacidad", JSONObject().apply {
                    put("nombres_incluidos", true)
                    put("rutas_incluidas", false)
                    put("audio_incluido", false)
                })
                put("motor_inicial", if (motor == MotorReproduccion.NEPANTLA) InstantaneaAudio.MOTOR_NEPANTLA else InstantaneaAudio.MOTOR_EXOPLAYER)
                // Canción al empezar (todo lo identificable va en objetos "cancion": se ocultan al exportar)
                put("cancion", cancionDe(reproductor?.currentMediaItem) ?: JSONObject.NULL)
                put("posicion_inicial_ms", reproductor?.currentPosition ?: JSONObject.NULL)
            }
            val inicial = instantanea(context)
            val escritor = parcial.bufferedWriter()
            // Las dos primeras líneas permiten rescatar la grabación si la app se cierra
            escritor.write(JSONObject().put("_encabezado", encabezado).toString()); escritor.newLine()
            escritor.write(JSONObject().put("_instantanea_inicial", inicial).toString()); escritor.newLine()
            escritor.flush()
            // Sin eventos retroactivos del motor: se empieza desde el último que ya existe
            ultimoEventoMotor = 0L
            val previos = MotorNepantla.eventos(0)
            for (i in 0 until previos.length()) ultimoEventoMotor = maxOf(ultimoEventoMotor, previos.getJSONObject(i).optLong("id"))

            val g = Grabacion(t0, nombreBase, parcial, escritor, ColaDiagnostico(CAPACIDAD_COLA), encabezado)
            activa = g
            inicioGrabacion = t0
            grabando = true
            registrar("GRABACION", NivelDiag.INFO, "GRABACION_INICIADA", "Empieza la grabación con ${motor.nombre}",
                datos = JSONObject().put("cancion", cancionDe(reproductor?.currentMediaItem) ?: JSONObject.NULL))
            context.getSystemService(AudioManager::class.java)?.registerAudioDeviceCallback(dispositivos, principal)
            tarea = hilo.scheduleWithFixedDelay({ escribirPendientes(g) }, INTERVALO_ESCRITURA_MS, INTERVALO_ESCRITURA_MS, TimeUnit.MILLISECONDS)
            null
        } catch (e: Throwable) {
            activa = null
            grabando = false
            "No se pudo empezar a grabar: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    // Detiene y guarda. alTerminar llega en el hilo principal con el archivo o un error.
    fun detener(context: Context, alTerminar: (File?, String?) -> Unit = { _, _ -> }) {
        val g = activa ?: return
        registrar("GRABACION", NivelDiag.INFO, "GRABACION_DETENIDA", "Grabación detenida por el usuario")
        val final = instantanea(context)
        activa = null
        grabando = false
        runCatching { context.getSystemService(AudioManager::class.java)?.unregisterAudioDeviceCallback(dispositivos) }
        tarea?.cancel(false)
        tarea = null
        val fin = Date()
        hilo.execute {
            val resultado = runCatching {
                escribirPendientes(g)
                runCatching { g.escritor.close() }
                g.encabezado.put("fin", iso(fin))
                g.encabezado.put("motor_final", final.optString("motor_activo"))
                val informe = ensamblarDesdeParcial(g.parcial, final, JSONObject().apply {
                    put("duracion_ms", SystemClock.elapsedRealtime() - g.t0)
                    put("eventos_descartados", g.cola.descartados)
                    put("advertencias_o_errores_descartados", g.cola.descartadosGraves)
                    put("informativos_desplazados", g.cola.desplazados)
                    put("fallos_de_escritura", g.fallosEscritura)
                    put("capacidad_cola", CAPACIDAD_COLA)
                    put("recuperado", false)
                }, encabezadoActual = g.encabezado)
                val archivo = almacen.guardar(context, g.nombreBase, informe.toString(2))
                g.parcial.delete()
                archivo
            }
            principal.post {
                versionHistorial++
                resultado.fold({ alTerminar(it, null) }, { alTerminar(null, "No se pudo guardar el informe: ${it.message}") })
            }
        }
    }

    // Hilo del escritor: saca lo pendiente de la cola y lo agrega al archivo parcial
    private fun escribirPendientes(g: Grabacion) {
        val lote = g.cola.sacarTodo()
        if (lote.isEmpty()) return
        try {
            lote.forEach { e ->
                val json = e.aJson()
                // Nombre del archivo (sin ruta) para la canción del evento
                json.optJSONObject("datos")?.optJSONObject("cancion")?.let { c ->
                    val id = c.optString("media_id")
                    if (id.isNotEmpty() && !c.has("archivo")) c.put("archivo", nombreArchivo(g, id) ?: JSONObject.NULL)
                }
                g.escritor.write(json.toString())
                g.escritor.newLine()
                g.lineas++
            }
            g.escritor.flush()
        } catch (e: Throwable) {
            // Falla de almacenamiento: se cuenta; si se repite, se detiene la grabación (la música sigue)
            g.fallosEscritura++
            if (g.fallosEscritura >= 3) principal.post { app?.let { detener(it) } }
        }
    }

    private fun nombreArchivo(g: Grabacion, mediaId: String): String? = g.nombres.getOrPut(mediaId) {
        val c = app ?: return@getOrPut null
        val id = mediaId.toLongOrNull() ?: return@getOrPut null
        runCatching {
            c.contentResolver.query(
                UrisCanciones.de(id),
                arrayOf(MediaStore.Audio.Media.DISPLAY_NAME), null, null, null
            )?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
    }

    private fun ensamblarDesdeParcial(parcial: File, final: JSONObject?, estadisticas: JSONObject, encabezadoActual: JSONObject? = null): JSONObject {
        var encabezado = encabezadoActual
        var inicial: JSONObject? = null
        return parcial.bufferedReader().useLines { lineas ->
            val eventos = lineas.filter { linea ->
                when {
                    linea.startsWith("{\"_encabezado\"") -> {
                        if (encabezado == null) encabezado = runCatching { JSONObject(linea).getJSONObject("_encabezado") }.getOrNull()
                        false
                    }
                    linea.startsWith("{\"_instantanea_inicial\"") -> {
                        inicial = runCatching { JSONObject(linea).getJSONObject("_instantanea_inicial") }.getOrNull()
                        false
                    }
                    else -> true
                }
            }
            // El filtro es perezoso: el encabezado se lee antes de usarlo abajo
            val lista = eventos.toList()
            InformeReproduccion.ensamblar(encabezado ?: JSONObject(), inicial, lista.asSequence(), final, estadisticas)
        }
    }

    // Grabaciones que quedaron a medias (la app se cerró): se guardan como recuperadas
    private fun recuperarParciales(context: Context) {
        val dir = File(context.filesDir, CARPETA_PARCIALES)
        dir.listFiles { f -> f.extension == "jsonl" }?.forEach { parcial ->
            if (activa?.parcial == parcial) return@forEach
            runCatching {
                val informe = ensamblarDesdeParcial(parcial, null, JSONObject().apply {
                    put("recuperado", true)
                    put("nota", "La app se cerró durante la grabación; faltan la instantánea final y los últimos eventos sin escribir")
                })
                almacen.guardar(context, parcial.nameWithoutExtension, informe.toString(2))
            }
            parcial.delete()
        }
        principal.post { versionHistorial++ }
    }

    private fun iso(d: Date) = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US).format(d)

    // Dispositivos de salida que aparecen o desaparecen (solo mientras se graba)
    private val dispositivos = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = avisar(added, true)
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = avisar(removed, false)
        private fun avisar(lista: Array<out AudioDeviceInfo>, conectado: Boolean) {
            lista.filter { it.isSink }.forEach { d ->
                registrar("DISPOSITIVO", NivelDiag.INFO, if (conectado) "DISPOSITIVO_CONECTADO" else "DISPOSITIVO_DESCONECTADO",
                    "${ContextoInforme.describirSalida(d)} ${if (conectado) "conectado" else "desconectado"}", OrigenDiag.SISTEMA,
                    JSONObject().apply {
                        put("tipo", ContextoInforme.tipoDispositivo(d.type))
                        put("tipo_codigo", d.type)
                        put("nombre", d.productName?.toString() ?: JSONObject.NULL)
                        put("nombre_mostrado", ContextoInforme.nombreMostrado(d))
                        put("id", d.id)
                        put("frecuencias", org.json.JSONArray(d.sampleRates.toList()))
                    })
            }
        }
    }

    // ---------- Historial ----------

    fun listar(context: Context): List<File> = almacen.listar(context)

    // Los informes de esquemas anteriores se migran al leerlos (el archivo no se toca)
    fun leer(archivo: File): JSONObject? = runCatching { InformeReproduccion.migrar(JSONObject(archivo.readText())) }.getOrNull()

    fun borrar(archivo: File) { almacen.borrar(archivo); versionHistorial++ }

    fun borrarTodo(context: Context) { almacen.borrarTodo(context); versionHistorial++ }

    // Leer, quitar nombres y escribir las copias es E/S: va en Dispatchers.IO. La hoja
    // de compartir del sistema se abre después, en el hilo de quien llama (Main).
    suspend fun compartir(context: Context, archivo: File, incluirNombres: Boolean, incluirDispositivos: Boolean = false) {
        val archivos = withContext(Dispatchers.IO) {
            val original = leer(archivo) ?: error("El informe está dañado")
            PrivacidadDispositivos.recordarConectados(context)
            val copia = InformeReproduccion.paraCompartir(original, incluirNombres, incluirDispositivos)
            val base = archivo.nameWithoutExtension
            listOf(
                ContextoInforme.copiaTemporal(context, "$base.${InformeReproduccion.EXTENSION}", copia.toString(2)),
                ContextoInforme.copiaTemporal(context, "$base.txt", InformeReproduccion.aTexto(copia))
            )
        }
        ContextoInforme.compartirArchivos(context, archivos, "Diagnóstico de reproducción de Nepantla", "Exportar informe")
    }
}

// ---------- Eventos del reproductor (ambos motores, vía la interfaz Player) ----------
//
// Distingue lo que hizo el usuario de lo que pasó solo:
//  - cambio de pista: USUARIO si fue un salto pedido; AUTOMATICO si terminó la canción,
//    fue gapless, repetición o un salto por error (marcado por el reproductor)
//  - pausa/reanudación: USUARIO (toque, notificación, botón) o SISTEMA (foco, audífonos)
//  - búsqueda: solo dentro de la misma canción (un salto de canción ya es "cambio de pista")
class OyenteReproduccion(private val player: Player) : Player.Listener {
    private val principal = Handler(Looper.getMainLooper())
    private val d = DiagnosticoReproduccion

    private fun datosCancion(item: MediaItem?) = JSONObject().apply {
        item?.let {
            put("cancion", JSONObject().apply {
                put("titulo", it.mediaMetadata.title?.toString() ?: JSONObject.NULL)
                put("artista", it.mediaMetadata.artist?.toString() ?: JSONObject.NULL)
                put("media_id", it.mediaId)
            })
        }
    }

    private fun copiarDuracion() {
        d.duracionMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0 }
    }

    override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) = copiarDuracion()

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        val anterior = d.mediaIdActual
        d.mediaIdActual = mediaItem?.mediaId
        copiarDuracion()
        val interna = d.tomarTransicionInterna()
        if (!d.activo) return
        val (codigo, origen, motivo) = AtribucionEventos.cambioDePista(reason, interna)
        d.registrar("REPRODUCCION", NivelDiag.INFO, codigo, "Cambio de pista ($motivo)", origen,
            datos = datosCancion(mediaItem).put("motivo", motivo).put("pista_anterior", anterior ?: JSONObject.NULL),
            pista = mediaItem?.mediaId)
        // Instantánea cuando el motor ya abrió la nueva canción. Con saltos rápidos solo
        // cuenta la última (bloque 7: antes se tomaban todas seguidas en el hilo principal)
        principal.removeCallbacks(instantaneaPendiente)
        principal.postDelayed(instantaneaPendiente, 1500)
    }

    private val instantaneaPendiente = Runnable { if (d.activo) instantaneaDiferida() }

    private fun instantaneaDiferida() {
        val ctx = d.contextoApp ?: return
        d.registrar("INSTANTANEA", NivelDiag.INFO, "INSTANTANEA_CANCION", "Datos técnicos de la canción actual",
            datos = d.instantanea(ctx))
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (!d.activo) return
        val (codigo, origen, motivo) = AtribucionEventos.playWhenReady(playWhenReady, reason)
        d.registrar("REPRODUCCION", NivelDiag.INFO, codigo,
            if (playWhenReady) "Reproducir ($motivo)" else "Pausa ($motivo)", origen,
            datos = JSONObject().apply {
                put("motivo", motivo)
                put("posicion_ms", player.currentPosition)
            })
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        if (!d.activo) return
        val a = AtribucionEventos.busqueda(reason, oldPosition.mediaItemIndex == newPosition.mediaItemIndex, d.verTransicionInterna()) ?: return
        d.registrar("REPRODUCCION", NivelDiag.INFO, a.codigo,
            "Búsqueda de ${oldPosition.positionMs} a ${newPosition.positionMs} ms", a.origen,
            datos = JSONObject().apply {
                put("desde_ms", oldPosition.positionMs)
                put("hasta_ms", newPosition.positionMs)
                put("motivo", a.motivo)
            })
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        copiarDuracion()
        if (!d.activo) return
        when (playbackState) {
            Player.STATE_ENDED -> d.registrar("REPRODUCCION", NivelDiag.INFO, "FIN_DE_COLA", "La cola terminó", OrigenDiag.AUTOMATICO)
            Player.STATE_BUFFERING -> d.registrar("REPRODUCCION", NivelDiag.INFO, "CARGANDO", "El reproductor está cargando", OrigenDiag.MOTOR)
            else -> {}
        }
    }

    override fun onPlayerError(error: PlaybackException) {
        // Solo ExoPlayer informa errores así (Nepantla Core los informa por su foto)
        if (!d.activo) return
        val causa = CausasError.deExoPlayer(error.errorCode)
        d.registrar("REPRODUCCION", NivelDiag.ERROR, causa, error.message ?: error.errorCodeName, OrigenDiag.MOTOR,
            datos = JSONObject().apply {
                put("causa", causa)
                put("codigo_exoplayer", error.errorCodeName)
                put("excepcion", error.cause?.javaClass?.simpleName ?: JSONObject.NULL)
            }, motor = MotoresDiag.EXOPLAYER)
    }
}

// ---------- Lo que informa ExoPlayer por AnalyticsListener ----------
@OptIn(UnstableApi::class)
class OyenteExo : AnalyticsListener {
    private val d = DiagnosticoReproduccion

    override fun onAudioInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?) {
        fun valor(v: Int) = v.takeIf { it != Format.NO_VALUE }
        d.datosExo = d.datosExo.copy(
            contenedorMime = format.containerMimeType,
            codecMime = format.sampleMimeType,
            codecs = format.codecs,
            frecuenciaHz = valor(format.sampleRate),
            canales = valor(format.channelCount),
            codificacionPcm = valor(format.pcmEncoding)?.takeIf { it != C.ENCODING_INVALID },
            bitrate = valor(format.bitrate)
        )
        d.registrar("DECODIFICADOR", NivelDiag.INFO, "FORMATO_ENTRADA",
            "Formato de entrada: ${format.sampleMimeType} · ${format.sampleRate} Hz · ${format.channelCount} canales", OrigenDiag.MOTOR, motor = MotoresDiag.EXOPLAYER, datos =
            JSONObject().apply {
                put("contenedor", format.containerMimeType ?: JSONObject.NULL)
                put("codec", format.sampleMimeType ?: JSONObject.NULL)
                put("frecuencia_hz", valor(format.sampleRate) ?: JSONObject.NULL)
                put("canales", valor(format.channelCount) ?: JSONObject.NULL)
            })
    }

    override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
        d.datosExo = d.datosExo.copy(decodificador = decoderName)
        d.registrar("DECODIFICADOR", NivelDiag.INFO, "DECODIFICADOR_INICIADO", "Decodificador $decoderName (${initializationDurationMs} ms)", OrigenDiag.MOTOR, motor = MotoresDiag.EXOPLAYER, datos =
            JSONObject().put("nombre", decoderName).put("ms_inicializacion", initializationDurationMs))
    }

    override fun onAudioTrackInitialized(eventTime: AnalyticsListener.EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
        d.datosExo = d.datosExo.copy(
            pistaCodificacion = audioTrackConfig.encoding,
            pistaFrecuenciaHz = audioTrackConfig.sampleRate,
            pistaMascaraCanales = audioTrackConfig.channelConfig,
            pistaBuferBytes = audioTrackConfig.bufferSize,
            pistaOffload = audioTrackConfig.offload,
            pistaTunneling = audioTrackConfig.tunneling
        )
        d.registrar("SALIDA", NivelDiag.INFO, "SALIDA_ABIERTA",
            "AudioTrack: ${InstantaneaAudio.nombreCodificacion(audioTrackConfig.encoding)} · ${audioTrackConfig.sampleRate} Hz", OrigenDiag.MOTOR, motor = MotoresDiag.EXOPLAYER, datos =
            JSONObject().apply {
                put("codificacion", audioTrackConfig.encoding)
                put("frecuencia_hz", audioTrackConfig.sampleRate)
                put("mascara_canales", audioTrackConfig.channelConfig)
                put("bufer_bytes", audioTrackConfig.bufferSize)
                put("offload", audioTrackConfig.offload)
                put("tunneling", audioTrackConfig.tunneling)
            })
    }

    override fun onAudioTrackReleased(eventTime: AnalyticsListener.EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
        d.registrar("SALIDA", NivelDiag.INFO, "SALIDA_CERRADA", "AudioTrack liberado", OrigenDiag.MOTOR, motor = MotoresDiag.EXOPLAYER)
    }

    override fun onAudioUnderrun(eventTime: AnalyticsListener.EventTime, bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long) {
        d.datosExo = d.datosExo.copy(subdesbordamientos = d.datosExo.subdesbordamientos + 1)
        d.registrar("SALIDA", NivelDiag.ADVERTENCIA, "SUBDESBORDAMIENTO", "AudioTrack se quedó sin datos", OrigenDiag.MOTOR, motor = MotoresDiag.EXOPLAYER, datos =
            JSONObject().apply {
                put("bufer_bytes", bufferSize)
                put("bufer_ms", bufferSizeMs)
                put("ms_desde_ultima_entrega", elapsedSinceLastFeedMs)
            })
    }

    override fun onAudioSinkError(eventTime: AnalyticsListener.EventTime, audioSinkError: Exception) {
        d.datosExo = d.datosExo.copy(erroresSalida = d.datosExo.erroresSalida + 1)
        d.registrar("SALIDA", NivelDiag.ADVERTENCIA, "ERROR_SALIDA_RECUPERABLE", audioSinkError.message ?: audioSinkError.javaClass.simpleName, OrigenDiag.MOTOR, motor = MotoresDiag.EXOPLAYER)
    }

    override fun onAudioCodecError(eventTime: AnalyticsListener.EventTime, audioCodecError: Exception) {
        d.datosExo = d.datosExo.copy(erroresCodec = d.datosExo.erroresCodec + 1)
        d.registrar("DECODIFICADOR", NivelDiag.ADVERTENCIA, "ERROR_CODEC_RECUPERABLE", audioCodecError.message ?: audioCodecError.javaClass.simpleName, OrigenDiag.MOTOR, motor = MotoresDiag.EXOPLAYER)
    }

    override fun onAudioDisabled(eventTime: AnalyticsListener.EventTime, decoderCounters: DecoderCounters) {
        d.registrar("DECODIFICADOR", NivelDiag.INFO, "RESUMEN_DECODIFICADOR", "Contadores del decodificador de ExoPlayer", OrigenDiag.MOTOR, motor = MotoresDiag.EXOPLAYER, datos =
            JSONObject().apply {
                put("inicializaciones", decoderCounters.decoderInitCount)
                put("bufers_entrada", decoderCounters.queuedInputBufferCount)
                put("bufers_salida_reproducidos", decoderCounters.renderedOutputBufferCount)
                put("bufers_salida_omitidos", decoderCounters.skippedOutputBufferCount)
                put("bufers_descartados", decoderCounters.droppedBufferCount)
            })
    }
}
