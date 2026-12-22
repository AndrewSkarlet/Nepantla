package com.project.nepantla

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Buscador de perfiles de audio (assets/perfiles_audio.json): se prueba con el archivo real
class PerfilesAudioTest {
    private val perfiles = PerfilesAudio.leer(File("src/main/assets/${PerfilesAudio.ARCHIVO}").readText())

    @Test
    fun el_archivo_tiene_el_perfil_del_g8_con_lineageos() {
        val p = perfiles.single()
        assertEquals("LM-G820", p.modeloEmpiezaCon)
        assertEquals("lineage", p.romContiene)
        assertEquals(16, p.mezcladorBits)
        // Lugar reservado, todavía sin usar
        assertNull(p.rendimiento)
        assertNull(p.hilosDsd)
    }

    @Test
    fun g8_con_lineageos_mezcla_en_16_bits() {
        val p = PerfilesAudio.buscar(perfiles, "LM-G820", "lineage_alphaplus-userdebug 14 AP2A.240905.003 e06c967f7b")
        assertTrue(p!!.mezcladorDe16Bits)
        // Variantes del modelo y mayúsculas
        assertTrue(PerfilesAudio.buscar(perfiles, "LM-G820N", "LINEAGE_alphaplus-userdebug 14")!!.mezcladorDe16Bits)
        assertTrue(PerfilesAudio.buscar(perfiles, " lm-g820um ", "lineage_alphaplus")!!.mezcladorDe16Bits)
    }

    @Test
    fun g8_con_otra_rom_no_tiene_perfil() {
        assertNull(PerfilesAudio.buscar(perfiles, "LM-G820", "QKQ1.200216.002"))
        assertNull(PerfilesAudio.buscar(perfiles, "LM-G820", null))
    }

    @Test
    fun otro_modelo_no_tiene_perfil() {
        assertNull(PerfilesAudio.buscar(perfiles, "motorola edge 60 fusion", "A171VCH.41-15"))
        // Aunque tenga LineageOS
        assertNull(PerfilesAudio.buscar(perfiles, "Pixel 8", "lineage_shiba-userdebug 15"))
        assertNull(PerfilesAudio.buscar(perfiles, null, null))
    }

    @Test
    fun perfil_sin_rom_aplica_a_cualquier_rom_y_el_primero_gana() {
        val lista = PerfilesAudio.leer(
            """{"perfiles":[
                {"id":"a","modelo_empieza_con":"ABC","rom_contiene":"x","mezclador_bits":16},
                {"id":"b","modelo_empieza_con":"ABC","mezclador_bits":32,"hilos_dsd":2},
                {"id":"roto"}
            ]}"""
        )
        assertEquals(listOf("a", "b"), lista.map { it.id })
        assertEquals("a", PerfilesAudio.buscar(lista, "ABC-1", "rom-x")!!.id)
        val b = PerfilesAudio.buscar(lista, "ABC-1", "otra")!!
        assertEquals("b", b.id)
        assertFalse(b.mezcladorDe16Bits)
        assertEquals(2, b.hilosDsd)
    }

    @Test
    fun los_hilos_dsd_del_perfil_llegan_al_motor() {
        val lista = PerfilesAudio.leer(
            """{"perfiles":[
                {"modelo_empieza_con":"UNO","hilos_dsd":1},
                {"modelo_empieza_con":"NULO","hilos_dsd":null},
                {"modelo_empieza_con":"MAL","hilos_dsd":-3}
            ]}"""
        )
        fun hilos(modelo: String) = PerfilesAudio.hilosDsdParaElMotor(PerfilesAudio.buscar(lista, modelo, null))
        assertEquals(1, hilos("UNO"))
        // 0 = los elige el motor
        assertEquals(listOf(0, 0, 0), listOf("NULO", "MAL", "SIN-PERFIL").map(::hilos))
    }

    @Test
    fun json_invalido_no_da_perfiles() {
        assertTrue(PerfilesAudio.leer("no es json").isEmpty())
        assertTrue(PerfilesAudio.leer("{}").isEmpty())
    }

    @Test
    fun el_texto_de_bits_automatico_sale_del_perfil() {
        val g8 = PerfilesAudio.buscar(perfiles, "LM-G820", "lineage")
        assertEquals("El formato del mezclador: 16 bits con dither (perfil medido: LG G8 con LineageOS)", detalleBits(BitsSalida.AUTOMATICO, g8))
        assertEquals("El formato del mezclador: float (sin perfil medido para este teléfono)", detalleBits(BitsSalida.AUTOMATICO, null))
        // Los demás bits no dependen del perfil
        assertEquals(BitsSalida.B32.detalle, detalleBits(BitsSalida.B32, g8))
    }
}
