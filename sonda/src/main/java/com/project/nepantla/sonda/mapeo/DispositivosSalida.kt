package com.project.nepantla.sonda.mapeo

import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioProfile
import android.os.Build
import androidx.annotation.RequiresApi
import com.project.nepantla.sonda.informe.Nombres
import com.project.nepantla.sonda.informe.Privacidad
import org.json.JSONArray
import org.json.JSONObject

/**
 * C) Lo que Android dice de cada dispositivo de salida y de la salida directa. Cambia con lo que
 * esté conectado, por eso se guarda en cada escenario.
 */
object DispositivosSalida {

    val TASAS = listOf(44100, 48000, 88200, 96000, 176400, 192000, 352800, 384000)

    /** Formatos que se preguntan a getDirectPlaybackSupport: PCM en todas las tasas, comprimidos a 48 kHz. */
    private val PCM = listOf(
        AudioFormat.ENCODING_PCM_16BIT, 21 /* PCM_24BIT_PACKED */, 22 /* PCM_32BIT */, AudioFormat.ENCODING_PCM_FLOAT,
    )
    private val COMPRIMIDOS = listOf(
        AudioFormat.ENCODING_MP3, AudioFormat.ENCODING_AAC_LC, 20 /* OPUS */, AudioFormat.ENCODING_AC3,
        AudioFormat.ENCODING_E_AC3, AudioFormat.ENCODING_DTS, AudioFormat.ENCODING_DTS_HD,
        AudioFormat.ENCODING_DOLBY_TRUEHD,
    )

    fun salidas(contexto: Context): List<AudioDeviceInfo> =
        contexto.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()

    /** El dispositivo al que va MEDIA ahora (API 33+); antes, null. */
    fun salidaMedia(contexto: Context): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val am = contexto.getSystemService(AudioManager::class.java)
        val d = runCatching { am.getAudioDevicesForAttributes(atributosMusica()).firstOrNull() }.getOrNull() ?: return null
        return salidas(contexto).firstOrNull { it.type == d.type && it.address == d.address }
    }

    fun atributosMusica(): AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    fun mapear(contexto: Context): JSONObject {
        val am = contexto.getSystemService(AudioManager::class.java)
        val pm = contexto.packageManager
        return JSONObject().apply {
            put("tasaSalida", am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: JSONObject.NULL)
            put("framesPorBuffer", am.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull() ?: JSONObject.NULL)
            put("bajaLatencia", pm.hasSystemFeature(PackageManager.FEATURE_AUDIO_LOW_LATENCY))
            put("proAudio", pm.hasSystemFeature(PackageManager.FEATURE_AUDIO_PRO))
            put("dispositivos", JSONArray(salidas(contexto).map { dispositivo(am, it) }))
            // Descriptores USB (solo lectura, sin abrir el dispositivo)
            put("usb", runCatching { DescriptoresUsb.leer(contexto) }.getOrElse { JSONObject().put("error", it.toString()) })
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                put("perfilesDirectos", perfilesDirectos(am))
                put("soporteDirecto", soporteDirecto())
            } else {
                put("perfilesDirectos", JSONObject.NULL)
                put("soporteDirecto", JSONObject.NULL)
            }
        }
    }

    /** Resumen corto de un dispositivo (para el escenario). */
    fun resumen(d: AudioDeviceInfo) = JSONObject().apply {
        put("id", d.id)
        put("tipo", d.type)
        put("tipoNombre", Nombres.tipoDispositivo(d.type))
        put("nombre", d.productName?.toString() ?: "")
    }

    fun dispositivo(am: AudioManager, d: AudioDeviceInfo): JSONObject = resumen(d).apply {
        put("direccion", Privacidad.enmascararMac(d.address ?: ""))
        put("tasas", JSONArray(d.sampleRates.toList()))
        put("canales", JSONArray(d.channelCounts.toList()))
        put("mascarasCanal", JSONArray(d.channelMasks.toList()))
        put("mascarasIndice", JSONArray(d.channelIndexMasks.toList()))
        put("codificaciones", JSONArray(d.encodings.map { Nombres.codificacion(it) }))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            put("modosEncapsulamiento", JSONArray(d.encapsulationModes.toList()))
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            put("perfiles", JSONArray(d.audioProfiles.map { perfil(it) }))
            put("descriptores", JSONArray(d.audioDescriptors.map { desc ->
                JSONObject().apply {
                    put("estandar", desc.standard)
                    put("descriptor", desc.descriptor.joinToString("") { "%02x".format(it) })
                    put("encapsulamiento", desc.encapsulationType)
                }
            }))
        } else {
            put("perfiles", JSONObject.NULL)
            put("descriptores", JSONObject.NULL)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            mixerAttributes(am, d, this)
        } else {
            put("mixerAttributes", JSONObject.NULL)
            put("bitPerfect", JSONObject.NULL)
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun perfil(p: AudioProfile) = JSONObject().apply {
        put("formato", Nombres.codificacion(p.format))
        put("tasas", JSONArray(p.sampleRates.toList()))
        put("mascarasCanal", JSONArray(p.channelMasks.toList()))
        put("mascarasIndice", JSONArray(p.channelIndexMasks.toList()))
        put("encapsulamiento", p.encapsulationType)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun mixerAttributes(am: AudioManager, d: AudioDeviceInfo, json: JSONObject) {
        val lista = runCatching { am.getSupportedMixerAttributes(d) }.getOrElse {
            json.put("mixerAttributes", JSONObject.NULL)
            json.put("mixerAttributesError", it.toString())
            json.put("bitPerfect", JSONObject.NULL)
            return
        }
        json.put("mixerAttributes", JSONArray(lista.map { m ->
            JSONObject().apply {
                put("formato", Nombres.codificacion(m.format.encoding))
                put("tasa", m.format.sampleRate)
                put("mascaraCanal", m.format.channelMask)
                put("comportamiento", if (m.mixerBehavior == 1 /* MIXER_BEHAVIOR_BIT_PERFECT */) "BIT_PERFECT" else "DEFAULT")
            }
        }))
        json.put("bitPerfect", lista.any { it.mixerBehavior == 1 })
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun perfilesDirectos(am: AudioManager): Any = runCatching {
        JSONArray(am.getDirectProfilesForAttributes(atributosMusica()).map { perfil(it) })
    }.getOrElse { JSONObject().put("error", it.toString()) }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun soporteDirecto(): JSONArray {
        val atributos = atributosMusica()
        val consultas = PCM.flatMap { cod -> TASAS.map { cod to it } } + COMPRIMIDOS.map { it to 48000 }
        return JSONArray(consultas.map { (cod, tasa) ->
            // AudioFormat.Builder rechaza algunas tasas (en el G8, más de 192 kHz): se anota el error
            // en vez de saltar la consulta, para que se sepa que no se pudo preguntar
            val r = runCatching {
                val formato = AudioFormat.Builder().setEncoding(cod).setSampleRate(tasa)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
                AudioManager.getDirectPlaybackSupport(formato, atributos)
            }
            JSONObject().apply {
                put("formato", Nombres.codificacion(cod))
                put("tasa", tasa)
                put("canales", 2)
                r.onSuccess {
                    put("valor", it)
                    put("banderas", JSONArray(Nombres.banderasDirectas(it)))
                }.onFailure { put("error", it.toString()) }
            }
        })
    }
}
