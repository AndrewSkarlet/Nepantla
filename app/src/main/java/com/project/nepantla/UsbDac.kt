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
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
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
// Primero se toma solo la interfaz de salida: la de control sigue siendo de Android, que no pierde el DAC. Así el Motorola no queda mudo, y Core lo suelta
// solo al pausar (probado con la Sonda, 29 y 30 dic 2026). Si el DAC no se deja, se toma entero, como antes.
//
// En los teléfonos con MediaTek, quitárselo entero a Android lo deja mudo hasta reconectarlo (docs/ESTADO-usb.md): ahí se pide al salir, y hasta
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
    private class Tomado(val con: UsbDeviceConnection, val dispositivo: UsbDevice, val interfaces: List<UsbInterface>, val app: Context, val oyente: BroadcastReceiver, val entero: Boolean)
    private var tomado: Tomado? = null
    // Lo que contestó Core al entrar: en qué bits y a qué frecuencias se le manda
    private var formato: FormatoDac? = null
    // Lo más que da su propio volumen, en dB. null = no tiene
    var maximoDb: Double? = null
        private set
    // null = apagado. false: no tiene volumen propio, o no obedece
    private var conVolumen: Boolean? = null
    // En BitPerfect no se tocan las muestras: con un DAC que no deja mover su volumen, siempre va al máximo (Andrew, 30 dic 2026)
    val volumenFijo: Boolean get() = exclusivo != null && AjustesAudio.bitPerfect && conVolumen == false
    private var eraFijo = false
    // El DAC que saldría al máximo y todavía no se acepta: BitPerfect espera la respuesta, y mientras va por BitperfectXMixed
    var pideMaximo by mutableStateOf<String?>(null)
        private set
    private var apagarSiNo = false
    private val sinAceptar: Boolean get() = conVolumen == false && tomado?.dispositivo?.let(::claveDac) !in AjustesAudio.dacsAlMaximo
    // Quién lo baja, el DAC o Nepantla, y por qué: para el registro
    private var volumenAlEntrar: String? = null
    // La ficha del que se tomó, para que la pantalla no siga con la de otro
    private var ficha: List<String> = emptyList()
    // El DAC que se le quitó a Android y no se ha reconectado. Al reconectarlo, Android le pone otro nombre
    private var sinReconectar: String? = null
    val quedaMudo by lazy { quedaMudoAlSalir(Build.HARDWARE, if (Build.VERSION.SDK_INT >= 31) Build.SOC_MANUFACTURER else null) }

    // Prueba, apagada al abrir la app: reiniciar el DAC al salir, por si algo suyo no queda como estaba
    var reiniciarAlSalir by mutableStateOf(false)

    // «USB Exclusive Directo» (Andrew, 30 dic 2026): BitPerfect con los bits de cada canción, 16 en 16. Experimento, apagado al abrir la app: cambiar de bits
    // entre canciones apagó dos veces un Echo-BP
    var bitsDelArchivo by mutableStateOf(false)
        private set
    fun fijarBitsDelArchivo(si: Boolean) { bitsDelArchivo = si; alCambiarAjuste(deBitPerfect = true) }

    // Experimento, apagado al abrir la app: solo cambia algo en un DAC asíncrono con retorno, y no se ha probado con ninguno
    var seguirRetorno by mutableStateOf(false)
        private set
    fun fijarSeguirRetorno(si: Boolean) { seguirRetorno = si; MotorNepantla.usbSeguirRetorno(si) }

    fun aplicarSoltarAlPausar() = MotorNepantla.usbSoltarAlPausar(AjustesAudio.soltarAlPausar)

    // Si otra app suena por Android, mientras Nepantla tenga el DAC. Android tarda en cerrar su salida, y retomarlo antes se oía como una saturación (Andrew, con un
    // Echo-BP). Android solo dice que algo suena y de qué tipo, no qué app. Los toques de la pantalla no cuentan: habría que esperar en cada pausa
    private val oidoDeAndroid = object : AudioManager.AudioPlaybackCallback() {
        private var sonaba = false
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) = mirar(configs.orEmpty())
        fun mirar(l: List<AudioPlaybackConfiguration>) {
            val suena = suenaEnAndroid(l.map { it.audioAttributes.usage })
            if (suena != sonaba) { sonaba = suena; MotorNepantla.usbAndroidSuena(suena) }
        }
    }
    private fun oirAndroid(app: Context) = runCatching {
        val a = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return@runCatching
        a.registerAudioPlaybackCallback(oidoDeAndroid, Handler(Looper.getMainLooper()))
        oidoDeAndroid.mirar(a.activePlaybackConfigurations)
    }
    private fun dejarDeOir(app: Context) = runCatching { (app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.unregisterAudioPlaybackCallback(oidoDeAndroid) }

    // La app se cerró de golpe con el DAC tomado, y sigue conectado como quedó: con el volumen y el reloj de Nepantla
    var porDevolver by mutableStateOf(false)
        private set
    // Con el botón basta, sin Shizuku ni cable
    var devolverSinCable = true
        private set
    private var revisado = false

    // Una vez por proceso, al abrir la app o al ir a sonar. No enciende el modo ni toca el DAC: solo lo dice. En el hilo principal
    fun revisarCierre(c: Context): String? {
        if (revisado || exclusivo != null || ocupado) return null
        revisado = true
        val app = c.applicationContext
        val antes = RegistroDac.leer(app) ?: return null
        val d = runCatching { conectado(app) }.getOrNull()
        // Otro DAC, o este ya reconectado: no hay nada que devolver
        if (d == null || RegistroDac.de(app, d)?.esLaMismaConexion(antes) != true) { RegistroDac.borrar(app); return null }
        // Si solo se tomó la salida, Android no lo perdió
        if (antes.entero) sinReconectar = d.deviceName
        porDevolver = true
        devolverSinCable = !quedaMudo || !antes.entero
        DiagnosticoReproduccion.registrar("USB", NivelDiag.ADVERTENCIA, "USB_EXCLUSIVO", "La app se cerró sin soltar el DAC")
        return textoCierre(!devolverSinCable, devolverSinCable || AvisoDac.listo()).also { aviso = it }
    }

    // Se toma y se suelta, sin mandar nada: al soltarlo, Core le devuelve lo que tenía. En el hilo principal
    suspend fun devolver(c: Context) {
        if (!porDevolver) return
        entrar(c)
        salir()
    }

    // Android cree que suena, pero el DAC está mudo: mejor en pausa y decirlo. En el hilo principal
    fun faltaReconectar(c: Context): Boolean {
        revisarCierre(c)
        val nombre = sinReconectar ?: return false
        if (exclusivo != null || !quedaMudo) return false
        val sigue = runCatching { manager(c)?.deviceList?.containsKey(nombre) == true }.getOrDefault(false)
        if (!sigue) sinReconectar = null
        return sigue
    }

    private fun reproductor() = ReproductorNepantla.activo?.get()

    // BitPerfect tomó el DAC, así que al apagarlo también lo suelta. Si ya lo tenía BitperfectXMixed, se vuelve a él
    private var porBitPerfect = false

    // El botón de BitPerfect: todo en neutro, y directo al DAC. En el hilo principal
    suspend fun encenderBitPerfect(c: Context) {
        if (exclusivo == null) { entrar(c, conBitPerfect = true); if (exclusivo != null && pideMaximo == null) AjustesAudio.directoElegido = ModoDirecto.BIT_PERFECT }
        else if (!ocupado && sinAceptar) { apagarSiNo = false; pideMaximo = exclusivo }
        else if (!ocupado) { porBitPerfect = false; AjustesAudio.fijarBitPerfect(true); AjustesAudio.directoElegido = ModoDirecto.BIT_PERFECT; reproductor()?.alCambiarUsb() }
    }

    // La respuesta a `pideMaximo`. Se recuerda por modelo de DAC. En el hilo principal
    fun responderMaximo(si: Boolean) {
        if (pideMaximo == null) return
        pideMaximo = null
        val d = tomado?.dispositivo ?: return
        if (!si) { if (apagarSiNo) apagarDirecto(); return }
        AjustesAudio.dacsAlMaximo += claveDac(d)
        AjustesAudio.fijarBitPerfect(true)
        AjustesAudio.directoElegido = ModoDirecto.BIT_PERFECT
        reproductor()?.alCambiarUsb()
    }

    fun apagarBitPerfect() {
        pideMaximo = null
        if (porBitPerfect && exclusivo != null) return apagarDirecto()
        AjustesAudio.directoElegido = ModoDirecto.MIXED.takeIf { exclusivo != null }
        AjustesAudio.fijarBitPerfect(false)
        reproductor()?.alCambiarUsb()
    }

    // BitperfectXMixed: directo al DAC, con los ajustes de siempre. En el hilo principal
    suspend fun encenderXMixed(c: Context) {
        pideMaximo = null
        if (exclusivo == null) { entrar(c); if (exclusivo != null) AjustesAudio.directoElegido = ModoDirecto.MIXED }
        else if (!ocupado) { porBitPerfect = false; AjustesAudio.directoElegido = ModoDirecto.MIXED; AjustesAudio.fijarBitPerfect(false); reproductor()?.alCambiarUsb() }
    }

    // Un ajuste de uno de los dos modos: si es el que está encendido, rige ya
    fun alCambiarAjuste(deBitPerfect: Boolean) { if (exclusivo != null && AjustesAudio.bitPerfect == deBitPerfect) reproductor()?.alCambiarUsb() }

    // Lo apagó quien usa la app: al abrirla otra vez no vuelve
    fun apagarDirecto() { AjustesAudio.directoElegido = null; salir() }

    // Al abrir la app, si se pidió recordarlo. Entra como siempre, con el volumen bajo, y si la vez anterior no se le devolvió al DAC lo suyo, Core usa lo
    // guardado. En el hilo principal
    // `girada`: la pantalla se volvió a armar. Tras un cierre también llega así, y entonces sí toca: por eso se mira si este proceso ya lo hizo
    private var yaSeAbrio = false
    suspend fun volverAlDirecto(c: Context, girada: Boolean) {
        if (girada && yaSeAbrio) return
        yaSeAbrio = true
        val modo = AjustesAudio.directoElegido
        val hayDac = runCatching { conectado(c.applicationContext) }.getOrNull() != null
        if (!AjustesAudio.recordarDirecto || modo == null || !hayDac || exclusivo != null || ocupado) return
        val suena = (c.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.isMusicActive == true
        porQueNoVolver(AjustesAudio.directoSinTerminar, suena)?.let { AjustesAudio.directoSinTerminar = false; aviso = it; return }
        AjustesAudio.directoSinTerminar = true
        try { if (modo == ModoDirecto.BIT_PERFECT) encenderBitPerfect(c) else encenderXMixed(c) } finally { AjustesAudio.directoSinTerminar = false }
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
            aplicarSoltarAlPausar()
            // Antes de la pausa: lo que Nepantla tocaba por Android también cuenta
            oirAndroid(app)
            // Que no siga por la bocina al quitárselo a Android
            reproductor()?.pause()
            val nombre = d.productName?.trim()?.ifEmpty { null } ?: "DAC USB"
            val (t, queja) = withContext(Dispatchers.IO) { runCatching { tomar(app, d) }.getOrElse { null to "No se pudo usar el DAC (${it.javaClass.simpleName}). $RECONECTAR" } }
            // Se le haya quitado o no del todo: si sigue conectado, hay que reconectarlo
            if (t == null) { if (queja == null || RECONECTAR in queja) sinReconectar = d.deviceName; return fallo(queja ?: RECONECTAR) }
            tomado = t
            // La ficha pudo quedarse con la de otro DAC
            informe = ficha
            if (t.entero) sinReconectar = d.deviceName
            volumen = VOLUMEN_INICIAL
            eraFijo = false
            ContextCompat.registerReceiver(app, t.oyente, IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED), ContextCompat.RECEIVER_EXPORTED)
            exclusivo = nombre
            porDevolver = false
            porBitPerfect = conBitPerfect
            if (conBitPerfect && sinAceptar) { apagarSiNo = true; pideMaximo = nombre } else if (conBitPerfect) AjustesAudio.fijarBitPerfect(true)
            DiagnosticoReproduccion.registrar("USB", NivelDiag.INFO, "USB_EXCLUSIVO", "$nombre: directo, ${formato?.let(::textoFormatoDac) ?: "formato desconocido"}. Volumen: ${volumenAlEntrar ?: "no se sabe"}. " +
                if (t.entero) "Se tomó entero: Android no lo usa hasta apagar el modo" else if (AjustesAudio.soltarAlPausar) "Solo se tomó su salida: en pausa lo puede usar Android" else "Solo se tomó su salida, y en pausa Nepantla se lo queda")
            reproductor()?.alCambiarUsb()
        } finally {
            if (exclusivo == null) dejarDeOir(c.applicationContext)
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
            val conexion = RegistroDac.de(app, d)
            val guardado = RegistroDac.leer(app)?.takeIf { conexion?.esLaMismaConexion(it) == true }?.originales.orEmpty()
            val solo = salidaUnica(leido)?.let(porId::get)
            var estado: JSONObject? = null
            if (solo != null && con.claimInterface(solo, true)) {
                tomadas += solo
                estado = MotorNepantla.usbEntrar(bytes, con.fileDescriptor, guardado, soloSalida = true)
                val queja = if (estado == null) "el motor no contestó" else estado.optJSONObject("error")?.optString("mensaje")
                if (queja != null) {
                    estado = null
                    con.releaseInterface(solo)
                    tomadas.clear()
                    DiagnosticoReproduccion.registrar("USB", NivelDiag.INFO, "USB_ENTERO", "Con solo su salida no se pudo ($queja): se toma entero")
                }
            }
            val entero = estado == null
            if (estado == null) {
                for (id in ordenDeToma(porId.keys.toList(), control)) {
                    if (!con.claimInterface(porId.getValue(id), true)) return null to "Android no soltó el DAC. $RECONECTAR"
                    tomadas += porId.getValue(id)
                }
                estado = MotorNepantla.usbEntrar(bytes, con.fileDescriptor, guardado, soloSalida = false)
            }
            estado?.optJSONObject("error")?.let { return null to "${it.optString("mensaje")}. $RECONECTAR" }
            formato = estado?.let(::formatoDe) ?: return null to "El motor no contestó. $RECONECTAR"
            conVolumen = estado.optBoolean("volumen_del_dac")
            maximoDb = estado.optDouble("volumen_maximo_db").takeIf { it.isFinite() }
            volumenAlEntrar = estado.textoONulo("volumen_quien")
            estado.optJSONArray("originales")?.let { o -> conexion?.copy(originales = o.toString(), entero = entero)?.let { RegistroDac.guardar(app, it) } }
            bien = true
            val oyente = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    // Se mira si sigue, no lo que traiga el aviso
                    if (manager(app)?.deviceList?.containsKey(d.deviceName) != true) salir(seFue = true)
                }
            }
            return Tomado(con, d, tomadas, app, oyente, entero) to null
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

    // `seFue`: se desconectó el cable, o ya no acepta música (`motivo`: lo que se sabe). En el hilo principal
    fun salir(seFue: Boolean = false, motivo: String? = null) {
        val t = tomado ?: return
        tomado = null
        val nombre = exclusivo
        // Primero la pausa: nada pasa a la bocina
        reproductor()?.pausarPorUsb()
        exclusivo = null
        conVolumen = null
        pideMaximo = null
        eraFijo = false
        val mudo = quedaMudo && t.entero
        val avisar = !seFue && mudo && AvisoDac.listo()
        aviso = if (seFue && motivo?.startsWith(SIGUE_CONECTADO) == true) "$nombre dejó de aceptar música. $RECONECTAR" else if (seFue) "Se desconectó $nombre" else if (avisar) AVISANDO else if (mudo) RECONECTAR else if (t.entero) DEVUELTO else DEVUELTO_SIN_MAS
        val reiniciar = reiniciarAlSalir && !seFue
        runCatching { t.app.unregisterReceiver(t.oyente) }
        dejarDeOir(t.app)
        DiagnosticoReproduccion.registrar("USB", if (seFue) NivelDiag.ADVERTENCIA else NivelDiag.INFO, "USB_EXCLUSIVO", if (seFue) "$nombre: en pausa. ${motivo ?: "Android avisó que se desconectó"}" else "$nombre: se soltó")
        // Que no se vuelva a tomar a medias
        val conTurno = turno.tryLock()
        ocupado = true
        // Callar el DAC espera a que termine lo que va en camino
        thread(name = "nepantla-usb-salir") {
            MotorNepantla.usbSalir()?.let { DiagnosticoReproduccion.registrar("USB", NivelDiag.INFO, "USB_RELOJ", it) }
            // Ya está como estaba, o se desconectó
            RegistroDac.borrar(t.app)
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
        val t = tomado ?: return false
        val estado = MotorNepantla.usbEstado()?.takeIf { it.optBoolean("perdido") } ?: return false
        // Puede seguir conectado y haber dejado de aceptar música: no es lo mismo, y así se dice
        val sigue = runCatching { manager(t.app)?.deviceList?.containsKey(t.dispositivo.deviceName) == true }.getOrDefault(false)
        salir(seFue = true, motivo = textoPerdida(sigue, estado.textoONulo("motivo")))
        return true
    }

    // Al pausar: si otra app que empiece enseguida se quedaría muda. Lo dice Core del DAC que tiene, no una lista de modelos
    fun tardaEnSoltarse(): Boolean = exclusivo != null && MotorNepantla.usbEstado()?.let(::tardaEnSoltarse) == true

    fun pasosMaximos(): Int = pasosMaximos(AjustesAudio.topeVolumen, AjustesAudio.bitPerfect, maximoDb)
    fun extraDeNepantla(): Int = if (exclusivo == null) 0 else extraDeNepantla(volumen, AjustesAudio.bitPerfect, maximoDb)

    // En el hilo principal
    fun fijarVolumen(paso: Int) {
        if (exclusivo == null) return
        volumen = when {
            volumenFijo -> PASOS_VOLUMEN
            // Venía del máximo: BitperfectXMixed empieza bajo
            eraFijo -> VOLUMEN_INICIAL
            else -> paso.coerceIn(0, pasosMaximos())
        }
        eraFijo = volumenFijo
        MotorNepantla.usbVolumen(centesimasDe(volumen, maximoDb))
        // Lo que pase de 100 y no dé el DAC
        AjustesAudio.aplicarEfectos()
    }

    // La salida mientras dure: es la del DAC, y no la que diga Android
    fun plan(): ReglaSalida.Plan? = exclusivo?.let { nombre -> formato?.let {
        planDelDac(nombre, it, AjustesAudio.bitPerfect, seguir = AjustesAudio.seguirSiNoCabe, fija = AjustesAudio.frecuenciaXMixed, bitsDelArchivo = bitsDelArchivo)
    } }
    // Para escoger la salida fija de BitperfectXMixed. Sin DAC tomado no se sabe
    fun frecuencias(): List<Int> = formato?.takeIf { exclusivo != null }?.frecuencias.orEmpty()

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

const val SIGUE_CONECTADO = "Sigue conectado, pero dejó de aceptar música"
fun textoPerdida(sigue: Boolean, motivo: String?): String = (if (sigue) SIGUE_CONECTADO else "Ya no está conectado") + motivo?.let { " ($it)" }.orEmpty()

const val RECONECTAR = "Desconecta el DAC y vuelve a conectarlo para oírlo otra vez con Android"
const val ESPERA_AL_PAUSAR = "Espera unos segundos antes de abrir otra app: con esta salida, si empieza antes no se oye"
const val AVISANDO = "Devolviéndole el DAC a Android…"
const val AVISADO = "Android ya volvió a ver el DAC. Si no se oye, desconéctalo y vuelve a conectarlo"
const val DEVUELTO_SIN_MAS = "Android ya puede usar el DAC otra vez"
const val DEVUELTO = "Android ya puede usar el DAC otra vez. Si se oye raro, desconéctalo y vuelve a conectarlo"

private fun claveDac(d: UsbDevice) = String.format(Locale.US, "%04x:%04x", d.vendorId, d.productId)

// `usos`: los de lo que suena por Android en este momento
fun suenaEnAndroid(usos: List<Int>): Boolean = usos.any { it != AudioAttributes.USAGE_ASSISTANCE_SONIFICATION }

// El silencio de Android que algunas salidas necesitan para sonar se cierra 3.5 s antes de soltarlas, y otra app que empiece en ese rato queda muda (Sonda 0.7.1,
// oído por Andrew el 30 dic 2026). Sin soltar al pausar no hay espera que avisar: el DAC sigue siendo de Nepantla
fun tardaEnSoltarse(estado: JSONObject): Boolean =
    estado.optBoolean("con_silencio") && estado.optBoolean("soltar_al_pausar") && !estado.optBoolean("suelto") && !estado.optBoolean("perdido")

// La interfaz por la que sale la música, si es una sola: entonces basta con tomar esa
fun salidaUnica(leido: JSONObject): Int? = leido.optJSONObject("dac")?.optJSONArray("salidas").lista().map { it.optInt("interfaz") }.distinct().singleOrNull()

enum class ModoDirecto { BIT_PERFECT, MIXED }

// null = se puede volver. `sinTerminar`: la vez pasada la app se cerró justo al volver. `suena`: hay música, de aquí o de otra app, y tomar el DAC la cortaría
fun porQueNoVolver(sinTerminar: Boolean, suena: Boolean): String? = when {
    sinTerminar -> "No se volvió solo al modo directo: la vez pasada, la app se cerró al hacerlo. Puedes encenderlo a mano"
    suena -> "No se volvió solo al modo directo porque había música sonando"
    else -> null
}

// `sinCable`: se puede arreglar con el botón. Si no, reconectar el DAC lo deja como estaba
fun textoCierre(mudo: Boolean, sinCable: Boolean): String = "Nepantla se cerró sin soltar el DAC, y se quedó con el volumen bajo. " + when {
    !sinCable -> RECONECTAR
    mudo -> "Baja el volumen del teléfono y toca «Devolver el DAC», o reconéctalo"
    else -> "Baja el volumen del teléfono, porque va a sonar más fuerte, y toca «Devolver el DAC»"
}

// El audio USB de MediaTek (usb_offload) no vuelve a arrancar al devolverle el DAC: visto en un Motorola. En un LG con Qualcomm sí vuelve
fun quedaMudoAlSalir(hardware: String?, fabricante: String?): Boolean =
    fabricante.equals("Mediatek", ignoreCase = true) || Regex("mt\\d{4}.*", RegexOption.IGNORE_CASE).matches(hardware.orEmpty())


// En cuántos bits recibe la música, y a qué frecuencias. `modos`: todo lo que acepta, en (bits, Hz), también con menos bits
data class FormatoDac(val bits: Int, val frecuencias: List<Int>, val modos: List<Pair<Int, Int>> = frecuencias.map { bits to it })

fun formatoDe(estado: JSONObject): FormatoDac? {
    val f = estado.optJSONArray("frecuencias")?.let { l -> (0 until l.length()).map { l.optInt(it) }.filter { it > 0 } }.orEmpty()
    val bits = estado.optInt("bits")
    val modos = estado.optJSONArray("modos")?.let { l -> (0 until l.length()).mapNotNull { l.optJSONArray(it) }.map { it.optInt(0) to it.optInt(1) } }.orEmpty()
    return FormatoDac(bits, f, modos.ifEmpty { f.map { bits to it } }).takeIf { f.isNotEmpty() && it.bits in setOf(16, 24, 32) }
}

fun textoFormatoDac(f: FormatoDac): String = "${f.bits} bits, a ${f.frecuencias.joinToString(", ") { textoKhz(it) }}"

// 48 kHz, o la primera que tenga, para cuando no se sabe la de la canción. `fija`: solo en BitperfectXMixed, y si el DAC la tiene
fun planDelDac(nombre: String, f: FormatoDac, bitPerfect: Boolean = false, seguir: Boolean = true, fija: Int? = null, bitsDelArchivo: Boolean = false) = ReglaSalida.Plan(
    if (48_000 in f.frecuencias) 48_000 else f.frecuencias.first(), "$nombre (USB exclusivo)", "Directo al DAC por USB, sin el mezclador de Android",
    bits16 = f.bits == 16, flotante = false, bits24 = f.bits == 24,
    frecuenciasDac = fija?.takeIf { !bitPerfect && it in f.frecuencias }?.let(::listOf) ?: f.frecuencias,
    // Los bits, siempre los del DAC donde los tenga: un 16 dentro de 24 son las mismas muestras. El Echo-BP se apagó dos veces al pasar de unos a otros
    // (Andrew, 30 dic 2026). Los de cada canción, solo con «USB Exclusive Directo»
    modosDac = if (bitPerfect) f.modos.filter { (bits, hz) -> bitsDelArchivo || bits == f.bits || (f.bits to hz) !in f.modos } else emptyList(), detenerSiNoCabe = bitPerfect && !seguir
)

// Lo que mide Core mientras suena
fun textoAhoraDac(e: JSONObject): String = buildList {
    if (e.optBoolean("suelto")) add("En pausa: ahora lo puede usar Android") else add(if (e.isNull("frecuencia")) "Sin frecuencia puesta" else "${e.optInt("bits_puestos", e.optInt("bits"))} bits a ${textoKhz(e.optInt("frecuencia"))}")
    add("búfer de ${e.optInt("bufer_ms")} ms")
    val (vacios, fallidos) = e.optLong("vaciados") to e.optLong("fallidos")
    add(if (vacios == 0L && fallidos == 0L) "sin cortes" else "cortes: $vacios por tardar, $fallidos paquetes perdidos de ${e.optLong("paquetes")}")
    add("lo más que tardó un envío: ${e.optInt("peor_espera_ms")} ms")
    if (e.optBoolean("solo_salida")) add("se soltó ${e.optInt("veces_suelto")} veces")
    e.optInt("recuperados").takeIf { it > 0 }?.let { add("Android u otra cosa lo interrumpió $it veces") }
    e.optJSONObject("retorno")?.let { r ->
        add(if (r.isNull("ppm")) "el DAC no dice su ritmo" else "sigue el ritmo del DAC (${String.format(Locale.US, "%+.0f", r.optDouble("ppm"))} partes por millón)")
        r.optLong("raros").takeIf { it > 0 }?.let { add("$it respuestas sin sentido") }
    }
    e.largoONulo("prioridad")?.let { add("prioridad $it") }
    add(if (e.optBoolean("volumen_del_dac")) "el volumen lo baja el DAC" else "el volumen lo baja Nepantla")
}.joinToString(" · ")

// 2 dB por paso, de −58 a 0. 0 = mudo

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
