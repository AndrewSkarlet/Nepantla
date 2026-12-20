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
// canción (#2); 3 = asignación por álbum (#2c); 4 = migraciones hechas (#4D). Todo es «IF NOT
// EXISTS»: subir de versión solo agrega lo que falta y no toca lo guardado.
object EsquemaEq {
    const val VERSION = 4

    // De una versión anterior a la actual (SQLiteOpenHelper.onUpgrade). 1 → 2, 2 → 3 y 3 → 4 solo agregan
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
        // 0.16.0 #4D: migraciones de datos ya hechas (para no repetirlas en cada arranque)
        base.ejecutar("CREATE TABLE IF NOT EXISTS eq_migraciones (clave TEXT PRIMARY KEY, hecha INTEGER NOT NULL)")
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

// Perfiles con nombre: listar, crear, duplicar, renombrar, guardar, borrar. `alCambiar` (#4D): se
// llama después de cada cambio (AlmacenEq sube su generación y el reproductor recalcula)
class PerfilesEq(
    private val base: BaseSql,
    private val alCambiar: () -> Unit = {},
    private val reloj: () -> Long = System::currentTimeMillis
) {
    init {
        EsquemaEq.crear(base)
    }

    // Una transacción que cambia algo: avisa al terminar (ya confirmada si es la más externa)
    private fun <T> cambio(bloque: () -> T): T = base.transaccion(bloque).also { alCambiar() }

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

    fun crear(nombre: String, perfil: PerfilEq): ResultadoEq<PerfilGuardado> = cambio {
        erroresAlGuardar(nombre, perfil, null).takeIf { it.isNotEmpty() }?.let { return@cambio ResultadoEq(null, it) }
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
    fun guardar(id: Long, perfil: PerfilEq): ResultadoEq<PerfilGuardado> = cambio {
        val actual = obtener(id) ?: return@cambio ResultadoEq.error(ErrorEq("PERFIL_INEXISTENTE", "No hay perfil $id"))
        validarPerfilEq(perfil).takeIf { it.isNotEmpty() }?.let { return@cambio ResultadoEq(null, it) }
        val ahora = reloj()
        base.ejecutar("UPDATE perfiles_eq SET perfil = ?, modificado = ? WHERE id = ?", perfil.aJson(), ahora, id)
        ResultadoEq.ok(actual.copy(perfil = perfil, modificado = ahora))
    }

    fun renombrar(id: Long, nombre: String): ResultadoEq<PerfilGuardado> = cambio {
        val actual = obtener(id) ?: return@cambio ResultadoEq.error(ErrorEq("PERFIL_INEXISTENTE", "No hay perfil $id"))
        erroresAlGuardar(nombre, null, salvo = id).takeIf { it.isNotEmpty() }?.let { return@cambio ResultadoEq(null, it) }
        val ahora = reloj()
        val limpio = limpiarNombreEq(nombre)
        base.ejecutar("UPDATE perfiles_eq SET nombre = ?, nombre_clave = ?, modificado = ? WHERE id = ?", limpio, claveNombreEq(limpio), ahora, id)
        ResultadoEq.ok(actual.copy(nombre = limpio, modificado = ahora))
    }

    // Copia con «(copia)» o con el nombre pedido
    fun duplicar(id: Long, nombre: String? = null): ResultadoEq<PerfilGuardado> = cambio {
        val actual = obtener(id) ?: return@cambio ResultadoEq.error(ErrorEq("PERFIL_INEXISTENTE", "No hay perfil $id"))
        crear(nombre ?: nombreDeCopia(actual.nombre) { nombreOcupado(it) }, actual.perfil)
    }

    // true si existía. Quien lo usaba como global, de playlist o de canción deja de tenerlo (#2):
    // vuelve a lo siguiente de la precedencia
    fun borrar(id: Long): Boolean = cambio {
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

    // 0.16.0 #4D: sube con cada cambio de perfiles o asignaciones (invalida las cachés) y avisa a
    // los oyentes (el reproductor recalcula la actual y la siguiente). Los oyentes corren en el
    // hilo que hizo el cambio: deben ser rápidos (pasar el trabajo a su hilo).
    private val generacion = java.util.concurrent.atomic.AtomicLong(0)
    private val oyentes = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    fun generacion(): Long = generacion.get()

    fun alCambiar(oyente: () -> Unit) { oyentes += oyente }
    fun quitarOyente(oyente: () -> Unit) { oyentes -= oyente }

    private fun cambio() {
        generacion.incrementAndGet()
        oyentes.forEach { runCatching { it() } }
    }

    // Abre la base la primera vez y hace la migración del EQ global temporal (una sola vez en la
    // vida de la base: queda marcada). Va antes que cualquier lectura: la primera canción ya
    // suena con el «Global» migrado.
    private fun base(context: Context): BaseSql = base ?: synchronized(this) {
        base ?: BaseSqlAndroid(Ayudante(context.applicationContext).writableDatabase).also { b ->
            val texto = runCatching { AjustesAudio.ecualizadorGuardado(context) }.getOrDefault("")
            runCatching { migrarGlobalTemporal(b, PerfilesEq(b), AsignacionesEqSql(b), texto) }
                .onSuccess { if (it != ResultadoMigracionEq.YA_HECHA) android.util.Log.i("NepantlaEq", "Migración del EQ global temporal: $it") }
                .onFailure { android.util.Log.w("NepantlaEq", "No se pudo migrar el EQ global temporal", it) }
            base = b
        }
    }

    // Fuera del hilo principal (abre la base la primera vez)
    fun perfiles(context: Context): PerfilesEq = perfilesEq ?: synchronized(this) {
        perfilesEq ?: PerfilesEq(base(context), alCambiar = ::cambio).also { perfilesEq = it }
    }

    // 0.16.0 #2: EQ global, de playlist y de canción
    fun asignaciones(context: Context): AsignacionesEqSql = asignacionesEq ?: synchronized(this) {
        asignacionesEq ?: AsignacionesEqSql(base(context), alCambiar = ::cambio).also { asignacionesEq = it }
    }

    // El perfil que suena en este contexto (o null: sin ecualizador) y de dónde sale
    fun efectivo(context: Context, contexto: ContextoEq): Pair<EqEfectivo, PerfilGuardado?> {
        val e = asignaciones(context).efectivo(contexto)
        return e to e.perfilId?.let { perfiles(context).obtener(it) }
    }

    // 0.16.0 #4D: lo que suena en una canción (el reproductor lo pide en su hilo del motor)
    fun eqDePista(context: Context, contexto: ContextoEq): EqDePista {
        val (e, guardado) = efectivo(context, contexto)
        return EqDePista.de(e, guardado)
    }

    // ----- La pantalla temporal del EQ edita el perfil global (#4D) -----
    // Los deslizadores mandan muchos cambios seguidos: se guarda solo el último, en un hilo propio
    private val hilo = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "nepantla-eq").apply { priority = Thread.MIN_PRIORITY } }
    private val globalPendiente = java.util.concurrent.atomic.AtomicReference<String?>(null)

    fun guardarGlobalTemporal(context: Context, texto: String) {
        val app = context.applicationContext
        if (globalPendiente.getAndSet(texto) != null) return // ya hay una escritura en camino: tomará este
        runCatching {
            hilo.execute {
                val t = globalPendiente.getAndSet(null) ?: return@execute
                runCatching { guardarComoGlobal(base(app), perfiles(app), asignaciones(app), t) }
                    .onFailure { android.util.Log.w("NepantlaEq", "No se pudo guardar el EQ global", it) }
            }
        }
    }

    // Trabajo de la interfaz temporal (fila de Ajustes) fuera del hilo principal
    fun enSegundoPlano(tarea: () -> Unit) { runCatching { hilo.execute { runCatching(tarea) } } }
}
