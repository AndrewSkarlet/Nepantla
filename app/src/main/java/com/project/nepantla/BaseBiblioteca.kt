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
//   vista      qué se veía la última vez y en qué orden: al abrir no se vuelve a decidir
//   letras     la incrustada y la de un .ttml o .lrc, cada una en su fila
//   analisis   si está dañado, sonoridad, huella, BPM, tonalidad…: una fila por dato (0.28.0, ver ClaseAnalisis)
//   hojas      los .cue de las carpetas, con su texto (0.30.0, ver Cue.kt)
//   indices    las pistas de las ISO de SACD, según su índice (0.34.4, ver Cue.kt)
//   estado     por dónde va la lectura de MediaStore
//   desaparecidos  los archivos que faltan, para reconocerlos si vuelven con otro id (ver Mudanza.kt)
//   mudanzas   los que cambiaron de id, hasta que favoritos, listas e historial apunten al nuevo

// ---------- Leer muchas filas ----------
//
// BaseSql.consultar arma una lista por fila con cada valor en su caja, y en Android pregunta el tipo de cada
// celda antes de leerla. Para miles de filas se leen del cursor, cada columna con su tipo.

interface FilaSql {
    fun texto(i: Int): String?
    fun largo(i: Int): Long
    fun entero(i: Int): Int = largo(i).toInt()
    fun si(i: Int): Boolean = largo(i) != 0L
}

interface BaseConCursor : BaseSql {
    fun recorrerCursor(sql: String, args: Array<out Any?>, fila: (FilaSql) -> Unit)
}

// Llama a `fila` con cada una; el objeto se reutiliza: hay que copiar lo que se quiera
fun BaseSql.recorrer(sql: String, vararg args: Any?, fila: (FilaSql) -> Unit) {
    if (this is BaseConCursor) return recorrerCursor(sql, args, fila)
    var actual: List<Any?> = emptyList()
    val f = object : FilaSql {
        override fun texto(i: Int) = actual[i] as String?
        override fun largo(i: Int) = (actual[i] as Number?)?.toLong() ?: 0L
    }
    for (r in consultar(sql, *args)) { actual = r; fila(f) }
}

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

// Una canción de la lista tal como se vio la última vez, con solo lo que la lista usa
class FilaVista(
    val id: Long, val uri: String?, val titulo: String, val artista: String, val album: String, val artistaAlbum: String?, val albumId: Long,
    val pista: Int, val disco: Int, val duracionMs: Long, val agregado: Long, val tipoLanzamiento: String?, val medio: String?, val libro: Boolean,
    val ruta: String? = null
)

enum class FuenteLetra { ARCHIVO, INCRUSTADA } // En orden de prioridad: así se piden a la base

// `lineas`: ver LetraGuardada.texto. null = se miró y no hay letra que se entienda
data class LetraGuardada(val id: Long, val sincronizada: Boolean, val lineas: String)

// Lo que Core leyó de un archivo
class LecturaArchivo(val fila: FilaArchivo, val etiquetas: EtiquetasArchivo, val incrustada: LetraGuardada?)

// Guardado como canción antes de que Core dijera si un video tiene audio: sin duración, se vuelve a mirar
fun faltaVerSiTieneAudio(f: FilaArchivo): Boolean = f.musica && f.duracionMs == 0L && extensionDeNombre(f.nombre) in setOf("mp4", "webm")

// Un archivo que MediaStore no indexa, con lo que leyó Core. Un video sin audio (cover.mp4, la portada animada de un
// disco) se guarda, para no abrirlo cada vez, pero no es música
fun filaPropia(e: ArchivoEncontrado, meta: JSONObject?): FilaArchivo = datosPropios(e, meta).let { d ->
    FilaArchivo(
        id = d.id, origen = OrigenArchivo.CARPETA, uri = e.uri, ruta = e.documento ?: e.uri, volumen = null, rutaRelativa = null, arbol = e.arbol,
        nombre = e.nombre, tamano = e.tamano, modificado = e.modificadoMs, agregado = d.fechaAgregada,
        musica = meta?.optBoolean("sin_audio") != true, audiolibro = false,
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
            // `clase`: ClaseAnalisis. Vale para el archivo con ese tamaño y esa fecha
            base.ejecutar(
                "CREATE TABLE IF NOT EXISTS analisis (id INTEGER NOT NULL, clase TEXT NOT NULL, valor TEXT, version INTEGER NOT NULL, " +
                    "tamano INTEGER NOT NULL, modificado INTEGER NOT NULL, fecha INTEGER NOT NULL, PRIMARY KEY (id, clase))"
            )
            base.ejecutar("CREATE TABLE IF NOT EXISTS vista (orden INTEGER PRIMARY KEY, id INTEGER NOT NULL, libro INTEGER NOT NULL)")
            base.ejecutar("CREATE TABLE IF NOT EXISTS estado (clave TEXT PRIMARY KEY, valor TEXT)")
            base.ejecutar("CREATE TABLE IF NOT EXISTS hojas (uri TEXT PRIMARY KEY, ruta TEXT NOT NULL, arbol TEXT NOT NULL, firma TEXT NOT NULL, texto TEXT NOT NULL)")
            base.ejecutar("CREATE TABLE IF NOT EXISTS indices (id INTEGER PRIMARY KEY, firma TEXT NOT NULL, texto TEXT NOT NULL)")
            base.ejecutar(
                "CREATE TABLE IF NOT EXISTS desaparecidos (id INTEGER PRIMARY KEY, nombre TEXT NOT NULL, tamano INTEGER NOT NULL, segundos INTEGER NOT NULL, " +
                    "duracion_ms INTEGER NOT NULL, titulo TEXT NOT NULL, artista TEXT NOT NULL, ruta TEXT)"
            )
            base.ejecutar("CREATE TABLE IF NOT EXISTS mudanzas (lote INTEGER NOT NULL, viejo INTEGER NOT NULL, nuevo INTEGER NOT NULL, PRIMARY KEY (lote, viejo))")
        }

        private const val COLUMNAS = "id, origen, uri, ruta, volumen, ruta_relativa, arbol, nombre, tamano, modificado, agregado, musica, " +
            "audiolibro, titulo, artista, album, artista_album, album_id, pista, disco, genero, duracion_ms, presente, lector"
        private const val COLUMNAS_ETIQUETAS = "id, titulo, artista, album, artista_album, pista, disco, anio, genero, tipo_lanzamiento, medio, " +
            "formato, frecuencia, bits, canales, portada"
        private fun huecos(columnas: String) = columnas.split(',').joinToString(", ") { "?" }
        private fun Any?.largo() = (this as Number).toLong()
        private const val VISTA = "vista"
        private const val EN_LA_MUSICA = "presente = 1 AND id IN (SELECT v.id FROM vista v WHERE v.libro = 0)"
        // Cuántos de los datos de toda la biblioteca están con la versión de ahora
        private val AL_DIA = "(SELECT COUNT(*) FROM analisis n WHERE n.id = archivos.id AND (" +
            ClaseAnalisis.DE_LA_BIBLIOTECA.joinToString(" OR ") { "n.clase = '${it.name}' AND n.version = ${it.version}" } + "))"
        private const val LETRAS = "letras"
        const val VERSION_ANDROID = "version_android"
        private const val SENAS = "id, nombre, tamano, segundos, duracion_ms, titulo, artista, ruta"
        private val SENAS_DE_ARCHIVOS = "id, nombre, tamano, CASE origen WHEN ${OrigenArchivo.CARPETA.ordinal} THEN modificado / 1000 ELSE modificado END, " +
            "duracion_ms, titulo, artista, ruta"
        private const val MOTOR_DEL_ANALISIS = "motor_del_analisis"
        private fun Boolean.n() = if (this) 1 else 0
    }

    init { crear(base) }

    // ---------- Archivos ----------

    fun archivos(): List<FilaArchivo> = archivos("ORDER BY id")

    private fun archivos(filtro: String, vararg args: Any?): List<FilaArchivo> = buildList {
        base.recorrer("SELECT $COLUMNAS FROM archivos $filtro", *args) { r ->
            add(
                FilaArchivo(
                    id = r.largo(0), origen = OrigenArchivo.entries[r.entero(1)], uri = r.texto(2), ruta = r.texto(3), volumen = r.texto(4),
                    rutaRelativa = r.texto(5), arbol = r.texto(6), nombre = r.texto(7)!!, tamano = r.largo(8), modificado = r.largo(9),
                    agregado = r.largo(10), musica = r.si(11), audiolibro = r.si(12), titulo = r.texto(13)!!, artista = r.texto(14)!!,
                    album = r.texto(15)!!, artistaAlbum = r.texto(16), albumId = r.largo(17), pista = r.entero(18), disco = r.entero(19),
                    genero = r.texto(20), duracionMs = r.largo(21), presente = r.si(22), lector = r.entero(23)
                )
            )
        }
    }

    // ¿Está guardado ese archivo, igual que ahora? (sin cargar la biblioteca entera)
    fun igual(id: Long, tamano: Long, modificado: Long): FilaArchivo? =
        archivos("WHERE id = ? AND tamano = ? AND modificado = ?", id, tamano, modificado).firstOrNull()

    // El mismo archivo en cualquier carpeta, como en claveArchivo
    fun hayArchivo(nombre: String, tamano: Long): Boolean =
        base.consultar("SELECT nombre FROM archivos WHERE tamano = ? AND presente = 1 AND musica = 1", tamano).any { (it[0] as String).equals(nombre, ignoreCase = true) }

    fun archivo(id: Long): FilaArchivo? = archivos("WHERE id = ?", id).firstOrNull()

    // Devuelve los archivos que cambiaron de id (viejo → nuevo), y lo deja apuntado en `mudanzas`. Lo analizado pasa al
    // nuevo si el archivo no cambió. `rehecha`: ver planMudanza
    fun aplicar(c: CambiosBiblioteca, rehecha: Boolean = false): Map<Long, Long> {
        if (c.vacio) return emptyMap()
        return base.transaccion {
            val antes = (c.borrar + c.poner.map { it.id }).chunked(500).flatMap { ids -> archivos("WHERE id IN (${ids.joinToString(",")})") }
            val plan = planMudanza(antes, c, desaparecidos(), rehecha) {
                val tocados = c.borrar + c.poner.map { it.id } + c.ocultar
                senas("SELECT $SENAS_DE_ARCHIVOS FROM archivos WHERE presente = 1 AND (musica = 1 OR audiolibro = 1)").filter { it.id !in tocados }
            }
            val (viejos, nuevos) = antes.associateBy { it.id } to c.poner.associateBy { it.id }
            val mismos = plan.ids.filter { (v, n) -> viejos[v]?.let { a -> nuevos[n]?.mismoContenido(a) } == true }
            val analizado = mismos.keys.chunked(500).flatMap { ids ->
                base.consultar("SELECT id, clase, valor, version, tamano, modificado, fecha FROM analisis WHERE id IN (${ids.joinToString(",")})")
            }
            // Lo que se ve pudo cambiar: hasta que se vuelva a decidir, la vista guardada no vale
            olvidarEstado(VISTA)
            for (f in c.poner) {
                base.ejecutar(
                    "INSERT OR REPLACE INTO archivos ($COLUMNAS) VALUES (${huecos(COLUMNAS)})",
                    f.id, f.origen.ordinal, f.uri, f.ruta, f.volumen, f.rutaRelativa, f.arbol, f.nombre, f.tamano, f.modificado, f.agregado,
                    f.musica.n(), f.audiolibro.n(), f.titulo, f.artista, f.album, f.artistaAlbum, f.albumId, f.pista, f.disco, f.genero,
                    f.duracionMs, f.presente.n(), f.lector
                )
                // Lo analizado de otra versión del archivo ya no vale
                base.ejecutar("DELETE FROM analisis WHERE id = ? AND (tamano <> ? OR modificado <> ?)", f.id, f.tamano, f.modificado)
                // Ni lo de uno que resultó no ser música: contaba como dañado
                if (!f.musica && !f.audiolibro) base.ejecutar("DELETE FROM analisis WHERE id = ?", f.id)
            }
            c.ocultar.forEach { base.ejecutar("UPDATE archivos SET presente = 0 WHERE id = ?", it) }
            if (c.borrar.isNotEmpty()) letrasCambiaron()
            c.borrar.forEach { id ->
                for (t in listOf("archivos", "etiquetas", "letras", "analisis", "indices")) base.ejecutar("DELETE FROM $t WHERE id = ?", id)
            }
            for (a in analizado) ponerAnalisis(listOf(mismos.getValue(a[0].largo())) + a.drop(1))
            apuntar(plan)
            plan.ids
        }
    }

    // ---------- Los que cambian de id (ver Mudanza.kt) ----------

    private fun senas(sql: String): List<SenasArchivo> = buildList {
        base.recorrer(sql) { r -> add(SenasArchivo(r.largo(0), r.texto(1)!!, r.largo(2), r.largo(3), r.largo(4), r.texto(5)!!, r.texto(6)!!, r.texto(7))) }
    }

    fun desaparecidos(): List<SenasArchivo> = senas("SELECT $SENAS FROM desaparecidos ORDER BY id")

    private fun ponerDesaparecidos(l: List<SenasArchivo>) {
        for (s in l) base.ejecutar(
            "INSERT OR REPLACE INTO desaparecidos ($SENAS) VALUES (${huecos(SENAS)})", s.id, s.nombre, s.tamano, s.segundos, s.duracionMs, s.titulo, s.artista, s.ruta
        )
    }

    // Las de un respaldo que no están aquí: si llegan, se reconocen como las que se movieron
    fun recordar(l: List<SenasArchivo>) = base.transaccion { ponerDesaparecidos(l) }

    private fun apuntar(p: PlanMudanza) {
        for (l in p.olvidar.chunked(500)) base.ejecutar("DELETE FROM desaparecidos WHERE id IN (${l.joinToString(",")})")
        ponerDesaparecidos(p.recordar)
        if (p.ids.isEmpty()) return
        val lote = base.consultar("SELECT IFNULL(MAX(lote), 0) + 1 FROM mudanzas").single()[0].largo()
        for ((viejo, nuevo) in p.ids) base.ejecutar("INSERT INTO mudanzas (lote, viejo, nuevo) VALUES (?, ?, ?)", lote, viejo, nuevo)
    }

    // Por lotes y en orden: el id nuevo de uno puede ser el viejo del siguiente
    fun mudanzasPendientes(): List<Pair<Long, Map<Long, Long>>> = base.consultar("SELECT lote, viejo, nuevo FROM mudanzas ORDER BY lote")
        .groupBy({ it[0].largo() }) { it[1].largo() to it[2].largo() }.map { (lote, l) -> lote to l.toMap() }

    fun mudanzaHecha(lote: Long) = base.ejecutar("DELETE FROM mudanzas WHERE lote = ?", lote)

    // ---------- Lo analizado (0.28.0) ----------

    private fun ponerAnalisis(fila: List<Any?>) = base.ejecutar(
        "INSERT OR REPLACE INTO analisis (id, clase, valor, version, tamano, modificado, fecha) VALUES (?, ?, ?, ?, ?, ?, ?)", *fila.toTypedArray()
    )

    // Solo si el archivo sigue siendo el que se analizó: false = cambió mientras tanto
    fun guardarAnalisis(f: FilaArchivo, valores: Map<ClaseAnalisis, String>, fecha: Long): Boolean = base.transaccion {
        val sigue = igual(f.id, f.tamano, f.modificado) != null
        if (sigue) for ((clase, valor) in valores) ponerAnalisis(listOf(f.id, clase.name, valor, clase.version, f.tamano, f.modificado, fecha))
        sigue
    }

    // La música que se ve (sin audiolibros) a la que le falta algún dato, o lo tiene de una versión anterior. Lo
    // más nuevo primero
    fun porAnalizar(): List<FilaArchivo> = archivos("WHERE $EN_LA_MUSICA AND $AL_DIA < ${ClaseAnalisis.DE_LA_BIBLIOTECA.size} ORDER BY agregado DESC, id")

    // Toda la música vuelve a quedar por analizar. Lo de antes vale mientras se rehace, y lo corregido a mano no está aquí
    fun repetirAnalisis() = base.ejecutar("UPDATE analisis SET version = 0")

    // Lo que la versión anterior del motor no sabía leer vuelve a quedar por analizar: puede que esta sí. Una vez por versión
    fun repetirNoCompatibles(motor: String) = base.transaccion {
        if (estado(MOTOR_DEL_ANALISIS) == motor) return@transaccion
        base.ejecutar(
            "UPDATE analisis SET version = 0 WHERE id IN (SELECT id FROM analisis WHERE clase = ? AND valor LIKE '${EstadoArchivo.NO_COMPATIBLE};%')",
            ClaseAnalisis.DANADO.name
        )
        ponerEstado(mapOf(MOTOR_DEL_ANALISIS to motor))
    }

    fun cuantasMusica(): Int = base.consultar("SELECT COUNT(*) FROM archivos WHERE $EN_LA_MUSICA").single()[0].largo().toInt()

    fun cuantasPorAnalizar(): Int =
        base.consultar("SELECT COUNT(*) FROM archivos WHERE $EN_LA_MUSICA AND $AL_DIA < ${ClaseAnalisis.DE_LA_BIBLIOTECA.size}").single()[0].largo().toInt()

    fun cuantasDanadas(): Int = base.consultar(
        "SELECT COUNT(*) FROM analisis WHERE clase = ? AND valor LIKE '${EstadoArchivo.DANADO};%'", ClaseAnalisis.DANADO.name
    ).single()[0].largo().toInt()

    // De la música que hay ahora: las que ya no están, o cambiaron y faltan de revisar, no cuentan
    fun cuantasEnEstado(estado: EstadoArchivo): Int = base.consultar(
        "SELECT COUNT(*) FROM archivos WHERE $EN_LA_MUSICA AND $AL_DIA = ${ClaseAnalisis.DE_LA_BIBLIOTECA.size} AND id IN " +
            "(SELECT id FROM analisis WHERE clase = ? AND valor LIKE '$estado;%')", ClaseAnalisis.DANADO.name
    ).single()[0].largo().toInt()

    // De cada canción analizada, ese dato. Con la versión que sea: uno anterior vale hasta que se rehaga
    fun analisis(clase: ClaseAnalisis): Map<Long, String> = buildMap {
        base.recorrer("SELECT id, valor FROM analisis WHERE clase = ? AND valor <> ''", clase.name) { r -> put(r.largo(0), r.texto(1)!!) }
    }

    // De esas canciones, su huella de audio
    fun huellasDe(ids: Collection<Long>): Map<Long, String> = ids.chunked(500).flatMap { l ->
        base.consultar("SELECT id, valor FROM analisis WHERE clase = ? AND valor <> '' AND id IN (${l.joinToString(",")})", ClaseAnalisis.HUELLA.name)
    }.associate { (it[0] as Number).toLong() to it[1] as String }

    fun analisisDe(id: Long): Map<ClaseAnalisis, String> = base.consultar("SELECT clase, valor FROM analisis WHERE id = ? AND valor <> ''", id)
        .mapNotNull { f -> ClaseAnalisis.entries.firstOrNull { it.name == f[0] }?.let { it to f[1] as String } }.toMap()

    // El de Android o, si no lo sabe, el de la etiqueta
    fun generos(): Map<Long, String> = buildMap {
        base.recorrer("SELECT a.id, IFNULL(a.genero, e.genero) FROM archivos a LEFT JOIN etiquetas e ON e.id = a.id WHERE IFNULL(a.genero, e.genero) IS NOT NULL") { r ->
            put(r.largo(0), r.texto(1)!!)
        }
    }

    // Los dañados, con su motivo
    fun danados(): List<Pair<FilaArchivo, RevisionArchivo>> {
        val r = analisis(ClaseAnalisis.DANADO).mapNotNull { (id, t) -> leerRevision(t)?.takeIf { it.estado == EstadoArchivo.DANADO }?.let { id to it } }.toMap()
        return if (r.isEmpty()) emptyList() else archivos("WHERE presente = 1 ORDER BY titulo").mapNotNull { f -> r[f.id]?.let { f to it } }
    }

    // ---------- Lo que se ve al abrir ----------
    //
    // Decidir qué es música y qué audiolibro, y ordenarlo, pide casi todas las columnas de todos los archivos.
    // Se guarda lo decidido, y al abrir se lee solo lo que la lista muestra. `firma`: con qué ajustes se decidió.

    // null = no hay, es de otros ajustes o algo cambió después
    fun vista(firma: String): List<FilaVista>? {
        if (estado(VISTA) != firma) return null
        return buildList {
            base.recorrer(
                "SELECT a.id, a.uri, a.titulo, a.artista, a.album, a.artista_album, a.album_id, a.pista, " +
                    "CASE WHEN a.disco > 0 THEN a.disco ELSE IFNULL(e.disco, 0) END, a.duracion_ms, a.agregado, e.tipo_lanzamiento, e.medio, v.libro, a.ruta " +
                    "FROM vista v JOIN archivos a ON a.id = v.id LEFT JOIN etiquetas e ON e.id = v.id ORDER BY v.orden"
            ) { r ->
                add(
                    FilaVista(
                        r.largo(0), r.texto(1), r.texto(2)!!, r.texto(3)!!, r.texto(4)!!, r.texto(5), r.largo(6), r.entero(7), r.entero(8),
                        r.largo(9), r.largo(10), r.texto(11), r.texto(12), r.si(13), r.texto(14)
                    )
                )
            }
        }
    }

    fun ponerVista(firma: String, musica: List<Long>, libros: List<Long>) = base.transaccion {
        base.ejecutar("DELETE FROM vista")
        (musica.map { it to false } + libros.map { it to true }).forEachIndexed { i, (id, libro) ->
            base.ejecutar("INSERT INTO vista (orden, id, libro) VALUES (?, ?, ?)", i, id, libro.n())
        }
        ponerEstado(mapOf(VISTA to firma))
    }

    // ---------- Lo que lee Core ----------

    fun etiquetas(): Map<Long, EtiquetasArchivo> = buildMap {
        base.recorrer("SELECT $COLUMNAS_ETIQUETAS FROM etiquetas") { r ->
            put(
                r.largo(0), EtiquetasArchivo(
                    r.texto(1), r.texto(2), r.texto(3), r.texto(4), r.entero(5), r.entero(6), r.texto(7), r.texto(8), r.texto(9), r.texto(10),
                    r.texto(11), r.entero(12), r.entero(13), r.entero(14), r.si(15)
                )
            )
        }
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
            val guardada = letra(f.id, FuenteLetra.INCRUSTADA)
            if (incrustada != guardada) {
                if (incrustada == null) borrarLetra(f.id, FuenteLetra.INCRUSTADA)
                else ponerLetra(f.id, FuenteLetra.INCRUSTADA, incrustada, null)
            }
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
    fun ponerLetra(id: Long, fuente: FuenteLetra, letra: LetraGuardada?, firma: String?) = base.transaccion {
        base.ejecutar(
            "INSERT OR REPLACE INTO letras (id, fuente, sincronizada, lineas, firma) VALUES (?, ?, ?, ?, ?)",
            id, fuente.ordinal, (letra?.sincronizada == true).n(), letra?.lineas, firma
        )
        letrasCambiaron()
    }

    fun borrarLetra(id: Long, fuente: FuenteLetra) = base.transaccion {
        base.ejecutar("DELETE FROM letras WHERE id = ? AND fuente = ?", id, fuente.ordinal)
        letrasCambiaron()
    }

    private fun letra(id: Long, fuente: FuenteLetra): LetraGuardada? =
        base.consultar("SELECT sincronizada, lineas FROM letras WHERE id = ? AND fuente = ? AND lineas IS NOT NULL", id, fuente.ordinal)
            .firstOrNull()?.let { LetraGuardada(id, it[0].largo() != 0L, it[1] as String) }

    // Un valor nuevo cada vez que se escribe alguna letra: el índice guardado en un archivo dice con cuál se hizo.
    // Al azar, y no una cuenta: tras reconstruir no puede repetirse uno de antes
    private fun letrasCambiaron() = ponerEstado(mapOf(LETRAS to java.util.UUID.randomUUID().toString()))

    fun firmaDeLetras(): String = estado(LETRAS) ?: run { letrasCambiaron(); estado(LETRAS)!! }

    // Las firmas de las letras de archivo: id → con qué se leyó
    fun firmasDeLetra(): Map<Long, String> =
        base.consultar("SELECT id, firma FROM letras WHERE fuente = ${FuenteLetra.ARCHIVO.ordinal}").associate { it[0].largo() to (it[1] as String? ?: "") }

    // La que manda de cada canción: la del archivo y, si no hay, la incrustada
    fun letras(): List<LetraGuardada> = letras("")

    fun letras(ids: Collection<Long>): List<LetraGuardada> = ids.chunked(500).flatMap { letras(" AND id IN (${it.joinToString(",")})") }

    private fun letras(filtro: String): List<LetraGuardada> = buildList {
        base.recorrer("SELECT id, sincronizada, lineas FROM letras WHERE lineas IS NOT NULL$filtro ORDER BY id, fuente") { r ->
            // La del archivo viene antes que la incrustada
            if (lastOrNull()?.id != r.largo(0)) add(LetraGuardada(r.largo(0), r.si(1), r.texto(2)!!))
        }
    }

    // ---------- Hojas .cue ----------

    fun hojas(): List<HojaGuardada> = base.consultar("SELECT uri, ruta, arbol, firma, texto FROM hojas ORDER BY ruta").map { r ->
        HojaGuardada(r[0] as String, r[1] as String, r[2] as String, r[3] as String, r[4] as String)
    }

    // Deja solo estas
    fun ponerHojas(hojas: List<HojaGuardada>) = base.transaccion {
        base.ejecutar("DELETE FROM hojas")
        for (h in hojas) base.ejecutar("INSERT OR REPLACE INTO hojas (uri, ruta, arbol, firma, texto) VALUES (?, ?, ?, ?, ?)", h.uri, h.ruta, h.arbol, h.firma, h.texto)
    }

    fun indices(): List<IndiceDeDisco> = base.consultar("SELECT id, firma, texto FROM indices ORDER BY id").map { r ->
        IndiceDeDisco(r[0].largo(), r[1] as String, r[2] as String)
    }

    fun ponerIndices(l: List<IndiceDeDisco>) = base.transaccion {
        for (x in l) base.ejecutar("INSERT OR REPLACE INTO indices (id, firma, texto) VALUES (?, ?, ?)", x.id, x.firma, x.texto)
    }

    // ---------- Estado y reconstrucción ----------

    fun estado(clave: String): String? = base.consultar("SELECT valor FROM estado WHERE clave = ?", clave).firstOrNull()?.get(0) as String?

    fun ponerEstado(valores: Map<String, String?>) = base.transaccion {
        valores.forEach { (k, v) -> base.ejecutar("INSERT OR REPLACE INTO estado (clave, valor) VALUES (?, ?)", k, v) }
    }

    private fun olvidarEstado(clave: String) = base.ejecutar("DELETE FROM estado WHERE clave = ?", clave)

    // Olvida lo leído para volver a leerlo todo. Los análisis se quedan: cuestan mucho, y al volver cada
    // archivo se tiran los que ya no le corresponden (aplicar y olvidarAnalisisSueltos). Hasta que vuelva, cada uno
    // cuenta como desaparecido: si lo hace con otro id, se reconoce
    fun vaciar() = base.transaccion {
        base.ejecutar("INSERT OR REPLACE INTO desaparecidos ($SENAS) SELECT $SENAS_DE_ARCHIVOS FROM archivos WHERE musica = 1 OR audiolibro = 1")
        for (t in listOf("archivos", "etiquetas", "vista", "letras", "hojas", "indices")) base.ejecutar("DELETE FROM $t")
        base.ejecutar("DELETE FROM estado WHERE clave <> '$VERSION_ANDROID'")
    }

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
    val quitados: Set<Long> = emptySet(),
    val carpetasDeLibros: List<String> = emptyList() // las de `arboles` que son de audiolibros
) {
    // Para saber si lo que se decidió la última vez sigue valiendo. Al cambiar las reglas de armarBiblioteca o de
    // ReglasAudiolibro hay que subir VERSION_REGLAS
    fun firma(): String = listOf(VERSION_REGLAS, arboles, soloEstas, omitirGrabaciones, marcados.sorted(), quitados.sorted(), carpetasDeLibros).joinToString("|")
}

const val VERSION_REGLAS = 2 // 2: lo recibido de otro teléfono

// Las carpetas predeterminadas (Música y Descargas) no son un árbol del selector
const val ARBOL_PREDETERMINADO = "predeterminadas"

// Lo que llega de otro teléfono (Nepantla Red #5). Siempre se ve, también con «Solo estas carpetas»: lo puso la app
const val CARPETA_RECIBIDOS = "Download/Nepantla"
fun esRecibido(ruta: String?): Boolean = rutaLegible(ruta)?.contains("/$CARPETA_RECIBIDOS/", ignoreCase = true) == true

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
            (!filtrar || f.volumen == null || a.arboles.any { dentroDeArbol(f.volumen, f.rutaRelativa, it) } || esRecibido(f.ruta))
    }.sortedBy { it.titulo }
    // El mismo archivo en los dos sitios: se queda el de MediaStore
    val claves = android.mapTo(HashSet()) { claveArchivo(it.nombre, it.tamano) }
    val propias = carpeta.filter { f ->
        f.musica && (if (f.arbol == ARBOL_PREDETERMINADO) !a.soloEstas || esRecibido(f.ruta) else f.arbol in a.arboles) && claveArchivo(f.nombre, f.tamano) !in claves
    }.distinctBy { claveArchivo(it.nombre, it.tamano) }
    val canciones = unirConPropias(musica.map(aCancion), propias.map(aCancion))
    val libros = android.filter { it.audiolibro }.map(aCancion)
    return separarAudiolibros(
        canciones, libros, presentes.associate { it.id to DatosDeArchivo(it.ruta, it.genero.takeIf { _ -> it.origen == OrigenArchivo.MEDIASTORE }) },
        a.marcados, a.quitados, if (a.carpetasDeLibros.isEmpty()) emptySet() else presentes.filter { it.estaEnAlguna(a.carpetasDeLibros) }.mapTo(HashSet()) { it.id }
    )
}

// ¿Está en alguna de esas carpetas elegidas? MediaStore y el selector de carpetas escriben la ruta de distinta forma
private fun FilaArchivo.estaEnAlguna(arboles: List<String>): Boolean = arboles.any { a ->
    if (origen == OrigenArchivo.MEDIASTORE) dentroDeArbol(volumen, rutaRelativa, a) else arbol == a || ruta?.startsWith("$a/", ignoreCase = true) == true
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
