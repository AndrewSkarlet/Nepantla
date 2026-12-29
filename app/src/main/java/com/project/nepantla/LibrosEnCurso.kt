package com.project.nepantla

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.Player
import org.json.JSONArray
import org.json.JSONObject

// ---------- Retomar un audiolibro y ponerle marcas (Andrew, 28 dic 2026) ----------
//
// Se apunta por archivo, no por libro: así sigue sirviendo si el libro se agrupa de otra manera. Dónde seguir un libro sale de la parte
// que se oyó al último.

// Hasta dónde se oyó un archivo. `cuando`: la hora del teléfono, para saber cuál parte fue la última
data class PuntoDeLibro(val ms: Long, val cuando: Long, val terminada: Boolean = false)

data class MarcaDeLibro(val ms: Long, val nombre: String, val creada: Long)

// Por dónde va un libro. `faltan`: lo que queda por oír
data class AvanceDeLibro(val indice: Int, val ms: Long, val terminado: Boolean, val faltan: Long, val fraccion: Float, val cuando: Long)

// A tan poco del final ya no queda nada que contar: suelen ser los créditos o silencio
private const val FINAL_DE_PARTE_MS = 5_000L

// Una marca encima de otra (dos toques seguidos) no se repite
private const val MARCAS_JUNTAS_MS = 1_000L
private const val LARGO_DE_NOMBRE = 80

internal fun puntoAl(ms: Long, duracionMs: Long, cuando: Long, acabo: Boolean = false): PuntoDeLibro =
    PuntoDeLibro(ms.coerceAtLeast(0), cuando, acabo || (duracionMs > FINAL_DE_PARTE_MS && ms >= duracionMs - FINAL_DE_PARTE_MS))

// null: el libro no se ha empezado
fun avanceDe(pistas: List<Cancion>, puntos: Map<Long, PuntoDeLibro>): AvanceDeLibro? {
    val i = pistas.indices.filter { pistas[it].id in puntos }.maxByOrNull { puntos.getValue(pistas[it].id).cuando } ?: return null
    val p = puntos.getValue(pistas[i].id)
    val total = pistas.sumOf { it.duracionMs }
    if (p.terminada && i == pistas.lastIndex) return AvanceDeLibro(0, 0L, terminado = true, faltan = 0L, fraccion = 1f, cuando = p.cuando)
    // Se acabó esa parte: sigue la otra, desde su principio
    val indice = if (p.terminada) i + 1 else i
    val ms = if (p.terminada) 0L else p.ms
    val oido = pistas.take(indice).sumOf { it.duracionMs } + ms
    return AvanceDeLibro(indice, ms, terminado = false, faltan = (total - oido).coerceAtLeast(0), fraccion = if (total > 0) (oido.toFloat() / total).coerceIn(0f, 1f) else 0f, cuando = p.cuando)
}

// «Parte 3 de 12 · faltan 5 h 20 min»
fun textoDeAvance(a: AvanceDeLibro, partes: Int): String = when {
    a.terminado -> "Terminado"
    partes > 1 -> "Parte ${a.indice + 1} de $partes · faltan ${textoDuracionTotal(a.faltan)}"
    else -> "Faltan ${textoDuracionTotal(a.faltan)}"
}

// Un libro pasa de la hora: «75:20» no se entiende
fun textoDeTiempo(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else textoDuracion(ms)
}

internal fun conMarca(marcas: List<MarcaDeLibro>, nueva: MarcaDeLibro): List<MarcaDeLibro> =
    if (marcas.any { kotlin.math.abs(it.ms - nueva.ms) < MARCAS_JUNTAS_MS }) marcas else (marcas + nueva).sortedBy { it.ms }

// ----- Cómo se guardan. Lo que no se entienda se salta: un dato dañado no puede quitar los demás -----

fun leerPuntos(texto: String?): Map<Long, PuntoDeLibro> = porCancion(texto) { v ->
    val j = v as? JSONObject ?: return@porCancion null
    val ms = (j.opt("ms") as? Number)?.toLong()?.takeIf { it >= 0 } ?: return@porCancion null
    PuntoDeLibro(ms, (j.opt("cuando") as? Number)?.toLong() ?: 0L, j.optBoolean("terminada"))
}

fun escribirPuntos(puntos: Map<Long, PuntoDeLibro>): String = JSONObject().apply {
    for ((id, p) in puntos) put("$id", JSONObject().put("ms", p.ms).put("cuando", p.cuando).apply { if (p.terminada) put("terminada", true) })
}.toString()

fun leerMarcasDeLibro(texto: String?): Map<Long, List<MarcaDeLibro>> = porCancion(texto) { v ->
    val l = v as? JSONArray ?: return@porCancion null
    (0 until l.length()).mapNotNull { i ->
        val j = l.optJSONObject(i) ?: return@mapNotNull null
        val ms = (j.opt("ms") as? Number)?.toLong()?.takeIf { it >= 0 } ?: return@mapNotNull null
        MarcaDeLibro(ms, j.optString("nombre"), (j.opt("creada") as? Number)?.toLong() ?: 0L)
    }.sortedBy { it.ms }.ifEmpty { null }
}

fun escribirMarcasDeLibro(marcas: Map<Long, List<MarcaDeLibro>>): String = JSONObject().apply {
    for ((id, l) in marcas) if (l.isNotEmpty()) put("$id", JSONArray().apply { l.forEach { put(JSONObject().put("ms", it.ms).put("nombre", it.nombre).put("creada", it.creada)) } })
}.toString()

private fun <T : Any> porCancion(texto: String?, leer: (Any?) -> T?): Map<Long, T> = runCatching {
    val j = JSONObject(texto ?: return emptyMap())
    j.keys().asSequence().mapNotNull { k -> k.toLongOrNull()?.let { id -> leer(j.opt(k))?.let { id to it } } }.toMap()
}.getOrDefault(emptyMap())

// El mismo archivo con otro id. Si los dos ya tenían algo, vale lo último que se oyó, y las marcas se juntan
internal fun puntosMudados(puntos: Map<Long, PuntoDeLibro>, ids: Map<Long, Long>): Map<Long, PuntoDeLibro> =
    puntos.entries.groupBy({ ids[it.key] ?: it.key }) { it.value }.mapValues { (_, l) -> l.maxBy { it.cuando } }

internal fun marcasMudadas(marcas: Map<Long, List<MarcaDeLibro>>, ids: Map<Long, Long>): Map<Long, List<MarcaDeLibro>> =
    marcas.entries.groupBy({ ids[it.key] ?: it.key }) { it.value }.mapValues { (_, l) -> l.flatten().fold(emptyList(), ::conMarca) }

// Solo en el hilo principal: lo cambian la pantalla y el servicio, que viven en el mismo proceso
object LibrosEnCurso {
    internal const val CLAVE_PUNTOS = "puntos"
    internal const val CLAVE_MARCAS = "marcas_libro"

    var puntos by mutableStateOf<Map<Long, PuntoDeLibro>>(emptyMap())
        private set
    var marcas by mutableStateOf<Map<Long, List<MarcaDeLibro>>>(emptyMap())
        private set
    private var prefs: android.content.SharedPreferences? = null

    fun iniciar(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(AUDIOLIBROS_NEP, Context.MODE_PRIVATE)
        puntos = leerPuntos(p.getString(CLAVE_PUNTOS, null))
        marcas = leerMarcasDeLibro(p.getString(CLAVE_MARCAS, null))
        prefs = p
    }

    // Con la app cerrada, la biblioteca aún no se leyó y `ids` está vacío: el que ya se oía sigue siendo un libro
    private fun esLibro(id: Long) = id in MarcasAudiolibro.ids || (MarcasAudiolibro.ids.isEmpty() && id in puntos)

    // Dónde empezar ese archivo cuando se escoge. 0 si no es un libro, no se ha oído o ya se acabó
    fun dondeIba(id: Long?): Long = id?.takeIf(::esLibro)?.let { puntos[it] }?.takeUnless { it.terminada }?.ms ?: 0L

    internal fun apuntar(id: Long, ms: Long, duracionMs: Long, acabo: Boolean = false) {
        if (!esLibro(id)) return
        guardarPuntos(puntos + (id to puntoAl(ms, duracionMs, System.currentTimeMillis(), acabo)))
    }

    // Empezarlo otra vez. Sus marcas se quedan
    fun olvidar(pistas: List<Cancion>) = guardarPuntos(puntos - pistas.mapTo(HashSet()) { it.id })

    private fun guardarPuntos(nuevos: Map<Long, PuntoDeLibro>) {
        puntos = nuevos
        prefs?.edit()?.putString(CLAVE_PUNTOS, escribirPuntos(nuevos))?.apply()
    }

    fun marcar(id: Long, ms: Long, nombre: String = "") = cambiarMarcas(id) { conMarca(it, MarcaDeLibro(ms, nombre.trim().take(LARGO_DE_NOMBRE), System.currentTimeMillis())) }
    fun nombrar(id: Long, marca: MarcaDeLibro, nombre: String) = cambiarMarcas(id) { l -> l.map { if (it == marca) it.copy(nombre = nombre.trim().take(LARGO_DE_NOMBRE)) else it } }
    fun quitarMarca(id: Long, marca: MarcaDeLibro) = cambiarMarcas(id) { it - marca }

    private fun cambiarMarcas(id: Long, cambio: (List<MarcaDeLibro>) -> List<MarcaDeLibro>) {
        val nuevas = cambio(marcas[id].orEmpty())
        marcas = if (nuevas.isEmpty()) marcas - id else marcas + (id to nuevas)
        prefs?.edit()?.putString(CLAVE_MARCAS, escribirMarcasDeLibro(marcas))?.apply()
    }

    fun mudar(context: Context, ids: Map<Long, Long>) {
        iniciar(context)
        if (puntos.keys.none { it in ids } && marcas.keys.none { it in ids }) return
        puntos = puntosMudados(puntos, ids)
        marcas = marcasMudadas(marcas, ids)
        prefs?.edit()?.putString(CLAVE_PUNTOS, escribirPuntos(puntos))?.putString(CLAVE_MARCAS, escribirMarcasDeLibro(marcas))?.commit()
    }
}

// Cada cuánto se apunta mientras suena: lo más que se puede perder si Android cierra la app de golpe
private const val CADA_CUANTO_MS = 10_000L

// Apunta por dónde va el audiolibro que suena. En el servicio: con la pantalla bloqueada, la app no está para verlo
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class ApuntadorDeLibros(private val reproductor: Player) : Player.Listener {
    private val principal = Handler(Looper.getMainLooper())
    private val cadaRato = object : Runnable {
        override fun run() {
            if (!reproductor.isPlaying) return
            apuntarAhora()
            principal.postDelayed(this, CADA_CUANTO_MS)
        }
    }

    private fun apuntarAhora() {
        val id = reproductor.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        LibrosEnCurso.apuntar(id, reproductor.currentPosition, reproductor.duration, acabo = reproductor.playbackState == Player.STATE_ENDED)
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        principal.removeCallbacks(cadaRato)
        if (isPlaying) principal.postDelayed(cadaRato, CADA_CUANTO_MS) else apuntarAhora()
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        val antes = oldPosition.mediaItem
        // Mover la barra dentro del mismo archivo
        if (antes?.mediaId == newPosition.mediaItem?.mediaId) { if (reason == Player.DISCONTINUITY_REASON_SEEK) apuntarAhora(); return }
        val id = antes?.mediaId?.toLongOrNull() ?: return
        LibrosEnCurso.apuntar(
            id, oldPosition.positionMs, antes?.mediaMetadata?.durationMs ?: 0L, acabo = reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION
        )
    }

    fun cerrar() { principal.removeCallbacks(cadaRato); apuntarAhora() }
}
