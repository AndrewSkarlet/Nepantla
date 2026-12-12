package com.project.nepantla.sonda.mapeo

import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

/** Un perfil (<profile>) de un mixPort o devicePort. Sin formato = perfil dinámico (lo decide el HAL). */
data class PerfilPolitica(
    val formato: String?,
    val tasas: List<Int>,
    val mascarasCanal: List<String>,
) {
    val dinamico: Boolean get() = formato.isNullOrBlank()

    fun toJson() = JSONObject().apply {
        put("formato", formato ?: JSONObject.NULL)
        put("tasas", JSONArray(tasas))
        put("canales", JSONArray(mascarasCanal))
        put("dinamico", dinamico)
    }
}

data class MixPort(
    val nombre: String,
    val role: String,
    val flags: List<String>,
    val perfiles: List<PerfilPolitica>,
    val maxOpenCount: Int? = null,
    val maxActiveCount: Int? = null,
) {
    fun toJson() = JSONObject().apply {
        put("nombre", nombre)
        put("role", role)
        put("flags", JSONArray(flags))
        put("perfiles", JSONArray(perfiles.map { it.toJson() }))
        maxOpenCount?.let { put("maxOpenCount", it) }
        maxActiveCount?.let { put("maxActiveCount", it) }
    }
}

data class DevicePort(
    val tagName: String,
    val tipo: String,
    val role: String,
    val direccion: String?,
    val perfiles: List<PerfilPolitica>,
    val formatosCodificados: List<String>,
) {
    fun toJson() = JSONObject().apply {
        put("tagName", tagName)
        put("tipo", tipo)
        put("role", role)
        direccion?.let { put("direccion", it) }
        put("perfiles", JSONArray(perfiles.map { it.toJson() }))
        if (formatosCodificados.isNotEmpty()) put("formatosCodificados", JSONArray(formatosCodificados))
    }
}

data class RutaPolitica(val tipo: String, val sink: String, val sources: List<String>) {
    fun toJson() = JSONObject().apply {
        put("tipo", tipo)
        put("sink", sink)
        put("sources", JSONArray(sources))
    }
}

data class ModuloPolitica(
    val nombre: String,
    val halVersion: String?,
    /** Archivo donde está declarado el módulo (puede ser un include). */
    val archivo: String,
    val attachedDevices: List<String>,
    val defaultOutputDevice: String?,
    val mixPorts: List<MixPort>,
    val devicePorts: List<DevicePort>,
    val rutas: List<RutaPolitica>,
) {
    fun toJson() = JSONObject().apply {
        put("nombre", nombre)
        put("halVersion", halVersion ?: JSONObject.NULL)
        put("archivo", archivo)
        put("attachedDevices", JSONArray(attachedDevices))
        put("defaultOutputDevice", defaultOutputDevice ?: JSONObject.NULL)
        put("mixPorts", JSONArray(mixPorts.map { it.toJson() }))
        put("devicePorts", JSONArray(devicePorts.map { it.toJson() }))
        put("routes", JSONArray(rutas.map { it.toJson() }))
    }
}

/** Un xi:include encontrado: lo que decía el href, la ruta resuelta y si se pudo leer. */
data class IncludePolitica(val desde: String, val href: String, val ruta: String?, val leido: Boolean) {
    fun toJson() = JSONObject().apply {
        put("desde", desde)
        put("href", href)
        put("ruta", ruta ?: JSONObject.NULL)
        put("leido", leido)
    }
}

/** Resultado de parsear un audio_policy_configuration*.xml con todos sus includes. */
data class PoliticaParseada(
    val archivo: String,
    val version: String?,
    val configuracionGlobal: Map<String, String>,
    val modulos: List<ModuloPolitica>,
    val includes: List<IncludePolitica>,
    val errores: List<String>,
) {
    fun toJson() = JSONObject().apply {
        put("archivo", archivo)
        put("version", version ?: JSONObject.NULL)
        put("configuracionGlobal", JSONObject(configuracionGlobal))
        put("modulos", JSONArray(modulos.map { it.toJson() }))
        put("includes", JSONArray(includes.map { it.toJson() }))
        put("errores", JSONArray(errores))
    }
}

/**
 * Parser de audio_policy_configuration.xml. Resuelve los xi:include (rutas relativas al archivo
 * que incluye, o absolutas) leyendo cada archivo con [leer]; si no lo encuentra, lo busca por
 * nombre en [carpetasAlternas]. No depende de Android: se prueba en la PC.
 */
class ParserPolitica(
    private val leer: (ruta: String) -> String?,
    private val carpetasAlternas: List<String> = CARPETAS_POLITICA,
) {
    private val modulos = mutableListOf<ModuloPolitica>()
    private val includes = mutableListOf<IncludePolitica>()
    private val errores = mutableListOf<String>()
    private val visitados = mutableSetOf<String>()
    private var configuracionGlobal = mutableMapOf<String, String>()

    fun parsear(ruta: String): PoliticaParseada {
        modulos.clear(); includes.clear(); errores.clear(); visitados.clear(); configuracionGlobal = mutableMapOf()
        val texto = leer(ruta)
        if (texto == null) {
            return PoliticaParseada(ruta, null, emptyMap(), emptyList(), emptyList(), listOf("$ruta: no se pudo leer"))
        }
        visitados += ruta
        val raiz = documento(texto, ruta) ?: return PoliticaParseada(ruta, null, emptyMap(), emptyList(), emptyList(), errores.toList())
        val version = raiz.getAttribute("version").ifBlank { null }
        recorrer(raiz, ruta, 0)
        return PoliticaParseada(ruta, version, configuracionGlobal.toMap(), modulos.toList(), includes.toList(), errores.toList())
    }

    /** Las rutas de todos los archivos incluidos que se pudieron leer (para copiarlos). */
    fun archivosIncluidos(resultado: PoliticaParseada): List<String> =
        resultado.includes.filter { it.leido }.mapNotNull { it.ruta }.distinct()

    private fun documento(texto: String, ruta: String): Element? = try {
        val fabrica = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isValidating = false
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { isExpandEntityReferences = false }
        }
        fabrica.newDocumentBuilder().parse(InputSource(StringReader(texto))).documentElement
    } catch (e: Exception) {
        errores += "$ruta: XML inválido (${e.message?.lineSequence()?.firstOrNull() ?: e.javaClass.simpleName})"
        null
    }

    /** Recorre el árbol buscando módulos, includes y la configuración global. */
    private fun recorrer(elemento: Element, archivo: String, profundidad: Int) {
        for (hijo in elemento.hijos()) {
            when (hijo.nombreLocal()) {
                "module" -> modulos += modulo(hijo, archivo)
                "include" -> incluir(hijo, archivo, profundidad)
                "globalConfiguration" -> hijo.atributos().forEach { (k, v) -> configuracionGlobal[k] = v }
                else -> recorrer(hijo, archivo, profundidad)
            }
        }
    }

    private fun incluir(elemento: Element, archivo: String, profundidad: Int) {
        val href = elemento.getAttribute("href").trim()
        if (href.isEmpty()) return
        if (profundidad >= 8) {
            errores += "$archivo: demasiados includes anidados ($href)"
            return
        }
        val candidatas = buildList {
            if (href.startsWith("/")) add(normalizar(href))
            else add(normalizar(archivo.substringBeforeLast('/', "") + "/" + href))
            val nombre = href.substringAfterLast('/')
            carpetasAlternas.forEach { add("$it/$nombre") }
        }.distinct()
        var ruta: String? = null
        var texto: String? = null
        for (c in candidatas) {
            texto = leer(c)
            if (texto != null) { ruta = c; break }
        }
        includes += IncludePolitica(archivo, href, ruta, texto != null)
        if (ruta == null || texto == null) {
            errores += "$archivo: no se encontró el include $href"
            return
        }
        if (!visitados.add(ruta)) return // ya se procesó (evita ciclos)
        val raiz = documento(texto, ruta) ?: return
        when (raiz.nombreLocal()) {
            "module" -> modulos += modulo(raiz, ruta)
            else -> recorrer(raiz, ruta, profundidad + 1)
        }
    }

    private fun modulo(e: Element, archivo: String): ModuloPolitica {
        val mixPorts = e.hijo("mixPorts")?.hijos("mixPort")?.map { mp ->
            MixPort(
                nombre = mp.getAttribute("name"),
                role = mp.getAttribute("role"),
                flags = lista(mp.getAttribute("flags"), '|'),
                perfiles = perfiles(mp),
                maxOpenCount = mp.getAttribute("maxOpenCount").trim().toIntOrNull(),
                maxActiveCount = mp.getAttribute("maxActiveCount").trim().toIntOrNull(),
            )
        }.orEmpty()
        val devicePorts = e.hijo("devicePorts")?.hijos("devicePort")?.map { dp ->
            DevicePort(
                tagName = dp.getAttribute("tagName"),
                tipo = dp.getAttribute("type"),
                role = dp.getAttribute("role"),
                direccion = dp.getAttribute("address").ifBlank { null },
                perfiles = perfiles(dp),
                formatosCodificados = lista(dp.getAttribute("encodedFormats"), ' ', ',', '|'),
            )
        }.orEmpty()
        val rutas = e.hijo("routes")?.hijos("route")?.map { r ->
            RutaPolitica(r.getAttribute("type"), r.getAttribute("sink").trim(), lista(r.getAttribute("sources"), ','))
        }.orEmpty()
        return ModuloPolitica(
            nombre = e.getAttribute("name"),
            halVersion = e.getAttribute("halVersion").ifBlank { null },
            archivo = archivo,
            attachedDevices = e.hijo("attachedDevices")?.hijos("item")?.map { it.textContent.trim() }.orEmpty(),
            defaultOutputDevice = e.hijo("defaultOutputDevice")?.textContent?.trim()?.ifBlank { null },
            mixPorts = mixPorts,
            devicePorts = devicePorts,
            rutas = rutas,
        )
    }

    private fun perfiles(e: Element) = e.hijos("profile").map { p ->
        PerfilPolitica(
            formato = p.getAttribute("format").trim().ifBlank { null },
            tasas = lista(p.getAttribute("samplingRates"), ',', ' ').mapNotNull { it.toIntOrNull() },
            mascarasCanal = lista(p.getAttribute("channelMasks"), ',', ' '),
        )
    }

    companion object {
        /** Carpetas donde Android busca la política de audio (y sus includes). */
        val CARPETAS_POLITICA = listOf("/odm/etc", "/vendor/etc/audio", "/vendor/etc", "/system/etc")

        /** Separa una lista de un atributo (flags con '|', tasas con ',') y quita espacios y vacíos. */
        fun lista(texto: String, vararg separadores: Char): List<String> =
            texto.split(*separadores).map { it.trim() }.filter { it.isNotEmpty() }

        /** Quita "./" y resuelve "../" en una ruta absoluta. */
        fun normalizar(ruta: String): String {
            val partes = ArrayDeque<String>()
            ruta.split('/').forEach { p ->
                when (p) {
                    "", "." -> Unit
                    ".." -> partes.removeLastOrNull()
                    else -> partes.addLast(p)
                }
            }
            return "/" + partes.joinToString("/")
        }
    }
}

private fun Node.nombreLocal(): String = localName ?: nodeName.substringAfter(':')

private fun Element.hijos(): List<Element> {
    val lista = mutableListOf<Element>()
    val nodos = childNodes
    for (i in 0 until nodos.length) {
        val n = nodos.item(i)
        if (n is Element) lista += n
    }
    return lista
}

private fun Element.hijos(nombre: String): List<Element> = hijos().filter { it.nombreLocal() == nombre }
private fun Element.hijo(nombre: String): Element? = hijos().firstOrNull { it.nombreLocal() == nombre }

private fun Element.atributos(): Map<String, String> {
    val mapa = linkedMapOf<String, String>()
    val a = attributes
    for (i in 0 until a.length) {
        val n = a.item(i)
        mapa[n.nombreLocal()] = n.nodeValue
    }
    return mapa
}
