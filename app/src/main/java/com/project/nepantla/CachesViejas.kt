package com.project.nepantla

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject
import java.io.File

// ---------- Lo que había antes de la base (0.27.0) ----------
//
// `nepantla_archivos.db` (etiquetas de lo que MediaStore no indexa) y `analisis_biblioteca.tsv` (formato,
// frecuencia y portada para los filtros). La primera lectura aprovecha los títulos de la primera, para no
// esperar a que Core abra todos esos archivos; después se borran las dos: todo está en la base.
object CachesViejas {
    private const val ARCHIVOS = "nepantla_archivos.db"
    private const val ANALISIS = "analisis_biblioteca.tsv"

    private var viejas: Map<String, Triple<Long, Long, String>>? = null

    fun importar(context: Context) {
        if (viejas != null) return
        val archivo = context.getDatabasePath(ARCHIVOS)
        viejas = if (!archivo.exists()) emptyMap() else runCatching {
            SQLiteDatabase.openDatabase(archivo.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.execSQL(OLVIDAR_SIN_DURACION)
                db.rawQuery("SELECT uri, tamano, modificado, meta FROM archivos WHERE meta IS NOT NULL", null).use { c ->
                    buildMap { while (c.moveToNext()) put(c.getString(0), Triple(c.getLong(1), c.getLong(2), c.getString(3))) }
                }
            }
        }.getOrDefault(emptyMap())
    }

    fun metadatos(e: ArchivoEncontrado): JSONObject? =
        viejas?.get(e.uri)?.takeIf { it.first == e.tamano && it.second == e.modificadoMs }?.let { runCatching { JSONObject(it.third) }.getOrNull() }

    fun borrar(context: Context) {
        viejas = emptyMap()
        context.deleteDatabase(ARCHIVOS)
        File(context.filesDir, ANALISIS).delete()
    }
}
