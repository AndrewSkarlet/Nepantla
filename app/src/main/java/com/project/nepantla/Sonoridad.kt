package com.project.nepantla

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.log10
import kotlin.math.pow

// ---------- Sonoridad para ReplayGain (0.12.0, bloque 4) ----------
//
// Archivos SIN etiquetas ReplayGain: Nepantla Core mide su sonoridad (EBU R128) en un hilo
// de fondo y el resultado se guarda aquí, en una base de datos propia de la app. Se usa
// desde la siguiente reproducción. NUNCA se escribe en los archivos del usuario.
//
// Álbum: cuando todas las pistas del álbum (según MediaStore) están analizadas, su
// sonoridad es la media de potencia de las pistas ponderada por duración (aproximación
// de la integrada del álbum: no repite el compuerteo sobre los bloques de todas a la vez).

// ---------- Ajustes de ReplayGain ----------

enum class ModoRg(val clave: String, val nombre: String) {
    // Core no lo conoce: aquí se decide para cada canción si va por álbum o por canción (modoAutomatico)
    AUTOMATICO("AUTOMATICO", "Automático"),
    ALBUM("ALBUM", "Por álbum"),
    PISTA("PISTA", "Por canción"),
    APAGADO("APAGADO", "Desactivado");

    companion object {
        // De fábrica, Automático (decisión de Andrew, 26 dic 2026)
        fun desdeClave(c: String?) = entries.firstOrNull { it.clave == c } ?: AUTOMATICO
    }
}

// Con menos canciones seguidas de un álbum, una lista de varios artistas pasaría por un disco
const val SEGUIDAS_PARA_ALBUM = 3

// Automático: ¿la canción `indice` de la fila suena dentro de su disco? Lo es si la rodean otras del mismo álbum en su
// orden: tres o más, o la fila entera si es un disco de dos. Aunque falten pistas en medio. Con aleatorio nunca, y sin
// número de pista tampoco: Android pone como «álbum» la carpeta de las canciones sin etiquetas
fun modoAutomatico(aleatorio: Boolean, cuantas: Int, indice: Int, lugar: (Int) -> LugarEnAlbum?): ModoRg {
    if (aleatorio || indice !in 0 until cuantas) return ModoRg.PISTA
    fun enOrden(i: Int): Boolean {
        val a = lugar(i) ?: return false
        val b = lugar(i + 1) ?: return false
        return a.album != null && a.album == b.album && a.pista in 1 until b.pista
    }
    var desde = indice
    while (desde > 0 && indice - desde < SEGUIDAS_PARA_ALBUM && enOrden(desde - 1)) desde--
    var hasta = indice
    while (hasta < cuantas - 1 && hasta - desde < SEGUIDAS_PARA_ALBUM && enOrden(hasta)) hasta++
    val seguidas = hasta - desde + 1
    return if (seguidas >= SEGUIDAS_PARA_ALBUM || seguidas == 2 && cuantas == 2) ModoRg.ALBUM else ModoRg.PISTA
}

const val PREAMP_RG_MIN = -6.0
const val PREAMP_RG_MAX = 6.0
// ReplayGain 2.0 (−18 LUFS) es la de las etiquetas; las demás suben o bajan todo por igual
val REFERENCIAS_RG = listOf(-23.0, -18.0, -16.0, -14.0)
const val REFERENCIA_RG_PREDETERMINADA = -18.0

// Petición por pista para Core (JSON de replaygain::PeticionGanancia)
// Lleva también el margen antes de remuestrear y el limitador (corrección 3): son la etapa
// de ganancia de Core además de ReplayGain
fun peticionGanancia(
    modo: ModoRg, preampDb: Double, referenciaLufs: Double, analisis: JSONObject?,
    margenDb: Double = MARGEN_PREDETERMINADO_DB, limitador: Boolean = true
): String =
    JSONObject().apply {
        // Sin una fila de donde deducirlo (la radio), por canción
        put("modo", (if (modo == ModoRg.AUTOMATICO) ModoRg.PISTA else modo).clave)
        put("preamp_db", preampDb.coerceIn(PREAMP_RG_MIN, PREAMP_RG_MAX))
        put("referencia_lufs", referenciaLufs)
        analisis?.let { put("analisis", it) }
        put("margen_db", margenDb.coerceIn(MARGEN_MINIMO_DB, 0.0))
        put("limitador", limitador)
    }.toString()

// ---------- Margen antes de remuestrear (corrección 3 de 0.12.0) ----------
const val MARGEN_PREDETERMINADO_DB = -3.0
const val MARGEN_MINIMO_DB = -9.0

// Pasos de 0.5 dB entre 0 y −9
fun redondearMargen(v: Double): Double = (Math.round(v * 2) / 2.0).coerceIn(MARGEN_MINIMO_DB, 0.0)

fun textoMargen(db: Double): String =
    if (db == 0.0) "0 dB (sin margen)" else String.format(java.util.Locale.US, "%.1f dB", db).replace('-', '−')

// Sonoridad de un álbum: media de potencia ponderada por duración. null si no hay pistas.
fun sonoridadAlbum(pistas: List<Pair<Double, Long>>): Double? {
    val validas = pistas.filter { it.second > 0 && it.first.isFinite() }
    if (validas.isEmpty()) return null
    val total = validas.sumOf { it.second }.toDouble()
    val potencia = validas.sumOf { (lufs, ms) -> ms * 10.0.pow(lufs / 10.0) } / total
    return 10.0 * log10(potencia)
}

// «−6.20 dB · etiqueta de álbum (limitada por el pico)» para el Laboratorio y el informe
fun textoGanancia(g: JSONObject?): String {
    if (g == null) return "Sin datos (sesión sin ReplayGain)"
    val origen = when (g.optString("origen")) {
        "ETIQUETA_ALBUM" -> "etiqueta de álbum"
        "ETIQUETA_PISTA" -> "etiqueta de pista"
        "ANALISIS_ALBUM" -> "análisis de álbum"
        "ANALISIS_PISTA" -> "análisis de pista"
        "NINGUNO" -> return if (g.optBoolean("tiene_etiquetas")) "Ninguna" else "Ninguna: sin etiquetas (se analiza en segundo plano)"
        "APAGADO" -> return "Apagado"
        else -> return "Desconocido"
    }
    val db = String.format(java.util.Locale.US, "%+.2f dB", g.optDouble("ganancia_db")).replace('-', '−')
    return "$db · $origen" + if (g.optBoolean("limitada_por_pico")) " (limitada por el pico)" else ""
}

// Un análisis parcial (el archivo se acabó antes de lo que declara) mide solo lo que se pudo leer:
// sirve para esta sesión, pero no se guarda en la base (se vuelve a medir más adelante)
fun analisisGuardable(resultado: JSONObject): Boolean = !resultado.optBoolean("parcial", false)

// ¿La medida es de este archivo tal como está? Con el tamaño y la fecha que tenía al medirlo. Las de antes de
// 0.28.0 no los guardaban (tamaño 0): valen si el archivo no se tocó después de medirlo
fun medidaVigente(m: Sonoridad.Medida, f: FilaArchivo): Boolean =
    if (m.tamano > 0) m.tamano == f.tamano && m.modificado == f.modificado
    else (if (f.origen == OrigenArchivo.MEDIASTORE) f.modificado * 1000 else f.modificado) <= m.fecha

fun gananciaActiva(g: JSONObject?): Boolean =
    g?.optString("origen") in setOf("ETIQUETA_ALBUM", "ETIQUETA_PISTA", "ANALISIS_ALBUM", "ANALISIS_PISTA")

object Sonoridad {
    data class Medida(
        val lufs: Double, val picoReal: Double?, val duracionMs: Long, val album: String?, val version: Int,
        val fecha: Long = 0, val tamano: Long = 0, val modificado: Long = 0 // Cuándo se midió y cómo era el archivo
    )

    private const val VERSION_ANALISIS = 1 // replaygain::VERSION_ANALISIS en Core

    private class Base(context: Context) : SQLiteOpenHelper(context, "nepantla_sonoridad.db", null, 2) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE sonoridad (media_id INTEGER PRIMARY KEY, album TEXT, lufs REAL NOT NULL, " +
                    "pico_real REAL, duracion_ms INTEGER NOT NULL, version INTEGER NOT NULL, fecha INTEGER NOT NULL)"
            )
            onUpgrade(db, 1, 2)
        }
        // 2 (0.28.0): con qué tamaño y fecha del archivo se midió; 0 = no se sabe
        override fun onUpgrade(db: SQLiteDatabase, anterior: Int, nueva: Int) {
            for (c in listOf("tamano", "modificado")) db.execSQL("ALTER TABLE sonoridad ADD COLUMN $c INTEGER NOT NULL DEFAULT 0")
        }
    }

    private val medidas = ConcurrentHashMap<Long, Medida>()
    // Pistas de cada álbum según MediaStore (id → duración); solo en memoria
    private val albumes = ConcurrentHashMap<String, Map<Long, Long>>()
    private val pedidas: MutableSet<Long> = ConcurrentHashMap.newKeySet()
    // La última que Core dijo que suena sin etiquetas: solo a ella le cede el turno la biblioteca
    @Volatile private var laQueSuena: Long? = null
    private val hilo = Executors.newSingleThreadExecutor { r ->
        Thread(r, "nepantla-sonoridad").apply { priority = Thread.MIN_PRIORITY }
    }
    @Volatile private var base: Base? = null
    @Volatile private var contexto: Context? = null

    fun iniciar(context: Context) {
        if (base != null) return
        synchronized(this) {
            if (base != null) return
            contexto = context.applicationContext
            base = Base(context.applicationContext)
        }
        hilo.execute { cargar() }
    }

    private fun cargar() {
        runCatching {
            base?.readableDatabase?.query("sonoridad", null, null, null, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val version = c.getInt(c.getColumnIndexOrThrow("version"))
                    if (version != VERSION_ANALISIS) continue // analizador nuevo: se vuelve a medir
                    medidas[c.getLong(c.getColumnIndexOrThrow("media_id"))] = Medida(
                        lufs = c.getDouble(c.getColumnIndexOrThrow("lufs")),
                        picoReal = c.getColumnIndexOrThrow("pico_real").let { if (c.isNull(it)) null else c.getDouble(it) },
                        duracionMs = c.getLong(c.getColumnIndexOrThrow("duracion_ms")),
                        album = c.getColumnIndexOrThrow("album").let { if (c.isNull(it)) null else c.getString(it) },
                        version = version,
                        fecha = c.getLong(c.getColumnIndexOrThrow("fecha")),
                        tamano = c.getLong(c.getColumnIndexOrThrow("tamano")),
                        modificado = c.getLong(c.getColumnIndexOrThrow("modificado"))
                    )
                }
            }
        }.onFailure { Log.w("NepantlaSonoridad", "No se pudo leer la base", it) }
    }

    // La biblioteca se acaba de leer: la medida de un archivo que cambió ya no vale, y se vuelve a medir cuando suene.
    // Antes se guardaba solo por id, y un archivo reemplazado seguía con la ganancia del anterior
    fun alDia(context: Context, filas: Collection<FilaArchivo>) {
        iniciar(context)
        hilo.execute {
            runCatching {
                val db = base?.writableDatabase ?: return@runCatching
                for (f in filas) {
                    val m = medidas[f.id] ?: continue
                    if (!medidaVigente(m, f)) {
                        medidas.remove(f.id); pedidas.remove(f.id)
                        db.delete("sonoridad", "media_id = ?", arrayOf(f.id.toString()))
                    } else if (m.tamano == 0L) {
                        medidas[f.id] = m.copy(tamano = f.tamano, modificado = f.modificado)
                        db.execSQL("UPDATE sonoridad SET tamano = ?, modificado = ? WHERE media_id = ?", arrayOf<Any>(f.tamano, f.modificado, f.id))
                    }
                }
            }.onFailure { Log.w("NepantlaSonoridad", "No se pudo poner al día la base", it) }
        }
    }

    // ---------- Para el reproductor (hilo principal: solo memoria) ----------

    // Petición de ReplayGain de una pista: ajustes actuales y su análisis si lo hay
    fun peticion(mediaId: Long?, album: String?, modo: ModoRg = AjustesAudio.modoRg): String =
        peticionGanancia(modo, AjustesAudio.preampRg, AjustesAudio.referenciaRg, analisisJson(mediaId, album),
            AjustesAudio.margenRemuestreo, AjustesAudio.limitadorSuave)

    private fun analisisJson(mediaId: Long?, album: String?): JSONObject? {
        val m = mediaId?.let { medidas[it] } ?: return null
        return JSONObject().apply {
            put("pista_lufs", m.lufs)
            m.picoReal?.let { put("pista_pico", it) }
            album?.let { medidaAlbum(it) }?.let { (lufs, pico) ->
                put("album_lufs", lufs)
                pico?.let { put("album_pico", it) }
            }
        }
    }

    // Sonoridad y pico del álbum, solo si todas sus pistas conocidas están analizadas
    private fun medidaAlbum(album: String): Pair<Double, Double?>? {
        val pistas = albumes[album] ?: run { conocerAlbum(album); return null }
        if (pistas.isEmpty()) return null
        val ms = pistas.keys.map { medidas[it] ?: return null }
        val lufs = sonoridadAlbum(ms.map { it.lufs to it.duracionMs }) ?: return null
        val pico = ms.mapNotNull { it.picoReal }.maxOrNull()
        return lufs to pico
    }

    // Core dijo que la pista no trae etiquetas: se analizan ella y su álbum (una vez)
    // Revisión del motor: el análisis decodifica pistas y álbumes completos; se cancela al
    // liberar el reproductor (en Core además corre con prioridad baja y espera mientras
    // suena DSD o APE)
    fun cancelar() = MotorNepantla.cancelarAnalisis()

    fun pedirAnalisis(mediaId: Long, uri: Uri, album: String?) {
        laQueSuena = mediaId
        if (medidas.containsKey(mediaId) || !pedidas.add(mediaId)) return
        hilo.execute {
            analizar(mediaId, uri, album)
            album?.let { a ->
                cargarAlbum(a)?.keys?.filter { it != mediaId && !medidas.containsKey(it) && pedidas.add(it) }?.forEach { id ->
                    analizar(id, UrisCanciones.de(id), a)
                }
            }
        }
    }

    private fun conocerAlbum(album: String) {
        if (albumes.containsKey(album)) return
        hilo.execute { cargarAlbum(album) }
    }

    // Pistas del álbum en MediaStore (solo con ALBUM_ID; por nombre no se agrupa)
    private fun cargarAlbum(album: String): Map<Long, Long>? {
        albumes[album]?.let { return it }
        val albumId = album.removePrefix("id:").takeIf { album.startsWith("id:") }?.toLongOrNull()
        val pistas = if (albumId == null) emptyMap() else runCatching {
            contexto?.contentResolver?.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DURATION),
                "${MediaStore.Audio.Media.ALBUM_ID}=?", arrayOf(albumId.toString()), null
            )?.use { c ->
                buildMap { while (c.moveToNext()) put(c.getLong(0), c.getLong(1)) }
            } ?: emptyMap()
        }.getOrDefault(emptyMap())
        albumes[album] = pistas
        return pistas
    }

    // En el hilo de fondo: Core decodifica y mide; el resultado va a la base
    private fun analizar(mediaId: Long, uri: Uri, album: String?) {
        val context = contexto ?: return
        // Antes de leerlo: si cambia mientras se mide, la medida no valdrá
        val archivo = BibliotecaCompartida.fuente(context).tablas.archivo(mediaId)
        val resultado = turnoDeAnalisis.tomarParaLaQueSuena(mediaId, sigueSonando = { laQueSuena == mediaId }) {
            // El análisis de la biblioteca la pudo medir mientras se esperaba
            if (medidas.containsKey(mediaId)) null
            else runCatching {
                MotorNepantla.conArchivo(context, uri) { fd, extension -> MotorNepantla.analizarSonoridad(fd, extension) }
            }.getOrNull()
        } ?: return
        if (resultado.has("error")) {
            Log.i("NepantlaSonoridad", "Sin análisis para $mediaId: ${resultado.optJSONObject("error")}")
            // Cancelado (la app se cerró a medias): se puede volver a pedir después
            if (resultado.optJSONObject("error")?.optString("codigo") == "ANALISIS_CANCELADO") pedidas.remove(mediaId)
            return
        }
        val m = Medida(
            lufs = resultado.optDouble("lufs"),
            picoReal = resultado.optDouble("pico_real").takeIf { !it.isNaN() && it > 0 },
            duracionMs = resultado.optLong("duracion_ms"),
            album = album,
            version = resultado.optInt("version", VERSION_ANALISIS),
            fecha = System.currentTimeMillis(),
            tamano = archivo?.tamano ?: 0,
            modificado = archivo?.modificado ?: 0
        )
        if (!m.lufs.isFinite()) return
        medidas[mediaId] = m
        if (!analisisGuardable(resultado)) {
            Log.i("NepantlaSonoridad", "Análisis parcial de $mediaId (${resultado.optLong("frames_obtenidos")} de " +
                "${resultado.opt("frames_esperados")} frames): no se guarda")
            return
        }
        guardar(mediaId, m)
    }

    // El análisis de la biblioteca (0.28.0) mide lo mismo: la canción ya no se decodifica otra vez para ReplayGain
    fun registrar(context: Context, f: FilaArchivo, informe: JSONObject) {
        val lufs = informe.decimalONulo("lufs")
        if (lufs == null || !analisisGuardable(informe)) return
        iniciar(context)
        val m = Medida(
            lufs = lufs,
            picoReal = informe.decimalONulo("pico_real")?.takeIf { it > 0 },
            duracionMs = informe.optLong("duracion_ms"),
            album = identidadAlbum(f.albumId, f.album, f.artistaAlbum, f.artista),
            version = VERSION_ANALISIS, fecha = System.currentTimeMillis(), tamano = f.tamano, modificado = f.modificado
        )
        medidas[f.id] = m
        guardar(f.id, m)
    }

    private fun guardar(mediaId: Long, m: Medida) {
        runCatching {
            base?.writableDatabase?.insertWithOnConflict("sonoridad", null, ContentValues().apply {
                put("media_id", mediaId)
                put("album", m.album)
                put("lufs", m.lufs)
                m.picoReal?.let { put("pico_real", it) }
                put("duracion_ms", m.duracionMs)
                put("version", m.version)
                put("fecha", m.fecha)
                put("tamano", m.tamano)
                put("modificado", m.modificado)
            }, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

}
