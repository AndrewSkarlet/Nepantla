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
    const val VERSION_ESQUEMA = 3

    class Informe(val json: JSONObject, val texto: String, val nombreBase: String)

    // Crea el informe completo (con el nombre de la canción, para el historial
    // local). Antes de compartir pasa por paraCompartir(), que lo quita si así se pide.
    fun crear(context: Context, cancion: Cancion?): Informe? {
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
                put("version_interfaz", BuildConfig.VERSION_INTERFAZ)
                put("codigo_version", BuildConfig.VERSION_CODE)
                put("tipo_compilacion", BuildConfig.BUILD_TYPE)
                put("commit_git", BuildConfig.COMMIT_GIT.ifEmpty { JSONObject.NULL })
                put("version_motor", MotorNepantla.version() ?: JSONObject.NULL)
            })
            put("dispositivo", datosDispositivo())
            put("audio_android", datosAudio(context))
            put("privacidad", JSONObject().apply {
                put("nombre_de_archivo_incluido", cancion != null)
                put("rutas_incluidas", false)
            })
            put("cancion", if (cancion != null) JSONObject().apply {
                put("titulo", cancion.titulo)
                put("artista", cancion.artista)
            } else JSONObject.NULL)
            put("motor", motor)
        }
        val nombreBase = "nepantla-diagnostico-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(ahora)
        return Informe(json, aTexto(json), nombreBase)
    }

    // Copia lista para compartir: sin nombre de canción salvo que se pida
    fun paraCompartir(original: Informe, incluirNombre: Boolean): Informe {
        val copia = JSONObject(original.json.toString())
        if (!incluirNombre) {
            copia.put("cancion", JSONObject.NULL)
            copia.optJSONObject("privacidad")?.put("nombre_de_archivo_incluido", false)
        }
        return Informe(copia, aTexto(copia), original.nombreBase)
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
                    put("codificaciones", JSONArray(d.encodings.map(::nombreCodificacion)))
                })
            }
        })
    }

    // Códigos AudioFormat.ENCODING_* → nombre
    fun nombreCodificacion(c: Int) = when (c) {
        2 -> "PCM_16"
        3 -> "PCM_8"
        4 -> "PCM_FLOTANTE"
        21 -> "PCM_24_EMPAQUETADO"
        22 -> "PCM_32"
        else -> "CODIFICACION_$c"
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

    private fun medicion(o: JSONObject?): String {
        if (o == null) return "desconocido"
        val tipo = o.optString("tipo")
        val valor = if (o.isNull("valor")) null else o.optLong("valor")
        return when {
            valor != null -> "$valor [medido · ${o.optString("fuente")}]"
            tipo == "NO_APLICA" -> "no aplica [${o.optString("fuente")}]"
            else -> "no disponible [${o.optString("fuente")}]"
        }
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
        val lec = m?.optJSONObject("lectura")
        val dec = m?.optJSONObject("decodificacion")
        val buf = m?.optJSONObject("bufer")
        val sal = m?.optJSONObject("salida")
        val bk = m?.optJSONObject("backend")
        val rem = motor?.optJSONObject("remuestreo")
        val mrem = m?.optJSONObject("remuestreo")
        val cie = m?.optJSONObject("cierre")
        val gen = m?.optJSONObject("general")

        appendLine("NEPANTLA · INFORME DE DIAGNÓSTICO DE AUDIO")
        appendLine("Esquema ${j.optInt("schema_version")} · ${j.optString("creado")}")
        appendLine("Marcas: [medido] lo contó el motor o la API · [estimado] calculado · desconocido/no disponible = sin dato")
        appendLine()
        appendLine("== Aplicación ==")
        appendLine("App ${v(app, "version")} · Interfaz ${v(app, "version_interfaz")} · Motor ${v(app, "version_motor")}")
        appendLine("Compilación ${v(app, "tipo_compilacion")} · commit ${v(app, "commit_git")}")
        appendLine()
        appendLine("== Dispositivo ==")
        appendLine("${v(disp, "fabricante")} ${v(disp, "modelo")} · Android ${v(disp, "android")} (SDK ${v(disp, "sdk")})")
        appendLine("ROM: ${v(disp, "compilacion_rom")}")
        appendLine("Mezclador de Android: ${v(audio, "frecuencia_salida_nativa", " Hz")} · ${v(audio, "frames_por_bufer_nativo")} frames por búfer")
        audio?.optJSONArray("dispositivos_salida")?.let { a ->
            for (i in 0 until a.length()) a.getJSONObject(i).let { d ->
                appendLine("  Salida ${d.optString("tipo")}: ${d.optJSONArray("frecuencias")?.join(", ")} Hz · ${d.optJSONArray("codificaciones")?.join(", ")?.replace("\"", "")}")
            }
        }
        j.optJSONObject("cancion")?.let { appendLine("Canción: ${it.optString("titulo")} — ${it.optString("artista")}") }
            ?: appendLine("Canción: (nombre oculto por privacidad)")
        appendLine()
        if (motor == null) { appendLine("Sin datos del motor"); return@buildString }
        appendLine("== Sesión ${motor.optLong("id_sesion")} ==")
        appendLine("Backend: ${v(motor, "backend_salida")} · modo exclusivo pedido: ${if (motor.optBoolean("exclusivo_pedido")) "sí" else "no"}")
        appendLine("Estado final: ${v(motor, "estado_final")} · motivo: ${v(motor, "motivo_terminacion")}")
        appendLine("Duración de la sesión: ${v(motor, "duracion_sesion_ms", " ms")}")
        appendLine()
        appendLine("== Formato por etapa ==")
        appendLine("Origen:  ${v(origen, "contenedor")} · ${v(origen, "codec")} · ${v(origen, "frecuencia", " Hz")} · ${v(origen, "bits", " bits")} · ${v(origen, "canales")} canales")
        appendLine("  Formato de muestra del archivo: ${v(origen, "formato_muestra")}")
        appendLine("Decodificador: ${v(origen, "decodificador")} · ${v(origen, "conversion_pcm")}")
        appendLine("PCM interno: ${v(pcm, "frecuencia", " Hz")} · ${v(pcm, "canales")} canales · precisión ${v(pcm, "precision_procesamiento")}")
        if (rem != null) {
            appendLine("Remuestreo del motor: ${v(rem, "estado")} · ${v(rem, "descripcion")}")
            if (rem.optString("estado") == "ACTIVO") {
                appendLine("  ${v(rem, "motor")} · ${v(rem, "entrada_hz", " Hz")} → ${v(rem, "salida_hz", " Hz")} · retardo ${v(rem, "retardo_frames", " frames")}")
                appendLine("  Vaciado final: ${v(rem, "vaciado")} · ${v(rem, "frames_vaciado", " frames")}")
            }
            rem.textoONulo("nota")?.let { appendLine("  Nota: $it") }
        }
        appendLine("DSP: no implementado (sin procesamiento)")
        appendLine("Salida (${v(salida, "backend")}):")
        appendLine("  Frecuencia pedida ${v(salida, "frecuencia_solicitada", " Hz")} · aceptada ${v(salida, "frecuencia_aceptada", " Hz")}")
        appendLine("  Formato pedido ${v(salida, "formato_solicitado")} · aceptado ${v(salida, "formato_aceptado")}")
        appendLine("  Modo ${v(salida, "modo_compartido")} · rendimiento ${v(salida, "modo_rendimiento")} · ráfaga ${v(salida, "frames_por_rafaga")} frames")
        appendLine("  Mezclador (sondeo) ${v(salida, "frecuencia_mezclador_sondeo", " Hz")} · latencia ${v(salida, "latencia_estimada_ms", " ms")} [estimado]")
        appendLine("  Dispositivo AAudio (id) ${v(salida, "dispositivo_id")} · MMAP ${if (salida == null || salida.isNull("mmap_en_uso")) "no consultable" else salida.optBoolean("mmap_en_uso").toString()}")
        salida?.optJSONArray("notas")?.let { n -> for (i in 0 until n.length()) appendLine("  Nota: ${n.getString(i)}") }
        motor.optJSONObject("dac")?.let { appendLine("DAC físico: ${if (it.optBoolean("verificado")) "verificado" else "NO verificado"} · ${it.optString("nota")}") }
        motor.optJSONArray("conversiones_aplicadas")?.let { c ->
            appendLine("Conversiones:")
            for (i in 0 until c.length()) appendLine("  • ${c.getString(i)}")
        }
        appendLine()
        appendLine("== Rendimiento (común a ambos backends) ==")
        appendLine("Lectura: ${v(lec, "bytes_leidos")} bytes en ${v(lec, "ms", " ms")} · errores ${v(lec, "errores")} [medido]")
        appendLine("Decodificación: ${v(dec, "paquetes")} paquetes · ${v(dec, "paquetes_danados")} dañados · ${v(dec, "frames_decodificados")} frames [medido]")
        appendLine("  Por paquete: prom ${v(dec, "ms_promedio_paquete", " ms")} · máx ${v(dec, "ms_max_paquete", " ms")}")
        appendLine("  Tiempo real: prom ${v(dec, "factor_tiempo_real_promedio", "×")} · mín ${v(dec, "factor_tiempo_real_min", "×")} · máx ${v(dec, "factor_tiempo_real_max", "×")}")
        appendLine("Búfer: ${v(buf, "capacidad_frames")} frames · ocupación prom ${v(buf, "ocupacion_promedio_porcentaje", " %")} · máx ${v(buf, "ocupacion_max_porcentaje", " %")} (${v(buf, "muestras_ocupacion")} muestras cada 250 ms)")
        appendLine("  Escritos en el búfer: ${v(buf, "frames_escritos")} frames · esperas por búfer lleno ${v(buf, "esperas_bufer_lleno")} (normal)")
        if (mrem?.optBoolean("activo") == true) {
            appendLine("Remuestreo: ${v(mrem, "frames_entrada")} → ${v(mrem, "frames_salida")} frames en ${v(mrem, "ms", " ms")} de CPU · ${v(mrem, "factor_tiempo_real", "×")} tiempo real · desviación ${v(mrem, "desviacion_frames", " frames")} [medido]")
        }
        appendLine("Callbacks de salida: ${v(sal, "callbacks")} (${v(sal, "callbacks_en_silencio")} en silencio) [medido por el motor]")
        appendLine("  Frames por callback: mín ${v(sal, "frames_por_callback_min")} · máx ${v(sal, "frames_por_callback_max")} · prom ${v(sal, "frames_por_callback_promedio")}")
        appendLine("  Frames pedidos ${v(sal, "frames_solicitados")} · escritos ${v(sal, "frames_escritos")} · audio ${v(sal, "frames_consumidos")} · silencio ${v(sal, "frames_silencio")}")
        appendLine("Subdesbordamientos del motor: ${v(sal, "subdesbordamientos_motor")} [medido por el motor]")
        appendLine("Errores de salida: ${v(sal, "errores")} · inicialización ${v(gen, "ms_inicializacion", " ms")} · recuperables ${v(gen, "errores_recuperables")} · fatales ${v(gen, "errores_fatales")}")
        appendLine()
        appendLine("== Propio del backend ==")
        appendLine("Subdesbordamientos del sistema: ${medicion(bk?.optJSONObject("subdesbordamientos"))}")
        appendLine("Desbordamientos del sistema: ${medicion(bk?.optJSONObject("desbordamientos"))}")
        appendLine()
        appendLine("== Cierre y coherencia ==")
        appendLine("Decodificados ${v(dec, "frames_decodificados")} → convertidos ${v(mrem, "frames_salida")} = escritos en búfer ${v(buf, "frames_escritos")} + no escritos ${v(cie, "frames_no_escritos")} → ${cuadra(cie, "cuadra_decodificacion")}")
        appendLine("Escritos en búfer ${v(buf, "frames_escritos")} = sonaron ${v(sal, "frames_consumidos")} + pendientes al final ${v(cie, "frames_pendientes_al_final")} → ${cuadra(cie, "cuadra_bufer")}")
        appendLine("Descartados (no sonaron): ${v(cie, "frames_descartados")}")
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

    private fun cuadra(o: JSONObject?, clave: String) = when {
        o == null || o.isNull(clave) -> "sesión sin terminar"
        o.optBoolean(clave) -> "cuadra"
        else -> "NO CUADRA (revisar)"
    }

    // ---------- Guardar y compartir ----------

    fun guardar(context: Context, informe: Informe): Pair<File, File> {
        val carpeta = File(context.cacheDir, "informes").apply { mkdirs() }
        // Copias temporales para compartir: se conservan las 10 más recientes
        carpeta.listFiles()?.sortedByDescending { it.lastModified() }?.drop(18)?.forEach { it.delete() }
        val json = File(carpeta, "${informe.nombreBase}.nadreport").apply { writeText(informe.json.toString(2)) }
        val txt = File(carpeta, "${informe.nombreBase}.txt").apply { writeText(informe.texto) }
        return json to txt
    }

    fun compartir(context: Context, original: Informe, incluirNombre: Boolean) {
        val informe = paraCompartir(original, incluirNombre)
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

// ---------- Historial de informes (se guarda solo al terminar cada prueba) ----------
//
// Vive en la memoria interna de la app (files/historial_motor), con el nombre de
// la canción incluido; al compartir se quita salvo que se pida lo contrario.
object HistorialMotor {
    private const val MAXIMO = 60
    // Sesiones ya guardadas en este arranque del motor (para no duplicar)
    private val guardadas = mutableSetOf<Long>()

    private fun carpeta(context: Context) = File(context.filesDir, "historial_motor").apply { mkdirs() }

    @Synchronized
    fun guardarSiFalta(context: Context, cancion: Cancion?): Boolean {
        val informe = InformeDiagnostico.crear(context, cancion) ?: return false
        val sesion = informe.json.optJSONObject("motor")?.optLong("id_sesion") ?: return false
        if (sesion in guardadas) return false
        guardadas += sesion
        File(carpeta(context), "${informe.nombreBase}-s$sesion.nadreport").writeText(informe.json.toString(2))
        carpeta(context).listFiles()?.sortedByDescending { it.name }?.drop(MAXIMO)?.forEach { it.delete() }
        return true
    }

    fun listar(context: Context): List<File> =
        carpeta(context).listFiles { f -> f.extension == "nadreport" }?.sortedByDescending { it.name } ?: emptyList()

    fun leer(archivo: File): InformeDiagnostico.Informe? = runCatching {
        val json = JSONObject(archivo.readText())
        InformeDiagnostico.Informe(json, InformeDiagnostico.aTexto(json), archivo.nameWithoutExtension)
    }.getOrNull()

    fun borrar(archivo: File) { archivo.delete() }

    fun borrarTodo(context: Context) { carpeta(context).listFiles()?.forEach { it.delete() } }
}
