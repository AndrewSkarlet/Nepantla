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

// ---------- Piezas comunes de los informes ----------
//
// Las usan dos sistemas que NO se mezclan:
//  - el Laboratorio (herramienta interna: InformeDiagnostico + HistorialMotor)
//  - el Diagnóstico de reproducción (público: DiagnosticoReproduccion)
// Aquí solo vive lo técnico que ambos necesitan: datos del teléfono, nombres de
// códigos de Android, una carpeta de informes con límite y la hoja de compartir.

object ContextoInforme {
    fun datosDispositivo() = JSONObject().apply {
        put("fabricante", Build.MANUFACTURER)
        put("modelo", Build.MODEL)
        put("dispositivo", Build.DEVICE)
        put("android", Build.VERSION.RELEASE)
        put("sdk", Build.VERSION.SDK_INT)
        put("compilacion_rom", Build.DISPLAY)
        put("abis", JSONArray(Build.SUPPORTED_ABIS.toList()))
    }

    fun datosAudio(context: Context) = JSONObject().apply {
        val am = context.getSystemService(AudioManager::class.java)
        // Del caché: no se pregunta a Android en cada informe
        val mezclador = PropiedadesAudio.mezclador(context)
        put("frecuencia_salida_nativa", mezclador.hz ?: JSONObject.NULL)
        put("frames_por_bufer_nativo", mezclador.framesPorBufer ?: JSONObject.NULL)
        // Uso y contenido con que Android registró las reproducciones activas
        put("reproducciones_activas", JSONArray(UsoAndroid.reproducciones(context)))
        put("dispositivos_salida", JSONArray().apply {
            am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.forEach { d ->
                put(JSONObject().apply {
                    put("tipo", tipoDispositivo(d.type))
                    put("nombre", nombreMostrado(d))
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
        9 -> "MP3"
        10 -> "AAC-LC"
        11 -> "AAC HE v1"
        12 -> "AAC HE v2"
        21 -> "PCM_24_EMPAQUETADO"
        22 -> "PCM_32"
        else -> "CODIFICACION_$c"
    }

    // Nombre para la interfaz: getProductName() limpio, o el tipo traducido si es genérico
    fun nombreMostrado(d: AudioDeviceInfo): String {
        PrivacidadDispositivos.recordar(d.productName?.toString(), d.type)
        return ReglaSalida.nombreMostrado(d.productName?.toString(), d.type, Build.MODEL)
    }

    // «FiiO KA3 · USB_DIADEMA»
    fun describirSalida(d: AudioDeviceInfo) = "${nombreMostrado(d)} · ${tipoDispositivo(d.type)}"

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


    // Comparte archivos de cache/informes con la hoja del sistema (FileProvider)
    fun compartirArchivos(context: Context, archivos: List<File>, asunto: String, titulo: String) {
        val autoridad = "${context.packageName}.archivos"
        val uris = ArrayList(archivos.map { FileProvider.getUriForFile(context, autoridad, it) })
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putExtra(Intent.EXTRA_SUBJECT, asunto)
            clipData = ClipData.newRawUri("", uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, titulo).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // Copia temporal en cache/informes (la única carpeta que expone el FileProvider)
    fun copiaTemporal(context: Context, nombre: String, contenido: String): File {
        val carpeta = File(context.cacheDir, "informes").apply { mkdirs() }
        carpeta.listFiles()?.sortedByDescending { it.lastModified() }?.drop(18)?.forEach { it.delete() }
        return File(carpeta, nombre).apply { writeText(contenido) }
    }
}

// Carpeta de informes en la memoria interna de la app, con un máximo de archivos
// (al pasarse, se borran los más viejos). Cada sistema usa su propia carpeta.
class AlmacenInformes(private val nombreCarpeta: String, private val maximo: Int, private val extension: String = "nadreport") {
    fun carpeta(context: Context) = File(context.filesDir, nombreCarpeta).apply { mkdirs() }

    @Synchronized
    fun guardar(context: Context, nombreBase: String, contenido: String): File {
        val dir = carpeta(context)
        val archivo = File(dir, "$nombreBase.$extension")
        // Se escribe aparte y se renombra: nunca queda un informe a medias en la lista
        val temporal = File(dir, "$nombreBase.$extension.tmp")
        temporal.writeText(contenido)
        if (!temporal.renameTo(archivo)) { archivo.writeText(contenido); temporal.delete() }
        listar(context).drop(maximo).forEach { it.delete() }
        return archivo
    }

    fun listar(context: Context): List<File> =
        carpeta(context).listFiles { f -> f.extension == extension }?.sortedByDescending { it.name } ?: emptyList()

    fun borrar(archivo: File) { archivo.delete() }

    fun borrarTodo(context: Context) { carpeta(context).listFiles()?.forEach { it.delete() } }
}

// ---------- Nivel antes de convertir a 32 bits (0.12.0) ----------
// `pista` = el bloque "remuestreo" de la pista que suena; `sesion` = metricas.nivel.
// Solo lectura: lo mide el motor en f64 (después de SoXR y del margen si hay remuestreo).

fun textoDbfs(v: Double?): String =
    v?.let { String.format(java.util.Locale.US, "%+.2f dBFS", it).replace('-', '−') } ?: "sin audio aún"

fun textoMuestrasSaturadas(pista: JSONObject?, sesion: JSONObject?): String =
    "Pista: ${pista?.optLong("muestras_saturadas") ?: 0} · Sesión: ${sesion?.optLong("muestras_saturadas") ?: 0}"

// Limitador suave: con remuestreo (corrección 3) o con el ecualizador (0.13.0)
fun textoMuestrasLimitadas(pista: JSONObject?, sesion: JSONObject?): String {
    val enSesion = sesion?.optLong("muestras_limitadas") ?: 0
    val pico = pista?.decimalONulo("pico_previo_dbfs")?.let { " · pico antes del limitador ${textoDbfs(it)}" } ?: ""
    if (pista == null || pista.isNull("limitador")) {
        // Esquema 3: el limitador del ecualizador no se marcaba en la pista, pero sí contaba
        if (enSesion > 0) return "Pista: ${pista?.optLong("muestras_limitadas") ?: 0} · Sesión: $enSesion$pico"
        return "Sin limitador (sin remuestreo ni ecualizador)"
    }
    if (!pista.optBoolean("limitador")) return "Limitador apagado"
    return "Pista: ${pista.optLong("muestras_limitadas")} · Sesión: $enSesion$pico"
}

// ---------- Ecualizador v1 (0.13.0, bloque 2) ----------
// `eq` = el bloque «ecualizador» del motor (null en informes del esquema 3 o sin salida abierta)

private fun textoDb(v: Double): String = String.format(java.util.Locale.US, "%+.2f dB", v).replace('-', '−')

fun lineasEcualizador(eq: JSONObject?): List<String> {
    if (eq == null) return listOf("No informado (informe anterior al esquema 4, o sin salida abierta)")
    if (!eq.optBoolean("activo")) return listOf("Apagado")
    if (eq.optBoolean("plano")) return listOf("Plano: Core lo salta (las muestras salen intactas)")
    val modo = if (eq.optString("modo") == "GRAFICO") "gráfico" else "paramétrico"
    val lineas = mutableListOf(
        "Activo · modo $modo · ${eq.optInt("bandas")} bandas" + if (eq.optBoolean("en_fundido")) " · en fundido" else "",
        "Preamp efectivo ${eq.decimalONulo("preamp_db")?.let(::textoDb) ?: "desconocido"} · headroom automático: " +
            (if (eq.optBoolean("preamp_automatico")) "sí" else "no (manual)") +
            " · pico de la respuesta ${eq.decimalONulo("pico_db")?.let(::textoDb) ?: "desconocido"}"
    )
    // Esquema 4 con #2.14: el preamp adaptativo (masters recortados) y de dónde vino
    eq.decimalONulo("preamp_adaptativo_db")?.let { db ->
        val origen = when (eq.optString("preamp_adaptativo_origen")) {
            "MEDICION" -> "medido en esta pista"
            "MEMORIA" -> "de memoria (canción + perfil)"
            else -> "sin cambios"
        }
        lineas += "Preamp adaptativo ${textoDb(db)} ($origen) · total ${eq.decimalONulo("preamp_total_db")?.let(::textoDb) ?: "desconocido"}"
    }
    eq.optJSONArray("detalle")?.let { d ->
        val bandas = (0 until d.length()).map { i ->
            val b = d.getJSONObject(i)
            val q = b.decimalONulo("pendiente")?.let { "S ${String.format(java.util.Locale.US, "%.2f", it)}" }
                ?: "Q ${String.format(java.util.Locale.US, "%.2f", b.optDouble("q"))}"
            val g = b.optDouble("ganancia_db")
            "${b.optString("tipo")} ${b.optDouble("frecuencia_hz").let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() }} Hz $q" +
                if (b.optString("tipo") in setOf("PICO", "SHELF_BAJO", "SHELF_ALTO")) " ${textoDb(g)}" else ""
        }
        if (bandas.isNotEmpty()) lineas += "Perfil: " + bandas.joinToString("; ")
    }
    return lineas
}

// «bit_perfecta» del informe del motor (esquema 4): sin remuestreo del motor y sin ecualizador
fun textoBitPerfecta(motor: JSONObject?): String = when {
    motor == null || !motor.has("bit_perfecta") -> "no informado (informe anterior al esquema 4)"
    motor.isNull("bit_perfecta") -> "desconocido"
    motor.optBoolean("bit_perfecta") -> "sí (sin remuestreo del motor ni ecualizador)"
    else -> "no (remuestreo del motor o ecualizador)"
}

// «−3.0 dB antes de SoXR (pedido −3.0)» o, si ReplayGain ya baja, lo que falta
fun textoMargenAplicado(pista: JSONObject?): String {
    val efectivo = pista?.decimalONulo("margen_db") ?: return "Sin remuestreo: sin margen"
    val pedido = pista.decimalONulo("margen_pedido_db")
    return textoDbfs(efectivo).replace(" dBFS", " dB") + " antes de SoXR" +
        if (pedido != null && pedido != efectivo) " (pedido ${textoDbfs(pedido).replace(" dBFS", " dB")}; ReplayGain ya baja el resto)" else ""
}

fun textoPicoSalida(pista: JSONObject?, sesion: JSONObject?): String =
    "Pista: ${textoDbfs(pista?.decimalONulo("pico_dbfs"))} · Sesión: ${textoDbfs(sesion?.decimalONulo("pico_dbfs"))}"

// Con remuestreo el pico es el que sale de SoXR (con el margen); sin él, el del archivo
fun etiquetaPicoSalida(pista: JSONObject?, ecualizador: JSONObject? = null): String {
    val eq = ecualizador?.optBoolean("activo") == true && !ecualizador.optBoolean("plano")
    val remuestreo = pista?.optString("estado") == "ACTIVO"
    return when {
        remuestreo && eq -> "Pico tras remuestreo y ecualizador"
        eq -> "Pico tras el ecualizador"
        remuestreo -> "Pico tras remuestreo"
        else -> "Pico (sin remuestreo)"
    }
}

// ---------- Privacidad de los nombres de dispositivos (0.12.0, corrección 5) ----------
//
// En pantalla se ve el nombre real. Al exportar (informes) o copiar la bitácora, los
// nombres Bluetooth (pueden ser personales: «Audífonos de Ana») se cambian por el tipo
// («Bluetooth»), salvo que se pida incluirlos. Los nombres de chips USB («EarPods»,
// «FiiO KA3») no son personales y se quedan. La app recuerda los nombres Bluetooth que
// vio (también en su almacenamiento) para poder quitarlos de informes guardados antes.
object PrivacidadDispositivos {
    // A2DP, SCO, BLE (audífonos, bocina, difusión) y prótesis auditivas
    val TIPOS_PERSONALES = setOf(7, 8, 23, 26, 27, 30)

    private val nombres = java.util.concurrent.ConcurrentHashMap<String, String>()
    @Volatile private var prefs: android.content.SharedPreferences? = null

    fun iniciar(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("nepantla_privacidad", Context.MODE_PRIVATE)
        runCatching {
            val j = JSONObject(p.getString("nombres_bluetooth", "{}") ?: "{}")
            j.keys().forEach { k -> nombres[k] = j.optString(k) }
        }
        prefs = p
    }

    fun recordar(nombre: String?, tipo: Int) {
        if (tipo !in TIPOS_PERSONALES) return
        val crudo = nombre?.trim().orEmpty()
        val etiqueta = ReglaSalida.nombreTipo(tipo)
        var nuevo = false
        for (n in setOf(crudo, ReglaSalida.nombreMostrado(crudo, tipo, null))) {
            if (n.length >= 3 && n != etiqueta && nombres.put(n, etiqueta) == null) nuevo = true
        }
        if (nuevo) prefs?.edit()?.putString("nombres_bluetooth", JSONObject(nombres as Map<*, *>).toString())?.apply()
    }

    // Antes de exportar: los que están conectados ahora también cuentan
    fun recordarConectados(context: Context) {
        iniciar(context)
        context.getSystemService(AudioManager::class.java)?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            ?.forEach { recordar(it.productName?.toString(), it.type) }
    }

    fun texto(t: String): String = anonimizarNombres(t, nombres)

    fun json(j: JSONObject): JSONObject = if (nombres.isEmpty()) j else JSONObject(anonimizarNombres(j.toString(), nombres))
}

// Cambia cada nombre por su etiqueta («Bluetooth»), también escapado como en JSON.
// Los más largos primero (por si uno contiene a otro).
fun anonimizarNombres(texto: String, nombres: Map<String, String>): String {
    var r = texto
    for (n in nombres.keys.sortedByDescending { it.length }) {
        val etiqueta = nombres.getValue(n)
        r = r.replace(n, etiqueta)
        val escapado = JSONObject.quote(n).let { it.substring(1, it.length - 1) }
        if (escapado != n) r = r.replace(escapado, etiqueta)
    }
    return r
}

// ---------- Formatos de la biblioteca (bloque 5a) ----------
data class FilaFormato(val extension: String, val cantidad: Int, val soportado: Boolean)

// Por extensión (minúsculas), primero los que Core no lee y luego por cantidad
fun resumenFormatos(nombres: List<String>, soportadas: Set<String>): List<FilaFormato> =
    nombres.groupingBy { it.substringAfterLast('.', "").lowercase().ifEmpty { "(sin extensión)" } }
        .eachCount()
        .map { (e, n) -> FilaFormato(e, n, e in soportadas) }
        .sortedWith(compareBy<FilaFormato> { it.soportado }.thenByDescending { it.cantidad }.thenBy { it.extension })

// ---------- Uso que Android registró para cada reproducción (0.12.0) ----------
//
// Core pide USAGE_MEDIA y AAudio lo confirma (AAudioStream_getUsage), pero eso es lo
// pedido. AudioPlaybackConfiguration dice con qué atributos quedó registrada la pista en
// Android: en el LG G8 la ROM pone USAGE_GAME a toda pista FAST (docs/SalidaDirecta-0.12.0.md).
object UsoAndroid {
    fun reproducciones(context: Context): List<JSONObject> = runCatching {
        context.getSystemService(AudioManager::class.java)?.activePlaybackConfigurations.orEmpty().map { c ->
            val a = c.audioAttributes
            JSONObject().apply {
                put("uso", nombreUso(a.usage))
                put("uso_codigo", a.usage)
                put("contenido", nombreContenido(a.contentType))
                put("dispositivo_id", if (Build.VERSION.SDK_INT >= 30) c.audioDeviceInfo?.id ?: JSONObject.NULL else JSONObject.NULL)
            }
        }
    }.getOrDefault(emptyList())
}

fun nombreUso(u: Int): String = when (u) {
    0 -> "UNKNOWN"; 1 -> "MEDIA"; 2 -> "VOICE_COMMUNICATION"; 3 -> "VOICE_COMMUNICATION_SIGNALLING"
    4 -> "ALARM"; 5 -> "NOTIFICATION"; 6 -> "NOTIFICATION_RINGTONE"; 11 -> "ASSISTANCE_ACCESSIBILITY"
    12 -> "ASSISTANCE_NAVIGATION_GUIDANCE"; 13 -> "ASSISTANCE_SONIFICATION"; 14 -> "GAME"; 16 -> "ASSISTANT"
    else -> "USAGE_$u"
}

fun nombreContenido(c: Int): String = when (c) {
    0 -> "UNKNOWN"; 1 -> "SPEECH"; 2 -> "MUSIC"; 3 -> "MOVIE"; 4 -> "SONIFICATION"; else -> "CONTENT_$c"
}

// «GAME / MUSIC (esta salida, id 12)» por cada reproducción activa; marca la del dispositivo de Core
fun textoUsoAndroid(lista: List<JSONObject>, dispositivoId: Int?): String {
    if (lista.isEmpty()) return "Sin reproducciones activas (en pausa o detenido)"
    return lista.joinToString(" · ") { r ->
        val id = if (r.isNull("dispositivo_id")) null else r.optInt("dispositivo_id")
        "${r.optString("uso")} / ${r.optString("contenido")}" +
            if (id != null && id == dispositivoId) " (esta salida, id $id)" else id?.let { " (id $it)" } ?: ""
    }
}

// «Formato no compatible: E-AC-3 (Dolby Digital Plus)» a partir del mensaje de Core
fun textoFormatoNoCompatible(mensaje: String): String =
    mensaje.lineSequence().firstOrNull { it.startsWith("Formato no compatible") }?.substringBefore(" (Symphonia")?.trim()
        ?: "Formato no compatible"

// Nivel RMS de la salida (bloque 6), medido en el mismo punto que el pico
fun textoRmsSalida(pista: JSONObject?, sesion: JSONObject?): String =
    "Pista: ${textoDbfs(pista?.decimalONulo("rms_dbfs"))} · Sesión: ${textoDbfs(sesion?.decimalONulo("rms_dbfs"))}"

// Canción en los informes (bloque 7, punto 6): el título se incluye por defecto; si se
// quitó al exportar se dice, y si el informe no supo qué sonaba, también
fun textoCancion(c: JSONObject?, quitadaAlExportar: Boolean = false): String = when {
    c != null && c.optBoolean("oculta") -> "(no incluida al exportar)"
    c != null && c.has("titulo") -> "${c.optString("titulo")} — ${c.optString("artista")}"
    quitadaAlExportar -> "(no incluida al exportar)"
    else -> "desconocida (el informe no supo qué canción sonaba)"
}

// Búsquedas de la sesión (bloque 7): de pedirla a volver a sonar
fun textoBusquedas(b: JSONObject?): String {
    val n = b?.optLong("cantidad") ?: 0L
    if (n == 0L) return "Ninguna"
    fun ms(clave: String) = b?.largoONulo(clave)?.let { "$it ms" } ?: "—"
    return "$n · última ${ms("ms_ultima")} · máx ${ms("ms_max")} · prom ${ms("ms_promedio")}"
}
