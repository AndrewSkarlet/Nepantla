package com.project.nepantla

import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.project.nepantla.busqueda.local.IndiceLetras
import com.project.nepantla.busqueda.local.LetraIndexable
import com.project.nepantla.busqueda.local.LetrasBuscables
import com.project.nepantla.busqueda.local.LineaEncontrada

// ---------- Las letras de la biblioteca, para buscar (0.27.0) ----------

// Una canción cuya letra de archivo cambió. `archivos`: los .ttml y .lrc por probar, en orden (el primero que
// se entienda gana, como en letraDeArchivoLrc); vacío y sin firma = ya no tiene ninguno
data class LetraPorLeer(val id: Long, val archivos: List<String>, val firma: String?)

private val EXTENSIONES_LETRA = listOf("ttml", "lrc")

// Compara los archivos de letra encontrados en las carpetas elegidas con lo que ya se leyó. Solo salen las
// canciones con algo distinto. Sin Android: la prueban las pruebas unitarias.
fun letrasQueCambiaron(
    canciones: Collection<FilaArchivo>, archivos: List<ArchivoEncontrado>, arboles: List<String>, firmas: Map<Long, String>, incompletos: Set<String> = emptySet()
): List<LetraPorLeer> {
    fun clave(documento: String) = documento.substringBeforeLast('.').lowercase()
    // En Música y Descargas no hay documento, sino una ruta: se comparan igual (las letras que llegan de otro teléfono)
    fun documentoDe(a: ArchivoEncontrado) = a.documento ?: rutaLegible(a.uri)?.let(::idDocumentoDeRuta)
    val porCancion = archivos.filter { extensionDeNombre(it.nombre) in EXTENSIONES_LETRA }.mapNotNull { a -> documentoDe(a)?.let { clave(it) to a } }.groupBy({ it.first }) { it.second }
    if (porCancion.isEmpty() && firmas.isEmpty()) return emptyList()
    return canciones.mapNotNull { f ->
        val documento = when {
            f.origen == OrigenArchivo.MEDIASTORE -> f.ruta?.let(::idDocumentoDeRuta)
            f.arbol != ARBOL_PREDETERMINADO -> f.ruta
            else -> rutaLegible(f.ruta)?.let(::idDocumentoDeRuta)
        } ?: return@mapNotNull null
        // Una carpeta que no se pudo leer entera no dice nada: su letra se queda como está
        if (incompletos.any { estaEnArbol(documento, it) }) return@mapNotNull null
        val suyos = porCancion[clave(documento)].orEmpty()
            .sortedWith(compareBy({ arboles.indexOf(it.arbol) }, { EXTENSIONES_LETRA.indexOf(extensionDeNombre(it.nombre)) }))
        if (suyos.isEmpty()) return@mapNotNull if (f.id in firmas) LetraPorLeer(f.id, emptyList(), null) else null
        val firma = suyos.joinToString("|") { "${it.uri},${it.tamano},${it.modificadoMs}" }
        if (firmas[f.id] == firma) null else LetraPorLeer(f.id, suyos.map { it.uri }, firma)
    }
}

// El texto de la línea encontrada (dos, si la frase sigue en la siguiente) y cuándo se canta
fun lineaEncontrada(l: LetraGuardada, linea: Int, lineas: Int): LineaEncontrada? {
    val todas = lineasGuardadas(l.lineas)
    val primera = todas.getOrNull(linea) ?: return null
    val texto = todas.subList(linea, minOf(linea + lineas, todas.size)).map { it.second }.filter { it.isNotEmpty() }.joinToString(" / ")
    return LineaEncontrada(texto, primera.first.takeIf { l.sincronizada })
}

object LetrasBiblioteca {
    @Volatile var actual: LetrasBuscables? = null
        private set

    // Cambia con cada índice nuevo: una búsqueda abierta se repite
    var version by mutableIntStateOf(0)
        private set

    val vacia: Boolean get() = actual == null

    private fun indexable(l: LetraGuardada) = LetraIndexable(l.id, lineasGuardadas(l.lineas).map { it.second })

    // El índice al abrir la app: el del archivo si es de las letras que hay ahora (`firma`); si no, se hace
    // entero y se guarda. Bloqueante, como lo demás de aquí: en el hilo de la biblioteca
    fun preparar(tablas: TablasBiblioteca, archivo: AtomicFile, firma: String) {
        val t0 = System.nanoTime()
        val guardado = runCatching { IndiceLetras.deBytes(archivo.readFully(), firma) }.getOrNull()
        publicar(tablas, guardado ?: IndiceLetras.construir(tablas.letras().asSequence().map(::indexable)), if (guardado != null) "leído del archivo" else "hecho entero", t0)
        if (guardado == null) guardar(archivo, firma)
    }

    // Solo cambian las letras de esas canciones (o ya no están)
    fun actualizar(tablas: TablasBiblioteca, ids: Set<Long>) {
        val t0 = System.nanoTime()
        val previo = actual?.indice ?: return
        publicar(tablas, previo.con(tablas.letras(ids).map(::indexable), ids), "${ids.size} cambiadas", t0)
    }

    fun guardar(archivo: AtomicFile, firma: String) {
        val indice = actual?.indice ?: return
        runCatching {
            val salida = archivo.startWrite()
            try { salida.write(indice.aBytes(firma)); archivo.finishWrite(salida) } catch (e: Exception) { archivo.failWrite(salida); throw e }
        }.onFailure { android.util.Log.w("NepantlaBiblioteca", "No se pudo guardar el índice de letras", it) }
    }

    fun olvidar() { actual = null }

    private fun publicar(tablas: TablasBiblioteca, indice: IndiceLetras, como: String, t0: Long) {
        actual = LetrasBuscables(indice) { aciertos ->
            val porId = tablas.letras(aciertos.map { it.id }).associateBy { it.id }
            aciertos.mapNotNull { a -> porId[a.id]?.let { lineaEncontrada(it, a.linea, a.lineas) }?.let { a.id to it } }.toMap()
        }
        version++
        android.util.Log.i("NepantlaBiblioteca", "Índice de letras ($como): ${indice.cantidad} canciones, ${indice.estimarBytes() / 1024} KB · " +
            "${(System.nanoTime() - t0) / 1_000_000} ms")
    }
}
