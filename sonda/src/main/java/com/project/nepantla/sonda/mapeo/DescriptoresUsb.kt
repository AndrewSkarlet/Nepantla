package com.project.nepantla.sonda.mapeo

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import org.json.JSONArray
import org.json.JSONObject

/**
 * Descriptores de los dispositivos USB conectados, con la API pública de UsbManager y SOLO LECTURA: no abre el
 * dispositivo (sin UsbDeviceConnection), no reclama interfaces, no pide permiso y no lee el número de serie.
 *
 * Lo que sí da Android sin abrir: clase/subclase/protocolo del dispositivo y de cada interfaz (con sus
 * configuraciones alternas) y cada endpoint (dirección, tipo, sincronía, tamaño máximo de paquete, intervalo).
 * Lo que NO da: los descriptores propios de la clase de audio (tipo de formato, tasas, bits por muestra), que
 * solo se leen con UsbDeviceConnection.getRawDescriptors(), es decir, abriendo el dispositivo.
 */
object DescriptoresUsb {
    /** Versión de USB Audio según el protocolo de las interfaces de clase audio (0x01). */
    fun versionUac(protocolo: Int): String = when (protocolo) {
        0x00 -> "UAC1"
        0x20 -> "UAC2"
        0x30 -> "UAC3"
        else -> "protocolo 0x%02X".format(protocolo)
    }

    /** Subclase de una interfaz de audio. */
    fun subclaseAudio(subclase: Int): String = when (subclase) {
        1 -> "AudioControl"
        2 -> "AudioStreaming"
        3 -> "MIDIStreaming"
        else -> "subclase $subclase"
    }

    /** bmAttributes de un endpoint: tipo [1:0], sincronía [3:2] y uso [5:4] (isócronos). */
    fun atributosEndpoint(atributos: Int): JSONObject = JSONObject().apply {
        put("tipo", when (atributos and 3) { 0 -> "control"; 1 -> "isócrono"; 2 -> "bulk"; else -> "interrupción" })
        if (atributos and 3 == 1) {
            put("sincronia", when ((atributos shr 2) and 3) { 0 -> "sin sincronía"; 1 -> "asíncrono"; 2 -> "adaptativo"; else -> "síncrono" })
            put("uso", when ((atributos shr 4) and 3) { 0 -> "datos"; 1 -> "realimentación"; 2 -> "datos con realimentación implícita"; else -> "reservado" })
        }
    }

    fun leer(contexto: Context): JSONArray {
        val um = contexto.getSystemService(UsbManager::class.java) ?: return JSONArray()
        return JSONArray(um.deviceList.values.map { dispositivo(it) })
    }

    private fun dispositivo(d: UsbDevice) = JSONObject().apply {
        put("vendorId", "0x%04X".format(d.vendorId))
        put("productId", "0x%04X".format(d.productId))
        put("fabricante", d.manufacturerName ?: JSONObject.NULL)
        put("producto", d.productName ?: JSONObject.NULL)
        put("versionUsb", d.version)
        put("clase", d.deviceClass)
        put("subclase", d.deviceSubclass)
        put("protocolo", d.deviceProtocol)
        val audio = (0 until d.interfaceCount).map { d.getInterface(it) }.filter { it.interfaceClass == UsbConstants.USB_CLASS_AUDIO }
        put("claseAudio", audio.map { versionUac(it.interfaceProtocol) }.distinct().joinToString(", ").ifEmpty { null } ?: JSONObject.NULL)
        put("configuraciones", JSONArray((0 until d.configurationCount).map { i ->
            val c = d.getConfiguration(i)
            JSONObject().apply {
                put("id", c.id)
                put("potenciaMaxMa", c.maxPower)
                put("interfaces", JSONArray((0 until c.interfaceCount).map { j ->
                    val f = c.getInterface(j)
                    JSONObject().apply {
                        put("id", f.id)
                        put("alterna", f.alternateSetting)
                        put("clase", f.interfaceClass)
                        put("subclase", f.interfaceSubclass)
                        put("protocolo", f.interfaceProtocol)
                        if (f.interfaceClass == UsbConstants.USB_CLASS_AUDIO) {
                            put("audio", subclaseAudio(f.interfaceSubclass))
                            put("uac", versionUac(f.interfaceProtocol))
                        }
                        put("nombre", f.name ?: JSONObject.NULL)
                        put("endpoints", JSONArray((0 until f.endpointCount).map { k ->
                            val e = f.getEndpoint(k)
                            atributosEndpoint(e.attributes).apply {
                                put("direccion", "0x%02X".format(e.address))
                                put("sentido", if (e.direction == UsbConstants.USB_DIR_IN) "entrada" else "salida")
                                put("paqueteMax", e.maxPacketSize)
                                put("intervalo", e.interval)
                            }
                        }))
                    }
                }))
            }
        }))
        put("formatosDeAudio", "no disponibles sin abrir el dispositivo (descriptores de clase: getRawDescriptors)")
    }
}
