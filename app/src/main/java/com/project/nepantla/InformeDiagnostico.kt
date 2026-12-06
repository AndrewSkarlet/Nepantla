package com.project.nepantla

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

// ---------- Informe de diagnóstico del motor (.nadreport + .txt) ----------
//
// .nadreport = JSON versionado (para analizarlo con herramientas)
// .txt       = el mismo contenido, legible por personas
// Privacidad: por defecto NO incluye el nombre de la canción ni rutas.
object InformeDiagnostico {
    const val VERSION_ESQUEMA = 1

    class Informe(val json: JSONObject, val texto: String, val nombreBase: String)

    fun crear(context: Context, cancion: Cancion?, incluirNombre: Boolean): Informe? {
        val motor = MotorNepantla.informe() ?: return null
        val ahora = Date()
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(ahora)
        val json = JSONObject().apply {
            put("schema_version", VERSION_ESQUEMA)
            put("tipo", "NEPANTLA_INFORME_DIAGNOSTICO_AUDIO")
            put("creado", iso)
            put("zona_horaria", TimeZone.getDefault().id)
            put("aplicacion", JSONObject().apply {
                put("paquete", context.packageName)
                put("version", BuildConfig.VERSION_NAME)
                put("codigo_version", BuildConfig.VERSION_CODE)
                put("tipo_compilacion", BuildConfig.BUILD_TYPE)
                put("commit_git", BuildConfig.COMMIT_GIT.ifEmpty { JSONObject.NULL })
                put("version_motor", MotorNepantla.version() ?: JSONObject.NULL)
            })
            put("dispositivo", datosDispositivo())
            put("audio_android", datosAudio(context))
            put("privacidad", JSONObject().apply {
                put("nombre_de_archivo_incluido", incluirNombre)
                put("rutas_incluidas", false)
            })
            put("cancion", if (incluirNombre && cancion != null) JSONObject().apply {
                put("titulo", cancion.titulo)
                put("artista", cancion.artista)
            } else JSONObject.NULL)
            put("motor", motor)
        }
        val nombreBase = "nepantla-diagnostico-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(ahora)
        return Informe(json, aTexto(json), nombreBase)
    }

    private fun datosDispositivo() = JSONObject().apply {
        put("fabricante", Build.MANUFACTURER)
        put("modelo", Build.MODEL)
        put("dispositivo", Build.DEVICE)
        put("android", Build.VERSION.RELEASE)
        put("sdk", Build.VERSION.SDK_INT)
        put("compilacion_rom", Build.DISPLAY)
        put("abis", JSONArray(Build.SUPPORTED_ABIS.toList()))
    }

    private fun datosAudio(context: Context) = JSONObject().apply {
        val am = context.getSystemService(AudioManager::class.java)
        put("frecuencia_salida_nativa", am?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: JSONObject.NULL)
        put("frames_por_bufer_nativo", am?.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull() ?: JSONObject.NULL)
        put("dispositivos_salida", JSONArray().apply {
            am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.forEach { d ->
                put(JSONObject().apply {
                    put("tipo", tipoDispositivo(d.type))
                    put("frecuencias", JSONArray(d.sampleRates.toList()))
                    put("canales", JSONArray(d.channelCounts.toList()))
                    put("codificaciones", JSONArray(d.encodings.toList()))
                })
            }
        })
    }

    fun tipoDispositivo(tipo: Int) = when (tipo) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "BOCINA_INTERNA"
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "AURICULAR_INTERNO"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "AUDIFONOS_CABLE"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "DIADEMA_CABLE"
        AudioDeviceInfo.TYPE_USB_DEVICE -> "USB_DISPOSITIVO"
        AudioDeviceInfo.TYPE_USB_HEADSET -> "USB_DIADEMA"
        AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB_ACCESORIO"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "BLUETOOTH_A2DP"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "BLUETOOTH_SCO"
        AudioDeviceInfo.TYPE_HDMI -> "HDMI"
        AudioDeviceInfo.TYPE_TELEPHONY -> "TELEFONIA"
        else -> "OTRO_$tipo"
    }

    // ---------- Texto legible ----------

    private fun v(o: JSONObject?, clave: String, unidad: String = ""): String =
        if (o == null || o.isNull(clave)) "desconocido" else o.opt(clave).let { x ->
            when (x) {
                is Double -> String.format(Locale.US, "%.2f", x)
                else -> x.toString()
            } + unidad
        }

    fun aTexto(j: JSONObject): String = buildString {
        val app = j.optJSONObject("aplicacion")
        val disp = j.optJSONObject("dispositivo")
        val audio = j.optJSONObject("audio_android")
        val motor = j.optJSONObject("motor")
        val origen = motor?.optJSONObject("origen")
        val pcm = motor?.optJSONObject("pcm")
        val salida = motor?.optJSONObject("salida")
        val m = motor?.optJSONObject("metricas")

        appendLine("NEPANTLA · INFORME DE DIAGNÓSTICO DE AUDIO")
        appendLine("Esquema ${j.optInt("schema_version")} · ${j.optString("creado")}")
        appendLine()
        appendLine("== Aplicación ==")
        appendLine("Versión: ${v(app, "version")} (${v(app, "tipo_compilacion")}) · commit ${v(app, "commit_git")}")
        appendLine("Motor: ${v(app, "version_motor")}")
        appendLine()
        appendLine("== Dispositivo ==")
        appendLine("${v(disp, "fabricante")} ${v(disp, "modelo")} · Android ${v(disp, "android")} (SDK ${v(disp, "sdk")})")
        appendLine("ROM: ${v(disp, "compilacion_rom")}")
        appendLine("Mezclador de Android: ${v(audio, "frecuencia_salida_nativa", " Hz")} · ${v(audio, "frames_por_bufer_nativo")} frames por búfer")
        audio?.optJSONArray("dispositivos_salida")?.let { a ->
            for (i in 0 until a.length()) appendLine("  Salida: ${a.getJSONObject(i).optString("tipo")}")
        }
        j.optJSONObject("cancion")?.let { appendLine("Canción: ${it.optString("titulo")} — ${it.optString("artista")}") }
            ?: appendLine("Canción: (nombre oculto por privacidad)")
        appendLine()
        if (motor == null) { appendLine("Sin datos del motor"); return@buildString }
        appendLine("== Sesión ${motor.optLong("id_sesion")} ==")
        appendLine("Estado final: ${v(motor, "estado_final")} · motivo: ${v(motor, "motivo_terminacion")}")
        appendLine("Duración de la sesión: ${v(motor, "duracion_sesion_ms", " ms")}")
        appendLine()
        appendLine("== Formato por etapa ==")
        appendLine("Origen:  ${v(origen, "contenedor")} · ${v(origen, "codec")} · ${v(origen, "frecuencia", " Hz")} · ${v(origen, "bits", " bits")} · ${v(origen, "canales")} canales")
        appendLine("Decodificador: ${v(origen, "decodificador")}")
        appendLine("PCM interno: ${v(pcm, "frecuencia", " Hz")} · ${v(pcm, "canales")} canales · precisión ${v(pcm, "precision_procesamiento")}")
        appendLine("DSP: no implementado (sin procesamiento)")
        appendLine("Salida (${v(salida, "backend")}):")
        appendLine("  Frecuencia pedida ${v(salida, "frecuencia_solicitada", " Hz")} · aceptada ${v(salida, "frecuencia_aceptada", " Hz")}")
        appendLine("  Formato pedido ${v(salida, "formato_solicitado")} · aceptado ${v(salida, "formato_aceptado")}")
        appendLine("  Modo ${v(salida, "modo_compartido")} · rendimiento ${v(salida, "modo_rendimiento")} · ráfaga ${v(salida, "frames_por_rafaga")} frames")
        appendLine("  Mezclador (sondeo) ${v(salida, "frecuencia_mezclador_sondeo", " Hz")} · latencia estimada ${v(salida, "latencia_estimada_ms", " ms")}")
        motor.optJSONArray("conversiones_aplicadas")?.let { c ->
            appendLine("Conversiones:")
            for (i in 0 until c.length()) appendLine("  • ${c.getString(i)}")
        }
        appendLine()
        appendLine("== Rendimiento ==")
        appendLine("Lectura: ${v(m, "bytes_leidos")} bytes en ${v(m, "ms_lectura", " ms")} · errores ${v(m, "errores_lectura")}")
        appendLine("Decodificación: ${v(m, "paquetes")} paquetes · ${v(m, "paquetes_danados")} dañados · ${v(m, "frames_por_segundo")} frames/s")
        appendLine("  Por paquete: prom ${v(m, "ms_promedio_paquete", " ms")} · máx ${v(m, "ms_max_paquete", " ms")}")
        appendLine("  Tiempo real: prom ${v(m, "factor_tiempo_real_promedio", "×")} · mín ${v(m, "factor_tiempo_real_min", "×")} · máx ${v(m, "factor_tiempo_real_max", "×")}")
        appendLine("Búfer: ${v(m, "bufer_capacidad_frames")} frames · ocupación prom ${v(m, "bufer_ocupacion_promedio_porcentaje", " %")} · máx ${v(m, "bufer_ocupacion_max_porcentaje", " %")}")
        appendLine("  Subdesbordamientos: ${v(m, "subdesbordamientos")} (motor) · ${v(m, "subdesbordamientos_sistema")} (AAudio)")
        appendLine("Salida: ${v(m, "frames_enviados")} frames · ${v(m, "callbacks")} callbacks de ${v(m, "frames_por_callback")} frames · errores ${v(m, "errores_salida")}")
        appendLine("Inicialización: ${v(m, "ms_inicializacion", " ms")} · errores recuperables ${v(m, "errores_recuperables")} · fatales ${v(m, "errores_fatales")}")
        motor.optJSONArray("errores")?.takeIf { it.length() > 0 }?.let { e ->
            appendLine()
            appendLine("== Errores ==")
            for (i in 0 until e.length()) e.getJSONObject(i).let { appendLine("[${it.optString("codigo")}] ${it.optString("mensaje")}") }
        }
        motor.optJSONArray("limitaciones")?.let { l ->
            appendLine()
            appendLine("== Limitaciones conocidas ==")
            for (i in 0 until l.length()) appendLine("• ${l.getString(i)}")
        }
        motor.optJSONArray("eventos")?.let { e ->
            appendLine()
            appendLine("== Eventos (${e.length()}) ==")
            for (i in 0 until e.length()) e.getJSONObject(i).let {
                appendLine("${it.optLong("t_ms").toString().padStart(7)} ms  ${it.optString("nivel").padEnd(11)} ${it.optString("modulo").padEnd(13)} ${it.optString("codigo")}: ${it.optString("descripcion")}")
            }
        }
    }

    // ---------- Guardar y compartir ----------

    fun guardar(context: Context, informe: Informe): Pair<File, File> {
        val carpeta = File(context.cacheDir, "informes").apply { mkdirs() }
        // Solo se conservan los 10 informes más recientes
        carpeta.listFiles()?.sortedByDescending { it.lastModified() }?.drop(18)?.forEach { it.delete() }
        val json = File(carpeta, "${informe.nombreBase}.nadreport").apply { writeText(informe.json.toString(2)) }
        val txt = File(carpeta, "${informe.nombreBase}.txt").apply { writeText(informe.texto) }
        return json to txt
    }

    fun compartir(context: Context, informe: Informe) {
        val (json, txt) = guardar(context, informe)
        val autoridad = "${context.packageName}.archivos"
        val uris = arrayListOf(
            FileProvider.getUriForFile(context, autoridad, json),
            FileProvider.getUriForFile(context, autoridad, txt)
        )
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putExtra(Intent.EXTRA_SUBJECT, "Diagnóstico de audio de Nepantla")
            clipData = ClipData.newRawUri("", uris[0]).apply { addItem(ClipData.Item(uris[1])) }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Compartir informe").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
