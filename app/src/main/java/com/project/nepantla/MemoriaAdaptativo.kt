package com.project.nepantla

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

// ---------- Memoria del preamp adaptativo del ecualizador (0.13.0, punto C) ----------
//
// Core baja el preamp de una canción cuando el pico real tras el EQ pasaría del techo (masters
// recortados). La app recuerda ese valor por canción (id de MediaStore) y perfil (hash del texto
// del perfil, el mismo que calcula Core) y se lo manda la próxima vez: la pista arranca ya con
// ese preamp, sin la bajada audible. Solo se guarda lo más bajo medido. Hasta MAXIMO filas: al
// pasarse, se borran las de uso más antiguo. Base aparte (no la de ReplayGain).
object MemoriaAdaptativo {
    const val MAXIMO = 10_000

    private class Base(context: Context) : SQLiteOpenHelper(context, "nepantla_eq_adaptativo.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE memoria (media_id INTEGER NOT NULL, perfil TEXT NOT NULL, db REAL NOT NULL, " +
                    "usado INTEGER NOT NULL, PRIMARY KEY (media_id, perfil))"
            )
        }
        override fun onUpgrade(db: SQLiteDatabase, anterior: Int, nueva: Int) {}
    }

    private val valores = ConcurrentHashMap<String, Double>()
    private val hilo = Executors.newSingleThreadExecutor { r ->
        Thread(r, "nepantla-eq-memoria").apply { priority = Thread.MIN_PRIORITY }
    }
    @Volatile private var base: Base? = null

    fun iniciar(context: Context) {
        if (base != null) return
        synchronized(this) {
            if (base != null) return
            base = Base(context.applicationContext)
        }
        hilo.execute {
            runCatching {
                base?.readableDatabase?.query("memoria", arrayOf("media_id", "perfil", "db"), null, null, null, null, null)?.use { c ->
                    while (c.moveToNext()) valores[clave(c.getLong(0), c.getString(1))] = c.getDouble(2)
                }
            }.onFailure { Log.w("NepantlaEq", "No se pudo leer la memoria del preamp adaptativo", it) }
        }
    }

    private fun clave(mediaId: Long, perfil: String) = "$mediaId|$perfil"

    // Lo recordado para esta canción con este perfil (dB ≤ 0), o null. Solo memoria: hilo principal.
    fun recordado(mediaId: Long, perfilHash: String): Double? = valores[clave(mediaId, perfilHash)]

    // Core midió `db` para la canción con este perfil: se guarda si es más bajo que lo recordado
    fun recordar(mediaId: Long, perfilHash: String, db: Double) {
        val k = clave(mediaId, perfilHash)
        if (!debeGuardar(valores[k], db)) return
        valores[k] = db
        hilo.execute {
            runCatching {
                val w = base?.writableDatabase ?: return@runCatching
                w.insertWithOnConflict("memoria", null, ContentValues().apply {
                    put("media_id", mediaId); put("perfil", perfilHash); put("db", db); put("usado", System.currentTimeMillis())
                }, SQLiteDatabase.CONFLICT_REPLACE)
                recortar(w)
            }.onFailure { Log.w("NepantlaEq", "No se pudo guardar la memoria del preamp adaptativo", it) }
        }
    }

    // Se usó lo recordado: cuenta como uso reciente (para no borrarlo al recortar)
    fun usado(mediaId: Long, perfilHash: String) {
        hilo.execute {
            runCatching {
                base?.writableDatabase?.update("memoria", ContentValues().apply { put("usado", System.currentTimeMillis()) },
                    "media_id = ? AND perfil = ?", arrayOf(mediaId.toString(), perfilHash))
            }
        }
    }

    private fun recortar(w: SQLiteDatabase) {
        val sobran = (android.database.DatabaseUtils.queryNumEntries(w, "memoria") - MAXIMO).toInt()
        if (sobran <= 0) return
        val viejas = mutableListOf<Pair<Long, String>>()
        w.query("memoria", arrayOf("media_id", "perfil"), null, null, null, null, "usado ASC", sobran.toString()).use { c ->
            while (c.moveToNext()) viejas += c.getLong(0) to c.getString(1)
        }
        viejas.forEach { (id, p) ->
            w.delete("memoria", "media_id = ? AND perfil = ?", arrayOf(id.toString(), p))
            valores.remove(clave(id, p))
        }
    }

    // ---------- Lógica pura (con pruebas) ----------

    // FNV-1a de 64 bits sobre los bytes UTF-8 del texto del perfil, en 16 cifras hexadecimales:
    // el mismo que ecualizador::hash_perfil en Core
    fun hashPerfil(texto: String): String {
        var h = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
        for (b in texto.toByteArray(Charsets.UTF_8)) {
            h = (h xor (b.toLong() and 0xff)) * 0x100000001b3L
        }
        return java.lang.Long.toHexString(h).padStart(16, '0')
    }

    // Solo se guarda una bajada (dB < 0, finita) más baja que lo recordado (con 0.01 dB de holgura)
    fun debeGuardar(anterior: Double?, nuevo: Double): Boolean =
        nuevo.isFinite() && nuevo < 0.0 && (anterior == null || nuevo < anterior - 0.01)

    // La petición por pista (JSON de ganancia) con lo recordado para Core
    fun conMemoria(peticion: String, db: Double, perfilHash: String): String =
        (runCatching { JSONObject(peticion) }.getOrNull() ?: JSONObject())
            .put("eq_adaptativo_db", db).put("eq_perfil", perfilHash).toString()

    // Lo que informa Core (foto ligera «eq_adaptativo» o el bloque «ecualizador» de la foto completa):
    // (token de la pista, dB, hash del perfil) si es una medición que vale la pena guardar
    fun medicionDe(foto: JSONObject): Triple<Long, Double, String>? {
        val e = foto.optJSONObject("eq_adaptativo")
            ?: foto.optJSONObject("ecualizador")?.let { ec ->
                JSONObject().put("pista_token", ec.opt("pista_token")).put("db", ec.opt("preamp_adaptativo_db"))
                    .put("origen", ec.opt("preamp_adaptativo_origen")).put("perfil_hash", ec.opt("perfil_hash"))
            } ?: return null
        if (e.optString("origen") != "MEDICION") return null
        val token = e.optLong("pista_token", 0).takeIf { it > 0 } ?: return null
        val db = e.optDouble("db").takeIf { it.isFinite() && it < 0.0 } ?: return null
        val hash = e.optString("perfil_hash").takeIf { it.length == 16 } ?: return null
        return Triple(token, db, hash)
    }
}
