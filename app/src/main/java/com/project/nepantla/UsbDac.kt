package com.project.nepantla

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.coroutines.resume

// ---------- DAC USB (motor/usb-exclusivo, bloque 1) ----------
//
// Qué es el DAC conectado y qué acepta. Lo entiende Core (motor/src/usb); aquí, lo de Android: el permiso, abrirlo y cerrarlo.
// Todavía no suena. En Nepantla Depuración.

object UsbDac {
    // Lo último leído, para la pantalla y para «Exportar reporte»
    var informe by mutableStateOf<List<String>>(emptyList())
        private set
    var aviso by mutableStateOf<String?>(null)
        private set
    var ocupado by mutableStateOf(false)
        private set
    private val turno = Mutex()

    private fun manager(c: Context) = c.getSystemService(Context.USB_SERVICE) as? UsbManager
    private fun interfaces(d: UsbDevice): List<UsbInterface> = (0 until d.interfaceCount).map(d::getInterface).filter { it.interfaceClass == UsbConstants.USB_CLASS_AUDIO }
    private fun conectado(c: Context): UsbDevice? = manager(c)?.deviceList?.values?.firstOrNull { interfaces(it).isNotEmpty() }

    // `preguntar`: además de leer lo que declara, preguntarle sus frecuencias y su volumen. Hay que quitárselo un momento a Android. En el hilo principal
    suspend fun leer(c: Context, preguntar: Boolean) {
        if (!turno.tryLock()) return
        ocupado = true
        aviso = null
        try {
            val app = c.applicationContext
            val d = conectado(app) ?: return fallo("No hay ningún DAC USB conectado")
            if (preguntar && ReproductorNepantla.activo?.get()?.playWhenReady == true) { aviso = "Pausa la música primero: el DAC se le quita un momento a Android"; return }
            if (!permitido(app, d)) return fallo("Sin permiso para usar el DAC. Si lo diste, revisa que el micrófono no esté apagado en los ajustes de privacidad de Android")
            val (lineas, queja) = withContext(Dispatchers.IO) { runCatching { abrir(app, d, preguntar) }.getOrElse { emptyList<String>() to "No se pudo leer el DAC (${it.javaClass.simpleName})" } }
            informe = lineas
            aviso = queja
            DiagnosticoReproduccion.registrar("USB", if (queja == null) NivelDiag.INFO else NivelDiag.ADVERTENCIA, "DAC_USB", queja ?: lineas.take(2).joinToString(" · "))
        } finally {
            ocupado = false
            turno.unlock()
        }
    }

    private fun fallo(texto: String) { informe = emptyList(); aviso = texto }

    // Lo que se muestra, y la queja si algo salió mal
    private fun abrir(app: Context, d: UsbDevice, preguntar: Boolean): Pair<List<String>, String?> {
        val con = manager(app)?.openDevice(d) ?: return emptyList<String>() to "Android no dejó abrir el DAC"
        try {
            val bytes = con.rawDescriptors ?: return emptyList<String>() to "El DAC no dijo qué es"
            val nombre = d.productName?.trim()?.ifEmpty { null } ?: "DAC USB"
            val leido = MotorNepantla.usbLeer(bytes) ?: return emptyList<String>() to "El motor no está disponible"
            if (!preguntar || leido.has("error")) return textoDac(nombre, leido) to leido.optJSONObject("error")?.optString("mensaje")
            val control = leido.getJSONObject("dac").getInt("interfaz_control")
            val orden = ordenDeToma(interfaces(d).map { it.id }, control)
            val porId = interfaces(d).associateBy { it.id }
            val tomadas = ArrayList<UsbInterface>()
            val respuesta = try {
                if (orden.all { id -> con.claimInterface(porId.getValue(id), true).also { if (it) tomadas += porId.getValue(id) } }) MotorNepantla.usbLeer(bytes, con.fileDescriptor) else null
            } finally {
                // Al revés, con la de control al final: Android arma otra vez su tarjeta al recuperar esa
                tomadas.asReversed().forEach { con.releaseInterface(it) }
            }
            val vuelta = MotorNepantla.usbDevolver(con.fileDescriptor, control, orden)
            // Android tarda un poco en notar que se fue, y otro en volver a verlo como salida
            Thread.sleep(1_000)
            var loVe = veSalidaUsb(app)
            for (i in 0 until 10) { if (loVe) break; Thread.sleep(200); loVe = veSalidaUsb(app) }
            val queja = when {
                !devueltoBien(vuelta) || !loVe -> "Android no recuperó el DAC: desconéctalo y vuelve a conectarlo"
                respuesta == null -> "Android no soltó el DAC"
                else -> null
            }
            return textoDac(nombre, respuesta ?: leido) + textoVuelta(vuelta, loVe) to queja
        } finally { con.close() }
    }

    private fun veSalidaUsb(app: Context): Boolean =
        app.getSystemService(android.media.AudioManager::class.java)?.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
            .any { it.type == ReglaSalida.USB_DISPOSITIVO || it.type == ReglaSalida.USB_DIADEMA }

    private suspend fun permitido(app: Context, d: UsbDevice): Boolean {
        val m = manager(app) ?: return false
        if (m.hasPermission(d)) return true
        return suspendCancellableCoroutine { sigue ->
            val oyente = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    runCatching { app.unregisterReceiver(this) }
                    // Se le pregunta a Android, no a lo que traiga el aviso
                    if (sigue.isActive) sigue.resume(m.hasPermission(d))
                }
            }
            ContextCompat.registerReceiver(app, oyente, IntentFilter(PERMISO), ContextCompat.RECEIVER_NOT_EXPORTED)
            sigue.invokeOnCancellation { runCatching { app.unregisterReceiver(oyente) } }
            // Android le agrega la respuesta: tiene que poder cambiarse. Con el paquete puesto, solo llega a esta app
            val cambiable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            m.requestPermission(d, PendingIntent.getBroadcast(app, 0, Intent(PERMISO).setPackage(app.packageName), cambiable))
        }
    }

    private const val PERMISO = "com.project.nepantla.PERMISO_USB"
}

// Todas las del audio, y la de control primero. Si se tomara solo una, el controlador de Android se quedaría a medias y no
// podría volver a usar el DAC
fun ordenDeToma(interfaces: List<Int>, control: Int): List<Int> = interfaces.distinct().sortedBy { if (it == control) -1 else it }

// El controlador de audio de Linux, el que usa Android
private const val CONTROLADOR = "snd-usb-audio"

fun devueltoBien(j: JSONObject?): Boolean =
    j?.optString("reinicio") == "RECONECTADO" || j?.optString("controlador") == CONTROLADOR && (j.optJSONArray("sueltas")?.length() ?: 0) == 0

private fun textoReinicio(j: JSONObject?): String? = j?.optJSONObject("reinicio")?.let { "no se pudo reiniciar (${it.optString("FALLO")})" }
    ?: when (j?.optString("reinicio")) { "HECHO" -> "reiniciado"; "RECONECTADO" -> "se volvió a conectar"; else -> null }

// Cómo quedó después de devolverlo: separa si falló Linux o Android
fun textoVuelta(j: JSONObject?, loVe: Boolean): List<String> {
    val quien = if (j == null || j.has("error") && !j.has("controlador")) "no se pudo comprobar" else if (j.isNull("controlador")) "sin controlador" else j.optString("controlador")
    val sueltas = j?.optJSONArray("sueltas")?.let { l -> (0 until l.length()).map { l.optInt(it) } }.orEmpty()
    return listOf(
        listOfNotNull(
            "Al devolverlo: " + listOfNotNull(textoReinicio(j), quien.takeIf { j?.optString("reinicio") != "RECONECTADO" }).joinToString(" · "), "libres: ${sueltas.joinToString(", ")}".takeIf { sueltas.isNotEmpty() }, j?.optInt("intentos")?.takeIf { it > 0 }?.let { "$it intentos" },
            j?.takeIf { !it.isNull("error") && it.has("controlador") }?.optString("error"), if (loVe) "Android lo ve" else "Android no lo ve"
        ).joinToString(" · ")
    )
}

private fun JSONArray?.lista(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
private fun dB(v: Double) = String.format(Locale.US, "%.1f dB", v).replace('-', '−')

// Lo que dijo Core, en palabras. Vacío si no se pudo leer
fun textoDac(nombre: String, j: JSONObject): List<String> {
    val d = j.optJSONObject("dac") ?: return emptyList()
    val consulta = j.optJSONObject("consulta")
    val c = j.optJSONObject("compatible")
    val veredicto = when { c == null || c.isNull("si") -> "Todavía no se sabe si sirve"; c.optBoolean("si") -> "Sirve para el modo exclusivo"; else -> "No sirve para el modo exclusivo" }
    fun hexa(k: String) = String.format(Locale.US, "%04X", d.optInt(k))
    return buildList {
        add("$nombre · ${d.optString("clase").replace("Uac", "USB Audio ")} · ${hexa("fabricante")}:${hexa("producto")}")
        add("$veredicto: ${c?.optString("motivo")}")
        d.optJSONArray("salidas").lista().forEach { s ->
            val formato = when (s.optString("formato")) { "PCM" -> "${s.optInt("bits")} bits"; "FLOTANTE" -> "${s.optInt("bits")} bits flotante"; "DSD" -> "DSD"; else -> "otro formato" }
            val ritmo = when (s.optJSONObject("extremo")?.optString("sincronia")) {
                "ASINCRONO" -> "el DAC lleva el ritmo" + if (s.isNull("retorno")) ", sin retorno" else ""
                "ADAPTATIVO" -> "el DAC sigue al teléfono"
                "SINCRONO" -> "va con el reloj del USB"
                else -> "no dice quién lleva el ritmo"
            }
            add("Salida ${s.optInt("interfaz")}.${s.optInt("alterno")}: $formato, ${s.optInt("canales")} canales, ${textoFrecuencias(s, consulta)}; $ritmo")
        }
        val volumen = consulta?.optJSONArray("volumen").lista()
        val tiene = d.optJSONArray("salidas").lista().any { s -> s.optJSONArray("volumen").lista().any { (it.optJSONArray("canales")?.length() ?: 0) > 0 } }
        volumen.forEach { v ->
            val canal = v.optInt("canal").let { if (it == 0) "de todos los canales" else "del canal $it" }
            val ahora = if (v.isNull("actual_db")) "en silencio" else "en ${dB(v.optDouble("actual_db"))}"
            add("Volumen $canal: $ahora, de ${dB(v.optDouble("minimo_db"))} a ${dB(v.optDouble("maximo_db"))}" + if (v.optBoolean("silenciado")) ", silenciado" else "")
        }
        if (volumen.isEmpty()) add(if (tiene) "Tiene su propio volumen" else "Sin volumen propio: lo bajaría Nepantla")
        if (d.optBoolean("graba")) add("También tiene micrófono, que no se usa")
        consulta?.optJSONArray("errores")?.let { e -> (0 until e.length()).forEach { add("No contestó: ${e.optString(it)}") } }
    }
}

private fun textoFrecuencias(salida: JSONObject, consulta: JSONObject?): String {
    fun rango(a: Int, b: Int) = if (a == b) textoKhz(a) else "de ${textoKhz(a)} a ${textoKhz(b)}"
    // Core manda {"LISTA":[…]}, {"RANGO":{…}}, {"DEL_RELOJ":n} o "NO_DICE"
    val f = salida.optJSONObject("frecuencias") ?: return "no dice sus frecuencias"
    f.optJSONArray("LISTA")?.let { l -> return (0 until l.length()).joinToString(", ") { textoKhz(l.optInt(it)) } }
    f.optJSONObject("RANGO")?.let { return rango(it.optInt("minima"), it.optInt("maxima")) }
    val rangos = consulta?.optJSONObject("relojes")?.optJSONObject(f.optInt("DEL_RELOJ").toString())?.optJSONArray("rangos") ?: return "frecuencias por preguntar"
    return (0 until rangos.length()).mapNotNull { rangos.optJSONArray(it) }.joinToString(", ") { rango(it.optInt(0), it.optInt(1)) }
}
