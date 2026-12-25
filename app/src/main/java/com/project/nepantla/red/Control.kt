package com.project.nepantla.red

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

// ---------- Control remoto: lo que se dicen (docs/PROTOCOLO_RED.md, sección 6) ----------
//
// El anfitrión es el que suena y el que manda en la verdad: su fila, su posición, su volumen. El control le pide cambios y
// muestra lo que el anfitrión contesta. Una orden que nombra lugares de la fila lleva la versión que vio el control: si la
// fila cambió mientras tanto, no se hace (tocaría otra canción).

const val MAXIMO_FILA = 20_000
private const val POR_PARTE = 200
private const val MAXIMO_TEXTO = 200

// Un texto de una canción, para mostrar y comparar
private fun texto(j: JSONObject, clave: String): String = limpiarTexto(j.opt(clave) as? String)
internal fun limpiarTexto(t: String?): String =
    t.orEmpty().take(MAXIMO_TEXTO * 2).filter { !it.isISOControl() && it !in '\u202A'..'\u202E' && it !in '\u2066'..'\u2069' }.trim().take(MAXIMO_TEXTO)

// Una canción contada con palabras, porque los ids de un teléfono no valen en el otro. `id`: el del anfitrión, si se sabe
data class Ficha(
    val id: String?, val titulo: String, val artista: String, val album: String, val artistaAlbum: String?, val duracionMs: Long, val pista: Int = 0, val disco: Int = 0,
    // El de quien la nombra, si la tiene. No viaja
    val aqui: String? = null,
    // Del control: lo necesario para pedírsela, por si el anfitrión no la tiene
    val presta: FichaBiblioteca? = null,
    // Del anfitrión: suena prestada, y se borrará
    val temporal: Boolean = false
) {
    fun aJson(): JSONObject = JSONObject().put("ti", titulo).put("ar", artista).put("al", album).put("du", duracionMs)
        .apply { id?.let { put("id", it) }; artistaAlbum?.let { put("aa", it) }; if (pista > 0) put("pi", pista); if (disco > 0) put("di", disco)
            if (temporal) put("te", true)
            presta?.let { p -> put("pr", JSONObject().put("id", p.id).put("ta", p.tamano).put("mo", p.modificado).put("fr", p.frecuencia).put("bi", p.bits).apply { p.extension?.let { put("ex", it) }; p.formato?.let { put("fo", it) } }) }
        }

    companion object {
        private val FORMA_ID = Regex("-?[0-9]{1,19}")
        fun de(j: JSONObject): Ficha = sola(j).let { f ->
            // Se lee como una de la biblioteca: con los mismos límites
            val presta = j.optJSONObject("pr")?.let(FichaBiblioteca::de)?.let { p -> p.copy(ficha = f.copy(id = p.id)) }?.takeIf { it.pedido != null }
            if (presta == null) f else f.copy(presta = presta)
        }.let { if (j.optBoolean("te")) it.copy(temporal = true) else it }
        private fun sola(j: JSONObject): Ficha = Ficha(
            (j.opt("id") as? String)?.takeIf(FORMA_ID::matches), texto(j, "ti"), texto(j, "ar"), texto(j, "al"), texto(j, "aa").ifEmpty { null },
            j.optLong("du").coerceIn(0, 7L * 24 * 3_600_000), j.optInt("pi").coerceIn(0, 100_000), j.optInt("di").coerceIn(0, 10_000)
        )
        fun de(a: JSONArray?): List<Ficha> = a.objetos().take(POR_PARTE).map(::de)
    }
}

enum class Carga(val clave: String) {
    NADA("nada"), CARGANDO("cargando"), LISTO("listo"), FIN("fin");

    companion object { fun de(c: Any?) = entries.firstOrNull { it.clave == c } ?: NADA }
}

data class EstadoControl(
    val version: Int = 0,          // de la fila
    val indice: Int = 0, val posicionMs: Long = 0, val duracionMs: Long = 0,
    val sonando: Boolean = false,  // se pidió que suene (puede estar cargando)
    val carga: Carga = Carga.NADA,
    val modo: String = "", val mixta: Boolean = false, val bloqueadas: Int = 0, val infinita: Boolean = false,
    val velocidad: Float = 1f, val volumen: Int = 0, val volumenMaximo: Int = 0
) {
    fun aJson(): JSONObject = JSONObject().put("v", version).put("i", indice).put("ms", posicionMs).put("du", duracionMs).put("sonando", sonando).put("carga", carga.clave)
        .put("modo", modo).put("mixta", mixta).put("bloqueadas", bloqueadas).put("infinita", infinita).put("velocidad", velocidad.toDouble())
        .put("volumen", volumen).put("volumen_max", volumenMaximo)

    companion object {
        fun de(j: JSONObject): EstadoControl {
            val maximo = j.optInt("volumen_max").coerceIn(0, 1_000)
            return EstadoControl(
                j.optInt("v"), j.optInt("i").coerceIn(0, MAXIMO_FILA), j.optLong("ms").coerceAtLeast(0), j.optLong("du").coerceAtLeast(0), j.optBoolean("sonando"), Carga.de(j.opt("carga")),
                texto(j, "modo"), j.optBoolean("mixta"), j.optInt("bloqueadas").coerceIn(0, MAXIMO_FILA), j.optBoolean("infinita"),
                j.optDouble("velocidad", 1.0).let { if (it in 0.25..4.0) it.toFloat() else 1f }, j.optInt("volumen").coerceIn(0, maximo), maximo
            )
        }
    }
}

// ---------- Las órdenes ----------

sealed interface Orden {
    data object Tocar : Orden
    data object Pausar : Orden
    data object Parar : Orden
    data object Siguiente : Orden
    data object Anterior : Orden
    data class Ir(val indice: Int, val ms: Long, val version: Int) : Orden
    data class Poner(val canciones: List<Ficha>, val indice: Int, val ms: Long) : Orden
    data class Agregar(val canciones: List<Ficha>, val en: Int, val version: Int) : Orden
    data class Mover(val desde: Int, val hasta: Int, val a: Int, val version: Int) : Orden
    data class Quitar(val desde: Int, val hasta: Int, val version: Int) : Orden
    data class Modo(val modo: String) : Orden
    data class Mixta(val si: Boolean) : Orden
    data class Infinita(val si: Boolean) : Orden
    data class Candado(val si: Boolean) : Orden
    data class Volumen(val nivel: Int) : Orden
}

// Las canciones van aparte (control.lote): una fila entera no cabe en un mensaje
internal fun ordenAJson(o: Orden, lote: Int): JSONObject {
    fun j(hacer: String) = JSONObject().put("hacer", hacer)
    return when (o) {
        Orden.Tocar -> j("tocar"); Orden.Pausar -> j("pausar"); Orden.Parar -> j("parar"); Orden.Siguiente -> j("siguiente"); Orden.Anterior -> j("anterior")
        is Orden.Ir -> j("ir").put("i", o.indice).put("ms", o.ms).put("v", o.version)
        is Orden.Poner -> j("poner").put("lote", lote).put("i", o.indice).put("ms", o.ms)
        is Orden.Agregar -> j("agregar").put("lote", lote).put("en", o.en).put("v", o.version)
        is Orden.Mover -> j("mover").put("desde", o.desde).put("hasta", o.hasta).put("a", o.a).put("v", o.version)
        is Orden.Quitar -> j("quitar").put("desde", o.desde).put("hasta", o.hasta).put("v", o.version)
        is Orden.Modo -> j("modo").put("modo", o.modo)
        is Orden.Mixta -> j("mixta").put("si", o.si)
        is Orden.Infinita -> j("infinita").put("si", o.si)
        is Orden.Candado -> j("candado").put("si", o.si)
        is Orden.Volumen -> j("volumen").put("nivel", o.nivel)
    }
}

internal fun ordenDeJson(j: JSONObject, lote: () -> List<Ficha>): Orden {
    fun n(clave: String) = j.optInt(clave, -1).takeIf { it in 0..MAXIMO_FILA } ?: throw ErrorRemoto("MAL_ESCRITO")
    fun si() = j.opt("si") as? Boolean ?: throw ErrorRemoto("MAL_ESCRITO")
    val ms = j.optLong("ms").coerceIn(0, 7L * 24 * 3_600_000)
    return when (j.opt("hacer")) {
        "tocar" -> Orden.Tocar; "pausar" -> Orden.Pausar; "parar" -> Orden.Parar; "siguiente" -> Orden.Siguiente; "anterior" -> Orden.Anterior
        "ir" -> Orden.Ir(n("i"), ms, j.optInt("v"))
        "poner" -> Orden.Poner(lote(), n("i"), ms)
        "agregar" -> Orden.Agregar(lote(), n("en"), j.optInt("v"))
        "mover" -> Orden.Mover(n("desde"), n("hasta"), n("a"), j.optInt("v"))
        "quitar" -> Orden.Quitar(n("desde"), n("hasta"), j.optInt("v"))
        "modo" -> Orden.Modo(texto(j, "modo"))
        "mixta" -> Orden.Mixta(si()); "infinita" -> Orden.Infinita(si()); "candado" -> Orden.Candado(si())
        "volumen" -> Orden.Volumen(j.optInt("nivel", -1).takeIf { it in 0..1_000 } ?: throw ErrorRemoto("MAL_ESCRITO"))
        else -> throw ErrorRemoto("DESCONOCIDO")
    }
}

// ---------- El que suena ----------

// El reproductor del anfitrión. Bloqueante; se llama desde hilos de la red
interface Tocador {
    fun estado(): EstadoControl
    // La fila entera, con su versión: sube cada vez que cambia
    fun fila(): Pair<Int, List<Ficha>>
    // Cuántas canciones no están en este teléfono. ErrorRemoto: «CAMBIO» (la fila ya es otra), «NO_ESTA» (la que se pidió tocar)
    // `de`: quién lo pide; las que faltan, si las presta, se le piden a él
    fun hacer(o: Orden, de: String): Int
    fun portada(id: String): ByteArray?
}

class AnfitrionControl(private val tocador: Tocador, private val avisar: (id: String, que: String, datos: JSONObject) -> Unit) {
    private class Seguidor { @Volatile var version: Int? = null; var lote = 0; val canciones = ArrayList<Ficha>() }
    private val seguidores = ConcurrentHashMap<String, Seguidor>()
    val hayAlguien: Boolean get() = seguidores.isNotEmpty()

    // Un pedido de alguien con permiso de control
    fun atender(id: String, que: String, d: JSONObject): JSONObject = when (que) {
        "control.seguir" -> { seguidores[id] = Seguidor(); cambio(); JSONObject() }
        "control.lote" -> {
            val s = seguidores[id] ?: throw ErrorRemoto("SIN_SEGUIR")
            synchronized(s) {
                val n = d.optInt("lote")
                if (s.lote != n) { s.lote = n; s.canciones.clear() }
                s.canciones += Ficha.de(d.optJSONArray("canciones"))
                if (s.canciones.size > MAXIMO_FILA) { s.canciones.clear(); throw ErrorRemoto("MUCHAS") }
            }
            JSONObject()
        }
        "control.orden" -> {
            val s = seguidores[id] ?: throw ErrorRemoto("SIN_SEGUIR")
            val orden = ordenDeJson(d) {
                synchronized(s) { s.canciones.takeIf { s.lote == d.optInt("lote") }?.toList().orEmpty().also { s.canciones.clear(); s.lote = 0 } }
                    .ifEmpty { throw ErrorRemoto("MAL_ESCRITO") }
            }
            val faltan = tocador.hacer(orden, id)
            // Antes de contestar: así, cuando el control recibe la respuesta, ya tiene la fila y el estado nuevos
            cambio()
            JSONObject().put("faltan", faltan)
        }
        "control.portada" -> imagenAJson(tocador.portada((d.opt("id") as? String)?.takeIf { it.length <= 20 } ?: throw ErrorRemoto("MAL_ESCRITO")))
        else -> throw ErrorRemoto("DESCONOCIDO")
    }

    fun seVa(id: String) { seguidores.remove(id) }

    // Algo cambió (o pasó un rato): a cada uno, la fila si no tiene la última, y siempre el estado
    @Synchronized fun cambio() {
        if (seguidores.isEmpty()) return
        val e = tocador.estado()
        var fila: Pair<Int, List<Ficha>>? = null
        for ((id, s) in seguidores) {
            if (s.version != e.version) {
                val (v, canciones) = fila ?: tocador.fila().also { fila = it }
                if (canciones.isEmpty()) avisar(id, "control.fila", JSONObject().put("v", v).put("desde", 0).put("total", 0).put("canciones", JSONArray()))
                canciones.take(MAXIMO_FILA).chunked(POR_PARTE).forEachIndexed { i, parte ->
                    avisar(id, "control.fila", JSONObject().put("v", v).put("desde", i * POR_PARTE).put("total", minOf(canciones.size, MAXIMO_FILA)).put("canciones", JSONArray(parte.map { it.aJson() })))
                }
                s.version = v
            }
            avisar(id, "control.estado", e.aJson())
        }
    }
}

// ---------- El que manda ----------

// Lo que se sabe del anfitrión: la fila y el estado siempre son de la misma versión. `alMs`: cuándo llegó (la posición avanza desde ahí)
class FotoControl(val estado: EstadoControl, val fila: List<Ficha>, val alMs: Long)

class ClienteControl(
    private val pedir: (que: String, datos: JSONObject, esperaMs: Long) -> JSONObject, private val reloj: () -> Long, private val alCambiar: (FotoControl) -> Unit
) {
    private var version: Int? = null
    private var fila: List<Ficha> = emptyList()
    private val llegando = ArrayList<Ficha>()
    internal val porCompletar: Int get() = synchronized(this) { llegando.size }
    private var lotes = 0
    @Volatile var foto: FotoControl? = null
        private set

    // Empezar, o volver a empezar tras un corte
    fun seguir() {
        synchronized(this) { version = null; llegando.clear() }
        pedir("control.seguir", JSONObject(), 10_000)
    }

    fun recibir(que: String, d: JSONObject) {
        val f = synchronized(this) {
            when (que) {
                "control.fila" -> {
                    val desde = d.optInt("desde", -1)
                    val total = d.optInt("total")
                    if (total !in 0..MAXIMO_FILA) { llegando.clear(); return }
                    if (desde == 0) llegando.clear()
                    // Una parte que no sigue a la anterior: falta algo, y se espera a la próxima fila entera
                    if (desde != llegando.size) return
                    llegando += Ficha.de(d.optJSONArray("canciones"))
                    if (llegando.size > MAXIMO_FILA) { llegando.clear(); return }
                    if (llegando.size >= total) { fila = llegando.toList(); version = d.optInt("v"); llegando.clear() }
                    null
                }
                "control.estado" -> {
                    val e = EstadoControl.de(d)
                    if (e.version != version) return
                    FotoControl(e.copy(indice = e.indice.coerceIn(0, (fila.size - 1).coerceAtLeast(0))), fila, reloj()).also { foto = it }
                }
                else -> null
            }
        }
        f?.let(alCambiar)
    }

    // Bloqueante, y de una en una. Devuelve cuántas canciones no tiene el anfitrión
    @Synchronized private fun nuevoLote() = ++lotes
    fun ordenar(o: Orden): Int {
        val canciones = when (o) { is Orden.Poner -> o.canciones; is Orden.Agregar -> o.canciones; else -> null }
        val lote = if (canciones == null) 0 else nuevoLote()
        canciones?.chunked(POR_PARTE)?.forEach { p -> pedir("control.lote", JSONObject().put("lote", lote).put("canciones", JSONArray(p.map { it.aJson() })), 10_000) }
        // Poner una fila larga le lleva su tiempo
        return pedir("control.orden", ordenAJson(o, lote), 20_000).optInt("faltan").coerceAtLeast(0)
    }

    // null = no contestó; vacía = no tiene
    fun portada(id: String): ByteArray? = pedirImagen { pedir("control.portada", JSONObject().put("id", id), 10_000) }
}

// ---------- La misma canción en otro teléfono ----------
//
// Por título y artista, con una duración parecida; si hay varias, la del mismo álbum y la de duración más cercana. (La
// huella de audio, en el #6.)
class MismaCancion<T>(canciones: List<Pair<T, Ficha>>) {
    private val porId = canciones.mapNotNull { (c, f) -> f.id?.let { it to c } }.toMap()
    private val porNombre = canciones.groupBy { clave(it.second) }

    // `conId`: el id de la ficha es de este teléfono
    fun buscar(f: Ficha, conId: Boolean): T? {
        if (conId) f.id?.let { porId[it] }?.let { return it }
        val iguales = porNombre[clave(f)].orEmpty().filter { (_, o) -> o.duracionMs <= 0 || f.duracionMs <= 0 || abs(o.duracionMs - f.duracionMs) <= DIFERENCIA_MS }
        return iguales.minWithOrNull(compareBy({ if (igual(it.second.album) == igual(f.album)) 0 else 1 }, { abs(it.second.duracionMs - f.duracionMs) }))?.first
    }

    private companion object {
        const val DIFERENCIA_MS = 3_000L
        fun igual(t: String) = Normalizer.normalize(t, Normalizer.Form.NFKC).lowercase().trim().replace(Regex("\\s+"), " ")
        fun clave(f: Ficha) = igual(f.titulo) + "\u0000" + igual(f.artista)
    }
}
