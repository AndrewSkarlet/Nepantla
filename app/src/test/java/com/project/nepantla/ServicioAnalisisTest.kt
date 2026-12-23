package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// 0.28.0: en Android 15 o posterior el análisis no empezaba. ServiceCompat borraba el tipo del servicio
class ServicioAnalisisTest {
    private val manifiesto = File("src/main/AndroidManifest.xml").readText()

    @Test
    fun el_tipo_es_el_de_cada_android_y_esta_en_el_manifiesto() {
        val declarados = Regex("""android:name="\.ServicioAnalisis"[^>]*foregroundServiceType="([^"]+)"""").find(manifiesto)!!.groupValues[1].split('|').toSet()
        // Los números de Android: dataSync = 1, mediaProcessing = 8192
        for ((sdk, tipo, nombre, permiso) in listOf(
            Caso(29, 1, "dataSync", "DATA_SYNC"), Caso(34, 1, "dataSync", "DATA_SYNC"),
            Caso(35, 8192, "mediaProcessing", "MEDIA_PROCESSING"), Caso(37, 8192, "mediaProcessing", "MEDIA_PROCESSING")
        )) {
            assertEquals("Android API $sdk", tipo, tipoDeServicio(sdk))
            assertTrue(nombre, nombre in declarados)
            assertTrue(permiso, "android.permission.FOREGROUND_SERVICE_$permiso\"" in manifiesto)
        }
    }

    private data class Caso(val sdk: Int, val tipo: Int, val nombre: String, val permiso: String)

    // El fallo no se ve sin un teléfono: aquí se cuida que no vuelva la llamada que lo causaba
    @Test
    fun no_se_pone_en_primer_plano_con_ServiceCompat() =
        assertFalse("ServiceCompat.startForeground(" in File("src/main/java/com/project/nepantla/ServicioAnalisis.kt").readText())

    @Test
    fun carga_desde_que_se_pone_el_cable() {
        // Corriente, USB, inalámbrico y base
        for (extra in listOf(1, 2, 4, 8)) assertTrue("$extra", AnalizadorBiblioteca.enchufado(extra))
        assertFalse("con batería", AnalizadorBiblioteca.enchufado(0))
        assertFalse("no se sabe", AnalizadorBiblioteca.enchufado(null))
    }
}
