package com.project.nepantla

import android.content.Context
import android.os.Build
import android.provider.MediaStore
import java.io.File

// ---------- Leer MediaStore para la base (0.27.0) ----------
//
// Todo el audio que Android conoce, con lo que hace falta para decidir después qué se muestra (música,
// audiolibros, carpetas, grabaciones): los ajustes se aplican sobre la base, sin volver a leer.
// Bloqueante (E/S). null = la consulta falló: quien llama conserva lo que tenía.
object LectorMediaStore {
    private val COLECCION = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI

    // Cambia si Android rehace su base o si se pone o se quita una tarjeta: hay que comparar todo
    fun marca(context: Context): String =
        runCatching { MediaStore.getVersion(context) }.getOrDefault("?") + "|" + volumenes(context)?.sorted().orEmpty()

    // Sube con cada cambio en MediaStore (Android 11 o posterior). Es una para todas las memorias, pero solo
    // acepta el nombre de una de ellas
    fun generacion(context: Context): Long? =
        if (Build.VERSION.SDK_INT < 30) null else runCatching { MediaStore.getGeneration(context, MediaStore.VOLUME_EXTERNAL_PRIMARY) }.getOrNull()

    private fun volumenes(context: Context): Set<String>? =
        if (Build.VERSION.SDK_INT < 29) null else runCatching { MediaStore.getExternalVolumeNames(context) }.getOrNull()

    // ¿La memoria de un archivo está puesta? Con la tarjeta fuera, sus canciones se ocultan pero no se olvidan
    fun disponible(context: Context): (FilaArchivo) -> Boolean {
        val puestos = volumenes(context)
        return { f ->
            if (puestos != null && f.volumen != null) f.volumen in puestos
            else f.ruta?.split('/')?.take(3)?.joinToString("/")?.let { it == "/storage/emulated" || File(it).canRead() } ?: true
        }
    }

    // id → tamaño y fecha
    fun huellas(context: Context): Map<Long, Pair<Long, Long>>? = runCatching {
        context.contentResolver.query(
            COLECCION, arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DATE_MODIFIED), null, null, null
        )?.use { c -> buildMap { while (c.moveToNext()) put(c.getLong(0), c.getLong(1) to c.getLong(2)) } }
    }.getOrNull()

    fun cambiadasDesde(context: Context, generacion: Long): Set<Long>? = if (Build.VERSION.SDK_INT < 30) null else runCatching {
        context.contentResolver.query(
            COLECCION, arrayOf(MediaStore.Audio.Media._ID), "${MediaStore.MediaColumns.GENERATION_MODIFIED} > ?", arrayOf(generacion.toString()), null
        )?.use { c -> buildSet { while (c.moveToNext()) add(c.getLong(0)) } }
    }.getOrNull()

    // Las filas de esos ids (null = todas)
    fun filas(context: Context, ids: Set<Long>? = null): List<FilaArchivo>? {
        if (ids != null && ids.isEmpty()) return emptyList()
        // Muchas a la vez: sale mejor leerlas todas y quedarse con las pedidas
        if (ids == null || ids.size > 2_000) return leer(context, null)?.let { l -> if (ids == null) l else l.filter { it.id in ids } }
        return enTandas(ids.toList()).flatMap { t -> leer(context, "${MediaStore.Audio.Media._ID} IN (${t.joinToString(",")})") ?: return null }
    }

    // Si a algún Android viejo le falta la columna del artista del álbum, se lee sin ella
    private fun leer(context: Context, filtro: String?) = leer(context, filtro, true) ?: leer(context, filtro, false)

    private fun leer(context: Context, filtro: String?, conArtistaAlbum: Boolean): List<FilaArchivo>? = runCatching {
        val sdk = Build.VERSION.SDK_INT
        val columnas = listOfNotNull(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.DATE_MODIFIED, MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.TRACK,
            MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.IS_MUSIC, COLUMNA_ARTISTA_ALBUM.takeIf { conArtistaAlbum },
            "is_audiobook".takeIf { sdk >= 29 }, MediaStore.MediaColumns.VOLUME_NAME.takeIf { sdk >= 29 },
            MediaStore.MediaColumns.RELATIVE_PATH.takeIf { sdk >= 29 }, "genre".takeIf { sdk >= 30 }
        ).toTypedArray()
        context.contentResolver.query(COLECCION, columnas, filtro, null, null)?.use { c ->
            val i = columnas.associateWith { c.getColumnIndex(it) }
            fun texto(k: String) = i[k]?.takeIf { it >= 0 }?.let { c.getString(it) }?.takeIf { it.isNotBlank() && it != "<unknown>" }
            fun numero(k: String) = i[k]?.takeIf { it >= 0 && !c.isNull(it) }?.let { c.getLong(it) } ?: 0L
            buildList {
                while (c.moveToNext()) {
                    val pista = numero(MediaStore.Audio.Media.TRACK).toInt()
                    val ruta = texto(MediaStore.Audio.Media.DATA)
                    add(
                        FilaArchivo(
                            id = numero(MediaStore.Audio.Media._ID), origen = OrigenArchivo.MEDIASTORE, uri = null, ruta = ruta,
                            volumen = texto(MediaStore.MediaColumns.VOLUME_NAME), rutaRelativa = texto(MediaStore.MediaColumns.RELATIVE_PATH), arbol = null,
                            nombre = texto(MediaStore.Audio.Media.DISPLAY_NAME) ?: ruta?.substringAfterLast('/') ?: "",
                            tamano = numero(MediaStore.Audio.Media.SIZE), modificado = numero(MediaStore.Audio.Media.DATE_MODIFIED),
                            agregado = numero(MediaStore.Audio.Media.DATE_ADDED), musica = numero(MediaStore.Audio.Media.IS_MUSIC) != 0L,
                            audiolibro = numero("is_audiobook") != 0L,
                            titulo = texto(MediaStore.Audio.Media.TITLE) ?: "Sin título",
                            artista = texto(MediaStore.Audio.Media.ARTIST) ?: "Artista desconocido",
                            album = texto(MediaStore.Audio.Media.ALBUM) ?: "Álbum desconocido",
                            artistaAlbum = texto(COLUMNA_ARTISTA_ALBUM), albumId = numero(MediaStore.Audio.Media.ALBUM_ID),
                            // Android guarda disco·1000 + pista (1003 = disco 1, pista 3)
                            pista = pista % 1000, disco = pista / 1000, genero = texto("genre"),
                            duracionMs = numero(MediaStore.Audio.Media.DURATION)
                        )
                    )
                }
            }
        }
    }.getOrNull()
}
