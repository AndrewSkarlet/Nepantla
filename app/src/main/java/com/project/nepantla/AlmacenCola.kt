package com.project.nepantla

import android.content.ContentValues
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
    val ordenOriginal: List<Int>?
)

object AlmacenCola {
    private const val TAG = "NepantlaCola"

    private class Base(context: Context) : SQLiteOpenHelper(context, "nepantla_cola.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE cola (pos INTEGER PRIMARY KEY, media_id INTEGER NOT NULL, uri TEXT, pos_original INTEGER)")
            db.execSQL(
                "CREATE TABLE estado (id INTEGER PRIMARY KEY CHECK (id = 1), version INTEGER NOT NULL, " +
                    "indice INTEGER NOT NULL, media_id INTEGER, posicion_ms INTEGER NOT NULL, repeticion INTEGER NOT NULL, " +
                    "aleatorio INTEGER NOT NULL, firma INTEGER, guardado_ms INTEGER NOT NULL)"
            )
        }
        override fun onUpgrade(db: SQLiteDatabase, anterior: Int, nueva: Int) {}
    }

    @Volatile private var base: Base? = null
    private fun base(context: Context): Base =
        base ?: synchronized(this) { base ?: Base(context.applicationContext).also { base = it } }

    // Un solo hilo para leer y escribir: las escrituras quedan en orden
    val hilo: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "nepantla-cola") }

    // Firma de la última cola escrita (o leída): si no cambió, no se reescribe. Solo en `hilo`.
    private var ultimaFirma: Long? = null

    // Lo guardado. null = el almacén no está disponible. Llamar en `hilo`.
    fun leer(context: Context): Pair<List<FilaCola>, EstadoCola?>? = runCatching {
        val db = base(context).readableDatabase
        val filas = ArrayList<FilaCola>()
        db.query("cola", arrayOf("media_id", "uri", "pos_original"), null, null, null, null, "pos ASC").use { c ->
            while (c.moveToNext()) {
                filas += FilaCola(c.getLong(0), if (c.isNull(1)) null else c.getString(1), if (c.isNull(2)) null else c.getInt(2))
            }
        }
        val estado = db.query(
            "estado", arrayOf("version", "indice", "media_id", "posicion_ms", "repeticion", "aleatorio", "firma"),
            "id = 1", null, null, null, null
        ).use { c ->
            if (!c.moveToFirst()) null else {
                ultimaFirma = if (c.isNull(6)) null else c.getLong(6)
                EstadoCola(
                    version = c.getInt(0), indice = c.getInt(1), mediaIdActual = if (c.isNull(2)) null else c.getLong(2),
                    posicionMs = c.getLong(3), repeticion = c.getInt(4), aleatorio = c.getInt(5) != 0
                )
            }
        }
        filas to estado
    }.onFailure { Log.w(TAG, "No se pudo leer la cola guardada", it) }.getOrNull()

    // Escribe la cola (si cambió) y el estado. Llamar en `hilo`.
    fun escribir(context: Context, filas: List<FilaCola>?, estado: EstadoCola) {
        runCatching {
            val db = base(context).writableDatabase
            val firma = filas?.let(::firmaCola)
            db.beginTransaction()
            try {
                if (filas != null && firma != ultimaFirma) {
                    db.delete("cola", null, null)
                    val v = ContentValues()
                    filas.forEachIndexed { i, f ->
                        v.clear()
                        v.put("pos", i)
                        v.put("media_id", f.mediaId)
                        if (f.uri != null) v.put("uri", f.uri) else v.putNull("uri")
                        if (f.posOriginal != null) v.put("pos_original", f.posOriginal) else v.putNull("pos_original")
                        db.insert("cola", null, v)
                    }
                }
                db.insertWithOnConflict("estado", null, ContentValues().apply {
                    put("id", 1)
                    put("version", estado.version)
                    put("indice", estado.indice)
                    if (estado.mediaIdActual != null) put("media_id", estado.mediaIdActual) else putNull("media_id")
                    put("posicion_ms", estado.posicionMs)
                    put("repeticion", estado.repeticion)
                    put("aleatorio", if (estado.aleatorio) 1 else 0)
                    val f = firma ?: ultimaFirma
                    if (f != null) put("firma", f) else putNull("firma")
                    put("guardado_ms", System.currentTimeMillis())
                }, SQLiteDatabase.CONFLICT_REPLACE)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            if (firma != null) ultimaFirma = firma
        }.onFailure { Log.w(TAG, "No se pudo guardar la cola", it) }
    }

    // Solo la posición (cada INTERVALO_GUARDAR_POSICION_MS mientras suena). Llamar en `hilo`.
    fun escribirPosicion(context: Context, posicionMs: Long) {
        runCatching {
            base(context).writableDatabase.update("estado", ContentValues().apply {
                put("posicion_ms", posicionMs)
                put("guardado_ms", System.currentTimeMillis())
            }, "id = 1", null)
        }.onFailure { Log.w(TAG, "No se pudo guardar la posición", it) }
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
        val canciones: List<Cancion?> = filas.map { f ->
            when {
                f.mediaId > 0 -> deMediaStore[f.mediaId]
                f.uri != null -> runCatching { EscaneoPropio.cancionGuardada(context, f.uri) }.getOrNull()
                else -> null
            }
        }
        val plan = planRestauracion(filas, estado, existe = { canciones[it] != null }) ?: return null
        val items = plan.conservadas.map { mediaItemDe(canciones[it]!!) }
        Log.i(TAG, "Cola guardada: ${items.size} de ${filas.size} canciones, índice ${plan.indice}, ${plan.posicionMs} ms" +
            if (plan.ordenOriginal != null) ", aleatorio" else "")
        return ColaRestaurada(items, plan.indice, plan.posicionMs, plan.repeticion, plan.ordenOriginal)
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
