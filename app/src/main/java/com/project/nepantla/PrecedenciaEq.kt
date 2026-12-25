package com.project.nepantla

// ---------- Qué ecualizador suena (0.16.0 #2, regla final de #2c) ----------
//
// Cinco campos distintos, cada uno apunta a un perfil guardado (PerfilesEq). De mayor a menor:
// 1. EQ de la playlist: solo si la canción se eligió desde ESA playlist y esa playlist tiene EQ.
// 2. EQ de la canción.
// 3. EQ del álbum.
// 4. EQ del dispositivo por el que suena (audífonos, bocina, DAC): ocupa el lugar del global mientras se use.
// 5. EQ global.
// 6. Ninguno.
// Si la playlist de origen no tiene EQ, no se salta nada: siguen canción, álbum, dispositivo y global. El
// origen solo importa para saber si la canción viene de una playlist (álbum, artista, biblioteca
// o búsqueda son lo mismo). Se evalúa por canción de la cola: el EQ de una playlist deja de
// aplicar en cuanto la canción ya no viene de ella (otro origen, fin de la cola), sin estado extra.

// La clave con que se guarda el EQ de un álbum: la identidad por nombre de IdentidadAlbum.kt
// («nombre:<álbum>|<artista del álbum, o de la pista>», sin mayúsculas). No se usa «id:<ALBUM_ID>»:
// ese id es de MediaStore, solo vale en memoria y puede cambiar (IdentidadAlbum.kt: nunca se guarda).
fun claveAlbumEq(album: String?, artistaAlbum: String?, artista: String?): String =
    identidadAlbum(0L, album, artistaAlbum, artista)

val Cancion.claveAlbumEq: String
    get() = claveAlbumEq(album, artistaAlbum, artista)

// Lo que se sabe de la canción que suena. `playlist`: la clave de la playlist desde la que se
// eligió (su nombre, o Favoritas / Más escuchadas); null si no vino de una playlist.
// `dispositivo`: la salida de ahora (claveSalida); null si Android no la dice. La pone AlmacenEq.
data class ContextoEq(val mediaId: Long?, val album: String? = null, val playlist: String? = null, val dispositivo: String? = null) {
    companion object {
        fun de(c: Cancion, playlist: String? = null) = ContextoEq(c.id, c.claveAlbumEq, playlist)
    }
}

// De la que más manda a la que menos
enum class FuenteEq { PLAYLIST, CANCION, ALBUM, DISPOSITIVO, GLOBAL, NINGUNO }

data class EqEfectivo(val fuente: FuenteEq, val perfilId: Long?)

// Lo asignado que importa para un contexto (lo que se leyó de la base)
data class AsignacionesEq(
    val global: Long? = null, val playlist: Long? = null, val cancion: Long? = null, val album: Long? = null, val dispositivo: Long? = null
)

// La regla, pura. `existe`: si un perfil asignado ya no existe, se sigue con el siguiente.
fun perfilEfectivo(contexto: ContextoEq, a: AsignacionesEq, existe: (Long) -> Boolean = { true }): EqEfectivo {
    val candidatos = listOf(
        FuenteEq.PLAYLIST to a.playlist?.takeIf { contexto.playlist != null },
        FuenteEq.CANCION to a.cancion?.takeIf { contexto.mediaId != null },
        FuenteEq.ALBUM to a.album?.takeIf { contexto.album != null },
        FuenteEq.DISPOSITIVO to a.dispositivo?.takeIf { contexto.dispositivo != null },
        FuenteEq.GLOBAL to a.global
    )
    for ((fuente, id) in candidatos) if (id != null && existe(id)) return EqEfectivo(fuente, id)
    return EqEfectivo(FuenteEq.NINGUNO, null)
}

// Las asignaciones guardadas en SQLite (nepantla_eq.db: eq_global, eq_playlist, eq_cancion,
// eq_album, eq_dispositivo).
// Síncrono: fuera del hilo principal.
class AsignacionesEqSql(private val base: BaseSql, private val alCambiar: () -> Unit = {}) {
    init {
        EsquemaEq.crear(base)
    }

    // Una transacción que cambia algo: avisa al terminar (#4D)
    private fun <T> cambio(bloque: () -> T): T = base.transaccion(bloque).also { alCambiar() }

    private fun existe(perfilId: Long) = base.consultar("SELECT 1 FROM perfiles_eq WHERE id = ?", perfilId).isNotEmpty()

    private fun unId(sql: String, vararg args: Any?): Long? = (base.consultar(sql, *args).firstOrNull()?.get(0) as? Number)?.toLong()

    private fun inexistente(id: Long) = ResultadoEq.error<Unit>(ErrorEq("PERFIL_INEXISTENTE", "No hay perfil $id"))

    fun global(): Long? = unId("SELECT perfil_id FROM eq_global WHERE id = 1")

    // null = sin EQ global
    fun fijarGlobal(perfilId: Long?): ResultadoEq<Unit> = cambio {
        if (perfilId != null && !existe(perfilId)) return@cambio inexistente(perfilId)
        base.ejecutar("DELETE FROM eq_global")
        perfilId?.let { base.ejecutar("INSERT INTO eq_global (id, perfil_id) VALUES (1, ?)", it) }
        ResultadoEq.ok(Unit)
    }

    fun dePlaylist(playlist: String): Long? = unId("SELECT perfil_id FROM eq_playlist WHERE playlist = ?", playlist)

    // Todas las que tienen EQ: playlist → perfil (la interfaz marca cuáles son personalizadas)
    fun playlists(): Map<String, Long> =
        base.consultar("SELECT playlist, perfil_id FROM eq_playlist").associate { it[0] as String to (it[1] as Number).toLong() }

    fun fijarPlaylist(playlist: String, perfilId: Long?): ResultadoEq<Unit> = cambio {
        if (perfilId != null && !existe(perfilId)) return@cambio inexistente(perfilId)
        base.ejecutar("DELETE FROM eq_playlist WHERE playlist = ?", playlist)
        perfilId?.let { base.ejecutar("INSERT INTO eq_playlist (playlist, perfil_id) VALUES (?, ?)", playlist, it) }
        ResultadoEq.ok(Unit)
    }

    fun deCancion(mediaId: Long): Long? = unId("SELECT perfil_id FROM eq_cancion WHERE media_id = ?", mediaId)

    fun fijarCancion(mediaId: Long, perfilId: Long?): ResultadoEq<Unit> = cambio {
        if (perfilId != null && !existe(perfilId)) return@cambio inexistente(perfilId)
        base.ejecutar("DELETE FROM eq_cancion WHERE media_id = ?", mediaId)
        perfilId?.let { base.ejecutar("INSERT INTO eq_cancion (media_id, perfil_id) VALUES (?, ?)", mediaId, it) }
        ResultadoEq.ok(Unit)
    }

    // El archivo es el mismo y tiene otro id (viejo → nuevo). Se quitan todas antes de poner ninguna: dos pueden cruzarse
    fun mudarCanciones(ids: Map<Long, Long>) {
        val nivel = FuenteEq.CANCION.name
        val eq = base.consultar("SELECT media_id, perfil_id FROM eq_cancion").filter { (it[0] as Number).toLong() in ids }
        val propios = base.consultar("SELECT clave, perfil_id FROM eq_propio WHERE nivel = ?", nivel).filter { (it[0] as String).toLongOrNull() in ids }
        val borradores = base.consultar("SELECT clave, perfil, nombre, base_id, suena FROM eq_borrador WHERE nivel = ?", nivel).filter { (it[0] as String).toLongOrNull() in ids }
        if (eq.isEmpty() && propios.isEmpty() && borradores.isEmpty()) return
        fun nuevo(clave: Any?) = ids.getValue((clave as String).toLong()).toString()
        cambio {
            for (r in eq) base.ejecutar("DELETE FROM eq_cancion WHERE media_id = ?", r[0])
            for (r in propios) base.ejecutar("DELETE FROM eq_propio WHERE nivel = ? AND clave = ?", nivel, r[0])
            for (r in borradores) base.ejecutar("DELETE FROM eq_borrador WHERE nivel = ? AND clave = ?", nivel, r[0])
            for (r in eq) base.ejecutar("INSERT OR REPLACE INTO eq_cancion (media_id, perfil_id) VALUES (?, ?)", ids.getValue((r[0] as Number).toLong()), r[1])
            for (r in propios) base.ejecutar("INSERT OR REPLACE INTO eq_propio (nivel, clave, perfil_id) VALUES (?, ?, ?)", nivel, nuevo(r[0]), r[1])
            for (r in borradores) base.ejecutar(
                "INSERT OR REPLACE INTO eq_borrador (nivel, clave, perfil, nombre, base_id, suena) VALUES (?, ?, ?, ?, ?, ?)", nivel, nuevo(r[0]), r[1], r[2], r[3], r[4]
            )
        }
    }

    // 0.16.0 #2c: clave del álbum = claveAlbumEq (identidad por nombre)
    fun deAlbum(album: String): Long? = unId("SELECT perfil_id FROM eq_album WHERE album = ?", album)

    fun fijarAlbum(album: String, perfilId: Long?): ResultadoEq<Unit> = cambio {
        if (perfilId != null && !existe(perfilId)) return@cambio inexistente(perfilId)
        base.ejecutar("DELETE FROM eq_album WHERE album = ?", album)
        perfilId?.let { base.ejecutar("INSERT INTO eq_album (album, perfil_id) VALUES (?, ?)", album, it) }
        ResultadoEq.ok(Unit)
    }

    // Clave: claveSalida (PerfilSalida.kt), la misma de «Mis dispositivos»
    fun deDispositivo(clave: String): Long? = unId("SELECT perfil_id FROM eq_dispositivo WHERE dispositivo = ?", clave)

    fun fijarDispositivo(clave: String, perfilId: Long?): ResultadoEq<Unit> = cambio {
        if (perfilId != null && !existe(perfilId)) return@cambio inexistente(perfilId)
        base.ejecutar("DELETE FROM eq_dispositivo WHERE dispositivo = ?", clave)
        perfilId?.let { base.ejecutar("INSERT INTO eq_dispositivo (dispositivo, perfil_id) VALUES (?, ?)", clave, it) }
        ResultadoEq.ok(Unit)
    }

    // Solo las filas que importan para este contexto (una consulta por clave, sin cargar todo)
    fun asignaciones(c: ContextoEq): AsignacionesEq = AsignacionesEq(
        global = global(),
        playlist = c.playlist?.let(::dePlaylist),
        cancion = c.mediaId?.let(::deCancion),
        album = c.album?.let(::deAlbum),
        dispositivo = c.dispositivo?.let(::deDispositivo)
    )

    fun efectivo(c: ContextoEq): EqEfectivo = perfilEfectivo(c, asignaciones(c), ::existe)

    // La playlist cambió de nombre o se borró (Colecciones): su EQ la sigue o se va
    fun renombrarPlaylist(viejo: String, nuevo: String) = cambio {
        if (viejo != nuevo) {
            base.ejecutar("DELETE FROM eq_playlist WHERE playlist = ?", nuevo)
            base.ejecutar("UPDATE eq_playlist SET playlist = ? WHERE playlist = ?", nuevo, viejo)
            // El perfil que se creó para ella la sigue, y también cambia de nombre si tenía el de la lista y el nuevo está libre
            val nivel = FuenteEq.PLAYLIST.name
            base.ejecutar("DELETE FROM eq_propio WHERE nivel = ? AND clave = ?", nivel, nuevo)
            base.ejecutar("UPDATE eq_propio SET clave = ? WHERE nivel = ? AND clave = ?", nuevo, nivel, viejo)
            base.ejecutar(
                "UPDATE OR IGNORE perfiles_eq SET nombre = ?, nombre_clave = ? WHERE nombre_clave = ? AND id IN (SELECT perfil_id FROM eq_propio WHERE nivel = ? AND clave = ?)",
                limpiarNombreEq(nuevo), claveNombreEq(nuevo), claveNombreEq(viejo), nivel, nuevo
            )
        }
    }

    fun borrarPlaylist(playlist: String) = cambio {
        base.ejecutar("DELETE FROM eq_playlist WHERE playlist = ?", playlist)
        base.ejecutar("DELETE FROM eq_propio WHERE nivel = ? AND clave = ?", FuenteEq.PLAYLIST.name, playlist)
    }

    // Para la interfaz: dónde se usa un perfil (antes de borrarlo, «usado por…»)
    fun usosDe(perfilId: Long): UsosEq = UsosEq(
        global = global() == perfilId,
        playlists = base.consultar("SELECT playlist FROM eq_playlist WHERE perfil_id = ? ORDER BY playlist", perfilId).map { it[0] as String },
        canciones = base.consultar("SELECT media_id FROM eq_cancion WHERE perfil_id = ? ORDER BY media_id", perfilId).map { (it[0] as Number).toLong() },
        albumes = base.consultar("SELECT album FROM eq_album WHERE perfil_id = ? ORDER BY album", perfilId).map { it[0] as String },
        dispositivos = base.consultar("SELECT dispositivo FROM eq_dispositivo WHERE perfil_id = ? ORDER BY dispositivo", perfilId).map { it[0] as String }
    )
}

data class UsosEq(
    val global: Boolean, val playlists: List<String>, val canciones: List<Long>, val albumes: List<String> = emptyList(), val dispositivos: List<String> = emptyList()
) {
    val enUso: Boolean get() = global || playlists.isNotEmpty() || canciones.isNotEmpty() || albumes.isNotEmpty() || dispositivos.isNotEmpty()
}
