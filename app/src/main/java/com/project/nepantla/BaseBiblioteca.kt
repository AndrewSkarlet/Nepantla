package com.project.nepantla

import org.json.JSONObject

// ---------- La biblioteca guardada (0.27.0) ----------
//
// `nepantla_biblioteca.db`: lo que se sabe de cada archivo, para mostrar la biblioteca al abrir sin
// recorrer el teléfono. Aquí solo hay datos que se pueden volver a leer: las playlists, los favoritos, el
// historial, los ecualizadores y los perfiles están en otros archivos, y esta clase no los conoce. El id es
// el de siempre (MediaStore, o el negativo de un archivo propio), así que siguen apuntando a la misma canción.
//
//   archivos   lo que dice Android (o Core, en los archivos que Android no indexa)
//   etiquetas  lo que Core lee del archivo: disco, tipo de lanzamiento, medio, formato…
//   letras     la incrustada y la de un .ttml o .lrc, cada una en su fila
//   analisis   lugar para la huella, los BPM, la tonalidad y los archivos dañados (aún nadie escribe)
//   estado     por dónde va la lectura de MediaStore

enum class OrigenArchivo { MEDIASTORE, CARPETA }

data class FilaArchivo(
    val id: Long,
    val origen: OrigenArchivo,
    val uri: String?,            // solo los de carpeta: el de MediaStore se arma con el id
    // Ruta del archivo; en los de una carpeta elegida, su id de documento («primary:Music/a.ape»)
    val ruta: String?,
    val volumen: String?,
    val rutaRelativa: String?,
    val arbol: String?,          // los de carpeta: en cuál se encontró
    val nombre: String,
    val tamano: Long,
    val modificado: Long,
    val agregado: Long,          // segundos
    val musica: Boolean,
    val audiolibro: Boolean,     // marcado así por Android
    val titulo: String,
    val artista: String,
    val album: String,
    val artistaAlbum: String?,
    val albumId: Long,
    val pista: Int,
    val disco: Int,              // 0 = no se sabe
    val genero: String?,
    val duracionMs: Long,
    // false: no se encontró, pero su memoria tampoco está (tarjeta fuera). Se oculta sin olvidarlo
    val presente: Boolean = true,
    // Versión con la que Core leyó este archivo tal como está; 0 = falta leerlo
    val lector: Int = 0
) {
    fun mismoContenido(o: FilaArchivo) = tamano == o.tamano && modificado == o.modificado
}

data class EtiquetasArchivo(
    val titulo: String? = null, val artista: String? = null, val album: String? = null, val artistaAlbum: String? = null,
    val pista: Int = 0, val disco: Int = 0, val anio: String? = null, val genero: String? = null,
    val tipoLanzamiento: String? = null,   // RELEASETYPE: «album; live»
    val medio: String? = null,             // MEDIA: «CD»
    val formato: String? = null, val frecuencia: Int = 0, val bits: Int = 0, val canales: Int = 0,
    val portada: Boolean = false
)

enum class FuenteLetra { ARCHIVO, INCRUSTADA } // En orden de prioridad: así se piden a la base

// `lineas`: ver LetraGuardada.texto. null = se miró y no hay letra que se entienda
data class LetraGuardada(val id: Long, val sincronizada: Boolean, val lineas: String)

// Lo que Core leyó de un archivo
class LecturaArchivo(val fila: FilaArchivo, val etiquetas: EtiquetasArchivo, val incrustada: LetraGuardada?)

// Un archivo que MediaStore no indexa, con lo que leyó Core
fun filaPropia(e: ArchivoEncontrado, meta: JSONObject?): FilaArchivo = datosPropios(e, meta).let { d ->
    FilaArchivo(
        id = d.id, origen = OrigenArchivo.CARPETA, uri = e.uri, ruta = e.documento ?: e.uri, volumen = null, rutaRelativa = null, arbol = e.arbol,
        nombre = e.nombre, tamano = e.tamano, modificado = e.modificadoMs, agregado = d.fechaAgregada, musica = true, audiolibro = false,
        titulo = d.titulo, artista = d.artista, album = d.album, artistaAlbum = d.artistaAlbum, albumId = 0, pista = d.pista,
        disco = meta?.largoONulo("disco")?.toInt() ?: 0, genero = null, duracionMs = d.duracionMs
    )
}

class TablasBiblioteca(private val base: BaseSql) {
    companion object {
        const val VERSION = 1

        fun crear(base: BaseSql) {
            base.ejecutar(
                "CREATE TABLE IF NOT EXISTS archivos (id INTEGER PRIMARY KEY, origen INTEGER NOT NULL, uri TEXT, ruta TEXT, volumen TEXT, " +
                    "ruta_relativa TEXT, arbol TEXT, nombre TEXT NOT NULL, tamano INTEGER NOT NULL, modificado INTEGER NOT NULL, " +
                    "agregado INTEGER NOT NULL, musica INTEGER NOT NULL, audiolibro INTEGER NOT NULL, titulo TEXT NOT NULL, artista TEXT NOT NULL, " +
                    "album TEXT NOT NULL, artista_album TEXT, album_id INTEGER NOT NULL, pista INTEGER NOT NULL, disco INTEGER NOT NULL, " +
                    "genero TEXT, duracion_ms INTEGER NOT NULL, presente INTEGER NOT NULL, lector INTEGER NOT NULL)"
            )
            base.ejecutar(
                "CREATE TABLE IF NOT EXISTS etiquetas (id INTEGER PRIMARY KEY, titulo TEXT, artista TEXT, album TEXT, artista_album TEXT, " +
                    "pista INTEGER NOT NULL, disco INTEGER NOT NULL, anio TEXT, genero TEXT, tipo_lanzamiento TEXT, medio TEXT, formato TEXT, " +
                    "frecuencia INTEGER NOT NULL, bits INTEGER NOT NULL, canales INTEGER NOT NULL, portada INTEGER NOT NULL)"
            )
            // `firma`: con qué archivos de letra se leyó (nombre, tamaño y fecha). Si cambia, se vuelve a leer solo esa
            base.ejecutar(
                "CREATE TABLE IF NOT EXISTS letras (id INTEGER NOT NULL, fuente INTEGER NOT NULL, sincronizada INTEGER NOT NULL, " +
                    "lineas TEXT, firma TEXT, PRIMARY KEY (id, fuente))"
            )
            // `clase`: HUELLA, BPM, TONALIDAD, DANADO… Vale para el archivo con ese tamaño y esa fecha
            base.ejecutar(
                "CREATE TABLE IF NOT EXISTS analisis (id INTEGER NOT NULL, clase TEXT NOT NULL, valor TEXT, version INTEGER NOT NULL, " +
                    "tamano INTEGER NOT NULL, modificado INTEGER NOT NULL, fecha INTEGER NOT NULL, PRIMARY KEY (id, clase))"
            )
            base.ejecutar("CREATE TABLE IF NOT EXISTS estado (clave TEXT PRIMARY KEY, valor TEXT)")
        }

        private const val COLUMNAS = "id, origen, uri, ruta, volumen, ruta_relativa, arbol, nombre, tamano, modificado, agregado, musica, " +
            "audiolibro, titulo, artista, album, artista_album, album_id, pista, disco, genero, duracion_ms, presente, lector"
        private const val COLUMNAS_ETIQUETAS = "id, titulo, artista, album, artista_album, pista, disco, anio, genero, tipo_lanzamiento, medio, " +
            "formato, frecuencia, bits, canales, portada"
        private fun huecos(columnas: String) = columnas.split(',').joinToString(", ") { "?" }
        private fun Any?.largo() = (this as Number).toLong()
        private fun Any?.entero() = (this as Number).toInt()
        private fun Any?.si() = entero() != 0
        private fun Boolean.n() = if (this) 1 else 0
    }

    init { crear(base) }

    // ---------- Archivos ----------

    fun archivos(): List<FilaArchivo> = base.consultar("SELECT $COLUMNAS FROM archivos ORDER BY id").map(::fila)

    private fun fila(r: List<Any?>) =
        FilaArchivo(
            id = r[0].largo(), origen = OrigenArchivo.entries[r[1].entero()], uri = r[2] as String?, ruta = r[3] as String?,
            volumen = r[4] as String?, rutaRelativa = r[5] as String?, arbol = r[6] as String?, nombre = r[7] as String,
            tamano = r[8].largo(), modificado = r[9].largo(), agregado = r[10].largo(), musica = r[11].si(), audiolibro = r[12].si(),
            titulo = r[13] as String, artista = r[14] as String, album = r[15] as String, artistaAlbum = r[16] as String?,
            albumId = r[17].largo(), pista = r[18].entero(), disco = r[19].entero(), genero = r[20] as String?,
            duracionMs = r[21].largo(), presente = r[22].si(), lector = r[23].entero()
        )

    // ¿Está guardado ese archivo, igual que ahora? (sin cargar la biblioteca entera)
    fun igual(id: Long, tamano: Long, modificado: Long): FilaArchivo? =
        base.consultar("SELECT $COLUMNAS FROM archivos WHERE id = ? AND tamano = ? AND modificado = ?", id, tamano, modificado).firstOrNull()?.let(::fila)

    fun aplicar(c: CambiosBiblioteca) {
        if (c.vacio) return
        base.transaccion {
            for (f in c.poner) {
                base.ejecutar(
                    "INSERT OR REPLACE INTO archivos ($COLUMNAS) VALUES (${huecos(COLUMNAS)})",
                    f.id, f.origen.ordinal, f.uri, f.ruta, f.volumen, f.rutaRelativa, f.arbol, f.nombre, f.tamano, f.modificado, f.agregado,
                    f.musica.n(), f.audiolibro.n(), f.titulo, f.artista, f.album, f.artistaAlbum, f.albumId, f.pista, f.disco, f.genero,
                    f.duracionMs, f.presente.n(), f.lector
                )
                // Lo analizado de otra versión del archivo ya no vale
                base.ejecutar("DELETE FROM analisis WHERE id = ? AND (tamano <> ? OR modificado <> ?)", f.id, f.tamano, f.modificado)
            }
            c.ocultar.forEach { base.ejecutar("UPDATE archivos SET presente = 0 WHERE id = ?", it) }
            c.borrar.forEach { id ->
                for (t in listOf("archivos", "etiquetas", "letras", "analisis")) base.ejecutar("DELETE FROM $t WHERE id = ?", id)
            }
        }
    }

    // ---------- Lo que lee Core ----------

    fun etiquetas(): Map<Long, EtiquetasArchivo> = base.consultar("SELECT $COLUMNAS_ETIQUETAS FROM etiquetas").associate { r ->
        r[0].largo() to EtiquetasArchivo(
            r[1] as String?, r[2] as String?, r[3] as String?, r[4] as String?, r[5].entero(), r[6].entero(), r[7] as String?, r[8] as String?,
            r[9] as String?, r[10] as String?, r[11] as String?, r[12].entero(), r[13].entero(), r[14].entero(), r[15].si()
        )
    }

    // Lo leído de `f`. Solo si el archivo sigue siendo el mismo que se leyó: false = cambió mientras tanto
    fun guardarLectura(f: FilaArchivo, version: Int, e: EtiquetasArchivo, incrustada: LetraGuardada?): Boolean = base.transaccion {
        val sigue = base.consultar("SELECT 1 FROM archivos WHERE id = ? AND tamano = ? AND modificado = ?", f.id, f.tamano, f.modificado).isNotEmpty()
        if (sigue) {
            base.ejecutar(
                "INSERT OR REPLACE INTO etiquetas ($COLUMNAS_ETIQUETAS) VALUES (${huecos(COLUMNAS_ETIQUETAS)})",
                f.id, e.titulo, e.artista, e.album, e.artistaAlbum, e.pista, e.disco, e.anio, e.genero, e.tipoLanzamiento, e.medio, e.formato,
                e.frecuencia, e.bits, e.canales, e.portada.n()
            )
            if (incrustada == null) borrarLetra(f.id, FuenteLetra.INCRUSTADA)
            else ponerLetra(f.id, FuenteLetra.INCRUSTADA, incrustada, null)
            base.ejecutar("UPDATE archivos SET lector = ? WHERE id = ?", version, f.id)
        }
        sigue
    }

    // Varias en una transacción. Devuelve los ids que se guardaron
    fun guardarLecturas(l: List<LecturaArchivo>, version: Int): Set<Long> = base.transaccion {
        l.filter { guardarLectura(it.fila, version, it.etiquetas, it.incrustada) }.mapTo(HashSet()) { it.fila.id }
    }

    // ---------- Letras ----------

    // (id, letra, firma). Sin firma: la canción ya no tiene archivo de letra
    fun guardarLetrasDeArchivo(l: List<Triple<Long, LetraGuardada?, String?>>) = base.transaccion {
        for ((id, letra, firma) in l) if (firma == null) borrarLetra(id, FuenteLetra.ARCHIVO) else ponerLetra(id, FuenteLetra.ARCHIVO, letra, firma)
    }

    // Lo que se acaba de leer de su .ttml o .lrc (null = no tiene). true = no era lo guardado. Va sin firma:
    // la próxima lectura de las carpetas la confirma. Una canción que no está en la base no se guarda
    fun corregirLetraDeArchivo(id: Long, letra: LetraGuardada?): Boolean = base.transaccion {
        val guardada = base.consultar("SELECT lineas FROM letras WHERE id = ? AND fuente = ${FuenteLetra.ARCHIVO.ordinal}", id).firstOrNull()
        val conocida = base.consultar("SELECT 1 FROM archivos WHERE id = ?", id).isNotEmpty()
        val distinta = conocida && letra?.lineas != guardada?.get(0)
        if (distinta) if (letra == null) borrarLetra(id, FuenteLetra.ARCHIVO) else ponerLetra(id, FuenteLetra.ARCHIVO, letra, "")
        distinta
    }

    // `letra` null con firma: ese archivo no trae una letra que se entienda (no se vuelve a abrir hasta que cambie)
    fun ponerLetra(id: Long, fuente: FuenteLetra, letra: LetraGuardada?, firma: String?) = base.ejecutar(
        "INSERT OR REPLACE INTO letras (id, fuente, sincronizada, lineas, firma) VALUES (?, ?, ?, ?, ?)",
        id, fuente.ordinal, (letra?.sincronizada == true).n(), letra?.lineas, firma
    )

    fun borrarLetra(id: Long, fuente: FuenteLetra) = base.ejecutar("DELETE FROM letras WHERE id = ? AND fuente = ?", id, fuente.ordinal)

    // Las firmas de las letras de archivo: id → con qué se leyó
    fun firmasDeLetra(): Map<Long, String> =
        base.consultar("SELECT id, firma FROM letras WHERE fuente = ${FuenteLetra.ARCHIVO.ordinal}").associate { it[0].largo() to (it[1] as String? ?: "") }

    // La que manda de cada canción: la del archivo y, si no hay, la incrustada
    fun letras(ids: Collection<Long>? = null): List<LetraGuardada> {
        val filtro = if (ids == null) "" else " AND id IN (${ids.joinToString(",")})"
        return base.consultar("SELECT id, sincronizada, lineas FROM letras WHERE lineas IS NOT NULL$filtro ORDER BY id, fuente")
            .map { LetraGuardada(it[0].largo(), it[1].si(), it[2] as String) }
            .distinctBy { it.id }
    }

    // ---------- Estado y reconstrucción ----------

    fun estado(clave: String): String? = base.consultar("SELECT valor FROM estado WHERE clave = ?", clave).firstOrNull()?.get(0) as String?

    fun ponerEstado(valores: Map<String, String?>) = base.transaccion {
        valores.forEach { (k, v) -> base.ejecutar("INSERT OR REPLACE INTO estado (clave, valor) VALUES (?, ?)", k, v) }
    }

    // Olvida lo leído para volver a leerlo todo. Los análisis se quedan: cuestan mucho, y al volver cada
    // archivo se tiran los que ya no le corresponden (aplicar y olvidarAnalisisSueltos)
    fun vaciar() = base.transaccion { for (t in listOf("archivos", "etiquetas", "letras", "estado")) base.ejecutar("DELETE FROM $t") }

    // Tras una lectura completa: los análisis de archivos que ya no existen
    fun olvidarAnalisisSueltos() = base.ejecutar("DELETE FROM analisis WHERE id NOT IN (SELECT id FROM archivos)")
}

// ---------- Qué cambió (sin Android) ----------

class CambiosBiblioteca(
    val poner: List<FilaArchivo> = emptyList(),   // nuevos o distintos
    val borrar: Set<Long> = emptySet(),
    val ocultar: Set<Long> = emptySet()
) {
    val vacio: Boolean get() = poner.isEmpty() && borrar.isEmpty() && ocultar.isEmpty()
}

// Compara lo guardado de un origen con lo que hay ahora. `leidas`: las filas leídas (basta con las nuevas y las
// cambiadas); `existen`: los ids de todo lo que hay. Lo que ya no está se borra si `disponible` (su memoria o su
// carpeta se pudo leer) y, si no, se oculta. Lo no cambiado conserva lo que Core leyó de él.
fun compararBiblioteca(
    guardadas: Collection<FilaArchivo>, leidas: List<FilaArchivo>, existen: Set<Long>, disponible: (FilaArchivo) -> Boolean
): CambiosBiblioteca {
    val antes = guardadas.associateBy { it.id }
    val nuevas = leidas.associateBy { it.id }
    val poner = ArrayList<FilaArchivo>()
    for (f in nuevas.values) {
        val previa = antes[f.id]
        val con = f.copy(presente = true, lector = if (previa != null && previa.mismoContenido(f)) previa.lector else 0)
        if (con != previa) poner += con
    }
    val borrar = HashSet<Long>()
    val ocultar = HashSet<Long>()
    for (f in antes.values) when {
        f.id in nuevas -> {}
        f.id in existen -> if (!f.presente) poner += f.copy(presente = true) // volvió la tarjeta
        disponible(f) -> borrar += f.id
        f.presente -> ocultar += f.id
    }
    return CambiosBiblioteca(poner, borrar, ocultar)
}

// Si algo de lo guardado desapareció entero, no es que se borrara todo: esa memoria no se pudo leer
fun sinNada(guardadas: Collection<FilaArchivo>, existen: Set<Long>): Boolean = guardadas.isNotEmpty() && existen.isEmpty()

// ---------- De las filas a la biblioteca (sin Android) ----------

// Los ajustes que deciden qué se ve. Cambiarlos no obliga a leer el teléfono
data class AjustesDeLectura(
    val arboles: List<String> = emptyList(), // ids de documento de las carpetas elegidas
    val soloEstas: Boolean = false,
    val omitirGrabaciones: Boolean = true,
    val marcados: Set<Long> = emptySet(),
    val quitados: Set<Long> = emptySet()
)

// Las carpetas predeterminadas (Música y Descargas) no son un árbol del selector
const val ARBOL_PREDETERMINADO = "predeterminadas"

private val GRABACIONES = listOf("/Records/", "/Recordings/", "/Call recordings/")

fun armarBiblioteca(
    filas: Collection<FilaArchivo>, a: AjustesDeLectura, aCancion: (FilaArchivo) -> Cancion
): Pair<List<Cancion>, List<Cancion>> {
    val presentes = filas.filter { it.presente }
    val (android, carpeta) = presentes.partition { it.origen == OrigenArchivo.MEDIASTORE }
    val filtrar = a.soloEstas && a.arboles.isNotEmpty()
    val musica = android.filter { f ->
        f.musica && !(a.omitirGrabaciones && GRABACIONES.any { f.ruta?.contains(it, ignoreCase = true) == true }) &&
            // Android 9 o anterior no dice el volumen: no se puede filtrar por carpeta
            (!filtrar || f.volumen == null || a.arboles.any { dentroDeArbol(f.volumen, f.rutaRelativa, it) })
    }.sortedBy { it.titulo }
    // El mismo archivo en los dos sitios: se queda el de MediaStore
    val claves = android.mapTo(HashSet()) { claveArchivo(it.nombre, it.tamano) }
    val propias = carpeta.filter { f ->
        (if (f.arbol == ARBOL_PREDETERMINADO) !a.soloEstas else f.arbol in a.arboles) && claveArchivo(f.nombre, f.tamano) !in claves
    }.distinctBy { claveArchivo(it.nombre, it.tamano) }
    val canciones = unirConPropias(musica.map(aCancion), propias.map(aCancion))
    val libros = android.filter { it.audiolibro }.map(aCancion)
    return separarAudiolibros(
        canciones, libros, presentes.associate { it.id to DatosDeArchivo(it.ruta, it.genero.takeIf { _ -> it.origen == OrigenArchivo.MEDIASTORE }) },
        a.marcados, a.quitados
    )
}

// ---------- Formato para los filtros ----------

// El mismo nombre que da infoDeAudio («FLAC», «AAC», «OGG»…), por la extensión y el códec que dice Core
fun formatoDeArchivo(extension: String, codec: String?): String {
    val c = codec?.lowercase().orEmpty()
    return when {
        extension == "wv" || c == "wavpack" -> "WavPack"
        extension == "dsf" || extension == "dff" -> "DSD"
        extension == "ape" -> "APE"
        extension == "flac" || c == "flac" -> "FLAC"
        extension == "aif" || extension == "aiff" -> "AIFF"
        extension == "mp3" || c == "mp3" -> "MP3"
        c == "opus" || extension == "opus" -> "Opus"
        c == "vorbis" || extension == "ogg" || extension == "oga" -> "OGG"
        c == "alac" -> "ALAC"
        c == "aac" -> "AAC"
        extension == "wav" || c.startsWith("pcm") -> "WAV"
        extension.isNotEmpty() -> extension.uppercase(java.util.Locale.ROOT)
        else -> "Audio"
    }
}
