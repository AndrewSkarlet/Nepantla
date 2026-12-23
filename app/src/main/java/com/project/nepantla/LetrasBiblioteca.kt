package com.project.nepantla

import android.content.Context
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
    val porCancion = archivos.filter { it.documento != null && extensionDeNombre(it.nombre) in EXTENSIONES_LETRA }.groupBy { clave(it.documento!!) }
    if (porCancion.isEmpty() && firmas.isEmpty()) return emptyList()
    return canciones.mapNotNull { f ->
        val documento = when {
            f.origen == OrigenArchivo.MEDIASTORE -> f.ruta?.let(::idDocumentoDeRuta)
            f.arbol != ARBOL_PREDETERMINADO -> f.ruta
            else -> null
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

    // Rehace el índice con lo guardado. Bloqueante: fuera del hilo principal
    fun reconstruir(tablas: TablasBiblioteca) {
        val t0 = System.nanoTime()
        val indice = IndiceLetras.construir(tablas.letras().asSequence().map { l -> LetraIndexable(l.id, lineasGuardadas(l.lineas).map { it.second }) })
        actual = LetrasBuscables(indice) { aciertos ->
            val porId = tablas.letras(aciertos.map { it.id }).associateBy { it.id }
            aciertos.mapNotNull { a -> porId[a.id]?.let { lineaEncontrada(it, a.linea, a.lineas) }?.let { a.id to it } }.toMap()
        }
        version++
        runCatching {
            android.util.Log.i("NepantlaBiblioteca", "Índice de letras: ${indice.cantidad} canciones, ${indice.estimarBytes() / 1024} KB · " +
                "${(System.nanoTime() - t0) / 1_000_000} ms")
        }
    }

    // Se acaba de leer la letra de una canción para mostrarla: si no es la guardada, se corrige solo esa.
    // No espera: la letra se muestra ya
    fun alLeer(context: Context, id: Long, deArchivo: Letra?) {
        val fuente = BibliotecaCompartida.fuente(context)
        fuente.enSegundoPlano {
            if (fuente.tablas.corregirLetraDeArchivo(id, deArchivo?.let { letraParaGuardar(id, it) })) reconstruir(fuente.tablas)
        }
    }
}
