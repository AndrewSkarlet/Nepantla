package com.project.nepantla

import android.content.Context
import android.hardware.usb.UsbDevice
import android.provider.Settings
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

// ---------- Cómo estaba el DAC antes de usarlo directo ----------
//
// Al salir bien, Core le devuelve su volumen y su reloj, y esto se borra. Si la app se cerró de golpe, sigue aquí: así se sabe que
// quedó a medias y cómo devolverlo. Fuera de las copias de Android: solo vale en este teléfono y con esta conexión.
//
// Solo vale para la misma conexión del mismo DAC. Android le cambia el nombre al reconectarlo, y entonces ya volvió solo a lo suyo:
// ponerle lo de antes, o lo de otro, podría subirle el volumen de golpe. Los nombres empiezan de nuevo al reiniciar el teléfono, y
// por eso se cuenta también en qué encendido fue.

// `entero`: se tomó también su interfaz de control, y Android se quedó sin él
data class DacEnUso(val nombre: String, val fabricante: Int, val producto: Int, val encendido: Int, val originales: String, val entero: Boolean = true) {
    fun esLaMismaConexion(o: DacEnUso) = nombre == o.nombre && fabricante == o.fabricante && producto == o.producto && encendido == o.encendido

    fun aJson(): String = JSONObject().put("nombre", nombre).put("fabricante", fabricante).put("producto", producto).put("encendido", encendido).put("entero", entero)
        .put("originales", JSONArray(originales)).toString()
}

// null = dañado, o incompleto
fun leerDacEnUso(texto: String): DacEnUso? = runCatching {
    val j = JSONObject(texto)
    DacEnUso(j.getString("nombre"), j.getInt("fabricante"), j.getInt("producto"), j.getInt("encendido"), j.getJSONArray("originales").toString(), j.optBoolean("entero", true))
}.getOrNull()

object RegistroDac {
    private fun archivo(c: Context) = AtomicFile(File(c.applicationContext.noBackupFilesDir, "dac_en_uso.json"))

    // La conexión de ahora. null = Android no dice en qué encendido va, y no se podría comprobar después
    fun de(c: Context, d: UsbDevice, originales: String = "[]"): DacEnUso? {
        val encendido = Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, -1).takeIf { it >= 0 } ?: return null
        return DacEnUso(d.deviceName, d.vendorId, d.productId, encendido, originales)
    }

    fun leer(c: Context): DacEnUso? = runCatching { archivo(c).readFully().decodeToString() }.getOrNull()?.let(::leerDacEnUso)

    fun guardar(c: Context, dac: DacEnUso) {
        val a = archivo(c)
        val s = runCatching { a.startWrite() }.getOrNull() ?: return
        if (runCatching { s.write(dac.aJson().toByteArray()) }.isSuccess) a.finishWrite(s) else a.failWrite(s)
    }

    fun borrar(c: Context) = archivo(c).delete()
}
