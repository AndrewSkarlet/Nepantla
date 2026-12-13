package com.project.nepantla.sonda.directo

import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile

/**
 * Experimento «AudioTrack nativo con AUDIO_OUTPUT_FLAG_DIRECT» (vía privada), paso 1: ubicar en el
 * proceso las funciones que hacen falta, sin ejecutarlas. Corre en el proceso aislado «:directo».
 *
 * Solo para Android 14 (API 34): usa el constructor vacío de android::AudioTrack y el set() antiguo
 * con callback en C, que en API 34 todavía existen (en API 37 ya no).
 */
object SimbolosDirecto {
    const val API_SOPORTADA = 34

    data class Requerido(val libreria: String, val simbolo: String, val uso: String)

    private const val AUDIOCLIENT = "/system/lib64/libaudioclient.so"
    private const val UTILS = "/system/lib64/libutils.so"
    private const val LIBCXX = "/system/lib64/libc++.so"

    /** Lo que usará el experimento: si falta uno, no se intenta. */
    val REQUERIDOS = listOf(
        Requerido(LIBCXX, "_Znwm", "operator new del sistema: reserva la memoria del AudioTrack"),
        Requerido(AUDIOCLIENT, "_ZN7android10AudioTrackC1Ev", "AudioTrack::AudioTrack()"),
        Requerido(
            AUDIOCLIENT,
            "_ZN7android10AudioTrack3setE19audio_stream_type_tj14audio_format_tjm20audio_output_flags_tPFviPvS4_ES4_iRKNS_2spINS_7IMemoryEEEb15audio_session_tNS0_13transfer_typeEPK20audio_offload_info_tjiPK18audio_attributes_tbfi",
            "AudioTrack::set() antiguo (callback en C, uid/pid enteros)",
        ),
        Requerido(AUDIOCLIENT, "_ZN7android10AudioTrack5startEv", "AudioTrack::start()"),
        Requerido(AUDIOCLIENT, "_ZN7android10AudioTrack5writeEPKvmb", "AudioTrack::write(buffer, bytes, blocking)"),
        Requerido(AUDIOCLIENT, "_ZN7android10AudioTrack4stopEv", "AudioTrack::stop()"),
        Requerido(AUDIOCLIENT, "_ZNK7android10AudioTrack13getSampleRateEv", "AudioTrack::getSampleRate()"),
        Requerido(AUDIOCLIENT, "_ZNK7android10AudioTrack9getOutputEv", "AudioTrack::getOutput()"),
        Requerido(UTILS, "_ZNK7android7RefBase9incStrongEPKv", "RefBase::incStrong(): la única referencia fuerte que toma la Sonda"),
        Requerido(UTILS, "_ZNK7android7RefBase9decStrongEPKv", "RefBase::decStrong(): suelta esa referencia; el sistema destruye y libera"),
        Requerido(UTILS, "_ZNK7android7RefBase14getStrongCountEv", "RefBase::getStrongCount(): para anotar referencias ajenas"),
    )

    /** Solo se comprueba que existan (los usa el sistema, no la Sonda). */
    val INFORMATIVOS = listOf(
        Requerido(LIBCXX, "_ZdlPv", "operator delete del sistema (lo llama el destructor)"),
        Requerido(AUDIOCLIENT, "_ZN7android10AudioTrackD0Ev", "destructor que libera (lo llama RefBase)"),
    )

    /**
     * Direcciones en el orden de NativoDirecto.configurar, o null si falta alguna o no se verificó.
     * [r] es el JSON de [resolver].
     */
    fun direcciones(r: JSONObject): LongArray? {
        if (r.optString("resultado") != "ok") return null
        val arr = r.optJSONArray("simbolos") ?: return null
        val porNombre = (0 until arr.length()).map { arr.getJSONObject(it) }
            .filter { it.optBoolean("encontrado") && it.optBoolean("bytesCoinciden") }
            .associate { it.getString("simbolo") to java.lang.Long.parseUnsignedLong(it.getString("direccion").removePrefix("0x"), 16) }
        val orden = REQUERIDOS.map { it.simbolo }
        return orden.map { porNombre[it] ?: return null }.toLongArray()
    }

    /** Resultado: por símbolo, la dirección y si los primeros bytes en memoria coinciden con el archivo. */
    fun resolver(): JSONObject {
        val r = JSONObject().put("api", Build.VERSION.SDK_INT).put("abi", Build.SUPPORTED_ABIS.firstOrNull())
            .put("pid", android.os.Process.myPid())
        if (Build.VERSION.SDK_INT != API_SOPORTADA) {
            return r.put("resultado", "no_disponible").put("error", "Experimento solo implementado para API $API_SOPORTADA")
        }
        // libaudioclient la carga el framework al usar AudioTrack: se fuerza sin abrir ningún stream
        runCatching { AudioTrack.getMinBufferSize(48000, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT) }
        val maps = runCatching { File("/proc/self/maps").readText() }.getOrElse {
            return r.put("resultado", "error").put("error", "No se pudo leer /proc/self/maps: $it")
        }
        val elfs = HashMap<String, ElfSimbolos?>()
        val errores = JSONArray()
        val librerias = JSONObject()
        fun elf(ruta: String): ElfSimbolos? = elfs.getOrPut(ruta) {
            runCatching { ElfSimbolos.leer(File(ruta).readBytes()) }.onFailure { errores.put("$ruta: $it") }.getOrNull()
        }
        val todos = REQUERIDOS + INFORMATIVOS
        val simbolos = JSONArray()
        var faltan = 0
        RandomAccessFile("/proc/self/mem", "r").use { mem ->
            for (req in todos) {
                val e = elf(req.libreria)
                val inicio = MapasProceso.inicio(maps, req.libreria)
                if (!librerias.has(req.libreria)) {
                    librerias.put(req.libreria, JSONObject().put("cargada", inicio != null)
                        .put("inicio", inicio?.let { "0x" + java.lang.Long.toHexString(it) } ?: JSONObject.NULL))
                }
                val valor = e?.valor(req.simbolo)
                val o = JSONObject().put("libreria", req.libreria).put("simbolo", req.simbolo).put("uso", req.uso)
                    .put("requerido", req in REQUERIDOS)
                if (e == null || inicio == null || valor == null) {
                    if (req in REQUERIDOS) faltan++
                    o.put("encontrado", false).put("motivo", when {
                        e == null -> "no se pudo leer la librería"
                        inicio == null -> "la librería no está cargada en el proceso"
                        else -> "el símbolo no existe en esta versión"
                    })
                } else {
                    val direccion = inicio - e.primeraCarga + valor
                    // Verificación sin ejecutar: los primeros 16 bytes en memoria = los del archivo
                    val archivo = e.bytesEn(valor, 16)
                    val memoria = runCatching { ByteArray(16).also { mem.seek(direccion); mem.readFully(it) } }.getOrNull()
                    val coincide = archivo != null && memoria != null && archivo.contentEquals(memoria)
                    if (!coincide && req in REQUERIDOS) faltan++
                    o.put("encontrado", true).put("direccion", "0x" + java.lang.Long.toHexString(direccion))
                        .put("bytesCoinciden", coincide)
                }
                simbolos.put(o)
            }
        }
        return r.put("resultado", if (faltan == 0) "ok" else "no_disponible")
            .put("faltan", faltan)
            .put("librerias", librerias)
            .put("simbolos", simbolos)
            .put("errores", errores)
    }
}
