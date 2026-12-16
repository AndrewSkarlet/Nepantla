package com.project.nepantla.artistas.musicbrainz

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// Dónde se guarda el texto del almacén (en el teléfono: un archivo con escritura atómica)
interface Persistencia {
    fun leer(): String?
    fun escribir(texto: String)
}

class PersistenciaEnMemoria(var texto: String? = null) : Persistencia {
    override fun leer() = texto
    override fun escribir(texto: String) { this.texto = texto }
}

class ResumenMB(
    val total: Int,
    val resueltos: Int,
    val ambiguos: Int,
    val sinCoincidencia: Int,
    val errores: Int,
    val pendientes: Int
)

// Un MBID que comparten varios artistas distintos de la biblioteca: solo informativo
class PosibleDuplicado(val mbid: String, val nombreMusicBrainz: String?, val claves: List<String>)

// Caché de lo consultado: evita repetir solicitudes. Un registro por línea, campos separados
// por tabulador con escapes; así se lee igual en el teléfono y en las pruebas.
class AlmacenMusicBrainz(private val persistencia: Persistencia) {
    private val entradas = LinkedHashMap<String, EntradaMB>()
    private val _version = MutableStateFlow(0)
    // Sube con cada cambio: las pantallas lo observan para actualizarse
    val version: StateFlow<Int> = _version

    init { cargar() }

    @Synchronized
    private fun cargar() {
        entradas.clear()
        persistencia.leer()?.lineSequence()?.forEach { linea ->
            if (linea.isNotBlank()) decodificar(linea)?.let { entradas[it.clave] = it }
        }
    }

    @Synchronized
    operator fun get(clave: String): EntradaMB? = entradas[clave]

    @Synchronized
    fun todas(): List<EntradaMB> = entradas.values.toList()

    @Synchronized
    fun guardar(e: EntradaMB) {
        entradas[e.clave] = e
        volcar()
    }

    @Synchronized
    fun borrarTodo() {
        entradas.clear()
        volcar()
    }

    // Quita lo que no salió bien (sin coincidencia y errores) para volver a intentarlo.
    // Lo resuelto y lo ambiguo se conservan: no se repiten consultas ya resueltas.
    @Synchronized
    fun reintentarSinCoincidenciaYErrores(): Int {
        val quitar = entradas.values.filter { it.estado == EstadoMB.SIN_COINCIDENCIA || it.estado == EstadoMB.ERROR }.map { it.clave }
        quitar.forEach { entradas.remove(it) }
        if (quitar.isNotEmpty()) volcar()
        return quitar.size
    }

    // ¿Hay que consultar a este artista ahora?
    @Synchronized
    fun pendiente(clave: String, ahora: Long): Boolean {
        val e = entradas[clave] ?: return true
        return when (e.estado) {
            EstadoMB.RESUELTO -> false
            else -> ahora >= e.proximoIntentoMs
        }
    }

    @Synchronized
    fun resumen(claves: Collection<String>, ahora: Long): ResumenMB {
        var r = 0; var a = 0; var s = 0; var er = 0; var p = 0
        for (c in claves) {
            val e = entradas[c]
            when {
                e == null -> p++
                e.estado == EstadoMB.RESUELTO -> r++
                e.estado == EstadoMB.AMBIGUO -> { a++; if (ahora >= e.proximoIntentoMs) p++ }
                e.estado == EstadoMB.SIN_COINCIDENCIA -> { s++; if (ahora >= e.proximoIntentoMs) p++ }
                else -> { er++; if (ahora >= e.proximoIntentoMs) p++ }
            }
        }
        return ResumenMB(claves.size, r, a, s, er, p)
    }

    // Artistas de la biblioteca que MusicBrainz identifica con el mismo MBID. NO se fusionan.
    @Synchronized
    fun posiblesDuplicados(clavesBiblioteca: Collection<String>): List<PosibleDuplicado> {
        val enBiblioteca = clavesBiblioteca.toSet()
        return entradas.values
            .filter { it.estado == EstadoMB.RESUELTO && it.mbid != null && it.clave in enBiblioteca }
            .groupBy { it.mbid!! }
            .filter { it.value.size > 1 }
            .map { (mbid, es) -> PosibleDuplicado(mbid, es.first().nombre, es.map { it.clave }.sorted()) }
            .sortedBy { it.nombreMusicBrainz?.lowercase() ?: it.mbid }
    }

    private fun volcar() {
        persistencia.escribir(entradas.values.joinToString("\n") { codificar(it) })
        _version.value = _version.value + 1
    }

    companion object {
        private const val SEP_LISTA = '\u001F'

        private fun esc(s: String?): String = (s ?: "")
            .replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r")

        private fun desesc(s: String): String {
            val sb = StringBuilder(s.length)
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    when (s[i + 1]) { 't' -> sb.append('\t'); 'n' -> sb.append('\n'); 'r' -> sb.append('\r'); else -> sb.append(s[i + 1]) }
                    i += 2
                } else { sb.append(c); i++ }
            }
            return sb.toString()
        }

        internal fun codificar(e: EntradaMB): String = listOf(
            esc(e.clave), e.estado.name, esc(e.mbid), esc(e.nombre),
            e.alias.joinToString(SEP_LISTA.toString()) { esc(it) },
            esc(e.tipo), esc(e.pais), esc(e.inicio),
            e.candidatos.joinToString(SEP_LISTA.toString()) { esc(it) },
            e.intentos.toString(), e.proximoIntentoMs.toString(), e.consultadoMs.toString()
        ).joinToString("\t")

        internal fun decodificar(linea: String): EntradaMB? {
            val c = linea.split('\t')
            if (c.size < 12) return null
            val estado = runCatching { EstadoMB.valueOf(c[1]) }.getOrNull() ?: return null
            fun opc(s: String) = desesc(s).ifEmpty { null }
            fun lista(s: String) = if (s.isEmpty()) emptyList() else s.split(SEP_LISTA).map { desesc(it) }
            return EntradaMB(
                clave = desesc(c[0]), estado = estado, mbid = opc(c[2]), nombre = opc(c[3]),
                alias = lista(c[4]), tipo = opc(c[5]), pais = opc(c[6]), inicio = opc(c[7]),
                candidatos = lista(c[8]),
                intentos = c[9].toIntOrNull() ?: 1, proximoIntentoMs = c[10].toLongOrNull() ?: 0L,
                consultadoMs = c[11].toLongOrNull() ?: 0L
            ).takeIf { it.clave.isNotEmpty() }
        }
    }
}

// ¿MusicBrainz confirmó a este artista con una coincidencia fiable? Solo RESUELTO con MBID cuenta:
// lo ambiguo, lo que no tuvo coincidencia y los errores NO son evidencia (nunca crean identidades).
fun AlmacenMusicBrainz.confirmado(clave: String): Boolean =
    this[clave]?.let { it.estado == EstadoMB.RESUELTO && !it.mbid.isNullOrBlank() } == true
