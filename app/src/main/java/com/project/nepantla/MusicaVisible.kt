package com.project.nepantla

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

// ---------- Lo que ven los visualizadores ----------
//
// Core dice qué se oye ahora (motor/src/visual.rs); aquí se le da movimiento: cuánto tarda en bajar una barra o en llegar la
// aguja. Sin nada de Android, para poder probarlo.

const val BANDAS_VISUALES = 24
// El orden de `Cuadro::numeros`, en Core
const val NUMEROS_VISUALES = 6 + BANDAS_VISUALES

// 0 VU. La música de hoy ronda los −9 dBFS: con el −18 de un estudio, la aguja se quedaría pegada al final
private const val CERO_VU_DBFS = -9.0
private const val FIN_VU = 3.0
// Volumen medio con el que la aguja llega al final
private val MEDIO_AL_FINAL = 10.0.pow((CERO_VU_DBFS + FIN_VU) / 20).toFloat()

// Dónde va una marca del VU, de 0 a 1: la escala de uno de aguja es la del voltaje
fun lugarEnVu(vu: Double): Float = 10.0.pow((vu - FIN_VU) / 20).toFloat()

// Cuántas veces más rápido que a 110 golpes por minuto. null = no se sabe
fun rapidezDe(bpm: Float?): Float = if (bpm == null || !bpm.isFinite() || bpm <= 0f) 0.9f else (bpm / 110f).pow(1.7f).coerceIn(0.25f, 3f)

// Las bandas donde suele estar la voz: de 300 a 3000 Hz, como en la vibración (motor/src/vibracion.rs)
private val BANDAS_DE_VOZ = 8..16

// Contra lo más fuerte de los últimos segundos: así da igual el volumen con que se grabó. De la mitad para abajo no cuenta
private class Relativo(private val memoria: Float, private val desde: Float = 0.5f) {
    private var maximo = 0f
    fun de(v: Float, dt: Float): Float {
        maximo = max(v, maximo * exp(-dt / memoria))
        return if (maximo < 0.02f) 0f else ((v / maximo - desde) / (1f - desde)).coerceIn(0f, 1f)
    }
}

// Lo que dijo Core hace un momento, para quien oye la música más tarde de lo que Android sabe
class Retardo {
    private val cuadros = Array(CUPO) { FloatArray(NUMEROS_VISUALES) }
    private val cuando = DoubleArray(CUPO) { Double.NEGATIVE_INFINITY }
    private val suena = BooleanArray(CUPO)
    private var ultimo = 0
    private var ahora = 0.0

    fun pasar(n: FloatArray?, segundos: Float, retraso: Float): FloatArray? {
        if (retraso <= 0f) return n
        ahora += segundos
        ultimo = (ultimo + 1) % CUPO
        cuando[ultimo] = ahora
        suena[ultimo] = n != null
        n?.copyInto(cuadros[ultimo])
        for (k in 0 until CUPO) {
            val i = (ultimo - k + CUPO) % CUPO
            // Uno mucho más viejo es de antes de apagar esto
            if (cuando[i] <= ahora - retraso) return cuadros[i].takeIf { suena[i] && cuando[i] > ahora - retraso - 0.25 }
        }
        return null
    }

    // 400 ms, el mayor retraso, a 144 cuadros por segundo
    private companion object { const val CUPO = 64 }
}

class MusicaVisible {
    // Cambia en cada cuadro. Se lee solo al dibujar: así se vuelve a pintar sin recomponer
    var cuadro by mutableLongStateOf(0L)
        private set

    // Izquierda y derecha, de 0 a 1 (la aguja puede pasarse un poco)
    val agujas = FloatArray(2)
    // El foquito de cada VU, de 0 (apagado) a 1. Parpadea al pasar de 0 VU: entre más cerca del final, más seguido y más fuerte
    val luces = FloatArray(2)
    val bandas = FloatArray(BANDAS_VISUALES)
    val topes = FloatArray(BANDAS_VISUALES)
    var graves = 0f
        private set
    var volumen = 0f
        private set
    // Lo que se eligió seguir (graves, voz o general), de 0 a 1, y qué tan de repente subió
    var empuje = 0f
        private set
    var golpe = 0f
        private set
    // Qué tan alto llegan los chorros del agujero negro: la parte fuerte de la canción contra lo demás
    var chorro = 0f
        private set
    // Cuántas partículas toca ver, de 0 a 1: pocas en lo tranquilo de la canción, muchas en lo fuerte. Más lenta que `empuje`
    var subida = 0f
        private set
    // Segundos desde que se abrió
    var tiempo = 0.0
        private set
    // Lo recorrido, y las vueltas del disco
    var avance = 0f
        private set
    var giro = 0f
        private set
    var bpm: Float? = null
        private set

    private val faltaTope = FloatArray(BANDAS_VISUALES)
    // Segundos desde que empezó el último destello, y qué tan fuerte fue
    private val desdeDestello = FloatArray(2) { 10f }
    private val destello = FloatArray(2)
    private var rapidez = QUIETO
    private val voz = Relativo(4f)
    private val general = Relativo(4f)
    private val largo = Relativo(20f, 0.45f)
    private var nivel = 0f
    private var despacio = 0f

    // `n`: lo que se oye ahora; null = nada. `segundos`: desde el cuadro anterior. `bpmSabido`: el de la biblioteca, que se calculó
    // con la canción entera; sin él, el que estima Core
    fun avanzar(n: FloatArray?, segundos: Float, bpmSabido: Float? = null, fuente: FuenteVisual = FuenteVisual.GRAVES) {
        val dt = segundos.coerceIn(0f, 0.1f)
        tiempo += dt
        for (c in 0..1) {
            val meta = ((n?.get(c) ?: 0f) / MEDIO_AL_FINAL).coerceIn(0f, 1.06f)
            // Una aguja de VU tarda 300 ms en llegar
            agujas[c] += (meta - agujas[c]) * acercar(dt, 0.065f)
            desdeDestello[c] += dt
            val pasado = ((agujas[c] - CERO_EN_VU) / (1f - CERO_EN_VU)).coerceIn(0f, 1f)
            // Nunca más de 3 destellos por segundo: más rápido puede hacer daño a quien es sensible a ellos
            if (pasado > 0f && desdeDestello[c] >= 1f / (1.5f + 1.5f * pasado)) { desdeDestello[c] = 0f; destello[c] = 0.35f + 0.65f * pasado }
            luces[c] = destello[c] * (1f - desdeDestello[c] / 0.26f).coerceIn(0f, 1f)
        }
        for (i in 0 until BANDAS_VISUALES) {
            val meta = n?.get(6 + i) ?: 0f
            bandas[i] = if (meta > bandas[i]) bandas[i] + (meta - bandas[i]) * acercar(dt, 0.018f) else max(meta, bandas[i] - dt * 1.5f)
            // El tope se queda un momento y luego cae
            if (bandas[i] >= topes[i]) { topes[i] = bandas[i]; faltaTope[i] = 0.45f }
            else { faltaTope[i] -= dt; if (faltaTope[i] < 0f) topes[i] = max(bandas[i], topes[i] - dt * 0.7f) }
        }
        val g = n?.get(4) ?: 0f
        graves += (g - graves) * acercar(dt, if (g > graves) 0.025f else 0.16f)
        val medio = n?.let { sqrt((it[0] * it[0] + it[1] * it[1]) / 2) } ?: 0f
        // Las tres se siguen siempre: al cambiar de una a otra no hay que esperar a que aprenda
        val deVoz = voz.de(n?.let { BANDAS_DE_VOZ.sumOf { b -> it[6 + b].toDouble() }.toFloat() / BANDAS_DE_VOZ.count() } ?: 0f, dt)
        val deTodo = general.de(medio, dt)
        val sigue = when (fuente) { FuenteVisual.GRAVES -> g; FuenteVisual.VOZ -> deVoz; FuenteVisual.GENERAL -> deTodo }
        golpe = max((sigue - despacio).coerceIn(0f, 1f), golpe - dt * 5f)
        despacio += (sigue - despacio) * acercar(dt, 0.12f)
        empuje += (sigue - empuje) * acercar(dt, if (sigue > empuje) 0.025f else 0.16f)
        nivel += (medio - nivel) * acercar(dt, 0.25f)
        val alto = largo.de(nivel, dt).pow(1.5f)
        chorro += (alto - chorro) * acercar(dt, if (alto > chorro) 0.30f else 0.80f)
        val cuanto = if (n == null) 0f else 0.10f + 0.35f * empuje + 0.55f * chorro
        subida += (cuanto - subida) * acercar(dt, if (cuanto > subida) 0.15f else 0.55f)
        volumen += (((n?.let { (it[0] + it[1]) / 2 } ?: 0f) / MEDIO_AL_FINAL).coerceIn(0f, 1f) - volumen) * acercar(dt, 0.25f)
        bpm = if (n == null) null else bpmSabido ?: n[5].takeIf { it.isFinite() }
        // El cambio de velocidad es poco a poco, y en silencio casi se detiene
        val meta = if (n == null || volumen < 0.01f) QUIETO else rapidezDe(bpm)
        rapidez += (meta - rapidez) * acercar(dt, 0.7f)
        // Con un tope, para que después de horas los números sigan siendo precisos. 1000 es un número entero de vueltas de las estrellas
        avance = (avance + dt * rapidez * (0.35f + 1.5f * graves)) % 1000f
        giro = (giro + dt * rapidez * 0.28f) % 1000f
        cuadro++
    }

    private companion object {
        const val QUIETO = 0.06f
        val CERO_EN_VU = lugarEnVu(0.0)
        // Qué parte de lo que falta se recorre en `dt`: igual a 60 que a 120 cuadros por segundo
        fun acercar(dt: Float, tarda: Float): Float = 1f - exp(-dt / tarda)
    }
}
