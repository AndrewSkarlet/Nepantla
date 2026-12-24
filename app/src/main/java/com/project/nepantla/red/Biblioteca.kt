package com.project.nepantla.red

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Base64

// ---------- Biblioteca compartida: lo que se dicen (docs/PROTOCOLO_RED.md, sección 7) ----------
//
// Quien comparte numera cada cambio de su biblioteca: una canción nueva, cambiada o borrada recibe el número siguiente. Quien
// escucha recuerda hasta qué número tiene y pide lo que sigue: la primera vez es todo, y después casi nada. Los números valen
// en una «época»; si la base se rehace, empieza otra y se vuelve a copiar entera.
//
// Nunca viajan rutas ni nombres de archivo: solo lo que se ve en la lista y lo que hace falta para elegir entre dos copias.

const val MAXIMO_BIBLIOTECA = 100_000

data class FichaBiblioteca(
    val ficha: Ficha,                // con `id`: el de quien comparte
    val album: String? = null,       // qué álbum es, para juntar sus canciones. Solo vale en ese teléfono
    val genero: String? = null, val agregada: Long = 0, val tipoLanzamiento: String? = null, val medio: String? = null,
    val formato: String? = null, val frecuencia: Int = 0, val bits: Int = 0, val tamano: Long = 0,
    val modificado: Long = 0,        // con el tamaño, dice si el archivo sigue siendo el mismo
    val extension: String? = null
) {
    val id: String get() = ficha.id!!
    // null = no se sabe cuánto mide: no se puede escuchar por la red
    val pedido: PedidoArchivo? get() = if (tamano > 0) PedidoArchivo(id, tamano, "$modificado") else null

    fun aJson(): JSONObject = ficha.aJson().apply {
        fun texto(clave: String, v: String?) { if (!v.isNullOrEmpty()) put(clave, v) }
        fun numero(clave: String, v: Long) { if (v > 0) put(clave, v) }
        texto("ab", album); texto("ge", genero); texto("tl", tipoLanzamiento); texto("me", medio); texto("fo", formato); texto("ex", extension)
        numero("ag", agregada); numero("fr", frecuencia.toLong()); numero("bi", bits.toLong()); numero("ta", tamano); numero("mo", modificado)
    }

    companion object {
        private val FORMA_EXTENSION = Regex("[a-z0-9]{1,5}")
        // null = sin un id que valga
        fun de(j: JSONObject): FichaBiblioteca? {
            val f = Ficha.de(j)
            if (f.id == null) return null
            fun texto(clave: String) = limpiarTexto(j.opt(clave) as? String).ifEmpty { null }
            return FichaBiblioteca(
                f, texto("ab"), texto("ge"), j.optLong("ag").coerceIn(0, 100_000_000_000), texto("tl"), texto("me"), texto("fo"),
                j.optInt("fr").coerceIn(0, 100_000_000), j.optInt("bi").coerceIn(0, 64), j.optLong("ta").coerceIn(0, 1L shl 40),
                j.optLong("mo").coerceAtLeast(0), (j.opt("ex") as? String)?.takeIf(FORMA_EXTENSION::matches)
            )
        }
    }
}

// ---------- Quien comparte ----------

// `ficha` null = se borró
class CambioBiblioteca(val revision: Long, val id: String, val ficha: JSONObject?)

interface RegistroDeCambios {
    val epoca: String
    val revision: Long
    // Los que siguen a `desde`, en orden
    fun cambios(desde: Long, maximo: Int): List<CambioBiblioteca>
    fun cuantasDesde(desde: Long): Int
}

class DuenoBiblioteca(
    // Pone el registro al día antes de contestar. ErrorRemoto «SIN_BIBLIOTECA» si no se puede leer
    private val alDia: () -> RegistroDeCambios,
    // Vacía = no tiene
    // Las huellas de audio que haya de esas canciones
    private val huellas: (ids: List<String>) -> Map<String, String> = { emptyMap() },
    private val portada: (id: String, lado: Int) -> ByteArray?
) {
    fun atender(que: String, d: JSONObject): JSONObject = when (que) {
        "biblioteca.cambios" -> {
            val r = alDia()
            val pedido = d.optLong("desde", 0)
            // De otra época, o de un futuro que no existe: desde el principio
            val seguido = d.opt("epoca") == r.epoca && pedido in 0..r.revision
            val desde = if (seguido) pedido else 0
            val canciones = JSONArray(); val borradas = JSONArray()
            var hasta = desde; var bytes = 0
            for (c in r.cambios(desde, POR_PAGINA)) {
                bytes += c.ficha?.toString()?.length ?: 30
                if (bytes > MAXIMO_PAGINA && hasta > desde) break
                if (c.ficha != null) canciones.put(c.ficha) else if (seguido && desde > 0) borradas.put(c.id)
                hasta = c.revision
            }
            JSONObject().put("epoca", r.epoca).put("entera", !seguido || desde == 0L).put("hasta", hasta).put("faltan", r.cuantasDesde(hasta))
                .put("canciones", canciones).put("borradas", borradas)
        }
        "biblioteca.portada" -> imagenAJson(portada((d.opt("id") as? String)?.takeIf { it.length <= 20 } ?: throw ErrorRemoto("MAL_ESCRITO"), d.optInt("lado").coerceIn(64, 1024)))
        "biblioteca.huellas" -> JSONObject().put("huellas", JSONObject(huellas(d.optJSONArray("ids").textos().take(HUELLAS_POR_VEZ))))
        else -> throw ErrorRemoto("DESCONOCIDO")
    }

    private companion object {
        const val POR_PAGINA = 500
        const val MAXIMO_PAGINA = 250_000 // letras; en UTF-8, hasta el triple
    }
}

const val HUELLAS_POR_VEZ = 100

// ---------- Portadas (también en el control remoto) ----------

const val MAXIMA_PORTADA = 600 * 1024

internal fun imagenAJson(b: ByteArray?): JSONObject =
    b?.takeIf { it.isNotEmpty() && it.size <= MAXIMA_PORTADA }?.let { JSONObject().put("imagen", Base64.getEncoder().encodeToString(it)) } ?: throw ErrorRemoto("NO_HAY")

// null = no contestó (se puede volver a pedir); vacía = no tiene
internal fun pedirImagen(pedir: () -> JSONObject): ByteArray? = try {
    Base64.getDecoder().decode(pedir().getString("imagen")).takeIf { it.size <= MAXIMA_PORTADA } ?: ByteArray(0)
} catch (e: ErrorRemoto) { if (e.clave == "NO_HAY") ByteArray(0) else null } catch (e: Exception) { null }

// ---------- Quien escucha ----------

interface CopiaDeBibliotecas {
    // Hasta dónde se tiene la de ese teléfono; null = nada
    fun marca(telefono: String): Pair<String, Long>?
    // Todo o nada, junto con la marca: si se corta, se sigue desde la última página
    fun aplicar(telefono: String, epoca: String, hasta: Long, vaciarAntes: Boolean, poner: List<FichaBiblioteca>, quitar: List<String>)
    fun cuantas(telefono: String): Int
}

class ClienteBiblioteca(private val copia: CopiaDeBibliotecas, private val pedir: (telefono: String, que: String, d: JSONObject) -> JSONObject) {
    // Bloqueante. true = algo cambió. `alAvanzar`: de 0 a 1. Lanza si se corta: lo ya guardado vale
    fun ponerAlDia(telefono: String, alAvanzar: (Float) -> Unit = {}): Boolean {
        var cambio = false
        var hechas = 0
        // Con tope: un teléfono que siempre dijera «falta más» no deja esto dando vueltas
        repeat(MAXIMO_BIBLIOTECA / 50) {
            val marca = copia.marca(telefono)
            val desde = marca?.second ?: 0
            val r = pedir(telefono, "biblioteca.cambios", JSONObject().put("desde", desde).apply { marca?.let { put("epoca", it.first) } })
            val epoca = (r.opt("epoca") as? String)?.takeIf { it.length in 1..64 } ?: throw ErrorDeProtocolo("Sin época")
            val entera = r.optBoolean("entera")
            val hasta = r.optLong("hasta")
            val poner = r.optJSONArray("canciones").objetos().mapNotNull(FichaBiblioteca::de)
            val quitar = r.optJSONArray("borradas").textos()
            val faltan = r.optInt("faltan").coerceAtLeast(0)
            val igual = marca != null && epoca == marca.first && hasta == desde && poner.isEmpty() && quitar.isEmpty()
            if (!igual) {
                if ((if (entera) 0 else copia.cuantas(telefono)) + poner.size > MAXIMO_BIBLIOTECA) throw ErrorDeProtocolo("Demasiadas canciones")
                copia.aplicar(telefono, epoca, hasta, vaciarAntes = entera, poner, quitar)
                cambio = true
            }
            hechas += poner.size + quitar.size
            alAvanzar(if (faltan == 0) 1f else hechas.toFloat() / (hechas + faltan))
            // Sin avanzar no se pide otra vez: sería sin fin
            if (faltan == 0 || !entera && hasta <= desde || hasta == 0L) return cambio
        }
        return cambio
    }

    // id → huella, de las que las tengan
    fun huellas(telefono: String, ids: List<String>): Map<String, String> {
        val j = pedir(telefono, "biblioteca.huellas", JSONObject().put("ids", JSONArray(ids))).optJSONObject("huellas") ?: return emptyMap()
        val pedidas = ids.toSet()
        return j.keys().asSequence().filter { it in pedidas }.mapNotNull { id -> (j.opt(id) as? String)?.takeIf { it.length in 1..20_000 && HuellaDeAudio.leer(it) != null }?.let { id to it } }.toMap()
    }

    fun portada(telefono: String, id: String, lado: Int): ByteArray? =
        pedirImagen { pedir(telefono, "biblioteca.portada", JSONObject().put("id", id).put("lado", lado)) }
}

// ---------- Una carpeta con tope ----------
//
// Al pasar del máximo se borra lo que hace más que no se usa. Los nombres son huellas: nada de lo que llega por la red se usa
// como nombre de archivo.
class CacheDeArchivos(private val carpeta: File, private val maximo: () -> Long) {
    private var usado = -1L

    private fun archivo(clave: String) = File(carpeta, aBase64(java.security.MessageDigest.getInstance("SHA-256").digest(clave.toByteArray())))

    @Synchronized fun leer(clave: String): ByteArray? =
        archivo(clave).takeIf { it.isFile }?.let { f -> runCatching { f.readBytes() }.getOrNull()?.also { f.setLastModified(System.currentTimeMillis()) } }

    @Synchronized fun guardar(clave: String, b: ByteArray) {
        runCatching {
            carpeta.mkdirs()
            val f = archivo(clave)
            val quedan = usado() - f.length()
            val nuevo = File(carpeta, f.name + ".tmp")
            nuevo.writeBytes(b)
            if (!nuevo.renameTo(f)) { nuevo.delete(); return }
            usado = quedan + b.size
            recortar()
        }
    }

    @Synchronized fun usado(): Long { if (usado < 0) usado = carpeta.listFiles().orEmpty().sumOf { it.length() }; return usado }

    @Synchronized fun recortar() {
        val tope = maximo()
        if (usado() <= tope) return
        for (f in carpeta.listFiles().orEmpty().sortedBy { it.lastModified() }) {
            if (usado <= tope * 9 / 10) return // Con aire: no se recorta en cada uno
            val n = f.length()
            if (f.delete()) usado -= n
        }
    }

    @Synchronized fun vaciar() { carpeta.listFiles().orEmpty().forEach { it.delete() }; usado = -1 }
}
