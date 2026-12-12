package com.project.nepantla.sonda.mapeo

import android.os.Build
import com.project.nepantla.sonda.acceso.EjecutorShell
import com.project.nepantla.sonda.informe.Privacidad
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** A) Sistema: identidad del teléfono y propiedades de audio. Sin IMEI, número de serie ni cuentas. */
data class InfoSistema(
    val fabricante: String,
    val marca: String,
    val modelo: String,
    val dispositivo: String,
    val producto: String,
    val hardware: String,
    val display: String,
    val fingerprint: String,
    val sdk: Int,
    val version: String,
    val parcheSeguridad: String?,
    val plataforma: String?,
    val socFabricante: String?,
    val socModelo: String?,
    val propiedades: Map<String, String>,
    /** "app" si getprop se leyó como la app; "shizuku"/"root" si se leyó con el shell. */
    val fuentePropiedades: String,
) {
    fun toJson() = JSONObject().apply {
        put("fabricante", fabricante)
        put("marca", marca)
        put("modelo", modelo)
        put("dispositivo", dispositivo)
        put("producto", producto)
        put("hardware", hardware)
        put("display", display)
        put("fingerprint", fingerprint)
        put("sdk", sdk)
        put("version", version)
        put("parcheSeguridad", parcheSeguridad ?: JSONObject.NULL)
        put("plataforma", plataforma ?: JSONObject.NULL)
        put("socFabricante", socFabricante ?: JSONObject.NULL)
        put("socModelo", socModelo ?: JSONObject.NULL)
        put("propiedades", JSONObject(propiedades.toSortedMap() as Map<*, *>))
        put("fuentePropiedades", fuentePropiedades)
    }
}

object Sistema {
    /** Propiedades que se copian: exactas o por prefijo. */
    private val EXACTAS = setOf("ro.board.platform")
    private val PREFIJOS = listOf("ro.vendor.audio.", "ro.audio.", "persist.vendor.audio.", "af.", "vendor.audio.")

    fun leer(ejecutor: EjecutorShell?): InfoSistema {
        // Con shell se ven más propiedades del fabricante (SELinux oculta algunas a las apps)
        var fuente = "app"
        var texto: String? = null
        if (ejecutor != null) {
            val r = ejecutor.ejecutar("getprop", 5_000)
            if (r.completo && r.salida.isNotBlank()) {
                texto = r.salida
                fuente = ejecutor.nivel.clave
            }
        }
        if (texto == null) texto = getpropComoApp()
        val todas = parsearGetprop(texto)
        val propiedades = filtrar(todas).mapValues { Privacidad.enmascararMac(it.value) }
        return InfoSistema(
            fabricante = Build.MANUFACTURER,
            marca = Build.BRAND,
            modelo = Build.MODEL,
            dispositivo = Build.DEVICE,
            producto = Build.PRODUCT,
            hardware = Build.HARDWARE,
            display = Build.DISPLAY,
            fingerprint = Build.FINGERPRINT,
            sdk = Build.VERSION.SDK_INT,
            version = Build.VERSION.RELEASE,
            parcheSeguridad = Build.VERSION.SECURITY_PATCH,
            plataforma = todas["ro.board.platform"],
            socFabricante = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MANUFACTURER else null,
            socModelo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else null,
            propiedades = propiedades,
            fuentePropiedades = fuente,
        )
    }

    private fun getpropComoApp(): String = runCatching {
        val p = ProcessBuilder("getprop").redirectErrorStream(true).start()
        val texto = p.inputStream.bufferedReader().use { it.readText() }
        p.waitFor(5, TimeUnit.SECONDS)
        texto
    }.getOrDefault("")

    /** "[clave]: [valor]" por línea → mapa. */
    fun parsearGetprop(texto: String): Map<String, String> {
        val mapa = linkedMapOf<String, String>()
        val patron = Regex("""^\[([^\]]+)]:\s*\[(.*)]\s*$""")
        texto.lineSequence().forEach { linea ->
            patron.find(linea.trim())?.let { mapa[it.groupValues[1]] = it.groupValues[2] }
        }
        return mapa
    }

    fun filtrar(todas: Map<String, String>): Map<String, String> =
        todas.filterKeys { k -> k in EXACTAS || PREFIJOS.any { k.startsWith(it) } }
}
