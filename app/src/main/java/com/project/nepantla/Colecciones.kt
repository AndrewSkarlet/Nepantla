package com.project.nepantla

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

// Favoritos y listas de reproducción del usuario.
// Se guardan en el teléfono (SharedPreferences) y la interfaz se actualiza sola
// cada vez que cambian, porque son estados de Compose.
class Colecciones(context: Context) {

    private val prefs = context.getSharedPreferences("nepantla_colecciones", Context.MODE_PRIVATE)

    // Ids de las canciones favoritas
    var favoritos by mutableStateOf(cargarFavoritos())
        private set

    // Nombre de la lista -> ids de sus canciones, en orden
    var listas by mutableStateOf(cargarListas())
        private set

    // ---------- Favoritos ----------

    fun esFavorito(id: Long) = id in favoritos

    fun alternarFavorito(id: Long) {
        favoritos = if (id in favoritos) favoritos - id else favoritos + id
        prefs.edit().putStringSet("favoritos", favoritos.map { it.toString() }.toSet()).apply()
    }

    // ---------- Listas ----------

    fun crearLista(nombre: String): Boolean {
        val limpio = nombre.trim()
        if (limpio.isEmpty() || limpio in listas) return false
        listas = listas + (limpio to emptyList())
        guardarListas()
        return true
    }

    fun borrarLista(nombre: String) {
        listas = listas - nombre
        guardarListas()
    }

    fun agregarALista(nombre: String, id: Long) {
        val actual = listas[nombre] ?: return
        if (id in actual) return
        listas = listas + (nombre to actual + id)
        guardarListas()
    }

    fun quitarDeLista(nombre: String, id: Long) {
        val actual = listas[nombre] ?: return
        listas = listas + (nombre to actual - id)
        guardarListas()
    }

    // ---------- Guardado ----------

    private fun cargarFavoritos(): Set<Long> =
        prefs.getStringSet("favoritos", emptySet())
            ?.mapNotNull { it.toLongOrNull() }
            ?.toSet() ?: emptySet()

    private fun cargarListas(): Map<String, List<Long>> {
        val texto = prefs.getString("listas", null) ?: return emptyMap()
        return try {
            val json = JSONObject(texto)
            json.keys().asSequence().associateWith { nombre ->
                val arreglo = json.getJSONArray(nombre)
                List(arreglo.length()) { i -> arreglo.getLong(i) }
            }
        } catch (e: Exception) {
            emptyMap()
        }
    }

    private fun guardarListas() {
        val json = JSONObject()
        listas.forEach { (nombre, ids) -> json.put(nombre, JSONArray(ids)) }
        prefs.edit().putString("listas", json.toString()).apply()
    }
}
