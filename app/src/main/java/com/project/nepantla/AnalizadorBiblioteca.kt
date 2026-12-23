package com.project.nepantla

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

// ---------- Análisis de la biblioteca en segundo plano (0.28.0) ----------
//
// Va canción por canción: Core la decodifica entera y la mide, y se guarda. Lo que falta lo dice la base, así que
// pausar, cerrar la app o apagar el teléfono solo repite la canción que estaba a medias.
//
// Quién lo corre (ver ServicioAnalisis.kt):
//  · Con «solo mientras carga», un trabajo de Android que empieza solo al conectar el cargador; y si ya está
//    conectado al pedirlo, el servicio, que lo hace antes.
//  · Sin esa opción, el servicio con su notificación.
//
// Mientras suena música, Core se espera cuando la reproducción lo necesita (Sesion::necesita_la_cpu).

// De uno en uno: el de ReplayGain (Sonoridad) y el de la biblioteca decodifican canciones enteras
val turnoDeAnalisis = Semaphore(1, true)

data class AvanceAnalisis(
    val corriendo: Boolean, val hechas: Int, val total: Int, val danadas: Int,
    val msPorCancion: Long? = null // De las hechas en esta tanda
) {
    val faltan: Int get() = total - hechas
}

// «1240 de 3461 · 3 dañadas · faltan unas 4 h»
fun textoAvance(a: AvanceAnalisis): String = buildString {
    append("${a.hechas} de ${a.total}")
    if (a.danadas > 0) append(if (a.danadas == 1) " · 1 dañada" else " · ${a.danadas} dañadas")
    if (a.faltan > 0) a.msPorCancion?.let { ms ->
        val min = (ms * a.faltan + 59_999) / 60_000
        append(if (min < 90) " · faltan unos $min min" else " · faltan unas ${(min + 30) / 60} h")
    }
}

sealed interface EstadoInforme {
    data class Haciendo(val ids: List<Long>, val faltan: Int) : EstadoInforme
    data object Listo : EstadoInforme
}

object AnalizadorBiblioteca {
    private const val TAG = "NepantlaAnalisis"
    private const val PREFS = "nepantla_analisis"
    private const val EN_CURSO = "analisis_en_curso"
    private const val INTENTOS = 3
    private const val CADA_CUANTAS = 50 // Una línea en logcat con el ritmo

    var avance by mutableStateOf<AvanceAnalisis?>(null)
        private set

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // Pedido y sin pausar. Al terminar se queda así: la música nueva se analiza cuando llegue
    fun activo(c: Context): Boolean = prefs(c).getBoolean("activo", false)
    fun soloCargando(c: Context): Boolean = prefs(c).getBoolean("solo_cargando", true)

    fun iniciar(c: Context) {
        prefs(c).edit().putBoolean("activo", true).apply()
        arrancar(c)
    }

    fun pausar(c: Context) {
        prefs(c).edit().putBoolean("activo", false).apply()
        if (informe is EstadoInforme.Haciendo) informe = null
        TrabajoAnalisis.quitar(c)
        ServicioAnalisis.detener(c)
        MotorNepantla.cancelarAnalisisBiblioteca()
    }

    fun fijarSoloCargando(c: Context, solo: Boolean) {
        prefs(c).edit().putBoolean("solo_cargando", solo).apply()
        if (activo(c)) arrancar(c)
    }

    // Lo que toca ahora mismo: ¿la biblioteca entera, o solo lo del informe?
    fun tocaTodo(c: Context): Boolean = activo(c) && (!soloCargando(c) || cargando(c))

    // Con la app a la vista: es la única forma de que Android deje empezar el servicio
    private fun arrancar(c: Context) {
        val solo = soloCargando(c)
        if (solo) TrabajoAnalisis.programar(c) else TrabajoAnalisis.quitar(c)
        if (tocaTodo(c)) ServicioAnalisis.empezar(c) else if (informe !is EstadoInforme.Haciendo) ServicioAnalisis.detener(c)
    }

    // ---------- Volver a analizar ----------

    // Toda la biblioteca, desde el principio. Después hay que llamar a `iniciar`
    suspend fun olvidarLoHecho(c: Context) = withContext(Dispatchers.IO) {
        BibliotecaCompartida.fuente(c).tablas.repetirAnalisis()
        fallidas.clear()
        ponerAvance(c, corriendo = corriendo.isLocked, ms = null)
    }

    // Una sola, ahora mismo (cargando o no). Si se está analizando otra, espera a que acabe. false = no se pudo leer
    suspend fun repetirUna(context: Context, id: Long): Boolean = withContext(Dispatchers.IO) {
        val c = context.applicationContext
        val tablas = BibliotecaCompartida.fuente(c).tablas
        val f = tablas.archivo(id) ?: return@withContext false
        if (!MotorNepantla.disponible) return@withContext false
        val j = conTurno { MotorNepantla.analizarArchivo(c, uriDeArchivo(f)) }
        if (j == null || j.optJSONObject("error") != null || !tablas.guardarAnalisis(f, filasDeInforme(j), System.currentTimeMillis())) return@withContext false
        Sonoridad.registrar(c, f, j)
        fallidas -= id
        if (!corriendo.isLocked) ponerAvance(c, corriendo = false, ms = avance?.msPorCancion)
        true
    }

    // ---------- El informe de 30 canciones ----------

    var informe by mutableStateOf<EstadoInforme?>(null)
        private set

    // Analiza primero esas canciones, cargando o no (son unos minutos), y deja el informe listo para compartir
    fun pedirInforme(c: Context) {
        val canciones = BibliotecaCompartida.de(c).estado.value.datos.unicas
        BibliotecaCompartida.fuente(c).enSegundoPlano {
            val ids = elegirParaInforme(canciones, Historial.veces(c)).map { it.id }
            val porAnalizar = BibliotecaCompartida.fuente(c).tablas.porAnalizar().mapTo(HashSet()) { it.id }
            idsDelInforme = ids
            informe = EstadoInforme.Haciendo(ids, ids.count { it in porAnalizar })
            if (!revisarInforme(porAnalizar)) android.os.Handler(c.mainLooper).post { ServicioAnalisis.empezar(c) }
        }
    }

    // Se escribe otra vez antes de compartirlo: puede haber correcciones nuevas
    fun compartirInforme(c: Context) {
        val ids = idsDelInforme.ifEmpty { return }
        BibliotecaCompartida.fuente(c).enSegundoPlano {
            val archivos = escribirInformeMusical(c, ids)
            android.os.Handler(c.mainLooper).post { ContextoInforme.compartirArchivos(c, archivos, "BPM y tonalidad", "Compartir el informe") }
        }
    }
    @Volatile private var idsDelInforme: List<Long> = emptyList()

    // true = ya no queda nada de él por analizar (y queda listo para compartir)
    private fun revisarInforme(porAnalizar: Set<Long>): Boolean {
        val pedido = informe as? EstadoInforme.Haciendo ?: return true
        val faltan = pedido.ids.count { it in porAnalizar }
        informe = if (faltan > 0) pedido.copy(faltan = faltan) else EstadoInforme.Listo
        return faltan == 0
    }

    // Al abrir la app: si estaba pedido y falta algo, sigue
    fun alAbrir(c: Context) = BibliotecaCompartida.fuente(c).enSegundoPlano {
        // Ya va (el servicio o el trabajo de Android): no se toca
        if (corriendo.isLocked) return@enSegundoPlano
        ponerAvance(c, corriendo = false, ms = null)
        if (activo(c) && (avance?.faltan ?: 0) > 0) android.os.Handler(c.mainLooper).post { runCatching { arrancar(c) } }
    }

    // Con el cable puesto. `BatteryManager.isCharging` no sirve: Android puede tardar 15 minutos en darla por buena
    fun cargando(c: Context): Boolean = enchufado(
        c.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
    )

    // Corriente, USB, inalámbrico o base: cada uno es un número; 0 = con batería
    fun enchufado(extra: Int?): Boolean = (extra ?: 0) != 0

    // ---------- El trabajo ----------

    // No puede haber dos a la vez (el trabajo de Android y el servicio)
    private val corriendo = ReentrantLock()
    // No se pudieron leer: no se insiste hasta que se vuelva a abrir la app
    private val fallidas = java.util.Collections.synchronizedSet(HashSet<Long>())

    // Analiza hasta terminar o hasta que `seguir` diga que no: primero lo del informe, si se pidió, y luego el
    // resto mientras `todo` diga que sí. Bloquea: en un hilo propio. true = no queda nada que hacer
    fun correr(context: Context, todo: () -> Boolean = { true }, alAvanzar: () -> Unit = {}, seguir: () -> Boolean): Boolean {
        val c = context.applicationContext
        // La tanda anterior puede tardar unos segundos en soltarse después de pararla
        if (!MotorNepantla.disponible || !corriendo.tryLock(30, TimeUnit.SECONDS)) return false
        try {
            val tablas = BibliotecaCompartida.fuente(c).tablas
            val cola = tablas.porAnalizar().filter { it.id !in fallidas }.associateByTo(LinkedHashMap()) { it.id }
            ponerAvance(c, corriendo = true, ms = null); alAvanzar()
            Log.i(TAG, "Empieza: faltan ${cola.size} canciones")
            val t0 = System.nanoTime()
            var hechas = 0
            while (true) {
                revisarInforme(cola.keys)
                val delInforme = (informe as? EstadoInforme.Haciendo)?.ids?.firstNotNullOfOrNull { cola[it] }
                val f = delInforme ?: (if (todo()) cola.values.firstOrNull() else null) ?: break
                var r: Resultado
                // Cancelar es para todos: si no iba para esta tanda, la canción se repite
                do {
                    if (!esperarTemperatura(c, seguir) || !seguir()) return false
                    r = analizar(c, tablas, f)
                } while (r == Resultado.CANCELADO)
                when (r) {
                    Resultado.CANCELADO -> {}
                    Resultado.FALLO -> fallidas += f.id
                    Resultado.HECHO -> hechas++
                }
                cola.remove(f.id)
                val ms = if (hechas == 0) null else (System.nanoTime() - t0) / 1_000_000 / hechas
                ponerAvance(c, corriendo = true, ms = ms); alAvanzar()
                if (hechas > 0 && hechas % CADA_CUANTAS == 0) Log.i(TAG, "$hechas canciones, $ms ms cada una · ${avance?.let(::textoAvance)}")
            }
            Log.i(TAG, "Terminado: $hechas canciones en ${(System.nanoTime() - t0) / 1_000_000_000} s")
            return true
        } finally {
            ponerAvance(c, corriendo = false, ms = avance?.msPorCancion)
            corriendo.unlock()
        }
    }

    private enum class Resultado { HECHO, FALLO, CANCELADO }

    private fun <T> conTurno(tarea: () -> T): T {
        turnoDeAnalisis.acquire()
        return try { tarea() } finally { turnoDeAnalisis.release() }
    }

    private fun analizar(c: Context, tablas: TablasBiblioteca, f: FilaArchivo): Resultado {
        // Si con esta canción la app se cerró ya varias veces, se deja: si no, no pasaría nunca de ahí
        val intentos = intentosDe(tablas.estado(EN_CURSO), f.id) + 1
        if (intentos > INTENTOS) {
            tablas.guardarAnalisis(f, filasSinAnalizar(), System.currentTimeMillis())
            tablas.ponerEstado(mapOf(EN_CURSO to null))
            Log.w(TAG, "«${f.nombre}» se deja: la app se cerró $INTENTOS veces con ella")
            return Resultado.HECHO
        }
        tablas.ponerEstado(mapOf(EN_CURSO to "${f.id};$intentos"))
        val j = conTurno { MotorNepantla.analizarArchivo(c, uriDeArchivo(f)) }
        tablas.ponerEstado(mapOf(EN_CURSO to null))
        val error = j?.optJSONObject("error")
        return when {
            j == null -> Resultado.FALLO
            error?.optString("codigo") == "ANALISIS_CANCELADO" -> Resultado.CANCELADO
            error != null -> { Log.i(TAG, "«${f.nombre}» no se pudo leer: $error"); Resultado.FALLO }
            else -> {
                if (tablas.guardarAnalisis(f, filasDeInforme(j), System.currentTimeMillis())) Sonoridad.registrar(c, f, j)
                Resultado.HECHO
            }
        }
    }

    // El último intento anotado, si es de esta canción
    fun intentosDe(enCurso: String?, id: Long): Int =
        enCurso?.split(';')?.takeIf { it.size == 2 && it[0] == id.toString() }?.get(1)?.toIntOrNull() ?: 0

    private fun ponerAvance(c: Context, corriendo: Boolean, ms: Long?) {
        val t = BibliotecaCompartida.fuente(c).tablas
        val total = t.cuantasMusica()
        avance = AvanceAnalisis(corriendo, total - t.cuantasPorAnalizar(), total, t.cuantasDanadas(), ms)
    }

    // Con el teléfono muy caliente se espera a que baje (Android 10 o posterior lo dice). false = hay que parar
    private fun esperarTemperatura(c: Context, seguir: () -> Boolean): Boolean {
        if (Build.VERSION.SDK_INT < 29) return true
        val energia = c.getSystemService(PowerManager::class.java) ?: return true
        var avisado = false
        while (energia.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) {
            if (!avisado) { avisado = true; Log.i(TAG, "Teléfono caliente: se espera") }
            repeat(30) { if (!seguir()) return false; Thread.sleep(1_000) }
        }
        return true
    }
}

fun uriDeArchivo(f: FilaArchivo): Uri = f.uri?.let(Uri::parse) ?: UrisCanciones.de(f.id)
