package com.project.nepantla.sonda.pruebas

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import com.project.nepantla.sonda.acceso.EjecutorShell
import com.project.nepantla.sonda.acceso.ResultadoComando
import com.project.nepantla.sonda.informe.Nombres
import com.project.nepantla.sonda.informe.Privacidad
import org.json.JSONObject
import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** dumpsys capturado mientras el stream estaba abierto. */
class CapturaDump(
    /** Se vacía después de extraer el hilo, para no guardar cientos de dumps en memoria. */
    val texto: String,
    /** Cuánto tardó dumpsys (ms). */
    val ms: Long,
    val completo: Boolean,
    /** true si dumpsys terminó antes de cerrar el stream. */
    val conStreamAbierto: Boolean,
    val error: String?,
)

/** Resultado de una prueba de apertura. */
class ResultadoPrueba(
    val indice: Int,
    val combinacion: Combinacion,
    val deviceIdPedido: Int,
    /** "ok", "error" o "no_disponible". */
    val resultado: String,
    val error: String? = null,
    val codigo: Int? = null,
    val obtenido: JSONObject? = null,
    val sesion: Int? = null,
    /** Cuánto estuvo abierto el stream (ms), desde que se pidió hasta que se cerró. */
    val abiertoMs: Long = 0,
    val captura: CapturaDump? = null,
    /** ms que se esperó antes de abrir para que Android soltara la salida directa de la prueba anterior. */
    val esperaPreviaMs: Long = 0,
    /** Reintentos por AAUDIO_ERROR_INVALID_STATE (la salida directa seguía ocupada). */
    val reintentos: Int = 0,
    /** Controles del ESS leídos con tinymix mientras el stream estaba abierto (nivel 3). */
    val ess: EstadoEss? = null,
    /** El cliente de este stream en audio_policy: flags de salida pedidas y atributos (nivel 2/3). */
    val cliente: ClientePolitica? = null,
    /** Hilo de audio_flinger que atendió el stream (nivel 2/3). */
    val hilo: HiloAudio? = null,
    val veredicto: String = Veredicto.SIN_DATOS,
    /** Texto que va al ZIP: el bloque del hilo, o el dump entero si no se encontró. */
    val textoZip: String? = null,
    /** Registros del ES9218P leídos con el stream abierto (nivel 3, solo lectura). */
    val registrosEss: RegistrosEss.Lectura? = null,
) {
    val abrio: Boolean get() = resultado == "ok"
}

/**
 * D) Pruebas de apertura en el dispositivo elegido.
 *
 * SEGURIDAD: solo se escriben ceros y no se toca el volumen. Sin nivel 2/3 cada stream vive
 * 300 ms como máximo. Con nivel 2/3 se mantiene abierto (escribiendo ceros) hasta que dumpsys
 * termine, con un tope de 3 s. Siempre se cierra y se libera, aunque algo falle.
 */
class PruebasApertura(
    private val dispositivo: AudioDeviceInfo,
    private val ejecutor: EjecutorShell?,
    /** Nivel 3: leer también los controles del ESS (tinymix, solo lectura) con cada stream abierto. */
    private val leerEss: Boolean = false,
) {
    /** dumpsys de cada prueba y, con [leerEss], las lecturas de tinymix. */
    private val comandoCaptura: String =
        if (leerEss) {
            "$COMANDO_HILOS; echo '${MezcladorEss.MARCA}'; ${MezcladorEss.comando()}; echo '${RegistrosEss.MARCA}'; ${RegistrosEss.COMANDO}"
        } else COMANDO_HILOS

    private val miPid = android.os.Process.myPid()
    /** Dumps enteros guardados cuando no se encontró el hilo (se limitan para no llenar el ZIP). */
    private var dumpsSinHilo = 0

    // Última prueba que abrió: cuándo se cerró y a qué tasa (para la espera de liberación)
    private var ultimoCierreNs = 0L
    private var ultimaTasa = 0

    private val hiloDump: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "sonda-dumpsys").apply { isDaemon = true }
    }

    fun correr(
        combinaciones: List<Combinacion>,
        alAvanzar: (indice: Int, total: Int, combinacion: Combinacion) -> Unit,
        cancelado: () -> Boolean,
    ): List<ResultadoPrueba> {
        val resultados = mutableListOf<ResultadoPrueba>()
        try {
            for ((i, c) in combinaciones.withIndex()) {
                if (cancelado()) break
                alAvanzar(i, combinaciones.size, c)
                val r = runCatching {
                    when (c.api) {
                        ApiPrueba.AAUDIO -> probarAAudio(i, c)
                        ApiPrueba.AUDIOTRACK -> probarAudioTrack(i, c)
                    }
                }.getOrElse { ResultadoPrueba(i, c, dispositivo.id, "error", error = it.toString()) }
                // Un intento fallido por INVALID_STATE también deja la salida directa ocupada un momento
                if (r.abrio || r.codigo == AAUDIO_ERROR_INVALID_STATE) {
                    ultimoCierreNs = System.nanoTime()
                    ultimaTasa = c.tasa
                }
                resultados += conHilo(r)
                // Pausa para que el sistema suelte la salida antes de la siguiente prueba
                Thread.sleep(PAUSA_ENTRE_PRUEBAS_MS)
            }
        } finally {
            hiloDump.shutdown()
        }
        return resultados
    }

    /** Extrae el hilo del dump capturado y decide el veredicto. */
    private fun conHilo(r: ResultadoPrueba): ResultadoPrueba {
        val captura = r.captura?.texto.orEmpty()
        val dump = captura.substringBefore(MezcladorEss.MARCA)
        val ess = if (leerEss && r.abrio) captura.substringAfter(MezcladorEss.MARCA, "").substringBefore(RegistrosEss.MARCA)
            .takeIf { it.isNotBlank() }?.let { MezcladorEss.parsear(it) }?.takeIf { it.controles.isNotEmpty() } else null
        val registrosEss = if (leerEss && r.abrio) RegistrosEss.parsear(captura.substringAfter(RegistrosEss.MARCA, "")) else null
        val hilo = if (dump.isNotEmpty() && r.abrio) ExtractorHilos.buscarConMixPort(dump, r.sesion, miPid) else null
        val cliente = r.sesion?.let { s ->
            ExtractorHilos.clientesPolitica(dump.substringAfter(ExtractorHilos.MARCA_POLITICA, "")).firstOrNull { it.sesion == s }
        }
        val textoZip = when {
            hilo != null -> hilo.texto
            dump.isNotEmpty() && r.abrio && dumpsSinHilo < MAX_DUMPS_SIN_HILO -> { dumpsSinHilo++; dump }
            else -> null
        }?.let { Privacidad.enmascararMac(it) }
        val sharing = if (r.combinacion.api == ApiPrueba.AAUDIO) r.obtenido?.optString("sharing") else null
        return ResultadoPrueba(
            r.indice, r.combinacion, r.deviceIdPedido, r.resultado, r.error, r.codigo, r.obtenido, r.sesion,
            r.abiertoMs, r.captura?.let { CapturaDump("", it.ms, it.completo, it.conStreamAbierto, it.error) },
            r.esperaPreviaMs, r.reintentos, ess, cliente, hilo?.copy(texto = ""), Veredicto.de(r.abrio, hilo, sharing), textoZip,
            registrosEss,
        )
    }

    /**
     * Android tarda en soltar una salida DIRECT después de cerrarla (en el G8, ~614 ms) y
     * direct_pcm admite una sola abierta: si la prueba anterior y esta pasan de 192 kHz, se
     * espera hasta [ESPERA_LIBERACION_MS] desde el cierre anterior (lo mismo que hace el motor).
     */
    private fun esperarLiberacion(tasa: Int): Long {
        if (ultimaTasa <= MAX_SIN_DIRECTA || tasa <= MAX_SIN_DIRECTA) return 0
        val falta = ESPERA_LIBERACION_MS - (System.nanoTime() - ultimoCierreNs) / 1_000_000
        if (falta > 0) Thread.sleep(falta)
        return falta.coerceAtLeast(0)
    }

    // ---------------------------------------------------------------- AAudio

    private fun probarAAudio(i: Int, c: Combinacion): ResultadoPrueba {
        if (Build.VERSION.SDK_INT < c.formato.apiMinima) {
            return ResultadoPrueba(i, c, dispositivo.id, "no_disponible", error = "${c.formato.nombre} necesita API ${c.formato.apiMinima}")
        }
        val espera = esperarLiberacion(c.tasa)
        var inicio = System.nanoTime()
        val fijarContenido = c.control != Control.AAUDIO_SIN_CONTENIDO
        var r = AAudioNativo.abrir(c.tasa, c.formato.aaudio, c.sharing!!, c.performance!!, dispositivo.id, 2, fijarContenido)
        // La salida directa sigue ocupada por un stream que se acaba de cerrar: se reintenta como el motor
        var reintentos = 0
        while (r[0].toInt() == AAUDIO_ERROR_INVALID_STATE && c.tasa > MAX_SIN_DIRECTA && reintentos < REINTENTOS_DIRECTA) {
            Thread.sleep(ESPERA_REINTENTO_MS)
            reintentos++
            inicio = System.nanoTime()
            r = AAudioNativo.abrir(c.tasa, c.formato.aaudio, c.sharing, c.performance, dispositivo.id, 2, fijarContenido)
        }
        if (r[0] < 0) {
            return ResultadoPrueba(
                i, c, dispositivo.id, "error", error = AAudioNativo.textoResultado(r[0].toInt()),
                codigo = r[0].toInt(), abiertoMs = msDesde(inicio), esperaPreviaMs = espera, reintentos = reintentos,
            )
        }
        val handle = r[1]
        var info: AAudioNativo.Info? = null
        var errorInicio: Int = 0
        var pendiente: Pendiente? = null
        var abiertoMs: Long
        try {
            errorInicio = AAudioNativo.iniciar(handle)
            pendiente = sostener(inicio)
            info = AAudioNativo.Info.desde(AAudioNativo.info(handle))
        } finally {
            AAudioNativo.cerrar(handle)
            abiertoMs = msDesde(inicio)
        }
        val captura = pendiente?.terminar()
        val inf = info!!
        val obtenido = JSONObject().apply {
            put("tasa", inf.tasa)
            put("formato", Nombres.formatoAAudio(inf.formato))
            put("canales", inf.canales)
            put("sharing", Nombres.sharingAAudio(inf.sharing))
            put("performance", Nombres.performanceAAudio(inf.performance))
            put("deviceId", inf.deviceId)
            put("framesPerBurst", inf.framesPerBurst)
            put("bufferCapacity", inf.bufferCapacity)
            put("bufferSize", inf.bufferSize)
            put("sessionId", inf.sessionId)
            put("callbacks", inf.callbacks)
            if (errorInicio < 0) put("errorInicio", AAudioNativo.textoResultado(errorInicio))
            if (inf.error < 0) put("errorStream", AAudioNativo.textoResultado(inf.error))
        }
        return ResultadoPrueba(
            i, c, dispositivo.id, "ok", obtenido = obtenido, sesion = inf.sessionId.takeIf { it > 0 },
            abiertoMs = abiertoMs, captura = captura, esperaPreviaMs = espera, reintentos = reintentos,
        )
    }

    // ---------------------------------------------------------------- AudioTrack

    private fun probarAudioTrack(i: Int, c: Combinacion): ResultadoPrueba {
        if (Build.VERSION.SDK_INT < c.formato.apiMinima) {
            return ResultadoPrueba(i, c, dispositivo.id, "no_disponible", error = "${c.formato.nombreEncoding} necesita API ${c.formato.apiMinima}")
        }
        val espera = esperarLiberacion(c.tasa)
        val inicio = System.nanoTime()
        val canales = AudioFormat.CHANNEL_OUT_STEREO
        val bytesFrame = 2 * when (c.formato) {
            FormatoPrueba.I16 -> 2; FormatoPrueba.I24_PACKED -> 3; else -> 4
        }
        // getMinBufferSize rechaza algunas tasas altas que el AudioTrack sí puede abrir: entonces
        // se anota y se intenta con un búfer explícito de ~100 ms
        val minBuffer = AudioTrack.getMinBufferSize(c.tasa, canales, c.formato.encoding)
        val minimo = if (minBuffer > 0) minBuffer else c.tasa / 10 * bytesFrame
        // Control: búfer igual al mínimo (< 100 ms) para que Android no active el ahorro de energía
        // (shouldEnablePowerSaving → DEEP_BUFFER); el normal usa el doble del mínimo
        val controlCorto = c.control == Control.AT_CT_UNKNOWN_BUFER_CORTO
        val bytesBufer = if (controlCorto) minimo else minimo * 2
        val contenido = if (controlCorto) AudioAttributes.CONTENT_TYPE_UNKNOWN else AudioAttributes.CONTENT_TYPE_MUSIC
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(contenido).build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder().setEncoding(c.formato.encoding).setSampleRate(c.tasa)
                        .setChannelMask(canales).build(),
                )
                .setBufferSizeInBytes(bytesBufer)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) {
            return ResultadoPrueba(
                i, c, dispositivo.id, "error", error = e.toString(), abiertoMs = msDesde(inicio),
                obtenido = JSONObject().put("minBufferSize", minBuffer),
            )
        }
        val parar = AtomicBoolean(false)
        var escritor: Thread? = null
        var pendiente: Pendiente? = null
        var obtenido: JSONObject? = null
        var error: String? = null
        var abiertoMs: Long
        try {
            if (track.state != AudioTrack.STATE_INITIALIZED) {
                error = "AudioTrack no se inicializó (estado ${track.state})"
            } else {
                if (c.preferido == true) track.setPreferredDevice(dispositivo)
                val tam = (minimo / bytesFrame).coerceAtLeast(1) * bytesFrame
                // Silencio: un búfer de ceros que se escribe una y otra vez
                val ceros = ByteBuffer.allocateDirect(tam)
                fun escribir(): Int {
                    ceros.clear()
                    return track.write(ceros, tam, AudioTrack.WRITE_NON_BLOCKING)
                }
                escribir()
                track.play()
                escritor = thread(name = "sonda-ceros", isDaemon = true) {
                    while (!parar.get()) {
                        val n = runCatching { escribir() }.getOrDefault(-1)
                        if (n < 0) break
                        if (n == 0) Thread.sleep(5)
                    }
                }
                pendiente = sostener(inicio)
                val ruta = track.routedDevice
                obtenido = JSONObject().apply {
                    put("minBufferSize", minBuffer)
                    put("buferPedidoMs", bytesBufer / bytesFrame * 1000L / c.tasa)
                    put("tasa", track.sampleRate)
                    put("tasaReproduccion", track.playbackRate)
                    put("formato", Nombres.codificacion(track.audioFormat))
                    put("canales", track.channelCount)
                    put("routedDevice", ruta?.let {
                        JSONObject().put("id", it.id).put("tipoNombre", Nombres.tipoDispositivo(it.type))
                            .put("nombre", it.productName?.toString() ?: "")
                    } ?: JSONObject.NULL)
                    put("sessionId", track.audioSessionId)
                    put("bufferSize", track.bufferSizeInFrames)
                    put("bufferCapacity", track.bufferCapacityInFrames)
                    put("underruns", track.underrunCount)
                    put("performance", when (track.performanceMode) {
                        AudioTrack.PERFORMANCE_MODE_LOW_LATENCY -> "LOW_LATENCY"
                        AudioTrack.PERFORMANCE_MODE_POWER_SAVING -> "POWER_SAVING"
                        else -> "NONE"
                    })
                }
            }
        } catch (e: Exception) {
            error = e.toString()
        } finally {
            parar.set(true)
            runCatching { escritor?.join(200) }
            runCatching { track.pause(); track.flush(); track.stop() }
            track.release()
            abiertoMs = msDesde(inicio)
        }
        val captura = pendiente?.terminar()
        return ResultadoPrueba(
            i, c, dispositivo.id, if (error == null) "ok" else "error", error = error, obtenido = obtenido,
            sesion = obtenido?.optInt("sessionId")?.takeIf { it > 0 }, abiertoMs = abiertoMs, captura = captura,
            esperaPreviaMs = espera,
        )
    }

    // ---------------------------------------------------------------- Sostener el stream

    /** dumpsys lanzado mientras el stream está abierto; se termina de esperar después de cerrar. */
    private inner class Pendiente(private val futuro: Future<ResultadoComando>?, private val listo: ResultadoComando?) {
        fun terminar(): CapturaDump? {
            if (listo != null) return listo.aCaptura(true)
            val f = futuro ?: return null
            // El stream ya se cerró por el tope de 3 s: se espera el resto del dump
            val r = try {
                f.get(TOPE_DUMP_MS, TimeUnit.MILLISECONDS)
            } catch (e: Exception) {
                f.cancel(true)
                return CapturaDump("", TOPE_DUMP_MS, false, false, "dumpsys no terminó: $e")
            }
            return r.aCaptura(false)
        }
    }

    private fun ResultadoComando.aCaptura(abierto: Boolean) = CapturaDump(salida, ms, completo, abierto, error)

    /**
     * Mantiene el stream abierto. Sin shell: hasta 300 ms desde que se pidió. Con shell: hasta que
     * dumpsys termine, con un tope de 3 s.
     */
    private fun sostener(inicio: Long): Pendiente? {
        val ej = ejecutor
        if (ej == null) {
            dormir(TOPE_SIN_SHELL_MS - MARGEN_CIERRE_MS - msDesde(inicio))
            return null
        }
        val futuro = hiloDump.submit<ResultadoComando> { ej.ejecutar(comandoCaptura, TOPE_DUMP_MS) }
        val resta = (TOPE_CON_SHELL_MS - MARGEN_CIERRE_MS - msDesde(inicio)).coerceAtLeast(1)
        return try {
            Pendiente(null, futuro.get(resta, TimeUnit.MILLISECONDS))
        } catch (_: TimeoutException) {
            Pendiente(futuro, null)
        } catch (e: Exception) {
            Pendiente(null, ResultadoComando("", msDesde(inicio), false, e.toString()))
        }
    }

    private fun dormir(ms: Long) {
        if (ms > 0) Thread.sleep(ms)
    }

    private fun msDesde(inicio: Long) = (System.nanoTime() - inicio) / 1_000_000

    companion object {
        /** audio_flinger completo y, de audio_policy, solo los outputs abiertos (para saber el mixPort de cada hilo). */
        const val COMANDO_HILOS = "dumpsys media.audio_flinger; echo '${ExtractorHilos.MARCA_POLITICA}'; " +
            "dumpsys media.audio_policy | grep -E -A5 'IOProfile name:|Session ID: [0-9]+; uid'"
        const val TOPE_SIN_SHELL_MS = 300L
        const val TOPE_CON_SHELL_MS = 3_000L
        const val TOPE_DUMP_MS = 8_000L
        /** Tiempo que se reserva para detener, cerrar y liberar dentro del tope. */
        const val MARGEN_CIERRE_MS = 60L
        const val PAUSA_ENTRE_PRUEBAS_MS = 150L
        const val MAX_DUMPS_SIN_HILO = 5
        /** Por encima de esto Android busca salida directa (G8: direct_pcm). */
        const val MAX_SIN_DIRECTA = 192_000
        /** Margen sobre los ~614 ms que tarda el G8 en soltar la salida directa (el motor usa lo mismo). */
        const val ESPERA_LIBERACION_MS = 1_000L
        const val REINTENTOS_DIRECTA = 4
        const val ESPERA_REINTENTO_MS = 250L
        const val AAUDIO_ERROR_INVALID_STATE = -895
    }
}
