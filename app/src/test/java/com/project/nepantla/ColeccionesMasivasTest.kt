package com.project.nepantla

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

// Bloque 0.11.0 A4: favoritos y listas en bloque con UNA escritura, con exactamente el
// mismo resultado y el mismo formato guardado que hacerlo canción por canción.

// SharedPreferences en memoria (lo mínimo que usa Colecciones)
internal class PrefsEnMemoria(val datos: MutableMap<String, Any?> = mutableMapOf()) : SharedPreferences {
    var escrituras = 0
    override fun getAll(): MutableMap<String, *> = datos
    override fun getString(key: String?, defValue: String?) = datos[key] as String? ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?) = (datos[key] as Set<String>?)?.toMutableSet() ?: defValues
    override fun getInt(key: String?, defValue: Int) = defValue
    override fun getLong(key: String?, defValue: Long) = defValue
    override fun getFloat(key: String?, defValue: Float) = defValue
    override fun getBoolean(key: String?, defValue: Boolean) = defValue
    override fun contains(key: String?) = datos.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        val cambios = mutableMapOf<String, Any?>()
        override fun putString(key: String?, value: String?) = apply { cambios[key!!] = value }
        override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { cambios[key!!] = values?.toSet() }
        override fun putInt(key: String?, value: Int) = this
        override fun putLong(key: String?, value: Long) = this
        override fun putFloat(key: String?, value: Float) = this
        override fun putBoolean(key: String?, value: Boolean) = this
        override fun remove(key: String?) = apply { cambios[key!!] = null }
        override fun clear() = this
        override fun commit(): Boolean { apply(); return true }
        override fun apply() { datos.putAll(cambios); escrituras++ }
    }
}

class ColeccionesMasivasTest {

    // Lo que hacían Biblioteca, Álbum y el reproductor antes (una por una)
    private fun favoritosUnaPorUna(c: Colecciones, ids: List<Long>) {
        val quitar = ids.all { c.esFavorito(it) }
        ids.forEach { if (c.esFavorito(it) == quitar) c.alternarFavorito(it) }
    }
    private fun favoritosEnBloque(c: Colecciones, ids: List<Long>) {
        val quitar = ids.all { c.esFavorito(it) }
        c.fijarFavoritos(ids, favorito = !quitar)
    }

    private fun estadoGuardado(p: PrefsEnMemoria): Pair<Any?, Any?> = p.datos["favoritos"] to p.datos["listas"]

    @Test
    fun favoritos_en_bloque_dan_el_mismo_resultado_y_formato() {
        val azar = Random(2026)
        repeat(300) { ronda ->
            val inicial = (1..azar.nextInt(0, 40)).map { azar.nextLong(1, 60).toString() }.toSet()
            val a = PrefsEnMemoria(mutableMapOf("favoritos" to inicial)); val b = PrefsEnMemoria(mutableMapOf("favoritos" to inicial))
            val ca = Colecciones(a); val cb = Colecciones(b)
            // A veces todas ya favoritas (quitar), a veces mezcla (agregar), con repetidas
            val ids = if (azar.nextBoolean() && inicial.isNotEmpty()) inicial.map { it.toLong() }.shuffled(azar).take(azar.nextInt(1, inicial.size + 1))
                else (1..azar.nextInt(0, 30)).map { azar.nextLong(1, 60) }
            favoritosUnaPorUna(ca, ids)
            favoritosEnBloque(cb, ids)
            assertEquals("ronda $ronda", ca.favoritos, cb.favoritos)
            assertEquals("ronda $ronda (orden)", ca.favoritos.toList(), cb.favoritos.toList())
            assertEquals("ronda $ronda (guardado)", estadoGuardado(a), estadoGuardado(b))
            // Lo guardado se lee igual en un arranque nuevo
            assertEquals(Colecciones(a).favoritos, Colecciones(b).favoritos)
        }
    }

    @Test
    fun agregar_a_lista_en_bloque_da_el_mismo_resultado_y_formato() {
        val azar = Random(7)
        repeat(300) { ronda ->
            val json = org.json.JSONObject()
            json.put("Viaje", org.json.JSONArray((1..azar.nextInt(0, 15)).map { azar.nextLong(1, 40) }.distinct()))
            json.put("Otra", org.json.JSONArray(listOf(3L, 1L)))
            val texto = json.toString()
            val a = PrefsEnMemoria(mutableMapOf("listas" to texto)); val b = PrefsEnMemoria(mutableMapOf("listas" to texto))
            val ca = Colecciones(a); val cb = Colecciones(b)
            val nombre = if (azar.nextInt(10) == 0) "No existe" else "Viaje"
            val ids = (1..azar.nextInt(0, 60)).map { azar.nextLong(1, 40) } // con repetidas y ya presentes
            ids.forEach { ca.agregarALista(nombre, it) }
            cb.agregarALista(nombre, ids)
            assertEquals("ronda $ronda", ca.listas, cb.listas)
            assertEquals("ronda $ronda (guardado)", estadoGuardado(a), estadoGuardado(b))
            assertEquals(Colecciones(a).listas, Colecciones(b).listas)
        }
    }

    @Test
    fun guardar_la_fila_completa_escribe_una_sola_vez() {
        val p = PrefsEnMemoria(mutableMapOf("listas" to """{"Fila":[]}"""))
        val c = Colecciones(p)
        val fila = (1L..5000L).toList()
        c.agregarALista("Fila", fila)
        assertEquals(1, p.escrituras)
        assertEquals(fila, c.listas["Fila"])
        // Volver a guardarla (todas ya están): no escribe
        c.agregarALista("Fila", fila)
        assertEquals(1, p.escrituras)

        val f = PrefsEnMemoria()
        val cf = Colecciones(f)
        cf.fijarFavoritos((1L..300L).toList(), favorito = true)
        assertEquals(1, f.escrituras)
        cf.fijarFavoritos((1L..300L).toList(), favorito = true) // sin cambios: sin escritura
        assertEquals(1, f.escrituras)
        cf.fijarFavoritos((1L..300L).toList(), favorito = false)
        assertEquals(2, f.escrituras)
        assertEquals(emptySet<Long>(), cf.favoritos)
    }
}
