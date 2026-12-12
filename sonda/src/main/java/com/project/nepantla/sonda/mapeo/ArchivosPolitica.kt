package com.project.nepantla.sonda.mapeo

import com.project.nepantla.sonda.acceso.EjecutorShell
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Tipo de archivo copiado en B. */
enum class TipoArchivo(val clave: String) {
    POLITICA("policy"),
    INCLUDE("include"),
    MIXER_PATHS("mixer_paths"),
    PLATFORM_INFO("platform_info"),
}

/** Un archivo copiado tal cual al ZIP. */
class ArchivoCopiado(
    val ruta: String,
    val tipo: TipoArchivo,
    val bytes: ByteArray,
    /** "app" si se leyó directo; "shizuku"/"root" si se leyó con cat. */
    val fuente: String,
    val incluidoPor: String? = null,
) {
    val sha256: String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** Ruta dentro del ZIP: politica/vendor/etc/audio_policy_configuration.xml */
    val rutaZip: String get() = "politica" + ruta

    fun toJson() = JSONObject().apply {
        put("ruta", ruta)
        put("tipo", tipo.clave)
        put("zip", rutaZip)
        put("bytes", bytes.size)
        put("sha256", sha256)
        put("fuente", fuente)
        incluidoPor?.let { put("incluidoPor", it) }
    }
}

/** B) Política del fabricante: archivos copiados y política parseada. Se guarda una vez por informe. */
class PoliticaFabricante(
    val archivos: List<ArchivoCopiado>,
    val politicas: List<PoliticaParseada>,
    /** La que Android probablemente carga (primera por orden de búsqueda). */
    val principal: String?,
    val carpetasSinAcceso: List<String>,
    val errores: List<String>,
) {
    fun toJson() = JSONObject().apply {
        put("carpetas", JSONArray(ArchivosPolitica.CARPETAS))
        put("carpetasSinAcceso", JSONArray(carpetasSinAcceso))
        put("principal", principal ?: JSONObject.NULL)
        put("archivos", JSONArray(archivos.map { it.toJson() }))
        put("politicas", JSONArray(politicas.map { it.toJson() }))
        put("errores", JSONArray(errores))
    }

    val totalMixPorts: Int get() = politicas.sumOf { p -> p.modulos.sumOf { it.mixPorts.size } }
}

object ArchivosPolitica {
    val CARPETAS = listOf("/vendor/etc", "/vendor/etc/audio", "/odm/etc", "/system/etc")

    private val POLITICA = Regex("""audio_policy_configuration.*\.xml""")
    private val MIXER = Regex("""mixer_paths.*\.xml""")
    private val PLATFORM = Regex("""audio_platform_info.*\.xml""")

    /** Busca, copia y parsea. Lee directo si se puede; si no, con el shell (nivel 2/3). */
    fun mapear(ejecutor: EjecutorShell?): PoliticaFabricante {
        val errores = mutableListOf<String>()
        val sinAcceso = mutableListOf<String>()
        val leidos = linkedMapOf<String, Pair<ByteArray, String>>()

        fun leerBytes(ruta: String): Pair<ByteArray, String>? {
            leidos[ruta]?.let { return it }
            val directo = runCatching { File(ruta).takeIf { it.isFile }?.readBytes() }.getOrNull()
            val r = if (directo != null) directo to "app" else ejecutor?.let { ej ->
                // "test -f" para no confundir un error de cat con el contenido
                val res = ej.ejecutar("test -f '$ruta' && cat '$ruta'", 10_000)
                if (res.completo && res.salida.isNotEmpty()) res.salida.toByteArray() to ej.nivel.clave else null
            }
            if (r != null) leidos[ruta] = r
            return r
        }

        // Listado de cada carpeta: directo, o con ls si la app no puede listar
        val porCarpeta = CARPETAS.associateWith { carpeta ->
            val directo = runCatching { File(carpeta).list()?.toList() }.getOrNull()
            directo ?: ejecutor?.ejecutar("ls -1 '$carpeta' 2>/dev/null", 5_000)?.takeIf { it.completo }
                ?.salida?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }
            ?: run {
                if (File(carpeta).exists()) sinAcceso += carpeta
                emptyList()
            }
        }

        val archivos = mutableListOf<ArchivoCopiado>()
        val politicas = mutableListOf<PoliticaParseada>()
        val rutasPolitica = mutableListOf<String>()
        for ((carpeta, nombres) in porCarpeta) {
            for (nombre in nombres.sorted()) {
                val ruta = "$carpeta/$nombre"
                val tipo = when {
                    POLITICA.matches(nombre) -> TipoArchivo.POLITICA
                    MIXER.matches(nombre) -> TipoArchivo.MIXER_PATHS
                    PLATFORM.matches(nombre) -> TipoArchivo.PLATFORM_INFO
                    else -> null
                } ?: continue
                val (bytes, fuente) = leerBytes(ruta) ?: run { errores += "$ruta: no se pudo leer"; null } ?: continue
                archivos += ArchivoCopiado(ruta, tipo, bytes, fuente)
                if (tipo == TipoArchivo.POLITICA) rutasPolitica += ruta
            }
        }

        // Parseo de cada política con sus includes; los includes también se copian
        val parser = ParserPolitica({ ruta -> leerBytes(ruta)?.first?.toString(Charsets.UTF_8) })
        for (ruta in rutasPolitica) {
            val p = parser.parsear(ruta)
            politicas += p
            for (inc in p.includes.filter { it.leido && it.ruta != null }) {
                val r = inc.ruta!!
                if (archivos.none { it.ruta == r }) {
                    leerBytes(r)?.let { (b, f) -> archivos += ArchivoCopiado(r, TipoArchivo.INCLUDE, b, f, inc.desde) }
                }
            }
        }

        // Orden en que Android busca audio_policy_configuration.xml
        val principal = listOf(
            "/odm/etc/audio_policy_configuration.xml",
            "/vendor/etc/audio/audio_policy_configuration.xml",
            "/vendor/etc/audio_policy_configuration.xml",
            "/system/etc/audio_policy_configuration.xml",
        ).firstOrNull { r -> archivos.any { it.ruta == r } }

        return PoliticaFabricante(archivos, politicas, principal, sinAcceso, errores)
    }
}
