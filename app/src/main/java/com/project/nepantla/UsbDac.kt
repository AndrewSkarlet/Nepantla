package com.project.nepantla

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.coroutines.resume

// ---------- DAC USB ----------
//
// Qué es el DAC conectado y qué acepta, y el modo exclusivo: Nepantla le manda la música directo. Lo hace Core (motor/src/usb);
// aquí, lo de Android: el permiso, tomarlo y soltarlo. En Nepantla Depuración.
//
// En los teléfonos con MediaTek, quitárselo a Android lo deja mudo hasta reconectarlo (docs/ESTADO-usb.md): ahí se pide al salir, y hasta
// entonces no se deja tocar nada. Con Shizuku se le avisa a Android, y no hace falta el cable (AvisoDac).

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

    // Solo lo que declara: Android no lo suelta y la música no se corta. Quitárselo deja mudo el teléfono hasta reconectarlo (docs/ESTADO-usb.md).
    // En el hilo principal
    suspend fun leer(c: Context) {
        if (!turno.tryLock()) return
        ocupado = true
        aviso = null
        try {
            val app = c.applicationContext
            val d = conectado(app) ?: return fallo("No hay ningún DAC USB conectado")
            if (!permitido(app, d)) return fallo("Sin permiso para usar el DAC. Si lo diste, revisa que el micrófono no esté apagado en los ajustes de privacidad de Android")
            val (lineas, queja) = withContext(Dispatchers.IO) { runCatching { abrir(app, d) }.getOrElse { emptyList<String>() to "No se pudo leer el DAC (${it.javaClass.simpleName})" } }
            informe = lineas
            aviso = queja
            DiagnosticoReproduccion.registrar("USB", if (queja == null) NivelDiag.INFO else NivelDiag.ADVERTENCIA, "DAC_USB", queja ?: lineas.take(2).joinToString(" · "))
        } finally {
            ocupado = false
            turno.unlock()
        }
    }

    // ----- Modo exclusivo -----

    // El nombre del DAC mientras Nepantla lo tiene; null = apagado. Siempre empieza apagado
    var exclusivo by mutableStateOf<String?>(null)
        private set
    // De 0 (mudo) a PASOS_VOLUMEN. Cada entrada empieza bajo
    var volumen by mutableStateOf(VOLUMEN_INICIAL)
        private set
    private class Tomado(val con: UsbDeviceConnection, val dispositivo: UsbDevice, val interfaces: List<UsbInterface>, val app: Context, val oyente: BroadcastReceiver)
    private var tomado: Tomado? = null
    // Lo que contestó Core al entrar: en qué bits y a qué frecuencias se le manda
    private var formato: FormatoDac? = null
    // La ficha del que se tomó, para que la pantalla no siga con la de otro
    private var ficha: List<String> = emptyList()
    // El DAC que se le quitó a Android y no se ha reconectado. Al reconectarlo, Android le pone otro nombre
    private var sinReconectar: String? = null
    val quedaMudo by lazy { quedaMudoAlSalir(Build.HARDWARE, if (Build.VERSION.SDK_INT >= 31) Build.SOC_MANUFACTURER else null) }

    // Prueba, apagada al abrir la app: reiniciar el DAC al salir, por si algo suyo no queda como estaba
    var reiniciarAlSalir by mutableStateOf(false)

    // Android cree que suena, pero el DAC está mudo: mejor en pausa y decirlo. En el hilo principal
    fun faltaReconectar(c: Context): Boolean {
        val nombre = sinReconectar ?: return false
        if (exclusivo != null || !quedaMudo) return false
        val sigue = runCatching { manager(c)?.deviceList?.containsKey(nombre) == true }.getOrDefault(false)
        if (!sigue) sinReconectar = null
        return sigue
    }

    private fun reproductor() = ReproductorNepantla.activo?.get()

    // Bit perfect tomó el DAC, así que al apagarlo también lo suelta. Si ya lo tenía BitperfectXMixed, se vuelve a él
    private var porBitPerfect = false

    // El botón de bit perfect: todo en neutro, y directo al DAC. En el hilo principal
    suspend fun encenderBitPerfect(c: Context) {
        if (exclusivo == null) entrar(c, conBitPerfect = true)
        else if (!ocupado) { porBitPerfect = false; AjustesAudio.fijarBitPerfect(true); reproductor()?.alCambiarUsb() }
    }

    fun apagarBitPerfect() {
        if (porBitPerfect && exclusivo != null) return salir()
        AjustesAudio.fijarBitPerfect(false)
        reproductor()?.alCambiarUsb()
    }

    // BitperfectXMixed: directo al DAC, con los ajustes de siempre. En el hilo principal
    suspend fun encenderXMixed(c: Context) {
        if (exclusivo == null) entrar(c)
        else if (!ocupado) { porBitPerfect = false; AjustesAudio.fijarBitPerfect(false); reproductor()?.alCambiarUsb() }
    }

    // En el hilo principal. Salir de la pantalla no lo deja a medias: el DAC quedaría tomado sin que nadie lo soltara
    suspend fun entrar(c: Context, conBitPerfect: Boolean = false) = withContext(NonCancellable) { tomarElDac(c, conBitPerfect) }

    private suspend fun tomarElDac(c: Context, conBitPerfect: Boolean) {
        if (exclusivo != null || !turno.tryLock()) return
        ocupado = true
        aviso = null
        try {
            val app = c.applicationContext
            val d = conectado(app) ?: return fallo("No hay ningún DAC USB conectado")
            if (!permitido(app, d)) return fallo("Sin permiso para usar el DAC")
            // Que no siga por la bocina al quitárselo a Android
            reproductor()?.pause()
            val nombre = d.productName?.trim()?.ifEmpty { null } ?: "DAC USB"
            val (t, queja) = withContext(Dispatchers.IO) { runCatching { tomar(app, d) }.getOrElse { null to "No se pudo usar el DAC (${it.javaClass.simpleName}). $RECONECTAR" } }
            // Se le haya quitado o no del todo: si sigue conectado, hay que reconectarlo
            if (t == null) { if (queja == null || RECONECTAR in queja) sinReconectar = d.deviceName; return fallo(queja ?: RECONECTAR) }
            tomado = t
            // La ficha pudo quedarse con la de otro DAC
            informe = ficha
            sinReconectar = d.deviceName
            volumen = VOLUMEN_INICIAL
            ContextCompat.registerReceiver(app, t.oyente, IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED), ContextCompat.RECEIVER_EXPORTED)
            exclusivo = nombre
            porBitPerfect = conBitPerfect
            if (conBitPerfect) AjustesAudio.fijarBitPerfect(true)
            DiagnosticoReproduccion.registrar("USB", NivelDiag.INFO, "USB_EXCLUSIVO", "$nombre: directo, ${formato?.let(::textoFormatoDac) ?: "formato desconocido"}")
            reproductor()?.alCambiarUsb()
        } finally {
            ocupado = false
            turno.unlock()
        }
    }

    private fun tomar(app: Context, d: UsbDevice): Pair<Tomado?, String?> {
        val con = manager(app)?.openDevice(d) ?: return null to "Android no dejó abrir el DAC"
        val tomadas = ArrayList<UsbInterface>()
        var bien = false
        try {
            val bytes = con.rawDescriptors ?: return null to "El DAC no dijo qué es"
            val leido = MotorNepantla.usbLeer(bytes)
            val control = leido?.optJSONObject("dac")?.optInt("interfaz_control") ?: return null to "El motor no pudo leer el DAC"
            ficha = textoDac(d.productName?.trim()?.ifEmpty { null } ?: "DAC USB", leido)
            val porId = interfaces(d).associateBy { it.id }
            for (id in ordenDeToma(porId.keys.toList(), control)) {
                if (!con.claimInterface(porId.getValue(id), true)) return null to "Android no soltó el DAC. $RECONECTAR"
                tomadas += porId.getValue(id)
            }
            val estado = MotorNepantla.usbEntrar(bytes, con.fileDescriptor)
            estado?.optJSONObject("error")?.let { return null to "${it.optString("mensaje")}. $RECONECTAR" }
            formato = estado?.let(::formatoDe) ?: return null to "El motor no contestó. $RECONECTAR"
            bien = true
            val oyente = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    // Se mira si sigue, no lo que traiga el aviso
                    if (manager(app)?.deviceList?.containsKey(d.deviceName) != true) salir(seFue = true)
                }
            }
            return Tomado(con, d, tomadas, app, oyente) to null
        } finally {
            if (!bien) { MotorNepantla.usbSalir(); soltar(con, tomadas) }
        }
    }

    private fun soltar(con: UsbDeviceConnection, tomadas: List<UsbInterface>, reiniciar: Boolean = false) {
        // Al revés de como se tomaron, con la de control al final
        tomadas.asReversed().forEach { runCatching { con.releaseInterface(it) } }
        if (reiniciar) {
            val queja = MotorNepantla.usbReiniciar(con.fileDescriptor)
            DiagnosticoReproduccion.registrar("USB", if (queja == null) NivelDiag.INFO else NivelDiag.ADVERTENCIA, "USB_REINICIO", queja?.let { "No se pudo reiniciar el DAC: $it" } ?: "DAC reiniciado al salir")
        }
        runCatching { con.close() }
    }

    // `seFue`: se desconectó el cable. En el hilo principal
    fun salir(seFue: Boolean = false) {
        val t = tomado ?: return
        tomado = null
        val nombre = exclusivo
        // Primero la pausa: nada pasa a la bocina
        reproductor()?.pausarPorUsb()
        exclusivo = null
        val avisar = !seFue && quedaMudo && AvisoDac.listo()
        aviso = if (seFue) "Se desconectó $nombre" else if (avisar) AVISANDO else if (quedaMudo) RECONECTAR else DEVUELTO
        val reiniciar = reiniciarAlSalir && !seFue
        runCatching { t.app.unregisterReceiver(t.oyente) }
        DiagnosticoReproduccion.registrar("USB", if (seFue) NivelDiag.ADVERTENCIA else NivelDiag.INFO, "USB_EXCLUSIVO", if (seFue) "$nombre se desconectó: en pausa" else "$nombre: se soltó")
        // Que no se vuelva a tomar a medias
        val conTurno = turno.tryLock()
        ocupado = true
        // Callar el DAC espera a que termine lo que va en camino
        thread(name = "nepantla-usb-salir") {
            MotorNepantla.usbSalir()?.let { DiagnosticoReproduccion.registrar("USB", NivelDiag.INFO, "USB_RELOJ", it) }
            soltar(t.con, t.interfaces, reiniciar)
            val queja = if (avisar) AvisoDac.avisar(t.app, nombre.orEmpty(), t.dispositivo.deviceName) else null
            Handler(Looper.getMainLooper()).post {
                if (avisar) alAvisar(t.dispositivo.deviceName, queja)
                ocupado = false
                if (conTurno) turno.unlock()
                // Aquí y no antes: reabrir la canción con el DAC a medio soltar la mandaría a la bocina
                AjustesAudio.fijarBitPerfect(false)
                reproductor()?.alCambiarUsb()
            }
        }
    }

    // Shizuku se inició después de salir, o falló la vez anterior. En el hilo principal
    suspend fun avisarOtraVez(c: Context) {
        if (!faltaReconectar(c) || !turno.tryLock()) return
        ocupado = true
        aviso = AVISANDO
        try {
            val app = c.applicationContext
            val d = conectado(app)?.takeIf { it.deviceName == sinReconectar } ?: return fallo("No hay ningún DAC USB conectado")
            reproductor()?.pausarPorUsb()
            val queja = withContext(Dispatchers.IO) { AvisoDac.avisar(app, d.productName?.trim().orEmpty(), d.deviceName) }
            alAvisar(d.deviceName, queja)
        } finally {
            ocupado = false
            turno.unlock()
        }
    }

    // Si falló, sigue haciendo falta el cable. En el hilo principal
    private fun alAvisar(dispositivo: String, queja: String?) {
        if (queja == null && sinReconectar == dispositivo) sinReconectar = null
        aviso = queja?.let { "$it. $RECONECTAR" } ?: AVISADO
        DiagnosticoReproduccion.registrar("USB", if (queja == null) NivelDiag.INFO else NivelDiag.ADVERTENCIA, "USB_AVISO", queja ?: "Android volvió a ver el DAC, avisado con Shizuku")
    }

    // Core dice que ya no lo encuentra, aunque Android todavía no avise
    fun siSePerdio(): Boolean {
        if (exclusivo == null || MotorNepantla.usbEstado()?.optBoolean("perdido") != true) return false
        salir(seFue = true)
        return true
    }

    // En el hilo principal
    fun fijarVolumen(paso: Int) {
        if (exclusivo == null) return
        volumen = paso.coerceIn(0, PASOS_VOLUMEN)
        MotorNepantla.usbVolumen(centesimasDe(volumen))
    }

    // La salida mientras dure: es la del DAC, y no la que diga Android
    fun plan(): ReglaSalida.Plan? = exclusivo?.let { nombre -> formato?.let { planDelDac(nombre, it) } }

    // Para la pantalla: a qué va ahora y si hubo cortes. Fuera del hilo principal
    fun ahora(): String? = if (exclusivo == null) null else MotorNepantla.usbEstado()?.let(::textoAhoraDac)
    fun resumenFormato(): String? = formato?.takeIf { exclusivo != null }?.let(::textoFormatoDac)

    private fun fallo(texto: String) { informe = emptyList(); aviso = texto }

    // Lo que se muestra, y la queja si algo salió mal
    private fun abrir(app: Context, d: UsbDevice): Pair<List<String>, String?> {
        val con = manager(app)?.openDevice(d) ?: return emptyList<String>() to "Android no dejó abrir el DAC"
        try {
            val bytes = con.rawDescriptors ?: return emptyList<String>() to "El DAC no dijo qué es"
            val nombre = d.productName?.trim()?.ifEmpty { null } ?: "DAC USB"
            val leido = MotorNepantla.usbLeer(bytes) ?: return emptyList<String>() to "El motor no está disponible"
            return textoDac(nombre, leido) to leido.optJSONObject("error")?.optString("mensaje")
        } finally { con.close() }
    }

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

private fun JSONArray?.lista(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
private fun dB(v: Double) = String.format(Locale.US, "%.1f dB", v).replace('-', '−')

const val RECONECTAR = "Desconecta el DAC y vuelve a conectarlo para oírlo otra vez con Android"
const val AVISANDO = "Devolviéndole el DAC a Android…"
const val AVISADO = "Android ya volvió a ver el DAC. Si no se oye, desconéctalo y vuelve a conectarlo"
const val DEVUELTO = "Android ya puede usar el DAC otra vez. Si se oye raro, desconéctalo y vuelve a conectarlo"

// El audio USB de MediaTek (usb_offload) no vuelve a arrancar al devolverle el DAC: visto en un Motorola. En un LG con Qualcomm sí vuelve
fun quedaMudoAlSalir(hardware: String?, fabricante: String?): Boolean =
    fabricante.equals("Mediatek", ignoreCase = true) || Regex("mt\\d{4}.*", RegexOption.IGNORE_CASE).matches(hardware.orEmpty())

const val PASOS_VOLUMEN = 30
// −40 dB: el mismo con el que Core deja el DAC al entrar
const val VOLUMEN_INICIAL = 10

// En cuántos bits recibe la música, y a qué frecuencias
data class FormatoDac(val bits: Int, val frecuencias: List<Int>)

fun formatoDe(estado: JSONObject): FormatoDac? {
    val f = estado.optJSONArray("frecuencias")?.let { l -> (0 until l.length()).map { l.optInt(it) }.filter { it > 0 } }.orEmpty()
    return FormatoDac(estado.optInt("bits"), f).takeIf { f.isNotEmpty() && it.bits in setOf(16, 24, 32) }
}

fun textoFormatoDac(f: FormatoDac): String = "${f.bits} bits, a ${f.frecuencias.joinToString(", ") { textoKhz(it) }}"

// 48 kHz, o la primera que tenga, para cuando no se sabe la de la canción
fun planDelDac(nombre: String, f: FormatoDac) = ReglaSalida.Plan(
    if (48_000 in f.frecuencias) 48_000 else f.frecuencias.first(), "$nombre (USB exclusivo)", "Directo al DAC por USB, sin el mezclador de Android",
    bits16 = f.bits == 16, flotante = false, bits24 = f.bits == 24, frecuenciasDac = f.frecuencias
)

// Lo que mide Core mientras suena
fun textoAhoraDac(e: JSONObject): String = buildList {
    add(if (e.isNull("frecuencia")) "Sin frecuencia puesta" else "${e.optInt("bits")} bits a ${textoKhz(e.optInt("frecuencia"))}")
    add("búfer de ${e.optInt("bufer_ms")} ms")
    val (vacios, fallidos) = e.optLong("vaciados") to e.optLong("fallidos")
    add(if (vacios == 0L && fallidos == 0L) "sin cortes" else "cortes: $vacios por tardar, $fallidos paquetes perdidos de ${e.optLong("paquetes")}")
    add("lo más que tardó un envío: ${e.optInt("peor_espera_ms")} ms")
    e.largoONulo("prioridad")?.let { add("prioridad $it") }
    add(if (e.optBoolean("volumen_del_dac")) "el volumen lo baja el DAC" else "el volumen lo baja Nepantla")
}.joinToString(" · ")

// 2 dB por paso, de −58 a 0. 0 = mudo
fun centesimasDe(paso: Int): Int = if (paso <= 0) Int.MIN_VALUE else (paso.coerceAtMost(PASOS_VOLUMEN) - PASOS_VOLUMEN) * 200
fun textoVolumen(paso: Int): String = if (paso <= 0) "Mudo" else "${-centesimasDe(paso) / 100}".let { if (it == "0") "0 dB, el máximo" else "−$it dB" }

// Todas las del audio, y la de control primero: si se tomara solo una, el controlador de Android se quedaría a medias
fun ordenDeToma(interfaces: List<Int>, control: Int): List<Int> = interfaces.distinct().sortedBy { if (it == control) -1 else it }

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
    val rangos = consulta?.optJSONObject("relojes")?.optJSONObject(f.optInt("DEL_RELOJ").toString())?.optJSONArray("rangos") ?: return "frecuencias por saber"
    return (0 until rangos.length()).mapNotNull { rangos.optJSONArray(it) }.joinToString(", ") { rango(it.optInt(0), it.optInt(1)) }
}
