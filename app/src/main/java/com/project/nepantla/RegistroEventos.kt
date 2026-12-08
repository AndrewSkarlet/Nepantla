package com.project.nepantla

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------- Registro de eventos (diagnóstico) ----------
//
// Se activa en Ajustes > "Registrar eventos". Mientras está activo anota en un
// archivo, al instante (sin búfer, para que sobreviva a un cierre):
//  - navegación (pestaña, sección, sub-vista, búsqueda, reproductor abierto/cerrado)
//  - gestos sobre la pantalla (dirección y distancia de cada arrastre)
//  - ciclo de vida, avisos de memoria del sistema y memoria usada cada 15 s
//  - cada lectura de etiquetas (archivo, duración, resultado)
//  - hilo principal trabado más de 3 s (con la pila exacta de lo que hacía)
//  - errores de Kotlin
// Siempre (activo o no) se revisa al abrir por qué Android cerró la app la vez
// anterior (ANR, cierre nativo, falta de memoria…) con su traza, si la hay.
object RegistroEventos {
    private const val ARCHIVO = "registro_eventos.txt"
    private const val MAX_BYTES = 1_500_000L
    private const val PREFS = "registro_eventos"

    var activo by mutableStateOf(false)
        private set

    private var archivo: File? = null
    private var prefs: android.content.SharedPreferences? = null
    private val candado = Any()
    private val formato = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    @Volatile private var vigilante: Thread? = null

    fun iniciar(context: Context) {
        if (archivo != null) return
        val app = context.applicationContext
        archivo = File(app.filesDir, ARCHIVO)
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        activo = prefs?.getBoolean("activo", false) == true
        revisarSalidasAnteriores(app)
        if (activo) {
            anotar("APP", "Abierta · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} · Interfaz ${BuildConfig.VERSION_INTERFAZ}")
            arrancarVigilante()
        }
    }

    fun cambiarActivo(valor: Boolean) {
        activo = valor
        prefs?.edit()?.putBoolean("activo", valor)?.apply()
        if (valor) {
            anotar("APP", "Registro activado")
            arrancarVigilante()
        }
    }

    // Anota una línea. Escritura directa al archivo (cierres nativos no la pierden)
    fun anotar(tipo: String, texto: String) {
        if (!activo) return
        val f = archivo ?: return
        val linea = "${synchronized(formato) { formato.format(Date()) }} [${Thread.currentThread().name.take(18)}] $tipo · $texto\n"
        synchronized(candado) {
            try {
                if (f.length() > MAX_BYTES) {
                    // Conserva la segunda mitad
                    val texto = f.readText()
                    f.writeText("…(recortado)\n" + texto.substring(texto.length / 2))
                }
                f.appendText(linea)
            } catch (_: Exception) {
            }
        }
    }

    fun leer(context: Context): String =
        File(context.applicationContext.filesDir, ARCHIVO).takeIf { it.exists() }?.readText().orEmpty()

    fun borrar(context: Context) {
        synchronized(candado) { File(context.applicationContext.filesDir, ARCHIVO).delete() }
        anotar("APP", "Registro borrado")
    }

    fun memoria(): String {
        val rt = Runtime.getRuntime()
        val javaUsada = (rt.totalMemory() - rt.freeMemory()) / 1_048_576
        val javaMax = rt.maxMemory() / 1_048_576
        val nativa = Debug.getNativeHeapAllocatedSize() / 1_048_576
        return "java ${javaUsada}/${javaMax} MB · nativa $nativa MB"
    }

    // ----- Hilo principal trabado (ANR propio) y memoria periódica -----
    private fun arrancarVigilante() {
        if (vigilante?.isAlive == true) return
        val principal = Handler(Looper.getMainLooper())
        vigilante = Thread({
            var ultimaMemoria = 0L
            while (activo) {
                val respondio = java.util.concurrent.atomic.AtomicBoolean(false)
                val inicio = SystemClock.elapsedRealtime()
                principal.post { respondio.set(true) }
                var avisado = false
                while (!respondio.get() && activo) {
                    Thread.sleep(250)
                    val espera = SystemClock.elapsedRealtime() - inicio
                    if (!avisado && espera > 3_000) {
                        avisado = true
                        val pila = Looper.getMainLooper().thread.stackTrace.take(40).joinToString("\n    ") { it.toString() }
                        anotar("TRABADO", "El hilo principal no responde hace ${espera} ms · ${memoria()}\n    $pila")
                    }
                }
                if (avisado) anotar("TRABADO", "El hilo principal respondió tras ${SystemClock.elapsedRealtime() - inicio} ms")
                if (SystemClock.elapsedRealtime() - ultimaMemoria > 15_000) {
                    ultimaMemoria = SystemClock.elapsedRealtime()
                    anotar("MEMORIA", memoria())
                }
                Thread.sleep(1_000)
            }
        }, "nepantla-vigia").apply { isDaemon = true; start() }
    }

    // ----- Por qué se cerró la app la vez anterior (Android 11+) -----
    private fun revisarSalidasAnteriores(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        try {
            val am = context.getSystemService(ActivityManager::class.java) ?: return
            val ultima = prefs?.getLong("ultima_salida", 0L) ?: 0L
            val salidas = am.getHistoricalProcessExitReasons(context.packageName, 0, 8)
                .filter { it.timestamp > ultima }
                .sortedBy { it.timestamp }
            if (salidas.isEmpty()) return
            prefs?.edit()?.putLong("ultima_salida", salidas.maxOf { it.timestamp })?.apply()
            val fecha = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            for (s in salidas) {
                val grave = s.reason in setOf(
                    ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_CRASH,
                    ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_LOW_MEMORY,
                    ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE, ApplicationExitInfo.REASON_INITIALIZATION_FAILURE
                )
                val resumen = "Cierre anterior ${fecha.format(Date(s.timestamp))}: ${motivo(s.reason)}" +
                    (s.description?.let { " · $it" } ?: "") +
                    " · proceso ${s.processName} · memoria PSS ${s.pss / 1024} MB, RSS ${s.rss / 1024} MB"
                // La traza (ANR: pilas de todos los hilos; nativo: tombstone) si Android la guardó
                val traza = if (grave && (s.reason == ApplicationExitInfo.REASON_ANR || s.reason == ApplicationExitInfo.REASON_CRASH_NATIVE)) {
                    try {
                        s.traceInputStream?.use { flujo ->
                            val bytes = flujo.readBytes()
                            if (s.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) textoLegible(bytes) else String(bytes).take(60_000)
                        }
                    } catch (_: Exception) { null }
                } else null
                val completo = resumen + (traza?.let { "\n--- traza ---\n$it" } ?: "")
                // Se anota aunque el registro esté apagado: es la pista más valiosa
                val antes = activo
                activo = true
                anotar("CIERRE", completo)
                activo = antes
                if (grave) RegistroErrores.anotar(context, completo)
            }
        } catch (_: Exception) {
        }
    }

    // El tombstone nativo viene en protobuf: se rescatan las cadenas legibles (nombres
    // de funciones, librerías, señal) para poder leerlo sin herramientas
    private fun textoLegible(bytes: ByteArray): String {
        val sb = StringBuilder()
        val actual = StringBuilder()
        for (b in bytes) {
            val c = b.toInt() and 0xFF
            if (c in 0x20..0x7E) actual.append(c.toChar()) else {
                if (actual.length >= 6) sb.append(actual).append('\n')
                actual.setLength(0)
            }
            if (sb.length > 60_000) break
        }
        return sb.toString()
    }

    private fun motivo(r: Int): String = when (r) {
        ApplicationExitInfo.REASON_ANR -> "ANR (la app no respondía)"
        ApplicationExitInfo.REASON_CRASH -> "error de Kotlin/Java"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "cierre nativo (motor / librería C/Rust)"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "sin memoria (el sistema la cerró)"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "uso excesivo de recursos"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "falló al iniciar"
        ApplicationExitInfo.REASON_EXIT_SELF -> "se cerró sola (normal)"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "cerrada por el usuario"
        ApplicationExitInfo.REASON_USER_STOPPED -> "detenida por el usuario"
        ApplicationExitInfo.REASON_SIGNALED -> "señal del sistema"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "cambio de permisos"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "murió una dependencia"
        ApplicationExitInfo.REASON_OTHER -> "otro motivo del sistema"
        else -> "motivo $r"
    }
}

// Anota cada gesto sobre la app (sin consumirlo: no cambia nada de cómo responde):
// dónde empezó, hacia dónde fue y cuánto duró. Solo con el registro activo.
fun Modifier.registrarGestos(): Modifier =
    if (!RegistroEventos.activo) this else pointerInput(Unit) {
        awaitEachGesture {
            val abajo = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val inicio = abajo.position
            val t0 = abajo.uptimeMillis
            var ultimo = inicio
            var t1 = t0
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                val c = e.changes.firstOrNull { it.id == abajo.id } ?: break
                ultimo = c.position
                t1 = c.uptimeMillis
                if (!c.pressed) break
            }
            val dx = ultimo.x - inicio.x
            val dy = ultimo.y - inicio.y
            val tipo = when {
                kotlin.math.abs(dx) < 24 && kotlin.math.abs(dy) < 24 -> "toque"
                kotlin.math.abs(dx) > kotlin.math.abs(dy) -> if (dx > 0) "arrastre →" else "arrastre ←"
                else -> if (dy > 0) "arrastre ↓" else "arrastre ↑"
            }
            RegistroEventos.anotar("GESTO", "$tipo en (${inicio.x.toInt()}, ${inicio.y.toInt()}) · dx ${dx.toInt()} dy ${dy.toInt()} · ${t1 - t0} ms")
        }
    }
