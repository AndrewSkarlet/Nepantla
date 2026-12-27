package com.project.nepantla

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

// Favoritos y listas de reproducción del usuario.
// Se guardan en el teléfono (SharedPreferences) y la interfaz se actualiza sola
// cada vez que cambian, porque son estados de Compose.
class Colecciones internal constructor(private val prefs: SharedPreferences) {

    constructor(context: Context) : this(context.getSharedPreferences("nepantla_colecciones", Context.MODE_PRIVATE))

    companion object {
        @Volatile private var unica: Colecciones? = null

        // Una para toda la app: si un archivo cambia de id (LoTuyo), la pantalla abierta lo sabe y no guarda encima lo viejo
        fun de(context: Context): Colecciones =
            unica ?: synchronized(this) { unica ?: Colecciones(context.applicationContext).also { unica = it } }
    }

    // Ids de las canciones favoritas
    var favoritos by mutableStateOf(cargarFavoritos())
        private set

    // Nombre de la lista -> ids de sus canciones, en orden
    var listas by mutableStateOf(cargarListas())
        private set

    // Cómo se ordena cada lista (las que no aparecen usan el orden personalizado)
    var ordenes by mutableStateOf(cargarOrdenes())
        private set

    // Las listas con ajustes de sonido propios («Avanzada» en Editar lista)
    var avanzadas by mutableStateOf(prefs.getStringSet("listas_avanzadas", emptySet())?.toSet() ?: emptySet())
        private set

    fun fijarAvanzada(nombre: String, si: Boolean) {
        val nuevas = if (si) avanzadas + nombre else avanzadas - nombre
        if (nuevas == avanzadas) return
        avanzadas = nuevas
        prefs.edit().putStringSet("listas_avanzadas", nuevas).apply()
    }

    // Velocidad, cambio de canción y volumen parejo propios. Las que no aparecen usan los generales
    var sonidos by mutableStateOf(leerSonidos(prefs.getString("sonido_listas", null)))
        private set

    // El reproductor lo aplica a la lista que suena
    var alCambiarSonido: (() -> Unit)? = null

    fun sonido(nombre: String): SonidoDeLista = sonidos[nombre] ?: SonidoDeLista.GENERAL

    fun fijarSonido(nombre: String, sonido: SonidoDeLista) {
        val nuevos = if (sonido == SonidoDeLista.GENERAL) sonidos - nombre else sonidos + (nombre to sonido)
        if (nuevos == sonidos) return
        sonidos = nuevos
        prefs.edit().putString("sonido_listas", escribirSonidos(nuevos)).apply()
        alCambiarSonido?.invoke()
    }

    fun orden(nombre: String): CriterioOrden = ordenes[nombre] ?: CriterioOrden.PERSONALIZADO

    fun fijarOrden(nombre: String, criterio: CriterioOrden) {
        ordenes = if (criterio == CriterioOrden.PERSONALIZADO) ordenes - nombre else ordenes + (nombre to criterio)
        guardarOrdenes()
    }

    // ---------- Favoritos ----------

    fun esFavorito(id: Long) = id in favoritos

    fun alternarFavorito(id: Long) {
        favoritos = if (id in favoritos) favoritos - id else favoritos + id
        guardarFavoritos()
    }

    // Varias a la vez (selección, álbum): favoritas todas (true) o ninguna (false).
    // Mismo resultado que alternar una por una las que no tienen ya ese estado, pero con
    // UNA sola escritura (antes: una copia del conjunto y una escritura por canción).
    fun fijarFavoritos(ids: Collection<Long>, favorito: Boolean) {
        val nuevo = if (favorito) favoritos + ids else favoritos - ids.toHashSet()
        if (nuevo == favoritos) return
        favoritos = nuevo
        guardarFavoritos()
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
        fijarOrden(nombre, CriterioOrden.PERSONALIZADO)
        fijarAvanzada(nombre, false)
        fijarSonido(nombre, SonidoDeLista.GENERAL)
    }

    // Cambia el nombre conservando su sitio entre las listas
    fun renombrarLista(viejo: String, nuevo: String): Boolean {
        val limpio = nuevo.trim()
        if (limpio.isEmpty() || (limpio != viejo && limpio in listas) || viejo !in listas) return false
        listas = listas.entries.associate { (if (it.key == viejo) limpio else it.key) to it.value }
        guardarListas()
        val orden = orden(viejo)
        fijarOrden(viejo, CriterioOrden.PERSONALIZADO)
        fijarOrden(limpio, orden)
        if (viejo in avanzadas) { fijarAvanzada(viejo, false); fijarAvanzada(limpio, true) }
        if (limpio != viejo) {
            val sonido = sonido(viejo)
            fijarSonido(viejo, SonidoDeLista.GENERAL)
            fijarSonido(limpio, sonido)
        }
        return true
    }

    // Deja la lista exactamente con estas canciones y en este orden
    fun fijarLista(nombre: String, ids: List<Long>) {
        if (nombre !in listas) return
        listas = listas + (nombre to ids.distinct())
        guardarListas()
    }

    fun agregarALista(nombre: String, id: Long) {
        val actual = listas[nombre] ?: return
        if (id in actual) return
        listas = listas + (nombre to actual + id)
        guardarListas()
    }

    // Varias a la vez (un álbum, una selección, la fila completa). Mismo resultado que
    // agregarALista() una por una: se añaden al final, en orden, sin repetir las que ya
    // están (ni las repetidas en `ids`). Antes: cada canción recorría la lista, la copiaba
    // y volvía a escribir TODAS las listas (O(n²)); ahora una pasada y una escritura.
    fun agregarALista(nombre: String, ids: List<Long>) {
        val actual = listas[nombre] ?: return
        val presentes = actual.toHashSet()
        val nuevos = ids.filter { presentes.add(it) }
        if (nuevos.isEmpty()) return
        listas = listas + (nombre to actual + nuevos)
        guardarListas()
    }

    // Varias a la vez, con una sola escritura
    fun quitarDeLista(nombre: String, ids: Collection<Long>) {
        val actual = listas[nombre] ?: return
        val fuera = ids.toHashSet()
        if (actual.none { it in fuera }) return
        listas = listas + (nombre to actual.filter { it !in fuera })
        guardarListas()
    }

    fun quitarDeLista(nombre: String, id: Long) {
        val actual = listas[nombre] ?: return
        listas = listas + (nombre to actual - id)
        guardarListas()
    }

    // El archivo es el mismo y tiene otro id (viejo → nuevo)
    fun mudar(ids: Map<Long, Long>) {
        val nuevos = favoritos.mudados(ids).toSet()
        if (nuevos != favoritos) { favoritos = nuevos; guardarFavoritos() }
        val otras = listas.mapValues { (_, l) -> l.mudados(ids).distinct() }
        if (otras != listas) { listas = otras; guardarListas() }
        // Que esté en el disco antes de dar la mudanza por hecha
        prefs.edit().commit()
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

    private fun cargarOrdenes(): Map<String, CriterioOrden> {
        val texto = prefs.getString("ordenes", null) ?: return emptyMap()
        return try {
            val json = JSONObject(texto)
            json.keys().asSequence().associateWith { CriterioOrden.deNombre(json.getString(it)) }
        } catch (e: Exception) {
            emptyMap()
        }
    }

    private fun guardarOrdenes() {
        val json = JSONObject()
        ordenes.forEach { (nombre, criterio) -> json.put(nombre, criterio.name) }
        prefs.edit().putString("ordenes", json.toString()).apply()
    }

    private fun guardarFavoritos() {
        prefs.edit().putStringSet("favoritos", favoritos.map { it.toString() }.toSet()).apply()
    }

    private fun guardarListas() {
        val json = JSONObject()
        listas.forEach { (nombre, ids) -> json.put(nombre, JSONArray(ids)) }
        prefs.edit().putString("listas", json.toString()).apply()
    }
}
