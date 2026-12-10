package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

// Nepantla 0.12.0 · bloque 4: nombre del dispositivo de salida para la interfaz
class NombreDispositivoTest {
    private val modelo = "LM-G820"

    @Test
    fun quita_el_prefijo_usb_audio() {
        assertEquals("FiiO KA3", ReglaSalida.nombreMostrado("USB-Audio - FiiO KA3", ReglaSalida.USB_DIADEMA, modelo))
        assertEquals("Apple USB-C to 3.5mm Headphone Jack Adapter",
            ReglaSalida.nombreMostrado("USB-Audio - Apple USB-C to 3.5mm Headphone Jack Adapter", ReglaSalida.USB_DISPOSITIVO, modelo))
        assertEquals("Moondrop Dawn", ReglaSalida.nombreMostrado("  Moondrop Dawn ", ReglaSalida.USB_DIADEMA, modelo))
    }

    @Test
    fun nombre_generico_usa_el_tipo_traducido() {
        assertEquals("Audífonos USB", ReglaSalida.nombreMostrado("USB-Audio - USB Audio", ReglaSalida.USB_DIADEMA, modelo))
        assertEquals("Audífonos USB", ReglaSalida.nombreMostrado("USB Audio", ReglaSalida.USB_DISPOSITIVO, modelo))
        assertEquals("Audífonos USB", ReglaSalida.nombreMostrado("Generic", ReglaSalida.USB_DIADEMA, modelo))
        assertEquals("Audífonos USB", ReglaSalida.nombreMostrado("", ReglaSalida.USB_ACCESORIO, modelo))
        assertEquals("Audífonos con cable", ReglaSalida.nombreMostrado("h2w", ReglaSalida.AUDIFONOS_CABLE, modelo))
        assertEquals("Audífonos con cable", ReglaSalida.nombreMostrado(null, ReglaSalida.DIADEMA_CABLE, modelo))
    }

    @Test
    fun el_modelo_del_telefono_no_es_un_nombre() {
        // Android pone Build.MODEL como nombre del altavoz
        assertEquals("Altavoz", ReglaSalida.nombreMostrado("LM-G820", ReglaSalida.ALTAVOZ, modelo))
        assertEquals("Altavoz", ReglaSalida.nombreMostrado("lm-g820", ReglaSalida.ALTAVOZ, modelo))
        assertEquals("Auricular", ReglaSalida.nombreMostrado(modelo, ReglaSalida.AURICULAR, modelo))
    }

    @Test
    fun bluetooth_conserva_su_nombre_y_si_falta_dice_bluetooth() {
        assertEquals("Galaxy Buds2", ReglaSalida.nombreMostrado("Galaxy Buds2", 8, modelo))
        assertEquals("Bluetooth", ReglaSalida.nombreMostrado("", 8, modelo))
        assertEquals("Bluetooth", ReglaSalida.nombreMostrado(null, 26, modelo))
    }

    @Test
    fun tipo_desconocido() {
        assertEquals("Salida de audio", ReglaSalida.nombreMostrado(null, null, modelo))
        assertEquals("Salida de línea", ReglaSalida.nombreMostrado("", ReglaSalida.LINEA_ANALOGICA, null))
    }

    @Test
    fun la_ruta_lleva_el_nombre_del_dispositivo() {
        val ruta = JSONObject().put("ruta", "DIRECTA").put("frecuencia", 384_000).put("dispositivo", "FiiO KA3")
        assertEquals("Directa 384 kHz · FiiO KA3", textoRuta(ruta))
        // El del detector manda sobre el que Core recibió al abrir
        assertEquals("Directa 384 kHz · Audífonos USB", textoRuta(ruta, "Audífonos USB"))
        assertEquals("Mezclador 48 kHz", textoRuta(JSONObject().put("ruta", "MEZCLADOR").put("frecuencia", 48_000)))
    }

    @Test
    fun texto_del_dispositivo_en_el_laboratorio() {
        val d = JSONObject().put("id", 12).put("tipo", "USB_DIADEMA").put("tipo_codigo", 22)
            .put("nombre", "USB-Audio - Generic").put("nombre_mostrado", "Audífonos USB")
        assertEquals("Audífonos USB · USB_DIADEMA · Android: «USB-Audio - Generic» (id 12)", textoDispositivo(d))
    }
}
