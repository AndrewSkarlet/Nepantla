package com.project.nepantla

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import androidx.core.content.ContextCompat
import java.io.IOException
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// ---------- La radio con Nepantla Core ----------
//
// La app se conecta a la estación y escribe lo que llega en un tubo; el motor lo lee como un archivo que no se acaba
// (motor/src/en_vivo.rs). Core tiene una sola sesión: al poner la radio la música se pausa y suelta la suya, y al volver a la
// música la radio se calla. La cola no se toca.
//
// Una conexión que se corta se vuelve a abrir sola; tras varios intentos sin sonar, dice por qué. Todo lo público, en el
// hilo principal.
object RadioNucleo : FuenteRadio {
    private val estado = MutableStateFlow(RadioAhora())
    override val ahora: StateFlow<RadioAhora> = estado
    override val disponible: Boolean get() = MotorNepantla.disponible

    // El servicio: pone o quita la notificación
    internal var alCambiar: (() -> Unit)? = null

    private var contexto: Context? = null
    private val principal by lazy { Handler(Looper.getMainLooper()) }
    private val ultimoToken = AtomicLong(TOKENS_DESDE)
    private var actual: Sintonia? = null
    // Una llamada la calló: al volver el foco, sigue
    private var volverConElFoco: Estacion? = null

    // Quien abre o detiene la sesión de Core lo hace de uno en uno: sin esto, detener la radio podía llegar tarde y
    // detener la canción que se acababa de poner
    private val cerrojo = Any()
    internal fun <T> conMotor(f: () -> T): T = synchronized(cerrojo, f)

    // La sesión de Core es de la radio, o lo va a ser
    internal val usaElMotor: Boolean get() = actual != null

    internal fun iniciar(context: Context) { if (contexto == null) contexto = context.applicationContext }

    override fun escuchar(estacion: Estacion) {
        val context = contexto ?: return
        if (!disponible) return
        soltar(detenerMotor = false)
        volverConElFoco = null
        // La música primero: pausa y suelta la sesión
        val musica = ReproductorNepantla.activo?.get()?.cederMotor()
        if (UsbDac.faltaReconectar(context)) {
            poner(RadioAhora(EstadoRadio.SIN_CONEXION, estacion = estacion, motivo = "$RECONECTAR."))
            return
        }
        if (!focoConcedido(audio(context)?.requestAudioFocus(solicitudFoco))) {
            poner(RadioAhora(EstadoRadio.SIN_CONEXION, estacion = estacion, motivo = "Otra app tiene el audio (¿una llamada?)."))
            return
        }
        poner(RadioAhora(EstadoRadio.CONECTANDO, estacion = estacion))
        actual = Sintonia(context, estacion, ultimoToken.incrementAndGet(), musica).also { it.empezar() }
    }

    override fun detener() {
        volverConElFoco = null
        soltar()
        dejarFoco()
        poner(RadioAhora(estacion = estado.value.estacion))
    }

    // También desde la notificación, los audífonos o porque otro tomó el audio
    override fun pausar() {
        if (!estado.value.estado.activa) return
        volverConElFoco = null
        soltar()
        dejarFoco()
        // De una vez: pasando por «quitada», la notificación desaparecía y volvía
        poner(RadioAhora(estacion = estado.value.estacion, enPausa = true))
    }

    // La música va a sonar: la radio se calla sin tocar la sesión, que la abre ella
    internal fun cederAMusica() {
        volverConElFoco = null
        if (actual == null && !estado.value.enMini) return
        soltar(detenerMotor = false)
        dejarFoco()
        poner(RadioAhora(estacion = estado.value.estacion))
    }

    private fun soltar(detenerMotor: Boolean = true) {
        actual?.cancelar(detenerMotor)
        actual = null
    }

    private fun poner(a: RadioAhora) {
        if (estado.value == a) return
        estado.value = a
        if (a.estado == EstadoRadio.EN_VIVO) a.estacion?.let(Radio::anotarEscuchada)
        alCambiar?.invoke()
    }

    // ----- Foco de audio -----
    private fun audio(c: Context) = c.getSystemService(AudioManager::class.java)
    private fun dejarFoco() { contexto?.let(::audio)?.abandonAudioFocusRequest(solicitudFoco) }

    private val solicitudFoco: AudioFocusRequest by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build()
            )
            .setOnAudioFocusChangeListener({ cambio ->
                when (cambio) {
                    AudioManager.AUDIOFOCUS_LOSS -> pausar()
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (estado.value.estado.activa) {
                        // Sin soltar el foco: así avisa cuando vuelve
                        val e = estado.value.estacion
                        soltar()
                        poner(RadioAhora(estacion = e, enPausa = true))
                        volverConElFoco = e
                    }
                    AudioManager.AUDIOFOCUS_GAIN -> volverConElFoco?.let(::escuchar)
                }
            }, principal)
            .build()
    }

    // ----- Una estación puesta, con sus reconexiones -----
    private class Sintonia(private val context: Context, private val estacion: Estacion, private val token: Long, private val musica: Future<*>?) {
        @Volatile private var cancelada = false
        @Volatile private var conexion: ConexionRadio? = null
        // La de Core; -1 = no hay, o se está abriendo
        @Volatile private var sesion = -1L
        // Desde cuándo se oye esta conexión (0 = aún no)
        @Volatile private var suenaDesde = 0L
        @Volatile private var formato: String? = null
        @Volatile private var titulo: String? = null
        @Volatile private var plan: ReglaSalida.Plan? = null
        @Volatile private var generacion = -1
        @Volatile private var eq: EqDePista? = null
        // Con lo que se abrió la sesión. Core lo toma al abrir
        @Volatile private var ajustes: CambioAsentado<List<Any?>>? = null
        // Entre una conexión y la siguiente: lo que dice Core todavía es de la anterior
        @Volatile private var abriendo = true
        // La cerramos nosotros, por un ajuste: no cuenta como fallo
        @Volatile private var porAjuste = false

        private val hiloEstado = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "nepantla-radio-estado") }
        private val oyenteEq: () -> Unit = { enEstado(::recalcularEq) }
        private val ruido = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                // Se fueron los audífonos: por el altavoz no
                if (i?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) pausar()
            }
        }
        private val cpu = runCatching {
            context.getSystemService(PowerManager::class.java)?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Nepantla:radio")?.apply { setReferenceCounted(false) }
        }.getOrNull()
        @Suppress("DEPRECATION")
        private val wifi = runCatching {
            context.getSystemService(WifiManager::class.java)?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Nepantla:radio")?.apply { setReferenceCounted(false) }
        }.getOrNull()

        fun empezar() {
            ContextCompat.registerReceiver(context, ruido, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
            AlmacenEq.alCambiar(oyenteEq)
            retener()
            runCatching { wifi?.acquire() }
            hiloEstado.scheduleWithFixedDelay({ runCatching(::revisar) }, 500, 500, TimeUnit.MILLISECONDS)
            hiloEstado.scheduleWithFixedDelay(::retener, 4, 4, TimeUnit.MINUTES)
            Thread({
                val motivo = runCatching(::correr).getOrElse {
                    android.util.Log.w("NepantlaRadio", "La radio falló", it)
                    "Algo falló al abrir la estación."
                }
                alTerminar(motivo)
            }, "nepantla-radio").start()
        }

        // Con límite, como el de la música: si algo se olvidara de soltarlo, caduca
        @SuppressLint("WakelockTimeout")
        private fun retener() { runCatching { if (!cancelada) cpu?.acquire(10 * 60_000L) } }

        fun cancelar(detenerMotor: Boolean) {
            if (cancelada) return
            cancelada = true
            runCatching { context.unregisterReceiver(ruido) }
            AlmacenEq.quitarOyente(oyenteEq)
            // Cerrar la conexión es red, y detener el motor espera a su hilo
            enEstado {
                conexion?.cerrar()
                conMotor { if (detenerMotor && sesion >= 0) { MotorNepantla.detenerSi(sesion); RutaSalidaActual.limpiar() } }
                runCatching { wifi?.release() }
                runCatching { cpu?.release() }
            }
            hiloEstado.shutdown()
        }

        private fun enEstado(f: () -> Unit) { runCatching { hiloEstado.execute { runCatching(f) } } }

        private fun decir(e: EstadoRadio) = principal.post {
            if (actual === this) poner(RadioAhora(e, titulo, formato, estacion))
        }

        // `motivo` null: terminó (era un archivo, u otro tomó el motor)
        private fun alTerminar(motivo: String?) = principal.post {
            if (actual !== this) return@post
            soltar()
            dejarFoco()
            poner(RadioAhora(if (motivo == null) EstadoRadio.DETENIDA else EstadoRadio.SIN_CONEXION, estacion = estacion, motivo = motivo))
        }

        // null = no hay más que oír
        private fun correr(): String? {
            // La sesión de la música, cerrada
            runCatching { musica?.get(5, TimeUnit.SECONDS) }
            var fallos = 0
            while (!cancelada) {
                suenaDesde = 0
                val fin = unaConexion()
                if (cancelada || fin == Fin.Acabo) return null
                if (fin is Fin.Definitivo) return fin.motivo
                val sonoBien = suenaDesde > 0 && SystemClock.elapsedRealtime() - suenaDesde >= SONO_BIEN_MS
                fallos = if (sonoBien || porAjuste) 0 else fallos + 1
                porAjuste = false
                if (fallos >= INTENTOS) return (fin as Fin.Corte).motivo
                decir(EstadoRadio.CONECTANDO)
                dormir(if (fallos == 0) 200L else 1_000L shl (fallos - 1))
            }
            return null
        }

        private fun dormir(ms: Long) {
            val hasta = SystemClock.elapsedRealtime() + ms
            while (!cancelada && SystemClock.elapsedRealtime() < hasta) Thread.sleep(50)
        }

        private fun unaConexion(): Fin {
            val c = ConexionRadio { t -> titulo = t; if (suenaDesde > 0) decir(EstadoRadio.EN_VIVO) }
            conexion = c
            // Se canceló antes de poder verla
            if (cancelada) return Fin.Acabo
            var escribe: ParcelFileDescriptor? = null
            try {
                val emision = c.abrir(estacion.enlace)
                formato = emision.formato
                val tubo = ParcelFileDescriptor.createPipe()
                escribe = tubo[1]
                abrirSesion(tubo[0], emision.extension)?.let { return Fin.Definitivo(it) }
                if (cancelada) return Fin.Acabo
                if (!pasar(c, emision, escribe)) return if (cancelada) Fin.Acabo else elMotorSeFue()
                if (!emision.finita) return Fin.Corte("La estación cortó la conexión.")
                escribe.close()
                esperarFinal()
                return Fin.Acabo
            } catch (e: ErrorRadio) {
                return if (e.definitivo) Fin.Definitivo("${e.motivo}.") else Fin.Corte("${e.motivo}.")
            } catch (e: IOException) {
                return Fin.Corte(motivoDeRed(e))
            } finally {
                abriendo = true
                runCatching { escribe?.close() }
                c.cerrar()
            }
        }

        // El error, si no se pudo. El motor se queda con `lee`
        private fun abrirSesion(lee: ParcelFileDescriptor, extension: String): String? {
            generacion = PropiedadesAudio.generacion.value
            ajustes = CambioAsentado(ajustesDeCore())
            plan = runCatching { AjustesAudio.planConAjustes(DetectorSalida.plan(context)) }.getOrNull()
            val perfil = runCatching { ecualizador() }.getOrNull()
            eq = perfil
            val peticion = Sonoridad.peticion(null, null).let { p -> perfil?.let { peticionConEq(p, it, null) } ?: p }
            return conMotor {
                if (cancelada) { lee.close(); return@conMotor null }
                sesion = -1
                val (nueva, error) = MotorNepantla.reproducirTubo(context, lee, extension, AjustesAudio.remuestreoDelMotor, token, plan?.aJson() ?: "", peticion)
                sesion = nueva
                abriendo = false
                error
            }
        }

        // Los mismos que la música vuelve a aplicar en la canción que suena: remuestreador, volumen parejo y salida
        private fun ajustesDeCore(): List<Any?> =
            listOf(AjustesAudio.remuestreoDelMotor, Sonoridad.peticion(null, null), AjustesAudio.huellaSalida())

        // Lo que llega, al tubo. true = la estación no manda más; false = el motor lo cerró, o se canceló
        private fun pasar(c: ConexionRadio, emision: EmisionRadio, tubo: ParcelFileDescriptor): Boolean {
            // Hasta 4096 bytes, si cabe algo cabe todo: así escribir nunca espera, y cancelar se nota ya
            val b = ByteArray(4096)
            val espera = StructPollfd().apply { fd = tubo.fileDescriptor; events = OsConstants.POLLOUT.toShort() }
            while (!cancelada) {
                val n = emision.flujo.read(b)
                if (n < 0) return true
                var i = 0
                while (i < n) {
                    if (cancelada) return false
                    // Con el tubo lleno y el motor sin leer, solo aquí se nota
                    if (c.cerrada) throw IOException("cerrada")
                    try {
                        espera.revents = 0
                        if (Os.poll(arrayOf(espera), 200) == 0) continue
                        if (espera.revents.toInt() and (OsConstants.POLLERR or OsConstants.POLLHUP or OsConstants.POLLNVAL) != 0) return false
                        i += Os.write(tubo.fileDescriptor, b, i, n - i)
                    } catch (e: android.system.ErrnoException) {
                        if (e.errno != OsConstants.EINTR) return false
                    }
                }
            }
            return false
        }

        // El motor dejó de leer: o no entiende lo que llega, o acabó una canción de un Ogg, o se atoró
        private fun elMotorSeFue(): Fin {
            esperarFinal(3_000)
            val e = MotorNepantla.estadoLigero()?.takeIf { it.optLong("sesion", -1) == sesion } ?: return Fin.Corte("El motor dejó de leer la estación.")
            val errores = e.optJSONArray("errores_pistas")
            val error = (0 until (errores?.length() ?: 0)).mapNotNull { errores?.optJSONObject(it) }.lastOrNull { it.optLong("token") == token }
            // Al abrir, otra vez daría lo mismo
            return if (error?.optString("fase") == "APERTURA") Fin.Definitivo("No se entiende lo que manda la estación: ${error.optString("mensaje")}.")
            else Fin.Corte(error?.optString("mensaje")?.ifEmpty { null } ?: "La estación cortó la conexión.")
        }

        // Un archivo se oye hasta el final aunque ya haya llegado entero
        private fun esperarFinal(limiteMs: Long = Long.MAX_VALUE) {
            val desde = SystemClock.elapsedRealtime()
            while (!cancelada && SystemClock.elapsedRealtime() - desde < limiteMs) {
                val e = MotorNepantla.estadoLigero() ?: return
                if (e.optLong("sesion", -1) != sesion || e.optString("estado") in FINALES) return
                Thread.sleep(100)
            }
        }

        // Dos veces por segundo, en hiloEstado
        private fun revisar() {
            val mia = sesion
            if (cancelada || mia < 0) return
            val e = MotorNepantla.estadoLigero() ?: return
            if (sesion != mia) return // se está abriendo otra
            if (e.optLong("sesion", -1) != mia) {
                // Otro tomó el motor (las pruebas de Depuración, el analizador)
                alTerminar(null)
                return
            }
            if (abriendo) return
            if (e.optString("estado") == "REPRODUCIENDO") {
                if (suenaDesde == 0L) suenaDesde = SystemClock.elapsedRealtime()
                decir(EstadoRadio.EN_VIVO)
                RutaSalidaActual.actualizar(e.optJSONObject("ruta_salida"), e.optJSONObject("ganancia"), DetectorSalida.nombreEnCache(), e.optJSONObject("cadena"))
            }
            // La salida se fue o cambió: se vuelve a conectar, que es como reabrir donde iba
            if (e.optBoolean("salida_desconectada")) {
                PropiedadesAudio.refrescar()
                conexion?.cerrar()
            } else if (ajustes?.revisar(ajustesDeCore()) == true) {
                porAjuste = true
                conexion?.cerrar()
            } else if (generacion != PropiedadesAudio.generacion.value) {
                generacion = PropiedadesAudio.generacion.value
                val nuevo = runCatching { AjustesAudio.planConAjustes(DetectorSalida.plan(context)) }.getOrNull()
                if (nuevo != null && !nuevo.mismaSalidaQue(plan)) conexion?.cerrar() else recalcularEq()
            }
        }

        private fun ecualizador() = if (AjustesAudio.bitPerfect) EqDePista.NINGUNO else AlmacenEq.eqSinPrueba(context, ContextoEq(null))

        // Cambió el ecualizador: suena ya
        private fun recalcularEq() {
            if (cancelada || sesion < 0) return
            val nuevo = ecualizador()
            if (!cambiaElSonido(eq, nuevo)) return
            if (MotorNepantla.fijarEcualizadorPista(token, nuevo.textoMotor, nuevo.hash ?: "")?.optBoolean("ok") == true) eq = nuevo
        }
    }

    private sealed interface Fin {
        // Un archivo que terminó, o se canceló
        data object Acabo : Fin
        // Se puede volver a intentar
        data class Corte(val motivo: String) : Fin
        data class Definitivo(val motivo: String) : Fin
    }

    private val FINALES = setOf("COMPLETADO", "DETENIDO", "ERROR_FATAL")
    private const val INTENTOS = 4
    private const val SONO_BIEN_MS = 10_000L
    // Los de la música empiezan en 1
    private const val TOKENS_DESDE = 1_000_000_000L
}

internal fun motivoDeRed(e: IOException): String = when (e) {
    is java.net.UnknownHostException -> "No se encontró la estación. Revisa tu conexión o el enlace."
    is java.net.SocketTimeoutException -> "La estación tarda demasiado en responder."
    is javax.net.ssl.SSLException -> "La conexión segura con la estación falló."
    else -> "Revisa tu conexión."
}
