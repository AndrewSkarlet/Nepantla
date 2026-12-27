package com.project.nepantla

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Build
import android.os.Process
import androidx.annotation.Keep
import java.nio.Buffer
import java.nio.ByteBuffer
import java.nio.ByteOrder

// 0.34.6: la pista de Android a la que escribe el motor cuando la salida es AudioTrack (motor/src/salida/audiotrack.rs).
// El motor la usa por JNI, desde su propio hilo. Aquí no sale ninguna excepción: una que llegue a Rust solo se ve como «falló»,
// y así el motor sabe el motivo y sale por AAudio.
//
// Los formatos son los códigos de AAudio, que son los del motor (salida/codigos.rs)
@Keep
class SalidaAudioTrack private constructor(private val pista: AudioTrack?, private val fallo: String?, private val formato: Int, bytesTrozo: Int) {
    private val memoria: ByteBuffer = ByteBuffer.allocateDirect(bytesTrozo).order(ByteOrder.nativeOrder())
    private var prioridadPuesta = false
    private var escritos = 0L
    // Lo escrito más el trozo que se está escribiendo
    @Volatile private var entregados = 0L

    // null = abrió bien
    @Keep fun error(): String? = fallo

    @Keep fun trozo(): ByteBuffer = memoria

    // Frecuencia, canales, formato, frames del búfer y dispositivo, como quedaron; 0 = no se sabe
    @Keep fun datos(): IntArray {
        val p = pista ?: return IntArray(5)
        return runCatching {
            intArrayOf(p.sampleRate, p.channelCount, if (p.audioFormat == codificacion(formato)) formato else 0, p.bufferSizeInFrames, p.routedDevice?.id ?: 0)
        }.getOrElse { IntArray(5) }
    }

    // Espera a que haya sitio. Devuelve los bytes que aceptó, o un error negativo de AudioTrack
    @Keep fun escribir(desde: Int, bytes: Int): Int = try {
        if (!prioridadPuesta) {
            prioridadPuesta = true
            // Por JNI, el hilo nace con prioridad normal: con el teléfono ocupado habría cortes
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
        }
        // Como Buffer: en Android 8, ByteBuffer no tiene sus propios limit() y position(), y la app se cerraría
        (memoria as Buffer).limit(desde + bytes).position(desde)
        entregados = (escritos + bytes) / bytesPorFrame(formato)
        (pista?.write(memoria, bytes, AudioTrack.WRITE_BLOCKING) ?: AudioTrack.ERROR_INVALID_OPERATION).also { if (it > 0) escritos += it }
    } catch (_: Exception) {
        AudioTrack.ERROR
    }

    // Cuántos ms faltan para oír lo último que entregó el motor. −1 = Android todavía no lo dice
    @Keep fun retraso(): Int = runCatching {
        val p = pista ?: return -1
        val t = AudioTimestamp()
        if (!p.getTimestamp(t)) return -1
        val pasados = (System.nanoTime() - t.nanoTime) / 1_000_000
        ((entregados - t.framePosition) * 1_000 / p.sampleRate - pasados).toInt()
    }.getOrDefault(-1)

    @Keep fun cortes(): Int = runCatching { pista?.underrunCount }.getOrNull() ?: -1

    // La pausa larga: lo que ya tiene Android se conserva
    @Keep fun pausar(si: Boolean): Boolean = runCatching {
        val p = pista ?: return false
        if (si) p.pause() else p.play()
        p.playState == if (si) AudioTrack.PLAYSTATE_PAUSED else AudioTrack.PLAYSTATE_PLAYING
    }.getOrDefault(false)

    // `hastaElFinal`: se espera a que suene lo que falta. Si no, la pausa lo baja con un fundido corto de Android, sin chasquido
    @Keep fun cerrar(hastaElFinal: Boolean) {
        val p = pista ?: return
        runCatching {
            val esperaMs = if (hastaElFinal) { p.stop(); p.bufferSizeInFrames * 1000L / p.sampleRate + 50 } else { p.pause(); 60L }
            Thread.sleep(esperaMs.coerceIn(0, 1_000))
        }
        runCatching { p.release() }
    }

    companion object {
        // Menos deja la música expuesta a cortes con la pantalla apagada; más, se nota al pausar
        private const val BUFER_MS = 120

        internal fun codificacion(formato: Int, api: Int = Build.VERSION.SDK_INT): Int? = when (formato) {
            1 -> AudioFormat.ENCODING_PCM_16BIT
            2 -> AudioFormat.ENCODING_PCM_FLOAT
            3 -> AudioFormat.ENCODING_PCM_24BIT_PACKED.takeIf { api >= Build.VERSION_CODES.S }
            4 -> AudioFormat.ENCODING_PCM_32BIT.takeIf { api >= Build.VERSION_CODES.S }
            else -> null
        }

        internal fun bytesPorFrame(formato: Int): Int = 2 * when (formato) { 1 -> 2; 3 -> 3; else -> 4 }

        // El mínimo de Android o BUFER_MS, lo que sea más, en frames completos
        internal fun bytesDeBufer(minimo: Int, hz: Int, formato: Int): Int {
            val frame = bytesPorFrame(formato)
            return (maxOf(minimo, hz * BUFER_MS / 1000 * frame) + frame - 1) / frame * frame
        }

        @Keep @JvmStatic
        fun abrir(hz: Int, formato: Int, bytesTrozo: Int): SalidaAudioTrack {
            var pista: AudioTrack? = null
            return try {
                val codigo = codificacion(formato) ?: throw UnsupportedOperationException("este Android no abre ese formato")
                val minimo = AudioTrack.getMinBufferSize(hz, AudioFormat.CHANNEL_OUT_STEREO, codigo)
                if (minimo <= 0) throw UnsupportedOperationException("Android no admite esa frecuencia con ese formato")
                val nueva = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(hz).setEncoding(codigo).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(bytesDeBufer(minimo, hz, formato))
                    .build()
                pista = nueva
                check(nueva.state == AudioTrack.STATE_INITIALIZED) { "no quedó lista" }
                nueva.play()
                check(nueva.playState == AudioTrack.PLAYSTATE_PLAYING) { "no arrancó" }
                SalidaAudioTrack(nueva, null, formato, bytesTrozo)
            } catch (e: Exception) {
                runCatching { pista?.release() }
                SalidaAudioTrack(null, e.message ?: e.javaClass.simpleName, formato, 0)
            }
        }
    }
}
