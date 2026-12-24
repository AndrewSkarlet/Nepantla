package com.project.nepantla

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------- Medidor de consumo (motor/dsp-64, bloque 0) ----------
//
// Para comparar dos APK: cuánta CPU gasta la app y cuánta batería el teléfono, con la música sonando, la
// pantalla apagada y sin cargar. Se deja preparado y empieza solo; mientras mide no consulta nada (solo toma
// una muestra al empezar y otra al terminar), porque mirar también gasta.
//
// La CPU es de Nepantla y se repite bien. La batería es de TODO el teléfono y varía más: por eso van las dos.

const val ASENTAR_MS = 60_000L            // Apagar la pantalla todavía deja trabajo un rato
const val DURACION_MEDICION_MS = 60 * 60_000L
const val MEDICION_MINIMA_MS = 5 * 60_000L // Menos que esto no dice nada: no se guarda

// Lo leído en un instante. null: el teléfono no lo dice
data class MuestraConsumo(val ms: Long, val cpuMs: Long, val cargaUah: Long?, val nivel: Int?, val hilosMs: Map<String, Long> = emptyMap())

enum class FinMedicion(val texto: String) {
    COMPLETA("completa"), PANTALLA("se encendió la pantalla"), CARGANDO("se conectó el cargador"),
    PAUSA("dejó de sonar"), A_MANO("se detuvo a mano")
}

data class Medicion(
    val cuandoMs: Long, val duracionMs: Long, val cpuMs: Long, val cargaUah: Long?, val nivelInicio: Int?, val nivelFin: Int?,
    val hilosMs: Map<String, Long>, val fin: FinMedicion,
    // Con qué se midió: versión y cadena de audio
    val compilacion: String = "", val cadena: List<String> = emptyList()
) {
    // Segundos de CPU por cada hora de música
    val cpuPorHoraS: Double get() = cpuMs / 1000.0 * 3_600_000 / duracionMs
    // Corriente promedio del teléfono entero
    val miliamperios: Double? get() = cargaUah?.let { it / 1000.0 * 3_600_000 / duracionMs }

    fun aJson(): JSONObject = JSONObject().put("cuando_ms", cuandoMs).put("duracion_ms", duracionMs).put("cpu_ms", cpuMs)
        .put("carga_uah", cargaUah ?: JSONObject.NULL).put("nivel_inicio", nivelInicio ?: JSONObject.NULL).put("nivel_fin", nivelFin ?: JSONObject.NULL)
        .put("hilos_ms", JSONObject(hilosMs)).put("fin", fin.name).put("compilacion", compilacion).put("cadena", JSONArray(cadena))

    companion object {
        fun leer(j: JSONObject?): Medicion? {
            val hilos = j?.optJSONObject("hilos_ms")
            val cadena = j?.optJSONArray("cadena")
            return Medicion(
                cuandoMs = j?.largoONulo("cuando_ms") ?: return null,
                duracionMs = j.optLong("duracion_ms").takeIf { it > 0 } ?: return null,
                cpuMs = j.optLong("cpu_ms"), cargaUah = j.largoONulo("carga_uah"),
                nivelInicio = j.numero("nivel_inicio"), nivelFin = j.numero("nivel_fin"),
                hilosMs = hilos?.keys()?.asSequence()?.associateWith { hilos.optLong(it) }.orEmpty(),
                fin = FinMedicion.entries.firstOrNull { it.name == j.optString("fin") } ?: return null,
                compilacion = j.optString("compilacion"), cadena = List(cadena?.length() ?: 0) { cadena!!.optString(it) }
            )
        }
        private fun JSONObject.numero(k: String): Int? = if (has(k) && !isNull(k)) optInt(k) else null
    }
}

// Lo gastado entre dos muestras. La carga solo puede bajar: si subió (o no se sabe), no hay dato
fun medicionEntre(a: MuestraConsumo, b: MuestraConsumo, fin: FinMedicion, cuandoMs: Long): Medicion = Medicion(
    cuandoMs = cuandoMs, duracionMs = b.ms - a.ms, cpuMs = b.cpuMs - a.cpuMs,
    cargaUah = if (a.cargaUah == null || b.cargaUah == null) null else (a.cargaUah - b.cargaUah).takeIf { it >= 0 },
    nivelInicio = a.nivel, nivelFin = b.nivel,
    // Un hilo que terminó a media medición ya no está: su parte queda en «lo demás» (textoHilos)
    hilosMs = b.hilosMs.mapValues { (n, ms) -> (ms - (a.hilosMs[n] ?: 0)).coerceAtLeast(0) }.filterValues { it > 0 },
    fin = fin
)

// Las reglas, sin Android (las prueba MedidorConsumoTest). `programar` pide que se llame a `alarma` dentro de
// tanto; `cancelar` lo olvida. Todo en un solo hilo.
class MedidorConsumo(
    private val muestra: () -> MuestraConsumo,
    private val programar: (Long) -> Unit,
    private val cancelar: () -> Unit,
    private val reloj: () -> Long,
    private val alTerminar: (Medicion) -> Unit
) {
    enum class Estado { APAGADO, ESPERANDO, ASENTANDO, MIDIENDO }

    var estado = Estado.APAGADO
        private set
    // La última duró tan poco que no se guardó
    var demasiadoCorta = false
        private set
    private var inicio: MuestraConsumo? = null
    private var suena = false
    private var pantalla = true
    private var cargando = false

    fun preparar(pantalla: Boolean, cargando: Boolean) {
        if (estado != Estado.APAGADO) return
        this.pantalla = pantalla
        this.cargando = cargando
        demasiadoCorta = false
        estado = Estado.ESPERANDO
        revisar()
    }

    fun detener() {
        if (estado == Estado.MIDIENDO) terminar(FinMedicion.A_MANO)
        cancelar()
        estado = Estado.APAGADO
    }

    fun suena(si: Boolean) { suena = si; revisar() }
    fun pantalla(si: Boolean) { pantalla = si; revisar() }
    fun cargando(si: Boolean) { cargando = si; revisar() }

    fun alarma() {
        when (estado) {
            Estado.ASENTANDO -> {
                demasiadoCorta = false
                inicio = muestra()
                estado = Estado.MIDIENDO
                programar(DURACION_MEDICION_MS)
            }
            Estado.MIDIENDO -> terminar(FinMedicion.COMPLETA)
            else -> {}
        }
    }

    private fun estorbo(): FinMedicion? = when {
        cargando -> FinMedicion.CARGANDO
        pantalla -> FinMedicion.PANTALLA
        !suena -> FinMedicion.PAUSA
        else -> null
    }

    private fun revisar() {
        val estorbo = estorbo()
        when (estado) {
            Estado.ESPERANDO -> if (estorbo == null) { estado = Estado.ASENTANDO; programar(ASENTAR_MS) }
            Estado.ASENTANDO -> if (estorbo != null) { cancelar(); estado = Estado.ESPERANDO }
            Estado.MIDIENDO -> if (estorbo != null) terminar(estorbo)
            Estado.APAGADO -> {}
        }
    }

    private fun terminar(fin: FinMedicion) {
        cancelar()
        val a = inicio ?: return
        inicio = null
        val b = muestra()
        demasiadoCorta = b.ms - a.ms < MEDICION_MINIMA_MS
        // Si fue corta sigue preparado: basta con volver a apagar la pantalla
        estado = if (demasiadoCorta) Estado.ESPERANDO else Estado.APAGADO
        if (!demasiadoCorta) alTerminar(medicionEntre(a, b, fin, reloj()))
    }
}

// ---------- Textos ----------

private fun d(x: Double, cifras: Int) = String.format(Locale.US, "%.${cifras}f", x)

fun textoMedicion(m: Medicion): String = listOfNotNull(
    "CPU ${d(m.cpuPorHoraS, 1)} s por hora",
    "batería " + (m.miliamperios?.let { "${d(it, 1)} mA" } ?: SIN_MEDIDA),
    "${m.duracionMs / 60_000} min" + if (m.fin == FinMedicion.COMPLETA) "" else " (${m.fin.texto})"
).joinToString(" · ")

// Los hilos que más gastaron, en segundos de CPU por hora
fun textoHilos(m: Medicion, cuantos: Int = 12): String {
    fun porHora(ms: Long) = d(ms / 1000.0 * 3_600_000 / m.duracionMs, 1)
    val primeros = m.hilosMs.entries.sortedByDescending { it.value }.take(cuantos)
    val resto = m.cpuMs - primeros.sumOf { it.value }
    return (primeros.map { "${it.key} ${porHora(it.value)}" } + listOfNotNull(resto.takeIf { it > 0 }?.let { "lo demás ${porHora(it)}" })).joinToString(" · ")
}

// Con qué se midió y en qué se fue la CPU
fun detalleMedicion(m: Medicion): String = (listOf(
    "${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(m.cuandoMs))} · ${m.compilacion}",
    "Nivel: ${m.nivelInicio?.let { "$it %" } ?: SIN_MEDIDA} → ${m.nivelFin?.let { "$it %" } ?: SIN_MEDIDA}"
) + m.cadena + "Hilos (s de CPU por hora): ${textoHilos(m)}").joinToString("\n")

// Una línea de /proc/<pid>/task/<tid>/stat → nombre y ticks de CPU. El nombre puede llevar espacios y paréntesis
fun leerStatDeHilo(linea: String): Pair<String, Long>? {
    val abre = linea.indexOf('('); val cierra = linea.lastIndexOf(')')
    if (abre < 0 || cierra < abre) return null
    // Tras el nombre: estado es el campo 3; utime y stime, el 14 y el 15
    val campos = linea.substring(cierra + 1).trim().split(' ')
    val usuario = campos.getOrNull(11)?.toLongOrNull() ?: return null
    val sistema = campos.getOrNull(12)?.toLongOrNull() ?: return null
    return linea.substring(abre + 1, cierra) to usuario + sistema
}

// ---------- En el teléfono ----------

object Consumo {
    private const val PREFS = "nepantla_consumo"
    private const val MAXIMO = 20
    private val principal by lazy { Handler(Looper.getMainLooper()) }
    private lateinit var app: Context
    private var iniciado = false

    var estado by mutableStateOf(MedidorConsumo.Estado.APAGADO)
        private set
    var aviso by mutableStateOf<String?>(null)
        private set
    var mediciones by mutableStateOf<List<Medicion>>(emptyList())
        private set

    // Lo último que dijo el reproductor, aunque no haya nada preparado
    private var sonando = false
    private val alarma: Runnable = Runnable { medidor.alarma(); publicar() }
    private val medidor: MedidorConsumo by lazy {
        MedidorConsumo(
            muestra = ::tomar,
            // postDelayed no cuenta con la CPU dormida, pero mientras suena el reproductor la retiene (wake lock)
            programar = { principal.postDelayed(alarma, it) },
            cancelar = { principal.removeCallbacks(alarma) },
            reloj = System::currentTimeMillis,
            alTerminar = ::guardar
        )
    }

    private val receptor = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_ON -> medidor.pantalla(true)
                Intent.ACTION_SCREEN_OFF -> medidor.pantalla(false)
                Intent.ACTION_POWER_CONNECTED -> medidor.cargando(true)
                Intent.ACTION_POWER_DISCONNECTED -> medidor.cargando(false)
            }
            publicar()
        }
    }

    private fun prefs() = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun iniciar(context: Context) {
        if (iniciado) return
        iniciado = true
        app = context.applicationContext
        mediciones = runCatching {
            JSONArray(prefs().getString("mediciones", "[]")).let { a -> (0 until a.length()).mapNotNull { Medicion.leer(a.optJSONObject(it)) } }
        }.getOrDefault(emptyList())
        // Si Android cerró la app, las cuentas de CPU se perdieron: se dice, en vez de no mostrar nada
        if (prefs().getBoolean("en_curso", false)) {
            aviso = "La app se cerró a media medición y se perdió. Hay que repetirla."
            prefs().edit().putBoolean("en_curso", false).apply()
        }
    }

    // Lo llama el reproductor en cada cambio (hilo principal)
    fun suena(si: Boolean) {
        if (si == sonando) return
        sonando = si
        if (estado == MedidorConsumo.Estado.APAGADO) return
        medidor.suena(si)
        publicar()
    }

    fun preparar() {
        if (estado != MedidorConsumo.Estado.APAGADO) return
        aviso = null
        // Avisos del sistema: con ContextCompat y la bandera, igual en todas las versiones de Android
        androidx.core.content.ContextCompat.registerReceiver(app, receptor, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_POWER_DISCONNECTED)
        }, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        medidor.suena(sonando)
        medidor.preparar(
            pantalla = app.getSystemService(PowerManager::class.java)?.isInteractive != false,
            cargando = (bateria()?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        )
        publicar()
    }

    fun detener() { medidor.detener(); publicar() }

    fun borrar() { mediciones = emptyList(); prefs().edit().remove("mediciones").apply() }

    private fun publicar() {
        val antes = estado
        estado = medidor.estado
        aviso = if (medidor.demasiadoCorta) "La última duró menos de ${MEDICION_MINIMA_MS / 60_000} minutos y no se guardó." +
            (if (estado != MedidorConsumo.Estado.APAGADO) " Apaga la pantalla para repetirla." else "") else null
        if (estado == antes) return
        prefs().edit().putBoolean("en_curso", estado == MedidorConsumo.Estado.MIDIENDO).apply()
        if (estado == MedidorConsumo.Estado.APAGADO) runCatching { app.unregisterReceiver(receptor) }
    }

    private fun guardar(m: Medicion) {
        // La foto del motor, fuera del hilo principal
        Thread({
            val foto = runCatching { MotorNepantla.estado() }.getOrNull()
            val completa = m.copy(
                compilacion = "motor ${MotorNepantla.version() ?: SIN_MEDIDA} · ${BuildConfig.COMMIT_GIT} · ${BuildConfig.BUILD_TYPE} · ${Build.MODEL} · Android ${Build.VERSION.RELEASE}",
                cadena = tuberia(foto).map { (a, b) -> "$a: $b" }
            )
            principal.post {
                mediciones = (listOf(completa) + mediciones).take(MAXIMO)
                prefs().edit().putString("mediciones", JSONArray(mediciones.map { it.aJson() }).toString()).apply()
            }
        }, "nepantla-consumo").start()
    }

    private fun bateria(): Intent? = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

    private fun tomar(): MuestraConsumo {
        // Un teléfono sin contador contesta 0 o un número negativo: es no saberlo
        val carga = app.getSystemService(BatteryManager::class.java)?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)?.takeIf { it > 0 }
        val b = bateria()
        val nivel = b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)?.takeIf { it >= 0 }
        val escala = b?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.takeIf { it > 0 } ?: 100
        return MuestraConsumo(SystemClock.elapsedRealtime(), android.os.Process.getElapsedCpuTime(), carga, nivel?.let { it * 100 / escala }, hilos())
    }

    // CPU de cada hilo de la app; los que se llaman igual se suman
    private fun hilos(): Map<String, Long> = runCatching {
        val porSegundo = Os.sysconf(OsConstants._SC_CLK_TCK).takeIf { it > 0 } ?: 100L
        val suma = HashMap<String, Long>()
        File("/proc/self/task").listFiles()?.forEach { t ->
            // Un hilo puede terminar mientras se lee
            val (nombre, ticks) = runCatching { leerStatDeHilo(File(t, "stat").readText()) }.getOrNull() ?: return@forEach
            suma[nombre] = (suma[nombre] ?: 0) + ticks * 1000 / porSegundo
        }
        suma
    }.getOrDefault(emptyMap())
}
