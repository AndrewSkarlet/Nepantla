package com.project.nepantla

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// La preferencia vieja «motor_reproduccion» (Core o ExoPlayer, hasta 0.13.0) se borra una vez
class PreferenciaMotorViejaTest {
    // SharedPreferences en memoria: solo lo que usa el borrado
    private class Prefs(val datos: MutableMap<String, Any?>) : SharedPreferences {
        var escrituras = 0
        override fun getAll(): MutableMap<String, *> = datos
        override fun getString(key: String?, defValue: String?) = datos[key] as String? ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?) = defValues
        override fun getInt(key: String?, defValue: Int) = defValue
        override fun getLong(key: String?, defValue: Long) = defValue
        override fun getFloat(key: String?, defValue: Float) = defValue
        override fun getBoolean(key: String?, defValue: Boolean) = defValue
        override fun contains(key: String?) = datos.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            val quitar = mutableSetOf<String>()
            override fun putString(key: String?, value: String?) = this
            override fun putStringSet(key: String?, values: MutableSet<String>?) = this
            override fun putInt(key: String?, value: Int) = this
            override fun putLong(key: String?, value: Long) = this
            override fun putFloat(key: String?, value: Float) = this
            override fun putBoolean(key: String?, value: Boolean) = this
            override fun remove(key: String?) = apply { quitar += key!! }
            override fun clear() = this
            override fun commit(): Boolean { apply(); return true }
            override fun apply() { quitar.forEach(datos::remove); escrituras++ }
        }
    }

    @Test
    fun se_borra_una_vez_y_no_toca_lo_demas() {
        val p = Prefs(mutableMapOf("motor_reproduccion" to "EXOPLAYER", "modo_audio" to "MANUAL"))
        assertTrue(borrarPreferenciaMotorVieja(p))
        assertFalse(p.contains("motor_reproduccion"))
        assertEquals("MANUAL", p.getString("modo_audio", null))
        // La siguiente vez ya no hay nada que borrar: no se escribe
        assertFalse(borrarPreferenciaMotorVieja(p))
        assertEquals(1, p.escrituras)
    }

    @Test
    fun sin_la_preferencia_vieja_no_escribe() {
        val p = Prefs(mutableMapOf("modo_audio" to "AUTOMATICO"))
        assertFalse(borrarPreferenciaMotorVieja(p))
        assertEquals(0, p.escrituras)
    }
}
