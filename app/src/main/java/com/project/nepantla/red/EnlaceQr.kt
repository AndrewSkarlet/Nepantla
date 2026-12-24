package com.project.nepantla.red

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.net.InetAddress
import java.net.URLDecoder
import java.net.URLEncoder

// ---------- El QR ----------
//
// Lleva todo para conectar aunque la búsqueda no encuentre el teléfono: dónde está, qué llave tiene y un secreto que sirve
// una vez. Es un enlace: lo abre la cámara del teléfono, y si no puede, el lector de la app (LectorQr.kt). Como cualquier página web puede poner un
// enlace igual, abrirlo no empareja: hay que aceptarlo en la app.

data class EnlaceQr(val id: String, val nombre: String, val direcciones: List<Direccion>, val permiso: Permiso, val secreto: String) {
    fun texto(): String = "$PREFIJO?v=1&id=$id&en=${direcciones.joinToString(",") { it.texto() }}&para=${permiso.clave}&s=$secreto" +
        "&n=${URLEncoder.encode(nombre, "UTF-8")}"

    companion object {
        const val PREFIJO = "nepantla://emparejar"
        private val FORMA_SECRETO = Regex("[A-Za-z0-9_-]{22}")

        fun de(texto: String?, permitida: (InetAddress) -> Boolean = ::esDeRedLocal): EnlaceQr? {
            if (texto == null || texto.length > 1024 || !texto.startsWith("$PREFIJO?")) return null
            val d = texto.substringAfter('?').split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
            val direcciones = direccionesDeTextos(d["en"].orEmpty().split(','), permitida)
            val permiso = Permiso.de(d["para"])
            val secreto = d["s"].orEmpty()
            if (d["v"] != "1" || !esIdDeTelefono(d["id"]) || direcciones.isEmpty() || permiso == null || !FORMA_SECRETO.matches(secreto)) return null
            return EnlaceQr(d["id"]!!, limpiarNombre(runCatching { URLDecoder.decode(d["n"].orEmpty(), "UTF-8") }.getOrNull()), direcciones, permiso, secreto)
        }
    }
}

// Los cuadros del QR, sin dibujar: `lado` por `lado`, true = oscuro. Ya trae su margen
class CuadrosQr(val lado: Int, private val oscuros: BooleanArray) {
    operator fun get(x: Int, y: Int): Boolean = oscuros[y * lado + x]

    companion object {
        fun de(texto: String): CuadrosQr {
            // Tamaño 0: un punto por cuadro
            val m = QRCodeWriter().encode(texto, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 4, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M))
            return CuadrosQr(m.width, BooleanArray(m.width * m.height) { m[it % m.width, it / m.width] })
        }
    }
}
