package com.project.nepantla

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.annotation.Keep
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot

// ---------- PlaylistDJ: la consola (experimento) ----------
//
// No es el reproductor ni pasa por Media3: es otra parte del motor (motor/src/consola), con su propia salida. Para que no
// suenen los dos, pide el foco de audio y el reproductor se pausa solo, como con cualquier otra app.

// @Keep: el motor busca estas funciones por su nombre
@Keep
object MotorConsola {
    @Keep external fun nativeAbrir(): String?
    @Keep external fun nativeCerrar()
    @Keep external fun nativeCargar(plato: Int, fd: Int, extension: String): String?
    @Keep external fun nativeGolpes(plato: Int, bpm: Double): String?
    @Keep external fun nativeMandar(que: String, plato: Int, valor: Double): Boolean
    @Keep external fun nativeEstado(): String?
    @Keep external fun nativeIgualar(de: Double, a: Double, velocidad: Double): Double
}

// Un disco a 33⅓ vueltas por minuto
const val SEGUNDOS_POR_VUELTA = 1.8

// Los mismos límites y el mismo orden que en motor/src/consola (lo comprueba ConsolaDjTest)
val VELOCIDAD_CONSOLA = 0.8f..1.2f
val SONIDOS_CONSOLA = listOf("Bocina", "Sirena", "Láser", "Subida", "Caída", "Bombo", "Palmada", "Rasguño", "Aplauso", "Caja", "Platillo", "Timbal")
// Con qué ritmo se repite un efecto. Las fracciones son partes de un golpe
val RITMOS_CONSOLA = listOf("Dembow", "Dembow doble", "Ráfaga", "Cada golpe", "2 y 4", "Contratiempo", "1/2", "1/4", "1/8", "1/16", "Cada compás")
const val GOLPES_POR_COMPAS = 4

// Con menos, los golpes no se juntan solos: Cuiclatl no está seguro de dónde caen
const val CONFIANZA_REJILLA = 0.6

// Dónde caen los golpes de una canción, en segundos. `primero` empieza un compás
data class RejillaPlato(val primero: Double, val cada: Double, val confianza: Double) {
    val bpm: Double get() = 60.0 / cada
    fun golpe(segundo: Double): Double = (segundo - primero) / cada
    fun segundo(golpe: Int): Double = primero + golpe * cada

    // «Compás.golpe», como se cuenta: del 1 al 4. Antes del primero no hay compás
    fun cuenta(segundo: Double): String? {
        val n = kotlin.math.floor(golpe(segundo) + 1e-6).toInt()
        return if (n < 0) null else "${n / GOLPES_POR_COMPAS + 1}.${n % GOLPES_POR_COMPAS + 1}"
    }
}

fun rejillaDe(j: JSONObject?): RejillaPlato? {
    val r = j?.optJSONObject("rejilla") ?: return null
    return RejillaPlato(r.optDouble("primero"), r.optDouble("cada"), r.optDouble("confianza", 0.0)).takeIf { it.primero.isFinite() && it.cada > 0 }
}

// Minutos, segundos y décimas
fun textoReloj(segundos: Double): String {
    val d = (segundos.coerceAtLeast(0.0) * 10 + 1e-6).toLong()
    return String.format(java.util.Locale.US, "%d:%02d.%d", d / 600, d / 10 % 60, d % 10)
}

// Cuánta canción pasa al mover el dedo de un punto a otro del disco (medidos desde su centro). Muy cerca del centro el
// ángulo no significa nada: un temblor daría media vuelta
fun segundosDelGiro(x0: Float, y0: Float, x1: Float, y1: Float, radio: Float): Double {
    if (hypot(x0, y0) < radio * 0.12f || hypot(x1, y1) < radio * 0.12f) return 0.0
    var a = atan2(y1, x1).toDouble() - atan2(y0, x0).toDouble()
    if (a > PI) a -= 2 * PI
    if (a < -PI) a += 2 * PI
    return a / (2 * PI) * SEGUNDOS_POR_VUELTA
}

// Las repeticiones caen cada tres cuartos de golpe. Sin BPM, un tiempo cualquiera que suena bien
fun segundosDelEco(bpm: Double?): Double = if (bpm != null && bpm > 0) 60.0 / bpm * 0.75 else 0.375

enum class PerillaPlato(val orden: String, val titulo: String, val inicio: Float, val rango: ClosedFloatingPointRange<Float>) {
    VOLUMEN("volumen", "Volumen", 1f, 0f..1f),
    VELOCIDAD("velocidad", "Velocidad", 1f, VELOCIDAD_CONSOLA),
    GRAVES("graves", "Graves", 1f, 0f..2f),
    MEDIOS("medios", "Medios", 1f, 0f..2f),
    AGUDOS("agudos", "Agudos", 1f, 0f..2f),
    FILTRO("filtro", "Filtro", 0f, -1f..1f),
    ECO("eco", "Eco", 0f, 0f..1f)
}

class EstadoPlato(val numero: Int) {
    var cancion by mutableStateOf<Cancion?>(null)
    var bpm by mutableStateOf<Double?>(null)
    var segundos by mutableDoubleStateOf(0.0)
    var onda by mutableStateOf<List<Int>>(emptyList())
    // La onda de cerca: una letra por punto, de «(» (0) a «Z» (50). La de todo y la de los graves
    var detalle by mutableStateOf("")
    var graves by mutableStateOf("")
    var puntosPorSegundo by mutableDoubleStateOf(150.0)
    var rejilla by mutableStateOf<RejillaPlato?>(null)
    var buscandoGolpes by mutableStateOf(false)
    var posicion by mutableDoubleStateOf(0.0)
    var sonando by mutableStateOf(false)
    var avance by mutableStateOf<Int?>(null) // Cargando: 0 a 100
    var perillas by mutableStateOf(PerillaPlato.entries.associateWith { it.inicio })

    // El ritmo al que suena de verdad
    val bpmAhora: Double? get() = (rejilla?.bpm ?: bpm)?.let { it * perillas.getValue(PerillaPlato.VELOCIDAD) }
}

class ConsolaDj(context: Context) {
    private val app = context.applicationContext
    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val platos = listOf(EstadoPlato(0), EstadoPlato(1))
    var cruce by mutableStateOf(0f)
        private set
    var corte by mutableStateOf(false)
        private set
    var general by mutableStateOf(0.8f)
        private set
    // El ritmo de cada efecto que se está repitiendo; −1 = ninguno
    var bucles by mutableStateOf(SONIDOS_CONSOLA.map { -1 })
        private set
    var nivelSonidos by mutableStateOf(1f)
        private set
    var aviso by mutableStateOf<String?>(null)
    var abierta by mutableStateOf(false)
        private set
    // Para saber en cada teléfono qué tan rápido responde
    var salida by mutableStateOf<String?>(null)
        private set

    private var cargaMaxima = 0.0

    // ---------- Foco de audio y audífonos ----------

    private val audio = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var conFoco = false
    private val foco = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        )
        // Otra app, una llamada o el reproductor: se para todo y no vuelve solo
        .setOnAudioFocusChangeListener({ if (it == AudioManager.AUDIOFOCUS_LOSS || it == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) pararTodo() }, Handler(Looper.getMainLooper()))
        .build()

    private fun pedirFoco(): Boolean {
        // Con el DAC tomado, o todavía sin reconectar, Android la mandaría a la bocina o a ninguna parte
        if (UsbDac.exclusivo != null || UsbDac.faltaReconectar(app)) {
            aviso = if (UsbDac.exclusivo != null) "PlaylistDJ no suena en el modo USB exclusivo" else RECONECTAR
            return false
        }
        if (conFoco) return true
        conFoco = focoConcedido(audio?.requestAudioFocus(foco))
        if (!conFoco) aviso = "No se puede tocar ahora: otra app tiene el audio (¿una llamada?)"
        return conFoco
    }

    // Se quitaron los audífonos: que no siga por la bocina
    private val receptorRuido = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) = pararTodo()
    }

    // ---------- Abrir y cerrar ----------

    fun abrir() {
        if (!MotorNepantla.disponible) { aviso = "El motor no está incluido en esta compilación"; return }
        ContextCompat.registerReceiver(app, receptorRuido, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        alcance.launch {
            val r = withContext(turno) { json { MotorConsola.nativeAbrir() } }
            abierta = r?.optBoolean("abierta") == true
            if (!abierta) aviso = errorDe(r) ?: "No se pudo abrir la salida de audio"
        }
    }

    fun cerrar() {
        abierta = false
        runCatching { app.unregisterReceiver(receptorRuido) }
        soltarFoco()
        // Cerrar la salida espera al hilo de audio: fuera del principal, y en orden con el siguiente abrir
        CoroutineScope(turno).launch { runCatching { MotorConsola.nativeCerrar() } }
    }

    fun pararTodo() {
        mandar("parar_todo")
        soltarFoco()
    }

    private fun soltarFoco() {
        if (conFoco) audio?.abandonAudioFocusRequest(foco)
        conFoco = false
    }

    // ---------- Lo que se toca ----------

    private fun mandar(que: String, plato: Int = 0, valor: Double = 0.0): Boolean =
        abierta && runCatching { MotorConsola.nativeMandar(que, plato, valor) }.getOrDefault(false)

    fun alternar(p: EstadoPlato) {
        if (p.cancion == null || p.avance != null) return
        if (p.sonando) mandar("sonar", p.numero, 0.0)
        else if (pedirFoco()) {
            // Al final, empieza otra vez
            if (p.segundos > 0 && p.posicion >= p.segundos - 0.05) mandar("saltar", p.numero, 0.0)
            mandar("sonar", p.numero, 1.0)
        }
    }

    fun saltar(p: EstadoPlato, segundos: Double) { mandar("saltar", p.numero, segundos) }

    fun tocar(p: EstadoPlato, tocado: Boolean) { if (!tocado || p.cancion != null && pedirFoco()) mandar("tocar", p.numero, if (tocado) 1.0 else 0.0) }

    fun girar(p: EstadoPlato, segundos: Double) { if (segundos != 0.0) mandar("girar", p.numero, segundos) }

    fun mover(p: EstadoPlato, perilla: PerillaPlato, valor: Float) {
        p.perillas = p.perillas + (perilla to valor)
        mandar(perilla.orden, p.numero, valor.toDouble())
        if (perilla == PerillaPlato.VELOCIDAD) ajustarEco(p)
    }

    fun cruzar(valor: Float) { cruce = valor; mandar("cruce", valor = valor.toDouble()) }
    fun cambiarCorte(si: Boolean) { corte = si; mandar("cruce_corte", valor = if (si) 1.0 else 0.0) }
    fun cambiarGeneral(valor: Float) { general = valor; mandar("general", valor = valor.toDouble()) }
    fun sonido(cual: Int) { if (pedirFoco()) mandar("sonido", valor = cual.toDouble()) }

    // Con `ritmo` null, un toque: suena una vez, o para lo que se estaba repitiendo. Con ritmo, lo repite, y el mismo lo para
    fun tocarEfecto(cual: Int, ritmo: Int?) {
        val va = bucles[cual]
        when {
            va >= 0 && (ritmo == null || ritmo == va) -> mandar("bucle", cual, -1.0)
            ritmo == null -> sonido(cual)
            pedirFoco() -> mandar("bucle", cual, ritmo.toDouble())
        }
    }

    fun pararBucles() = bucles.forEachIndexed { i, r -> if (r >= 0) mandar("bucle", i, -1.0) }
    fun cambiarNivelSonidos(valor: Float) { nivelSonidos = valor; mandar("sonidos_nivel", valor = valor.toDouble()) }

    // ---------- La rejilla, a mano ----------

    fun moverRejilla(p: EstadoPlato, segundos: Double) { mandar("rejilla_mover", p.numero, segundos) }
    fun correrGolpes(p: EstadoPlato, golpes: Double) { mandar("rejilla_golpes", p.numero, golpes) }
    fun empezarCompasAqui(p: EstadoPlato) { mandar("rejilla_aqui", p.numero) }
    fun multiplicarBpm(p: EstadoPlato, veces: Double) {
        if (!mandar("rejilla_cada", p.numero, 1 / veces)) aviso = "Ese ritmo ya no se puede tocar"
    }

    private fun ajustarEco(p: EstadoPlato) { mandar("eco_tiempo", p.numero, segundosDelEco(p.bpmAhora)) }

    // Pone el plato a la velocidad del otro y, si se sabe dónde caen los golpes, los junta
    fun igualar(p: EstadoPlato) {
        val otro = platos[1 - p.numero]
        val (de, a) = (p.rejilla?.bpm ?: p.bpm) to (otro.rejilla?.bpm ?: otro.bpm)
        if (de == null || a == null) {
            aviso = "Falta el BPM de ${if (de == null) "esta canción" else "la otra canción"}${if (p.buscandoGolpes || otro.buscandoGolpes) ": todavía se está buscando" else ""}"
            return
        }
        val v = runCatching { MotorConsola.nativeIgualar(de, a, otro.perillas.getValue(PerillaPlato.VELOCIDAD).toDouble()) }.getOrDefault(Double.NaN)
        if (v.isNaN()) aviso = "Están muy lejos: ${textoBpm(de)} y ${textoBpm(otro.bpmAhora ?: a)} BPM"
        else {
            mover(p, PerillaPlato.VELOCIDAD, v.toFloat())
            val dudosa = platos.firstOrNull { (it.rejilla?.confianza ?: 0.0) < CONFIANZA_REJILLA }
            if (dudosa == null) mandar("alinear", p.numero)
            else aviso = "Misma velocidad, pero no es seguro dónde caen los golpes del plato ${dudosa.numero + 1}: revísalos en Rejilla"
        }
    }

    // ---------- Cargar ----------

    fun cargar(p: EstadoPlato, cancion: Cancion, bpm: Double?) {
        // La de antes se para ya: mientras carga la nueva no habría cómo pararla
        mandar("sonar", p.numero, 0.0)
        p.avance = 0
        p.cancion = cancion
        p.bpm = bpm
        p.onda = emptyList()
        p.detalle = ""
        p.graves = ""
        p.rejilla = null
        p.buscandoGolpes = false
        p.segundos = 0.0
        alcance.launch {
            val r = withContext(Dispatchers.IO) {
                json {
                    MotorNepantla.conArchivo(app, cancion.uri) { fd, extension -> MotorConsola.nativeCargar(p.numero, fd, extension) }
                }
            }
            // Mientras cargaba se eligió otra: lo suyo ya no importa
            if (p.cancion !== cancion) return@launch
            p.avance = null
            val error = if (r == null) "Android no pudo abrir el archivo" else errorDe(r)
            if (error != null) {
                p.cancion = null
                if (abierta) aviso = "${cancion.titulo}: $error"
                return@launch
            }
            p.segundos = r!!.optDouble("segundos", 0.0)
            p.onda = r.optJSONArray("onda")?.let { o -> List(o.length()) { o.optInt(it) } }.orEmpty()
            p.graves = r.optString("graves")
            p.puntosPorSegundo = r.optDouble("por_segundo", 150.0)
            p.detalle = r.optString("detalle")
            ajustarEco(p)
            // Ya se puede tocar: los golpes tardan unos segundos más
            p.buscandoGolpes = true
            val g = withContext(Dispatchers.IO) { json { MotorConsola.nativeGolpes(p.numero, bpm ?: Double.NaN) } }
            if (p.cancion !== cancion) return@launch
            p.buscandoGolpes = false
            p.rejilla = rejillaDe(g)
            ajustarEco(p)
            if (abierta && p.rejilla == null) aviso = "${cancion.titulo}: ${errorDe(g) ?: "no tiene un ritmo claro"}"
        }
    }

    // ---------- Lo que se ve ----------

    // Se llama muchas veces por segundo, mientras la pantalla se ve
    suspend fun leer() {
        if (!abierta) return
        val e = withContext(turno) { json { MotorConsola.nativeEstado() } } ?: return
        val lista = e.optJSONArray("platos") ?: return
        for (p in platos) {
            val j = lista.optJSONObject(p.numero) ?: continue
            p.posicion = j.optDouble("posicion", 0.0)
            p.sonando = j.optBoolean("sonando")
            // Mientras carga, la del motor es todavía la de la canción anterior
            if (p.avance == null && p.cancion != null) p.rejilla = rejillaDe(j)
            if (p.avance != null && !j.isNull("cargando")) p.avance = j.optInt("cargando")
        }
        e.optJSONArray("bucles")?.let { b -> bucles = SONIDOS_CONSOLA.indices.map { b.optInt(it, -1) } }
        cargaMaxima = maxOf(e.optDouble("carga", 0.0), cargaMaxima * 0.98)
        salida = textoDeSalida(e.optJSONObject("salida"), e.optInt("frecuencia"), cargaMaxima)
    }

    private fun errorDe(j: JSONObject?): String? = j?.optJSONObject("error")?.optString("mensaje")

    private inline fun json(pedir: () -> String?): JSONObject? = runCatching { pedir()?.let(::JSONObject) }.getOrNull()

    private companion object {
        // Abrir, leer y cerrar, de uno en uno
        val turno = Dispatchers.IO.limitedParallelism(1)
    }
}

fun textoDeSalida(j: JSONObject?, frecuencia: Int, carga: Double): String {
    if (j == null || !j.optBoolean("abierta")) return "Sin salida de audio: reintentando"
    val ms = if (frecuencia > 0) j.optInt("bufer") * 1000.0 / frecuencia else 0.0
    return "Búfer ${"%.1f".format(java.util.Locale.US, ms)} ms · CPU ${Math.round(carga * 100)} % · cortes ${j.optInt("cortes")}"
}
