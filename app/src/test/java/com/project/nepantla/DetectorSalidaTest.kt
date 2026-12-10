package com.project.nepantla

import com.project.nepantla.ReglaSalida.Perfil
import com.project.nepantla.ReglaSalida.Ruta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Nepantla 0.12.0 · bloque 2: regla del detector de salida, con los perfiles que
// anuncian los teléfonos medidos (docs/DumpsAudio)
class DetectorSalidaTest {
    private val estereo = listOf(0xC)
    private val mp3 = 9
    private val aacLc = 10

    // G8 con audífonos: direct_pcm + dop + offload + voip_rx (Android los entrega mezclados)
    private val g8 = listOf(
        Perfil(ReglaSalida.PCM_16, listOf(32_000, 48_000, 64_000, 88_200, 96_000, 128_000, 176_400, 192_000), estereo),
        Perfil(ReglaSalida.PCM_24_EMPACADO, listOf(32_000, 44_100, 48_000, 64_000, 88_200, 96_000, 128_000, 176_400, 192_000, 352_800, 384_000), estereo),
        Perfil(ReglaSalida.PCM_32, listOf(32_000, 44_100, 48_000, 64_000, 88_200, 96_000, 128_000, 176_400, 192_000, 352_800, 384_000), estereo),
        Perfil(ReglaSalida.PCM_32, listOf(176_400, 352_800), estereo), // dop
        Perfil(mp3, listOf(32_000, 44_100, 48_000), estereo),
        Perfil(ReglaSalida.PCM_16, listOf(8_000, 16_000, 32_000, 48_000), listOf(0x4, 0xC)) // voip_rx
    )

    // Motorola con EarPods USB: solo compress_offload es DIRECT (sin PCM)
    private val moto = listOf(
        Perfil(mp3, listOf(8_000, 44_100, 48_000), estereo),
        Perfil(aacLc, listOf(44_100, 48_000, 96_000), estereo)
    )

    @Test
    fun g8Familia48VaDirectoA384SinVolumenDigital() {
        val p = ReglaSalida.proponer(g8, mezcladorHz = 48_000, familia44 = false, tipoDispositivo = ReglaSalida.AUDIFONOS_CABLE)
        assertEquals(Ruta.DIRECTA, p.ruta)
        assertEquals(384_000, p.frecuencia)
        assertEquals(ExperimentoSalida.Formato.ENTERO_32, p.formato)
        assertEquals(ExperimentoSalida.Rendimiento.NINGUNO, p.rendimiento)
        assertFalse(p.volumenEnCore)
        assertTrue(p.advertencias.isEmpty())
    }

    @Test
    fun g8Familia44VaDirectoA3528YAvisaDelPerfilDop() {
        val p = ReglaSalida.proponer(g8, mezcladorHz = 48_000, familia44 = true, tipoDispositivo = ReglaSalida.AUDIFONOS_CABLE)
        assertEquals(Ruta.DIRECTA, p.ruta)
        assertEquals(352_800, p.frecuencia)
        assertTrue(p.advertencias.any { "DoP" in it })
    }

    @Test
    fun motoVaAlMezcladorA48EnteroConBajaLatenciaYVolumenEnCore() {
        val p = ReglaSalida.proponer(moto, mezcladorHz = 48_000, familia44 = true, tipoDispositivo = ReglaSalida.USB_DIADEMA)
        assertEquals(Ruta.MEZCLADOR, p.ruta)
        assertEquals(48_000, p.frecuencia)
        assertEquals(ExperimentoSalida.Formato.ENTERO_32, p.formato)
        assertEquals(ExperimentoSalida.Rendimiento.BAJA_LATENCIA, p.rendimiento)
        assertTrue(p.volumenEnCore)
    }

    @Test
    fun soloPcm24AltoNoCuentaPorqueNoSeHaProbado() {
        val p = ReglaSalida.proponer(listOf(Perfil(ReglaSalida.PCM_24_EMPACADO, listOf(384_000), estereo)), 48_000, false, ReglaSalida.AUDIFONOS_CABLE)
        assertEquals(Ruta.MEZCLADOR, p.ruta)
    }

    @Test
    fun siFaltaLaDeLaFamiliaUsaLaOtraAlta() {
        val p = ReglaSalida.proponer(listOf(Perfil(ReglaSalida.PCM_32, listOf(96_000, 384_000), estereo)), 48_000, familia44 = true, tipoDispositivo = ReglaSalida.USB_DIADEMA)
        assertEquals(Ruta.DIRECTA, p.ruta)
        assertEquals(384_000, p.frecuencia)
    }

    @Test
    fun listaVaciaOSinConsultaVanAlMezclador() {
        val vacia = ReglaSalida.proponer(emptyList(), 44_100, false, ReglaSalida.AUDIFONOS_CABLE)
        assertEquals(Ruta.MEZCLADOR, vacia.ruta)
        assertEquals(44_100, vacia.frecuencia)
        assertTrue(vacia.advertencias.any { "efecto" in it })
        val sinApi = ReglaSalida.proponer(null, null, false, null)
        assertEquals(Ruta.MEZCLADOR, sinApi.ruta)
        assertEquals(48_000, sinApi.frecuencia)
    }

    @Test
    fun familiaPorFrecuenciaDelArchivo() {
        listOf(22_050, 44_100, 88_200, 176_400, 352_800).forEach { assertTrue("$it", ReglaSalida.esFamilia44(it)) }
        listOf(32_000, 48_000, 96_000, 192_000, 384_000).forEach { assertFalse("$it", ReglaSalida.esFamilia44(it)) }
    }

    // Bloque 2c: en el altavoz del G8 el hilo DIRECT no suena (fallo del HAL): siempre el mezclador
    @Test
    fun altavozVaAlMezcladorAunqueHayaPerfilDirectoYLoExplica() {
        val p = ReglaSalida.proponer(g8, mezcladorHz = 48_000, familia44 = true, tipoDispositivo = ReglaSalida.ALTAVOZ)
        assertEquals(Ruta.MEZCLADOR, p.ruta)
        assertEquals(48_000, p.frecuencia)
        assertEquals(ExperimentoSalida.Rendimiento.BAJA_LATENCIA, p.rendimiento)
        assertTrue(p.volumenEnCore)
        assertTrue(p.motivos.joinToString(), p.motivos.any { "altavoz" in it && "audífonos con cable" in it })
        assertTrue(p.motivos.any { "HAL" in it })
    }

    @Test
    fun auricularYDispositivoDesconocidoVanAlMezclador() {
        val auricular = ReglaSalida.proponer(g8, 48_000, false, ReglaSalida.AURICULAR)
        assertEquals(Ruta.MEZCLADOR, auricular.ruta)
        assertTrue(auricular.motivos.any { "auricular" in it })
        val desconocido = ReglaSalida.proponer(g8, 48_000, false, null)
        assertEquals(Ruta.MEZCLADOR, desconocido.ruta)
        assertTrue(desconocido.motivos.any { "No se pudo saber el dispositivo" in it })
        // Bluetooth (8) no está en la lista
        assertEquals(Ruta.MEZCLADOR, ReglaSalida.proponer(g8, 48_000, false, 8).ruta)
    }

    @Test
    fun lineaYUsbAdmitenLaRutaDirecta() {
        listOf(ReglaSalida.DIADEMA_CABLE, ReglaSalida.LINEA_ANALOGICA, ReglaSalida.LINEA_DIGITAL,
            ReglaSalida.USB_DISPOSITIVO, ReglaSalida.USB_ACCESORIO, ReglaSalida.USB_DIADEMA).forEach { tipo ->
            val p = ReglaSalida.proponer(g8, 48_000, false, tipo)
            assertEquals("tipo $tipo", Ruta.DIRECTA, p.ruta)
            assertEquals(384_000, p.frecuencia)
        }
    }
}
