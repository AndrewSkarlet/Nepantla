package com.project.nepantla.red

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.Normalizer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

// ---------- Enviar canciones y álbumes (docs/PROTOCOLO_RED.md, sección 9) ----------
//
// Siempre baja quien recibe: el que envía solo dice «toma estas». Así hay un único camino, el mismo de escuchar por la red:
// lo que ya se oyó no se vuelve a bajar, y un corte sigue donde iba. Quien recibe decide la carpeta y limpia los nombres;
// del otro teléfono no se acepta ninguna ruta.

private const val MAXIMO_ARCHIVOS = 1_000
private const val MAXIMO_TAMANO = 16L * 1024 * 1024 * 1024

// ----- Nombres -----

private val DE_AUDIO = setOf(
    "flac", "mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "aif", "aiff", "caf", "ape", "wv", "dsf", "dff", "mka", "mkv", "webm", "mp4", "ac3", "eac3", "dts", "mpc", "spx", "amr", "tta"
)
private val DE_COMPANIA = setOf("lrc", "ttml", "cue", "jpg", "jpeg", "png", "webp", "mp4")
fun extensionPermitida(e: String) = e in DE_AUDIO || e in DE_COMPANIA

private const val PROHIBIDOS = "/\\:*?\"<>|"

// Una carpeta o un nombre que llega de fuera: nunca sale de su sitio, no se oculta y vale también en una tarjeta SD
fun limpiarNombreDeArchivo(texto: String?, siVacio: String, maximo: Int = 80): String =
    Normalizer.normalize(texto.orEmpty().take(400), Normalizer.Form.NFC)
        .map { c -> if (c in PROHIBIDOS || c.isISOControl()) '_' else c }.joinToString("")
        .filter { Character.getType(it).toByte() != Character.FORMAT }
        .trim().trimStart('.', ' ').take(maximo).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }.trimEnd('.', ' ')
        .ifEmpty { siVacio }

// null = no es de los que se reciben
fun nombreDeArchivoRecibido(texto: String?): String? {
    val ultimo = texto.orEmpty().substringAfterLast('/').substringAfterLast('\\')
    val extension = ultimo.substringAfterLast('.', "").lowercase()
    if (!extensionPermitida(extension)) return null
    return limpiarNombreDeArchivo(ultimo.substringBeforeLast('.'), "Canción") + ".$extension"
}

// ----- Qué se envía -----

// `carpeta`: la del disco, si el álbum tiene varias («CD1»); vacía = la del álbum
data class ArchivoDeEnvio(val pedido: PedidoArchivo, val nombre: String, val carpeta: String = "") {
    fun aJson(): JSONObject = JSONObject().put("id", pedido.id).put("tamano", pedido.tamano).put("version", pedido.version).put("nombre", nombre)
        .apply { if (carpeta.isNotEmpty()) put("carpeta", carpeta) }

    companion object {
        // Una canción por su id, o algo que la acompaña por una clave que solo vale un rato
        private val FORMA_ID = Regex("-?[0-9]{1,19}|x[A-Za-z0-9_-]{16}")
        fun de(j: JSONObject): ArchivoDeEnvio? {
            val id = (j.opt("id") as? String)?.takeIf(FORMA_ID::matches) ?: return null
            val tamano = j.optLong("tamano").takeIf { it in 1..MAXIMO_TAMANO } ?: return null
            val nombre = nombreDeArchivoRecibido(j.opt("nombre") as? String) ?: return null
            val carpeta = (j.opt("carpeta") as? String)?.let { limpiarNombreDeArchivo(it, "") }.orEmpty()
            return ArchivoDeEnvio(PedidoArchivo(id, tamano, (j.opt("version") as? String).orEmpty().take(60)), nombre, carpeta)
        }
    }
}

class PlanDeEnvio(val artista: String, val album: String, val archivos: List<ArchivoDeEnvio>) {
    val bytes: Long get() = archivos.sumOf { it.pedido.tamano }
    fun aJson(): JSONObject = JSONObject().put("artista", artista).put("album", album).put("archivos", JSONArray(archivos.map { it.aJson() }))
    // Dónde va, dentro de la carpeta de Nepantla
    fun carpetas(a: ArchivoDeEnvio): List<String> =
        listOf(limpiarNombreDeArchivo(artista, "Artista desconocido"), limpiarNombreDeArchivo(album, "Álbum desconocido")) + listOf(a.carpeta).filter { it.isNotEmpty() }

    companion object {
        fun de(j: JSONObject) = PlanDeEnvio(
            limpiarTexto(j.opt("artista") as? String), limpiarTexto(j.opt("album") as? String),
            // Dos con el mismo nombre en la misma carpeta se pisarían
            j.optJSONArray("archivos").objetos().take(MAXIMO_ARCHIVOS).mapNotNull(ArchivoDeEnvio::de).distinctBy { it.carpeta.lowercase() to it.nombre.lowercase() }
        )
    }
}

// ----- Cómo va -----

enum class EstadoEnvio(val clave: String) {
    EN_FILA("en_fila"), PASANDO("pasando"),
    ESPERANDO("esperando"),   // se fue el otro teléfono: sigue solo cuando vuelva
    LISTO("listo"), FALLO("fallo"), CANCELADO("cancelado");

    val terminado: Boolean get() = this == LISTO || this == FALLO || this == CANCELADO
    companion object { fun de(c: Any?) = entries.firstOrNull { it.clave == c } }
}

// Un envío, visto desde cualquiera de los dos lados. `avance`: de 0 a 1
data class Envio(
    val id: String, val telefono: String, val recibo: Boolean, val titulo: String,
    val estado: EstadoEnvio = EstadoEnvio.EN_FILA, val hechos: Int = 0, val total: Int = 0, val bytes: Long = 0, val bytesTotal: Long = 0,
    // Con FALLO: SIN_ESPACIO, SIN_PERMISO, NO_ESTA, CAMBIO, SE_FUE… Con LISTO: YA_ESTABA, si no hizo falta bajar nada
    val motivo: String? = null
) {
    val avance: Float get() = if (estado == EstadoEnvio.LISTO) 1f else if (bytesTotal <= 0) 0f else (bytes.toFloat() / bytesTotal).coerceIn(0f, 1f)

    fun aJson(): JSONObject = JSONObject().put("envio", id).put("estado", estado.clave).put("hechos", hechos).put("total", total).put("bytes", bytes).put("bytes_total", bytesTotal)
        .apply { motivo?.let { put("motivo", it) } }

    // Lo que cuenta quien recibe
    fun con(j: JSONObject): Envio = copy(
        estado = EstadoEnvio.de(j.opt("estado")) ?: estado, hechos = j.optInt("hechos").coerceAtLeast(0), total = j.optInt("total").coerceAtLeast(0),
        bytes = j.optLong("bytes").coerceAtLeast(0), bytesTotal = j.optLong("bytes_total").coerceAtLeast(0), motivo = (j.opt("motivo") as? String)?.take(40)
    )

    companion object {
        private val FORMA = Regex("[A-Za-z0-9_-]{8,40}")
        fun esId(t: String?) = t != null && FORMA.matches(t)
    }
}

// ----- Quien recibe -----

interface DestinoDeEnvios {
    // Bytes que se pueden usar
    fun espacio(): Long
    fun yaEsta(carpetas: List<String>, nombre: String, tamano: Long): Boolean
    // ¿Está ese mismo archivo de música en cualquier otra carpeta de este teléfono?
    fun yaEnLaBiblioteca(nombre: String, tamano: Long): Boolean
    // El archivo completo ya está en `datos`: se copia a su sitio. IOException si no se pudo
    fun guardar(carpetas: List<String>, nombre: String, datos: File)
    fun alTerminar()
}

// Los envíos que llegan, de uno en uno
class RecibeEnvios(
    private val pedirPlan: (telefono: String, canciones: List<String>, album: Boolean) -> JSONObject,
    private val abrirCanal: (telefono: String) -> CanalDatos,
    private val esta: (telefono: String) -> Boolean,
    private val cache: CacheDeCanciones, private val destino: DestinoDeEnvios,
    private val reloj: () -> Long, private val esperaMaximaMs: Long = 10 * 60_000L,
    private val alCambiar: (Envio) -> Unit
) {
    private val cuenta = AtomicInteger()
    private val hilo = Executors.newSingleThreadExecutor { Thread(it, "nepantla-red-envios-${cuenta.incrementAndGet()}").apply { isDaemon = true } }
    private val cancelados = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private class Alto(val motivo: String) : Exception(motivo)

    fun cancelar(id: String) { cancelados += id }

    fun poner(id: String, telefono: String, titulo: String, canciones: List<String>, album: Boolean) {
        var e = Envio(id, telefono, recibo = true, titulo = titulo)
        fun decir(nuevo: Envio) { if (nuevo != e) { e = nuevo; alCambiar(e) } }
        alCambiar(e)
        hilo.execute {
            try {
                mirar(id)
                val plan = PlanDeEnvio.de(conRed(e, ::decir) { pedirPlan(telefono, canciones, album) })
                if (plan.archivos.isEmpty()) throw Alto("NO_ESTA")
                val faltan = losQueFaltan(plan)
                // Uno se guarda dos veces por un momento: la copia y el definitivo
                if (faltan.sumOf { it.pedido.tamano } + (faltan.maxOfOrNull { it.pedido.tamano } ?: 0) > destino.espacio()) throw Alto("SIN_ESPACIO")
                var antes = plan.bytes - faltan.sumOf { it.pedido.tamano }
                decir(e.copy(estado = EstadoEnvio.PASANDO, hechos = plan.archivos.size - faltan.size, total = plan.archivos.size, bytes = antes, bytesTotal = plan.bytes))
                for (a in faltan) {
                    bajar(id, telefono, a.pedido, { guardados, hay -> decir(e.copy(estado = if (hay) EstadoEnvio.PASANDO else EstadoEnvio.ESPERANDO, bytes = antes + guardados)) }) { f ->
                        try { destino.guardar(plan.carpetas(a), a.nombre, f) } catch (x: IOException) { throw Alto(if (destino.espacio() < a.pedido.tamano) "SIN_ESPACIO" else "NO_SE_GUARDO") }
                    }
                    antes += a.pedido.tamano
                    decir(e.copy(estado = EstadoEnvio.PASANDO, hechos = e.hechos + 1, bytes = antes))
                }
                decir(e.copy(estado = EstadoEnvio.LISTO, bytes = plan.bytes, motivo = if (faltan.isEmpty()) "YA_ESTABA" else null))
            } catch (x: Alto) {
                decir(if (x.motivo == CANCELADO) e.copy(estado = EstadoEnvio.CANCELADO) else e.copy(estado = EstadoEnvio.FALLO, motivo = x.motivo))
            } catch (x: ErrorRemoto) {
                decir(e.copy(estado = EstadoEnvio.FALLO, motivo = x.clave))
            } catch (x: Throwable) {
                decir(e.copy(estado = EstadoEnvio.FALLO, motivo = "FALLO"))
            } finally {
                cancelados -= id
                // Aunque fallara a la mitad: lo que alcanzó a llegar ya está
                if (e.hechos > 0 && e.motivo != "YA_ESTABA") runCatching { destino.alTerminar() }
            }
        }
    }

    // Lo que ya tiene no se baja, esté donde esté. Con la canción en otra carpeta, su letra y su portada sueltas aquí no servirían
    private fun losQueFaltan(plan: PlanDeEnvio): List<ArchivoDeEnvio> {
        val (musica, compania) = plan.archivos.partition { !it.pedido.id.startsWith("x") }
        val porBajar = musica.filterNot { destino.yaEnLaBiblioteca(it.nombre, it.pedido.tamano) }
        fun base(a: ArchivoDeEnvio) = a.carpeta to a.nombre.substringBeforeLast('.').lowercase()
        val bases = porBajar.mapTo(HashSet(), ::base)
        val carpetas = porBajar.mapTo(HashSet()) { it.carpeta }
        val conEllas = compania.filter { a -> if (a.nombre.substringAfterLast('.') in setOf("lrc", "ttml")) base(a) in bases else a.carpeta in carpetas }
        return (porBajar + conEllas).filterNot { destino.yaEsta(plan.carpetas(it), it.nombre, it.pedido.tamano) }
    }

    private fun mirar(id: String) { if (id in cancelados) throw Alto(CANCELADO) }

    // Un pedido que se repite si se corta, hasta que el otro lleve mucho sin volver
    private fun conRed(e: Envio, decir: (Envio) -> Unit, que: () -> JSONObject): JSONObject {
        val desde = reloj()
        while (true) {
            mirar(e.id)
            try { return que() } catch (x: ErrorRemoto) { throw x } catch (x: Exception) {
                if (reloj() - desde > esperaMaximaMs) throw Alto("SE_FUE")
                decir(e.copy(estado = EstadoEnvio.ESPERANDO))
                Thread.sleep(500)
            }
        }
    }

    private fun bajar(id: String, telefono: String, p: PedidoArchivo, alAvanzar: (Long, Boolean) -> Unit, alTener: (File) -> Unit) {
        val copia = cache.abrir(telefono, p)
        // Con la misma maquinaria que al escuchar: reintenta sola, y si suena a la vez no estorba
        val c = CancionRemota(copia, p, { abrirCanal(telefono) }, { esta(telefono) }, ventana = Long.MAX_VALUE)
        try {
            var visto = -1L; var desde = reloj()
            while (!copia.completa) {
                mirar(id)
                val ahora = copia.guardados
                if (ahora != visto) { visto = ahora; desde = reloj() }
                c.sinArreglo?.let { throw Alto(it) }
                if (reloj() - desde > esperaMaximaMs) throw Alto("SE_FUE")
                alAvanzar(ahora, esta(telefono))
                Thread.sleep(100)
            }
            alTener(copia.archivo)
        } finally {
            c.close(); copia.close(); cache.soltar(telefono, p)
        }
        cache.quitar(telefono, p) // Ya tiene su archivo: que no ocupe el doble
    }

    private companion object { const val CANCELADO = "CANCELADO" }
}
