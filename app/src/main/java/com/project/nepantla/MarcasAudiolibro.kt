package com.project.nepantla

import android.content.Context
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

fun sonTodasAudiolibros(canciones: List<Cancion>): Boolean =
    canciones.isNotEmpty() && canciones.all { it.id in MarcasAudiolibro.ids }

// Ruta y género de cada canción, para las reglas
fun datosDeArchivos(context: Context, canciones: List<Cancion>): Map<Long, DatosDeArchivo> {
    val datos = HashMap<Long, DatosDeArchivo>(canciones.size)
    // Lo que Core encontró fuera de MediaStore: la ruta está en su dirección
    canciones.filter { UrisCanciones.esPropia(it.id) }.forEach {
        datos[it.id] = DatosDeArchivo(Uri.decode(it.uri.toString()), null)
    }
    val columnas = listOfNotNull(
        MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DATA, "genre".takeIf { Build.VERSION.SDK_INT >= 30 }
    ).toTypedArray()
    runCatching {
        context.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, columnas, null, null, null)?.use { c ->
            val iId = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val iRuta = c.getColumnIndex(MediaStore.Audio.Media.DATA)
            val iGenero = c.getColumnIndex("genre")
            while (c.moveToNext()) {
                datos[c.getLong(iId)] = DatosDeArchivo(
                    if (iRuta >= 0) c.getString(iRuta) else null,
                    if (iGenero >= 0) c.getString(iGenero) else null
                )
            }
        }
    }
    return datos
}
