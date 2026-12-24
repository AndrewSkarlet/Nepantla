package com.project.nepantla

import android.content.Context
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

// ---------- Cola guardada: almacén, restauración y guardado (0.14.0 #4) ----------
//
// La cola (ids en el orden en que suena, más el orden original si hay aleatorio), la canción
// actual, la posición, repetir y aleatorio viven en nepantla_cola.db (SQLite, como las otras
// bases de la app). Todo se lee y se escribe en el hilo «nepantla-cola», nunca en el principal.
// La lógica pura (qué restaurar, firma, cuándo escribir) está en ColaGuardada.kt.

// Lo que se aplica al reproductor al restaurar
class ColaRestaurada(
    val items: List<MediaItem>,
    val indice: Int,
    val posicionMs: Long,
    val repeticion: Int,
    // Orden original como índices de `items` (null = sin aleatorio)
    val ordenOriginal: List<Int>?,
    val bloqueadas: Int = 0,
    val infinita: Boolean = false
)

// El SQL de la cola sobre BaseSql (0.16.0 #4A): lo usa AlmacenCola en el teléfono y las pruebas
// con SQLite real (migración incluida). Versión 2 = columna `playlist` (origen de cada canción).
// Lo demás del estado va en `extras` (0.30.0), sin subir la versión: una app anterior no puede abrir una base más nueva.
class TablasCola(private val base: BaseSql) {
    companion object {
        const val VERSION = 2

        fun crear(base: BaseSql) {
            base.ejecutar("CREATE TABLE IF NOT EXISTS cola (pos INTEGER PRIMARY KEY, media_id INTEGER NOT NULL, uri TEXT, pos_original INTEGER, playlist TEXT)")
            base.ejecutar(
                "CREATE TABLE IF NOT EXISTS estado (id INTEGER PRIMARY KEY CHECK (id = 1), version INTEGER NOT NULL, " +
                    "indice INTEGER NOT NULL, media_id INTEGER, posicion_ms INTEGER NOT NULL, repeticion INTEGER NOT NULL, " +
                    "aleatorio INTEGER NOT NULL, firma INTEGER, guardado_ms INTEGER NOT NULL)"
            )
            base.ejecutar("CREATE TABLE IF NOT EXISTS extras (clave TEXT PRIMARY KEY, valor INTEGER NOT NULL)")
        }

        // 1 → 2: agrega `playlist` (NULL = sin playlist: las colas guardadas antes siguen igual)
        fun migrar(base: BaseSql, anterior: Int) {
            if (anterior < 2 && base.consultar("PRAGMA table_info(cola)").none { it[1] == "playlist" }) {
                base.ejecutar("ALTER TABLE cola ADD COLUMN playlist TEXT")
            }
            crear(base) // lo que esa versión no tenía
        }

        private const val BLOQUEADAS = "bloqueadas"
        private const val INFINITA = "infinita"
    }

    // Filas en orden, estado (o null) y la firma guardada
    fun leer(): Triple<List<FilaCola>, EstadoCola?, Long?> {
        val filas = base.consultar("SELECT media_id, uri, pos_original, playlist FROM cola ORDER BY pos ASC").map { r ->
            FilaCola((r[0] as Number).toLong(), r[1] as String?, (r[2] as Number?)?.toInt(), r[3] as String?)
        }
        val e = base.consultar("SELECT version, indice, media_id, posicion_ms, repeticion, aleatorio, firma FROM estado WHERE id = 1").firstOrNull()
        val extras = base.consultar("SELECT clave, valor FROM extras").associate { it[0] as String to (it[1] as Number).toInt() }
        val estado = e?.let {
            EstadoCola(
                version = (it[0] as Number).toInt(), indice = (it[1] as Number).toInt(), mediaIdActual = (it[2] as Number?)?.toLong(),
                posicionMs = (it[3] as Number).toLong(), repeticion = (it[4] as Number).toInt(), aleatorio = (it[5] as Number).toInt() != 0,
                bloqueadas = extras[BLOQUEADAS] ?: 0, infinita = extras[INFINITA] == 1
            )
        }
        return Triple(filas, estado, (e?.get(6) as Number?)?.toLong())
    }

    // Reescribe la cola (si `filas` no es null) y el estado, en una transacción
    fun escribir(filas: List<FilaCola>?, estado: EstadoCola, firma: Long?, ahora: Long) = base.transaccion {
        if (filas != null) {
            base.ejecutar("DELETE FROM cola")
            filas.forEachIndexed { i, f ->
                base.ejecutar("INSERT INTO cola (pos, media_id, uri, pos_original, playlist) VALUES (?, ?, ?, ?, ?)", i, f.mediaId, f.uri, f.posOriginal, f.playlist)
            }
        }
        base.ejecutar(
            "INSERT OR REPLACE INTO estado (id, version, indice, media_id, posicion_ms, repeticion, aleatorio, firma, guardado_ms) VALUES (1, ?, ?, ?, ?, ?, ?, ?, ?)",
            estado.version, estado.indice, estado.mediaIdActual, estado.posicionMs, estado.repeticion, if (estado.aleatorio) 1 else 0, firma, ahora
        )
        for ((clave, valor) in listOf(BLOQUEADAS to estado.bloqueadas, INFINITA to if (estado.infinita) 1 else 0)) {
            base.ejecutar("INSERT OR REPLACE INTO extras (clave, valor) VALUES (?, ?)", clave, valor)
        }
    }

    fun escribirPosicion(posicionMs: Long, ahora: Long) =
        base.ejecutar("UPDATE estado SET posicion_ms = ?, guardado_ms = ? WHERE id = 1", posicionMs, ahora)

    // 0.16.0 #4D: la playlist `viejo` se renombró (`nuevo`) o se borró (null): las filas que venían
    // de ella. Devuelve cuántas cambiaron.
    fun renombrarPlaylist(viejo: String, nuevo: String?): Int = base.transaccion {
        val n = (base.consultar("SELECT COUNT(*) FROM cola WHERE playlist = ?", viejo)[0][0] as Number).toInt()
        if (n > 0 && viejo != nuevo) base.ejecutar("UPDATE cola SET playlist = ? WHERE playlist = ?", nuevo, viejo)
        n
    }
}

object AlmacenCola {
    private const val TAG = "NepantlaCola"

    private class Base(context: Context) : SQLiteOpenHelper(context, "nepantla_cola.db", null, TablasCola.VERSION) {
        override fun onCreate(db: SQLiteDatabase) = TablasCola.crear(BaseSqlAndroid(db))
        override fun onUpgrade(db: SQLiteDatabase, anterior: Int, nueva: Int) = TablasCola.migrar(BaseSqlAndroid(db), anterior)
        // Las tablas agregadas sin subir la versión
        override fun onOpen(db: SQLiteDatabase) = TablasCola.crear(BaseSqlAndroid(db))
    }

    @Volatile private var base: Base? = null
    private fun tablas(context: Context): TablasCola {
        val b = base ?: synchronized(this) { base ?: Base(context.applicationContext).also { base = it } }
        return TablasCola(BaseSqlAndroid(b.writableDatabase))
    }

    // Un solo hilo para leer y escribir: las escrituras quedan en orden
    val hilo: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "nepantla-cola") }

    // Firma de la última cola escrita (o leída): si no cambió, no se reescribe. Solo en `hilo`.
    private var ultimaFirma: Long? = null

    // Lo guardado. null = el almacén no está disponible. Llamar en `hilo`.
    fun leer(context: Context): Pair<List<FilaCola>, EstadoCola?>? = runCatching {
        val (filas, estado, firma) = tablas(context).leer()
        if (estado != null) ultimaFirma = firma
        filas to estado
    }.onFailure { Log.w(TAG, "No se pudo leer la cola guardada", it) }.getOrNull()

    // Escribe la cola (si cambió) y el estado. Llamar en `hilo`.
    fun escribir(context: Context, filas: List<FilaCola>?, estado: EstadoCola) {
        runCatching {
            val firma = filas?.let(::firmaCola)
            val cambio = filas != null && firma != ultimaFirma
            tablas(context).escribir(if (cambio) filas else null, estado, firma ?: ultimaFirma, System.currentTimeMillis())
            if (firma != null) ultimaFirma = firma
        }.onFailure { Log.w(TAG, "No se pudo guardar la cola", it) }
    }

    // Solo la posición (cada INTERVALO_GUARDAR_POSICION_MS mientras suena). Llamar en `hilo`.
    fun escribirPosicion(context: Context, posicionMs: Long) {
        runCatching { tablas(context).escribirPosicion(posicionMs, System.currentTimeMillis()) }
            .onFailure { Log.w(TAG, "No se pudo guardar la posición", it) }
    }

    // 0.16.0 #4D: renombra (o quita, con null) la playlist de origen en la cola guardada. En `hilo`.
    fun renombrarPlaylist(context: Context, viejo: String, nuevo: String?) {
        runCatching { tablas(context).renombrarPlaylist(viejo, nuevo) }
            .onFailure { Log.w(TAG, "No se pudo renombrar la playlist en la cola guardada", it) }
    }

    // Lee lo guardado y comprueba qué canciones siguen existiendo. null = nada que restaurar
    // (vacío, ninguna existe, sin permiso o almacenamiento no disponible): lo guardado no se borra.
    // Bloqueante (IO): llamar en `hilo`.
    fun restaurar(context: Context): ColaRestaurada? {
        val (filas, estado) = leer(context) ?: return null
        if (filas.isEmpty() || estado == null) return null
        val ids = filas.map { it.mediaId }.filter { it > 0 }
        val deMediaStore: Map<Long, Cancion> = if (ids.isEmpty()) emptyMap() else {
            // Sin permiso de música no se puede saber qué existe: no se restaura (ni se borra)
            if (ContextCompat.checkSelfPermission(context, permisoMusica()) != PackageManager.PERMISSION_GRANTED) return null
            leerPorIds(context, ids) ?: return null
        }
        val deCue by lazy { BibliotecaCompartida.fuente(context).pistasDeCue() }
        val canciones: List<Cancion?> = filas.map { f ->
            when {
                f.uri?.startsWith(PREFIJO_CUE) == true -> runCatching { deCue[f.mediaId] }.getOrNull()
                f.mediaId > 0 -> deMediaStore[f.mediaId]
                f.uri != null -> runCatching { EscaneoPropio.cancionGuardada(context, f.uri) }.getOrNull()
                else -> null
            }
        }
        val plan = planRestauracion(filas, estado, existe = { canciones[it] != null }) ?: return null
        // Con su playlist de origen (0.16.0 #4A; null en las colas guardadas antes)
        val items = plan.conservadas.map { mediaItemDe(canciones[it]!!, filas[it].playlist) }
        Log.i(TAG, "Cola guardada: ${items.size} de ${filas.size} canciones, índice ${plan.indice}, ${plan.posicionMs} ms" +
            if (plan.ordenOriginal != null) ", aleatorio" else "")
        return ColaRestaurada(items, plan.indice, plan.posicionMs, plan.repeticion, plan.ordenOriginal, plan.bloqueadas, plan.infinita)
    }
}

// Guarda la cola del reproductor cuando cambia (ver la tabla del diseño en ColaGuardada.kt):
// la cola tras ESPERA_GUARDAR_COLA_MS, el estado al cambiar de canción, al pausar, al buscar y al
// cambiar repetir o aleatorio, y la posición cada INTERVALO_GUARDAR_POSICION_MS mientras suena.
// No escribe nada hasta `activar()` (después de restaurar): así una cola vacía al arrancar no
// pisa lo guardado. Vive en el hilo principal; escribe en AlmacenCola.hilo.
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class GuardadoCola(private val context: Context, private val reproductor: ReproductorNepantla) : Player.Listener {
    private val principal = Handler(Looper.getMainLooper())
    private var activo = false
    private var colaPendiente = false
    // Ya se escribió una cola en este proceso: desde entonces también una vacía se guarda (el
    // usuario la cerró). Antes, con el reproductor vacío no se toca lo guardado.
    private var colaEscrita = false
    private var ultimaPosicionMs = 0L

    private val escribirCola = Runnable { guardarTodo() }
    private val vigilarPosicion = object : Runnable {
        override fun run() {
            val ahora = android.os.SystemClock.elapsedRealtime()
            if (activo && debeGuardarPosicion(reproductor.isPlaying, ultimaPosicionMs, ahora)) {
                ultimaPosicionMs = ahora
                val pos = reproductor.currentPosition
                runCatching { AlmacenCola.hilo.execute { AlmacenCola.escribirPosicion(context, pos) } }
            }
            if (reproductor.isPlaying) principal.postDelayed(this, INTERVALO_GUARDAR_POSICION_MS)
        }
    }

    // Después de restaurar (haya restaurado o no). Si ya hay una cola (el usuario armó otra
    // mientras se restauraba), se guarda.
    fun activar() {
        if (activo) return
        activo = true
        // Media3 no distingue los seis (Hasta el final → Una y parar no le cambia nada) ni sabe del candado ni de ∞
        reproductor.alCambiarModo += { guardarEstado() }
        if (reproductor.mediaItemCount > 0) guardarTodo()
        if (reproductor.isPlaying) programarPosicion()
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        if (!activo || reason != Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) return
        colaPendiente = true
        principal.removeCallbacks(escribirCola)
        principal.postDelayed(escribirCola, ESPERA_GUARDAR_COLA_MS)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = guardarEstado()
    override fun onRepeatModeChanged(repeatMode: Int) = guardarEstado()
    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = guardarEstado()

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK) guardarEstado()
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying) programarPosicion() else guardarEstado() // pausa, fin, pérdida de foco…
    }

    private fun programarPosicion() {
        principal.removeCallbacks(vigilarPosicion)
        ultimaPosicionMs = android.os.SystemClock.elapsedRealtime()
        principal.postDelayed(vigilarPosicion, INTERVALO_GUARDAR_POSICION_MS)
    }

    // Estado (índice, posición, repetir, aleatorio). Si la cola cambió y aún no se escribe, va junto
    // (el índice guardado siempre habla de la cola guardada).
    private fun guardarEstado() {
        if (!activo || (reproductor.mediaItemCount == 0 && !colaEscrita)) return
        if (colaPendiente) return guardarTodo()
        val estado = reproductor.estadoCola()
        runCatching { AlmacenCola.hilo.execute { AlmacenCola.escribir(context, null, estado) } }
    }

    private fun guardarTodo() {
        if (!activo) return
        principal.removeCallbacks(escribirCola)
        colaPendiente = false
        if (reproductor.mediaItemCount == 0 && !colaEscrita) return
        colaEscrita = true
        val filas = reproductor.filasCola()
        val estado = reproductor.estadoCola()
        runCatching { AlmacenCola.hilo.execute { AlmacenCola.escribir(context, filas, estado) } }
    }

    // Al cerrar el servicio: lo último, esperando como mucho `esperaMs` (el proceso puede morir después)
    fun cerrar(esperaMs: Long = 500) {
        principal.removeCallbacks(vigilarPosicion)
        principal.removeCallbacks(escribirCola)
        if (!activo || (reproductor.mediaItemCount == 0 && !colaEscrita)) { activo = false; return }
        val filas = reproductor.filasCola()
        val estado = reproductor.estadoCola()
        activo = false
        runCatching {
            AlmacenCola.hilo.submit { AlmacenCola.escribir(context, filas, estado) }.get(esperaMs, TimeUnit.MILLISECONDS)
        }
    }
}
