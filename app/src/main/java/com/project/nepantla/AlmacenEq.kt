package com.project.nepantla

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.Locale

// ---------- Guardado de los ecualizadores (0.16.0) ----------
//
// Base `nepantla_eq.db`. #1: perfiles con nombre. Todo el SQL vive en clases que reciben una
// `BaseSql`: en la app es SQLite de Android; en las pruebas, SQLite por JDBC (el mismo SQL de
// verdad, en la PC). Las operaciones son síncronas: la interfaz debe llamarlas fuera del hilo
// principal (un hilo propio o una corrutina en Dispatchers.IO).

interface BaseSql {
    fun ejecutar(sql: String, vararg args: Any?)
    // Filas como listas de valores (Long, Double, String o null)
    fun consultar(sql: String, vararg args: Any?): List<List<Any?>>
    fun <T> transaccion(bloque: () -> T): T
}

// Esquema: se crea si falta. Versión 1 = perfiles (#1); 2 = asignaciones global, de playlist y de
// canción (#2); 3 = asignación por álbum (#2c). Todo es «IF NOT EXISTS»: subir de versión solo
// agrega lo que falta y no toca lo guardado.
object EsquemaEq {
    const val VERSION = 3

    // De una versión anterior a la actual (SQLiteOpenHelper.onUpgrade). 1 → 2 y 2 → 3 solo agregan
    // tablas: crear() basta. Una migración que cambiara datos iría aquí, por versión.
    fun migrar(base: BaseSql, anterior: Int) {
        if (anterior < VERSION) crear(base)
    }

    fun crear(base: BaseSql) {
        base.ejecutar(
            "CREATE TABLE IF NOT EXISTS perfiles_eq (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "nombre TEXT NOT NULL, " +
                // Para que «Rock» y « rock » sean el mismo nombre
                "nombre_clave TEXT NOT NULL UNIQUE, " +
                "perfil TEXT NOT NULL, " +
                "creado INTEGER NOT NULL, " +
                "modificado INTEGER NOT NULL)"
        )
        // 0.16.0 #2: una sola fila (id = 1)
        base.ejecutar("CREATE TABLE IF NOT EXISTS eq_global (id INTEGER PRIMARY KEY CHECK (id = 1), perfil_id INTEGER NOT NULL)")
        // Clave de la playlist (su nombre, o la de Favoritas / Más escuchadas)
        base.ejecutar("CREATE TABLE IF NOT EXISTS eq_playlist (playlist TEXT PRIMARY KEY, perfil_id INTEGER NOT NULL)")
        // Id de MediaStore de la canción
        base.ejecutar("CREATE TABLE IF NOT EXISTS eq_cancion (media_id INTEGER PRIMARY KEY, perfil_id INTEGER NOT NULL)")
        // 0.16.0 #2c: clave del álbum (claveAlbumEq: identidad por nombre, estable entre reconstrucciones de MediaStore)
        base.ejecutar("CREATE TABLE IF NOT EXISTS eq_album (album TEXT PRIMARY KEY, perfil_id INTEGER NOT NULL)")
    }
}

// Un perfil guardado
data class PerfilGuardado(val id: Long, val nombre: String, val perfil: PerfilEq, val creado: Long, val modificado: Long)

const val NOMBRE_EQ_MAX = 60

// «  Mis   audífonos » → «Mis audífonos»
fun limpiarNombreEq(nombre: String): String = nombre.trim().replace(Regex("\\s+"), " ")

fun claveNombreEq(nombre: String): String = limpiarNombreEq(nombre).lowercase(Locale.ROOT)

fun erroresNombreEq(nombre: String): List<ErrorEq> {
    val n = limpiarNombreEq(nombre)
    return when {
        n.isEmpty() -> listOf(ErrorEq("NOMBRE_VACIO", "El perfil necesita un nombre", campo = "nombre"))
        n.length > NOMBRE_EQ_MAX -> listOf(ErrorEq("NOMBRE_LARGO", "Máximo $NOMBRE_EQ_MAX caracteres", campo = "nombre"))
        else -> emptyList()
    }
}

// «Rock» → «Rock (copia)», «Rock (copia 2)»… (el primero libre)
fun nombreDeCopia(original: String, ocupado: (String) -> Boolean): String {
    val base = limpiarNombreEq(original).replace(Regex(" \\(copia( \\d+)?\\)$"), "")
    var n = 1
    while (true) {
        val sufijo = if (n == 1) " (copia)" else " (copia $n)"
        val candidato = base.take(NOMBRE_EQ_MAX - sufijo.length) + sufijo
        if (!ocupado(candidato)) return candidato
        n++
    }
}

// Perfiles con nombre: listar, crear, duplicar, renombrar, guardar, borrar
class PerfilesEq(private val base: BaseSql, private val reloj: () -> Long = System::currentTimeMillis) {
    init {
        EsquemaEq.crear(base)
    }

    private fun fila(r: List<Any?>): PerfilGuardado? {
        val perfil = PerfilEq.desdeJson(r[2] as String).valor ?: return null
        return PerfilGuardado((r[0] as Number).toLong(), r[1] as String, perfil, (r[3] as Number).toLong(), (r[4] as Number).toLong())
    }

    // Por nombre (sin distinguir mayúsculas). Un perfil guardado que ya no se pudiera leer se omite.
    fun listar(): List<PerfilGuardado> =
        base.consultar("SELECT id, nombre, perfil, creado, modificado FROM perfiles_eq ORDER BY nombre_clave").mapNotNull(::fila)

    fun obtener(id: Long): PerfilGuardado? =
        base.consultar("SELECT id, nombre, perfil, creado, modificado FROM perfiles_eq WHERE id = ?", id).firstOrNull()?.let(::fila)

    fun nombreOcupado(nombre: String, salvo: Long? = null): Boolean =
        base.consultar("SELECT id FROM perfiles_eq WHERE nombre_clave = ?", claveNombreEq(nombre))
            .any { (it[0] as Number).toLong() != salvo }

    private fun erroresAlGuardar(nombre: String, perfil: PerfilEq?, salvo: Long?): List<ErrorEq> {
        val e = erroresNombreEq(nombre).toMutableList()
        if (e.isEmpty() && nombreOcupado(nombre, salvo)) e += ErrorEq("NOMBRE_REPETIDO", "Ya hay un perfil «${limpiarNombreEq(nombre)}»", campo = "nombre")
        if (perfil != null) e += validarPerfilEq(perfil)
        return e
    }

    fun crear(nombre: String, perfil: PerfilEq): ResultadoEq<PerfilGuardado> = base.transaccion {
        erroresAlGuardar(nombre, perfil, null).takeIf { it.isNotEmpty() }?.let { return@transaccion ResultadoEq(null, it) }
        val ahora = reloj()
        val limpio = limpiarNombreEq(nombre)
        base.ejecutar(
            "INSERT INTO perfiles_eq (nombre, nombre_clave, perfil, creado, modificado) VALUES (?, ?, ?, ?, ?)",
            limpio, claveNombreEq(limpio), perfil.aJson(), ahora, ahora
        )
        val id = (base.consultar("SELECT last_insert_rowid()")[0][0] as Number).toLong()
        ResultadoEq.ok(PerfilGuardado(id, limpio, perfil, ahora, ahora))
    }

    // Cambia el contenido (el nombre no)
    fun guardar(id: Long, perfil: PerfilEq): ResultadoEq<PerfilGuardado> = base.transaccion {
        val actual = obtener(id) ?: return@transaccion ResultadoEq.error(ErrorEq("PERFIL_INEXISTENTE", "No hay perfil $id"))
        validarPerfilEq(perfil).takeIf { it.isNotEmpty() }?.let { return@transaccion ResultadoEq(null, it) }
        val ahora = reloj()
        base.ejecutar("UPDATE perfiles_eq SET perfil = ?, modificado = ? WHERE id = ?", perfil.aJson(), ahora, id)
        ResultadoEq.ok(actual.copy(perfil = perfil, modificado = ahora))
    }

    fun renombrar(id: Long, nombre: String): ResultadoEq<PerfilGuardado> = base.transaccion {
        val actual = obtener(id) ?: return@transaccion ResultadoEq.error(ErrorEq("PERFIL_INEXISTENTE", "No hay perfil $id"))
        erroresAlGuardar(nombre, null, salvo = id).takeIf { it.isNotEmpty() }?.let { return@transaccion ResultadoEq(null, it) }
        val ahora = reloj()
        val limpio = limpiarNombreEq(nombre)
        base.ejecutar("UPDATE perfiles_eq SET nombre = ?, nombre_clave = ?, modificado = ? WHERE id = ?", limpio, claveNombreEq(limpio), ahora, id)
        ResultadoEq.ok(actual.copy(nombre = limpio, modificado = ahora))
    }

    // Copia con «(copia)» o con el nombre pedido
    fun duplicar(id: Long, nombre: String? = null): ResultadoEq<PerfilGuardado> = base.transaccion {
        val actual = obtener(id) ?: return@transaccion ResultadoEq.error(ErrorEq("PERFIL_INEXISTENTE", "No hay perfil $id"))
        crear(nombre ?: nombreDeCopia(actual.nombre) { nombreOcupado(it) }, actual.perfil)
    }

    // true si existía. Quien lo usaba como global, de playlist o de canción deja de tenerlo (#2):
    // vuelve a lo siguiente de la precedencia
    fun borrar(id: Long): Boolean = base.transaccion {
        val existia = obtener(id) != null
        base.ejecutar("DELETE FROM perfiles_eq WHERE id = ?", id)
        for (tabla in listOf("eq_global", "eq_playlist", "eq_cancion", "eq_album")) base.ejecutar("DELETE FROM $tabla WHERE perfil_id = ?", id)
        existia
    }
}

// ---------- SQLite de Android ----------

class BaseSqlAndroid(private val db: SQLiteDatabase) : BaseSql {
    override fun ejecutar(sql: String, vararg args: Any?) = db.execSQL(sql, args)

    override fun consultar(sql: String, vararg args: Any?): List<List<Any?>> =
        db.rawQuery(sql, args.map { it?.toString() }.toTypedArray()).use { c ->
            val filas = mutableListOf<List<Any?>>()
            while (c.moveToNext()) filas += (0 until c.columnCount).map { i -> valor(c, i) }
            filas
        }

    private fun valor(c: Cursor, i: Int): Any? = when (c.getType(i)) {
        Cursor.FIELD_TYPE_NULL -> null
        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
        Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
        else -> c.getString(i)
    }

    override fun <T> transaccion(bloque: () -> T): T {
        db.beginTransaction()
        try {
            return bloque().also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
    }
}

// La base de la app (una por proceso)
object AlmacenEq {
    private class Ayudante(context: Context) : SQLiteOpenHelper(context, "nepantla_eq.db", null, EsquemaEq.VERSION) {
        override fun onCreate(db: SQLiteDatabase) = EsquemaEq.crear(BaseSqlAndroid(db))
        override fun onUpgrade(db: SQLiteDatabase, anterior: Int, nueva: Int) = EsquemaEq.migrar(BaseSqlAndroid(db), anterior)
    }

    @Volatile private var base: BaseSql? = null
    @Volatile private var perfilesEq: PerfilesEq? = null
    @Volatile private var asignacionesEq: AsignacionesEqSql? = null

    private fun base(context: Context): BaseSql = base ?: synchronized(this) {
        base ?: BaseSqlAndroid(Ayudante(context.applicationContext).writableDatabase).also { base = it }
    }

    // Fuera del hilo principal (abre la base la primera vez)
    fun perfiles(context: Context): PerfilesEq = perfilesEq ?: synchronized(this) {
        perfilesEq ?: PerfilesEq(base(context)).also { perfilesEq = it }
    }

    // 0.16.0 #2: EQ global, de playlist y de canción
    fun asignaciones(context: Context): AsignacionesEqSql = asignacionesEq ?: synchronized(this) {
        asignacionesEq ?: AsignacionesEqSql(base(context)).also { asignacionesEq = it }
    }

    // El perfil que suena en este contexto (o null: sin ecualizador) y de dónde sale
    fun efectivo(context: Context, contexto: ContextoEq): Pair<EqEfectivo, PerfilGuardado?> {
        val e = asignaciones(context).efectivo(contexto)
        return e to e.perfilId?.let { perfiles(context).obtener(it) }
    }
}
