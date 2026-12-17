package com.project.nepantla

// ---------- Qué ecualizador suena: global, de playlist o de canción (0.16.0 #2) ----------
//
// Tres campos distintos, cada uno apunta a un perfil guardado (PerfilesEq):
// - Global: el de siempre.
// - De playlist: anula al global SOLO mientras suena esa playlist.
// - De canción: se aplica cuando la canción se eligió desde la biblioteca (canciones, álbum,
//   artista) o la búsqueda. Dentro de una playlist manda la playlist (o el global).
// El contexto es de cada canción de la cola: una canción agregada desde la búsqueda a una cola
// de playlist lleva su propio origen.

enum class OrigenEq {
    // Canciones, álbum, artista: cualquier vista de la biblioteca
    BIBLIOTECA,
    BUSQUEDA,
    // Una playlist (incluidas Favoritas y Más escuchadas), con su clave
    PLAYLIST,
    // Sin origen conocido (cola restaurada antigua, archivo abierto desde otra app…)
    OTRO
}

data class ContextoEq(val origen: OrigenEq, val mediaId: Long? = null, val playlist: String? = null)

enum class FuenteEq { CANCION, PLAYLIST, GLOBAL, NINGUNO }

data class EqEfectivo(val fuente: FuenteEq, val perfilId: Long?)

// Lo asignado que importa para un contexto (lo que se leyó de la base)
data class AsignacionesEq(val global: Long? = null, val playlist: Long? = null, val cancion: Long? = null)

// La regla, pura. `existe`: si un perfil asignado ya no existe, se sigue con el siguiente.
fun perfilEfectivo(contexto: ContextoEq, a: AsignacionesEq, existe: (Long) -> Boolean = { true }): EqEfectivo {
    val desdeBibliotecaOBusqueda = contexto.origen == OrigenEq.BIBLIOTECA || contexto.origen == OrigenEq.BUSQUEDA
    a.cancion?.takeIf { desdeBibliotecaOBusqueda && contexto.mediaId != null && existe(it) }
        ?.let { return EqEfectivo(FuenteEq.CANCION, it) }
    a.playlist?.takeIf { contexto.origen == OrigenEq.PLAYLIST && contexto.playlist != null && existe(it) }
        ?.let { return EqEfectivo(FuenteEq.PLAYLIST, it) }
    a.global?.takeIf(existe)?.let { return EqEfectivo(FuenteEq.GLOBAL, it) }
    return EqEfectivo(FuenteEq.NINGUNO, null)
}

// Las asignaciones guardadas en SQLite (nepantla_eq.db: eq_global, eq_playlist, eq_cancion).
// Síncrono: fuera del hilo principal.
class AsignacionesEqSql(private val base: BaseSql) {
    init {
        EsquemaEq.crear(base)
    }

    private fun existe(perfilId: Long) = base.consultar("SELECT 1 FROM perfiles_eq WHERE id = ?", perfilId).isNotEmpty()

    private fun unId(sql: String, vararg args: Any?): Long? = (base.consultar(sql, *args).firstOrNull()?.get(0) as? Number)?.toLong()

    private fun inexistente(id: Long) = ResultadoEq.error<Unit>(ErrorEq("PERFIL_INEXISTENTE", "No hay perfil $id"))

    fun global(): Long? = unId("SELECT perfil_id FROM eq_global WHERE id = 1")

    // null = sin EQ global
    fun fijarGlobal(perfilId: Long?): ResultadoEq<Unit> = base.transaccion {
        if (perfilId != null && !existe(perfilId)) return@transaccion inexistente(perfilId)
        base.ejecutar("DELETE FROM eq_global")
        perfilId?.let { base.ejecutar("INSERT INTO eq_global (id, perfil_id) VALUES (1, ?)", it) }
        ResultadoEq.ok(Unit)
    }

    fun dePlaylist(playlist: String): Long? = unId("SELECT perfil_id FROM eq_playlist WHERE playlist = ?", playlist)

    fun fijarPlaylist(playlist: String, perfilId: Long?): ResultadoEq<Unit> = base.transaccion {
        if (perfilId != null && !existe(perfilId)) return@transaccion inexistente(perfilId)
        base.ejecutar("DELETE FROM eq_playlist WHERE playlist = ?", playlist)
        perfilId?.let { base.ejecutar("INSERT INTO eq_playlist (playlist, perfil_id) VALUES (?, ?)", playlist, it) }
        ResultadoEq.ok(Unit)
    }

    fun deCancion(mediaId: Long): Long? = unId("SELECT perfil_id FROM eq_cancion WHERE media_id = ?", mediaId)

    fun fijarCancion(mediaId: Long, perfilId: Long?): ResultadoEq<Unit> = base.transaccion {
        if (perfilId != null && !existe(perfilId)) return@transaccion inexistente(perfilId)
        base.ejecutar("DELETE FROM eq_cancion WHERE media_id = ?", mediaId)
        perfilId?.let { base.ejecutar("INSERT INTO eq_cancion (media_id, perfil_id) VALUES (?, ?)", mediaId, it) }
        ResultadoEq.ok(Unit)
    }

    // Solo las filas que importan para este contexto (tres consultas por clave, sin cargar todo)
    fun asignaciones(c: ContextoEq): AsignacionesEq = AsignacionesEq(
        global = global(),
        playlist = c.playlist?.takeIf { c.origen == OrigenEq.PLAYLIST }?.let(::dePlaylist),
        cancion = c.mediaId?.takeIf { c.origen == OrigenEq.BIBLIOTECA || c.origen == OrigenEq.BUSQUEDA }?.let(::deCancion)
    )

    fun efectivo(c: ContextoEq): EqEfectivo = perfilEfectivo(c, asignaciones(c), ::existe)

    // La playlist cambió de nombre o se borró (Colecciones): su EQ la sigue o se va
    fun renombrarPlaylist(viejo: String, nuevo: String) = base.transaccion {
        if (viejo != nuevo) {
            base.ejecutar("DELETE FROM eq_playlist WHERE playlist = ?", nuevo)
            base.ejecutar("UPDATE eq_playlist SET playlist = ? WHERE playlist = ?", nuevo, viejo)
        }
    }

    fun borrarPlaylist(playlist: String) = base.ejecutar("DELETE FROM eq_playlist WHERE playlist = ?", playlist)

    // Para la interfaz: dónde se usa un perfil (antes de borrarlo, «usado por…»)
    fun usosDe(perfilId: Long): UsosEq = UsosEq(
        global = global() == perfilId,
        playlists = base.consultar("SELECT playlist FROM eq_playlist WHERE perfil_id = ? ORDER BY playlist", perfilId).map { it[0] as String },
        canciones = base.consultar("SELECT media_id FROM eq_cancion WHERE perfil_id = ? ORDER BY media_id", perfilId).map { (it[0] as Number).toLong() }
    )
}

data class UsosEq(val global: Boolean, val playlists: List<String>, val canciones: List<Long>) {
    val enUso: Boolean get() = global || playlists.isNotEmpty() || canciones.isNotEmpty()
}
