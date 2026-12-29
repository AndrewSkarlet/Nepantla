package com.project.nepantla

import android.content.Context
import android.provider.DocumentsContract
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// ---------- Audiolibros: marcas a mano y datos para clasificar ----------

object MarcasAudiolibro {
    // Los audiolibros de la última lectura de la biblioteca
    var ids by mutableStateOf<Set<Long>>(emptySet())

    private fun prefs(context: Context) = context.getSharedPreferences("nepantla_audiolibros", Context.MODE_PRIVATE)

    private fun leer(context: Context, clave: String): Set<Long> =
        prefs(context).getStringSet(clave, emptySet()).orEmpty().mapNotNullTo(HashSet()) { it.toLongOrNull() }

    fun marcados(context: Context) = leer(context, "marcados")
    fun quitados(context: Context) = leer(context, "quitados")

    // El archivo es el mismo y tiene otro id (viejo → nuevo)
    fun mudar(context: Context, ids: Map<Long, Long>) {
        val e = prefs(context).edit()
        for (clave in listOf("marcados", "quitados")) {
            val antes = leer(context, clave)
            if (antes.any { it in ids }) e.putStringSet(clave, antes.mudados(ids).mapTo(HashSet()) { it.toString() })
        }
        e.commit()
        LibrosEnCurso.mudar(context, ids)
    }

    // ----- Las carpetas de audiolibros: el id de cada una («primary:Libros») -----

    fun carpetas(context: Context): List<String> = prefs(context).getStringSet("carpetas", emptySet()).orEmpty().sorted()

    // También queda entre las carpetas de música: es la que trae lo que Android no conoce
    fun agregarCarpeta(context: Context, arbol: Uri) {
        val id = runCatching { DocumentsContract.getTreeDocumentId(arbol) }.getOrNull() ?: return
        CarpetasMusica.agregar(context, arbol)
        prefs(context).edit().putStringSet("carpetas", carpetas(context).toSet() + id).apply()
        BibliotecaCompartida.de(context).actualizar()
    }

    // Sus archivos vuelven a la música
    fun quitarCarpeta(context: Context, id: String) {
        prefs(context).edit().putStringSet("carpetas", carpetas(context).toSet() - id).apply()
        BibliotecaCompartida.de(context).actualizar()
    }

    fun marcar(context: Context, canciones: List<Cancion>, esAudiolibro: Boolean) {
        val cambiados = canciones.map { it.id }.toSet()
        val marcados = marcados(context).let { if (esAudiolibro) it + cambiados else it - cambiados }
        val quitados = quitados(context).let { if (esAudiolibro) it - cambiados else it + cambiados }
        prefs(context).edit()
            .putStringSet("marcados", marcados.map { it.toString() }.toSet())
            .putStringSet("quitados", quitados.map { it.toString() }.toSet())
            .apply()
        // La biblioteca se vuelve a repartir entre música y audiolibros
        BibliotecaCompartida.de(context).actualizar()
    }
}

// El botón del panel de selección
class AccionAudiolibro(val quitar: Boolean, val alPulsar: () -> Unit)

fun accionAudiolibro(
    context: Context,
    // ¿Todo lo elegido ya es audiolibro? Entonces el botón lo quita
    quitar: Boolean,
    elegidas: () -> List<Cancion>,
    onHecho: () -> Unit
) = AccionAudiolibro(quitar) {
    val lista = elegidas()
    MarcasAudiolibro.marcar(context, lista, esAudiolibro = !quitar)
    Toast.makeText(context, if (quitar) "Quitado de audiolibros" else "Marcado como audiolibro", Toast.LENGTH_SHORT).show()
    onHecho()
}

// Desde el menú de una canción: la marca, o la quita si ya lo era
fun marcarAudiolibro(context: Context, c: Cancion, onHecho: () -> Unit) = accionAudiolibro(context, c.id in MarcasAudiolibro.ids, { listOf(c) }, onHecho).alPulsar()

fun sonTodasAudiolibros(canciones: List<Cancion>): Boolean =
    canciones.isNotEmpty() && canciones.all { it.id in MarcasAudiolibro.ids }
