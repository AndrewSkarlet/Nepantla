package com.project.nepantla

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.Locale
import kotlinx.coroutines.asCoroutineDispatcher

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
        // Una por salida (claveSalida): audífonos, bocina, DAC…
        base.ejecutar("CREATE TABLE IF NOT EXISTS eq_dispositivo (dispositivo TEXT PRIMARY KEY, perfil_id INTEGER NOT NULL)")
        // 0.16.0 #4D: migraciones de datos ya hechas (para no repetirlas en cada arranque)
        base.ejecutar("CREATE TABLE IF NOT EXISTS eq_migraciones (clave TEXT PRIMARY KEY, hecha INTEGER NOT NULL)")
        // Interfaz 1.2.0 #19: lo movido sin guardar, y el perfil que se creó para cada lista o canción. La versión no sube a
        // propósito: crear() corre en cada arranque, y así una APK anterior todavía puede abrir esta base
        base.ejecutar(
            "CREATE TABLE IF NOT EXISTS eq_borrador (nivel TEXT NOT NULL, clave TEXT NOT NULL, perfil TEXT NOT NULL, nombre TEXT, " +
                "base_id INTEGER, suena INTEGER NOT NULL, PRIMARY KEY (nivel, clave))"
        )
        base.ejecutar("CREATE TABLE IF NOT EXISTS eq_propio (nivel TEXT NOT NULL, clave TEXT NOT NULL, perfil_id INTEGER NOT NULL, PRIMARY KEY (nivel, clave))")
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
        for (tabla in listOf("eq_global", "eq_playlist", "eq_cancion", "eq_album", "eq_dispositivo", "eq_propio")) base.ejecutar("DELETE FROM $tabla WHERE perfil_id = ?", id)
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

    // Cuántas veces cambió la base: mover un control (un borrador) no cuenta
    private val guardados = java.util.concurrent.atomic.AtomicLong(0)
    fun guardados(): Long = guardados.get()

    private fun cambio() {
        guardados.incrementAndGet()
        avisar()
    }

    private fun avisar() {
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
            runCatching { BorradoresEqSql(b).todos().forEach { (o, x) -> borradores.putIfAbsent(o, x) } }
                .onFailure { android.util.Log.w("NepantlaEq", "No se pudo leer lo que estaba sin guardar", it) }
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

    // Lo que suena en una canción (el reproductor lo pide en su hilo del motor)
    fun eqDePista(context: Context, contexto: ContextoEq): EqDePista = enPrueba?.let { deObjetivo(context, it) } ?: eqSinPrueba(context, contexto)

    // Lo que le toca a esa canción, sin contar lo que se está ajustando. `salida`: null = como si no hubiera EQ del dispositivo
    fun eqSinPrueba(context: Context, contexto: ContextoEq, salida: String? = salidaActual): EqDePista {
        val p = perfiles(context)
        val c = contexto.copy(dispositivo = salida)
        return eqConBorradores(c, asignaciones(context).asignaciones(c), ::borrador, p::obtener)
    }

    // Por dónde suena ahora (claveSalida); null si Android no lo dice
    @Volatile var salidaActual: String? = null
        private set

    // Lo dice DetectorSalida cada vez que se pregunta. Si cambió, la canción que suena y la siguiente se recalculan
    fun fijarSalida(clave: String?) {
        if (clave == salidaActual) return
        salidaActual = clave
        avisar()
    }

    private fun deObjetivo(context: Context, o: ObjetivoEq): EqDePista? = borrador(o)?.let { eqDeBorrador(o, it) }
        ?: edicion(context).asignado(o)?.let { EqDePista(o.nivel, it.id, it.nombre, it.perfil.aJson()) }

    // ----- Lo que se mueve en la pantalla del ecualizador (Interfaz 1.2.0 #19) -----
    private val borradores = java.util.concurrent.ConcurrentHashMap<ObjetivoEq, BorradorEq>()
    // Los que faltan de escribir: los deslizadores mandan muchos cambios seguidos y solo se guarda el último
    private val porEscribir = java.util.concurrent.ConcurrentHashMap.newKeySet<ObjetivoEq>()
    private val hilo = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "nepantla-eq").apply { priority = Thread.MIN_PRIORITY } }

    // Lo que se está ajustando ahora: se oye aunque la canción que suena no sea suya, o tenga otro EQ que mande más
    @Volatile private var enPrueba: ObjetivoEq? = null

    fun borrador(o: ObjetivoEq): BorradorEq? = borradores[o]
    fun conBorrador(): Set<ObjetivoEq> = borradores.keys.toSet()

    // null = ya no hay nada sin guardar
    fun ponerBorrador(context: Context, o: ObjetivoEq, b: BorradorEq?) {
        if (b == null) borradores.remove(o) else borradores[o] = b
        avisar()
        if (!porEscribir.add(o)) return
        val app = context.applicationContext
        enSegundoPlano {
            porEscribir.remove(o)
            val sql = BorradoresEqSql(base(app))
            borradores[o]?.let { sql.poner(o, it) } ?: sql.quitar(o)
        }
    }

    // null al salir de la pantalla: cada canción vuelve al EQ que le toca
    fun escuchar(o: ObjetivoEq?) {
        if (enPrueba == o) return
        enPrueba = o
        avisar()
    }

    // Todo lo que guarda va en el mismo hilo, detrás de los borradores que falten de escribir
    suspend fun <T> enHilo(tarea: () -> T): T = kotlinx.coroutines.withContext(despachador) { tarea() }
    private val despachador by lazy { hilo.asCoroutineDispatcher() }

    fun edicion(context: Context) = EdicionEq(base(context), perfiles(context), asignaciones(context))

    // Una lista cambió de nombre (o se borró: null): lo que tenía sin guardar la sigue
    fun moverBorrador(context: Context, viejo: ObjetivoEq, nuevo: ObjetivoEq?) {
        val b = borradores[viejo] ?: return
        ponerBorrador(context, viejo, null)
        nuevo?.let { ponerBorrador(context, it, b) }
    }

    // El archivo es el mismo y tiene otro id (viejo → nuevo): su EQ y lo que tenía sin guardar lo siguen
    suspend fun mudarCanciones(context: Context, ids: Map<Long, Long>) = enHilo {
        asignaciones(context).mudarCanciones(ids)
        val movidos = ids.entries.mapNotNull { (viejo, nuevo) -> borradores.remove(ObjetivoEq.cancion(viejo))?.let { ObjetivoEq.cancion(nuevo) to it } }
        if (movidos.isNotEmpty()) {
            borradores.putAll(movidos)
            // Lo último que se movió podía estar aún sin escribir
            BorradoresEqSql(base(context)).let { sql -> movidos.forEach { (o, b) -> sql.poner(o, b) } }
            avisar()
        }
    }

    // Para los respaldos .nep: la base entera, en el hilo que guarda. Tras restaurar, la app se vuelve a abrir
    internal suspend fun <T> respaldo(context: Context, tarea: (RespaldoEq) -> T): T = enHilo { tarea(RespaldoEq(base(context))) }

    suspend fun restablecerTodo(context: Context) = enHilo {
        borradores.clear()
        edicion(context).restablecerTodo()
        cambio()
    }

    // Fuera del hilo principal
    fun enSegundoPlano(tarea: () -> Unit) { runCatching { hilo.execute { runCatching(tarea) } } }
}
