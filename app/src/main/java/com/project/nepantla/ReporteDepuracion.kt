package com.project.nepantla

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------- Lo que «Exportar reporte» agrega al informe del motor ----------
//
// InformeDiagnostico arma el informe (.nadreport y .txt); aquí, lo que no sabe el motor: cómo está el teléfono,
// por qué se cerró la app las últimas veces, los ajustes de audio, los formatos de la biblioteca y la consola.
// Lo puro (textos y limpieza) lo prueba ReporteDepuracionTest. Lo que no se sabe es null.

// Una parte más del reporte, de quien la quiera agregar: un título y sus líneas
class SeccionReporte(val titulo: String, val lineas: List<String>)

object ReporteDepuracion {
    private const val LINEAS_CONSOLA = 500
    private const val CIERRES = 10

    // Fuera del hilo principal. `cancion` se lee antes, en el principal: el reproductor no se puede consultar desde otro
    fun agregar(
        context: Context, informe: JSONObject, foto: JSONObject?, carga: Double?, lineas: List<LineaConsola>, secciones: List<SeccionReporte>
    ) = informe.apply {
        put("momento", momentoDelMotor(foto).name)
        put("carga_porcentaje", carga ?: JSONObject.NULL)
        put("foto_motor", foto ?: JSONObject.NULL)
        put("sistema", runCatching { sistema(context) }.getOrElse { JSONObject.NULL })
        put("cierres_anteriores", runCatching { cierres(context) }.getOrNull() ?: JSONObject.NULL)
        put("ultimo_error", RegistroErrores.leer(context) ?: JSONObject.NULL)
        put("ultimo_cierre", RegistroErrores.leerCierre(context) ?: JSONObject.NULL)
        put("paradas", JSONArray(RegistroParadas.leer(context)))
        put("ajustes_audio", ajustes())
        put("biblioteca", biblioteca(context) ?: JSONObject.NULL)
        put("consumo", JSONArray(Consumo.mediciones.map { it.aJson() }))
        put("secciones", JSONArray(secciones.map { JSONObject().put("titulo", it.titulo).put("lineas", JSONArray(it.lineas)) }))
        put("consola", JSONArray(lineas.takeLast(LINEAS_CONSOLA).map { it.aJson() }))
    }

    // Lo que hace que Android corte la música con la pantalla apagada: el ahorro de energía y sus permisos
    private fun sistema(c: Context) = JSONObject().apply {
        val energia = c.getSystemService(PowerManager::class.java)
        val actividad = c.getSystemService(ActivityManager::class.java)
        put("ahorro_de_energia", energia?.isPowerSaveMode ?: JSONObject.NULL)
        put("sin_restriccion_de_bateria", energia?.isIgnoringBatteryOptimizations(c.packageName) ?: JSONObject.NULL)
        put("restringida_en_segundo_plano", if (Build.VERSION.SDK_INT >= 28) actividad?.isBackgroundRestricted ?: JSONObject.NULL else JSONObject.NULL)
        // 0 = sin calor de más; desde 3 Android ya baja la velocidad
        put("estado_termico", if (Build.VERSION.SDK_INT >= 29) energia?.currentThermalStatus ?: JSONObject.NULL else JSONObject.NULL)
        val b = c.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        fun dato(clave: String) = b?.getIntExtra(clave, -1)?.takeIf { it >= 0 }
        put("bateria_porcentaje", dato(BatteryManager.EXTRA_LEVEL)?.let { it * 100 / (dato(BatteryManager.EXTRA_SCALE)?.takeIf { e -> e > 0 } ?: 100) } ?: JSONObject.NULL)
        put("bateria_grados", dato(BatteryManager.EXTRA_TEMPERATURE)?.takeIf { it > 0 }?.let { it / 10.0 } ?: JSONObject.NULL)
        put("cargando", dato(BatteryManager.EXTRA_PLUGGED)?.let { it != 0 } ?: JSONObject.NULL)
        val memoria = ActivityManager.MemoryInfo().also { actividad?.getMemoryInfo(it) }
        put("memoria_libre_mb", if (memoria.totalMem > 0) memoria.availMem shr 20 else JSONObject.NULL)
        put("memoria_total_mb", if (memoria.totalMem > 0) memoria.totalMem shr 20 else JSONObject.NULL)
        put("poca_memoria", if (memoria.totalMem > 0) memoria.lowMemory else JSONObject.NULL)
        put("espacio_libre_mb", c.filesDir.usableSpace shr 20)
        put("app_abierta_ms", SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime())
    }

    // Por qué terminó la app las últimas veces, según Android. Dice también los cierres que la app no puede anotar:
    // los del motor (un fallo nativo), los de Android por memoria o batería, y cuando se queda sin contestar
    private fun cierres(c: Context): JSONArray? {
        if (Build.VERSION.SDK_INT < 30) return null
        val lista = c.getSystemService(ActivityManager::class.java)?.getHistoricalProcessExitReasons(null, 0, CIERRES) ?: return null
        return JSONArray(lista.map { it.aJson() })
    }

    @androidx.annotation.RequiresApi(30)
    private fun ApplicationExitInfo.aJson() = JSONObject()
        .put("fecha", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date(timestamp)))
        .put("motivo", nombreCierre(reason)).put("codigo", reason).put("estado", status)
        .put("segundo_plano", importance > ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE)
        .put("memoria_mb", if (pss > 0) pss / 1024 else JSONObject.NULL)
        .put("descripcion", description ?: JSONObject.NULL)

    private fun ajustes() = AjustesAudio.run {
        JSONObject().put("modo", modoAudio.name).put("remuestreo", JSONObject(remuestreoDelMotor.aJson())).put("salida", backendSalida.name)
            .put("bits", bitsSalida.name).put("frecuencia", frecuenciaSalida)
            .put("replaygain", modoRg.clave).put("preamp_db", preampRg).put("referencia_lufs", referenciaRg)
            .put("margen_db", margenRemuestreo).put("limitador", limitadorSuave)
            .put("crossfade_ms", crossfadeMs).put("crossfade_respeta_albumes", crossfadeRespetaAlbumes).put("crossfeed", crossfeed.name)
            .put("fundido_pausa_ms", efectos.fundidoPausa.ms).put("balance", efectos.balance).put("mono", efectos.mono).put("compresor", efectos.compresor.name)
            .put("sonido_abierto", efectos.ancho).put("sala", efectos.sala.name).put("reverberacion", efectos.reverberacion)
            .put("velocidad", tempo.velocidad.toDouble()).put("semitonos", tempo.semitonos.toDouble())
            .put("ahorro", ahorro).put("bit_perfect", bitPerfect).put("tope_volumen", topeVolumen).put("vibrar", Vibracion.encendida)
            .put("vibrar_fuente", Vibracion.fuente.name).put("vibrar_intensidad", Vibracion.intensidad).put("vibrar_detalle", Vibracion.detalle)
            .put("visualizadores", Extensiones.visualizadores.joinToString(",") { it.clave })
    }

    // Cuántos archivos de cada formato y si Core los lee: ni nombres ni carpetas
    private fun biblioteca(c: Context): JSONObject? = runCatching {
        val e = BibliotecaCompartida.de(c).estado.value
        // Las pistas de una hoja .cue son un solo archivo
        val rutas = e.datos.canciones.asSequence().mapNotNull { it.ruta }.distinct().map { it.substringAfterLast('/') }.toList()
        if (!e.cargada) null else JSONObject().put("canciones", e.datos.canciones.size).put("problema", e.problema?.name ?: JSONObject.NULL)
            .put("formatos", JSONArray(resumenFormatos(rutas, MotorNepantla.formatosSoportados.keys).map {
                JSONObject().put("extension", it.extension).put("cantidad", it.cantidad).put("soportado", it.soportado)
            }))
    }.getOrNull()
}

// ApplicationExitInfo.REASON_*
fun nombreCierre(motivo: Int): String = when (motivo) {
    1 -> "La app terminó sola"
    2 -> "La terminó el sistema (señal)"
    3 -> "Android la cerró por falta de memoria"
    4 -> "Error de la app"
    5 -> "Error nativo (motor o librerías)"
    6 -> "Dejó de responder"
    7 -> "No pudo arrancar"
    8 -> "Cambió un permiso"
    9 -> "Android la cerró por gastar demasiado"
    10 -> "La cerró el usuario"
    11 -> "Se detuvo al usuario de Android"
    12 -> "Se cerró algo de lo que dependía"
    14 -> "Android la tenía congelada"
    15 -> "Se desactivó o cambió la app"
    16 -> "Se actualizó la app"
    else -> "Otro ($motivo)"
}

fun LineaConsola.aJson(): JSONObject = JSONObject().put("ms", ms).put("fuente", fuente.titulo).put("aviso", aviso).put("codigo", codigo).put("texto", texto)
    .apply { cancion?.let { put("cancion", JSONObject().put("titulo", it)) } }

private fun hora(ms: Long) = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(ms))

// El final del .txt. Vacío en los informes que no traen nada de esto
fun textoReporteDepuracion(j: JSONObject): String = buildString {
    fun JSONArray?.objetos() = List(this?.length() ?: 0) { this!!.getJSONObject(it) }
    fun dato(o: JSONObject, clave: String, unidad: String = "") = if (o.isNull(clave)) SIN_MEDIDA else when (val x = o.get(clave)) {
        true -> "sí"; false -> "no"; else -> "$x$unidad"
    }
    fun seccion(titulo: String) { appendLine(); appendLine("== $titulo ==") }

    j.optJSONObject("foto_motor")?.let { foto ->
        seccion("Al exportar")
        momentoDelMotor(foto).aviso?.let { appendLine(it) }
        tuberia(foto).forEach { (etapa, valor) -> appendLine("$etapa: $valor") }
        appendLine("Carga del motor: ${j.decimalONulo("carga_porcentaje")?.let { String.format(Locale.US, "%.1f %%", it) } ?: SIN_MEDIDA}")
        appendLine("Búfer: ${ocupacionBufer(foto)?.let { "${Math.round(it)} %" } ?: SIN_MEDIDA}")
        foto.optJSONArray("transiciones").objetos().forEach { t ->
            appendLine("Transición: ${dato(t, "tipo")} · ${dato(t, "continuidad")} · corte ${dato(t, "corte_medido_ms", " ms")} · subdesbordamientos ${dato(t, "subdesbordamientos_motor_durante")}")
        }
        foto.optJSONArray("errores_pistas").objetos().forEach { appendLine("Pista con error: ${dato(it, "codigo")} en ${dato(it, "fase")}: ${dato(it, "mensaje")}") }
    }
    j.optJSONObject("ajustes_audio")?.let { a ->
        seccion("Ajustes de audio")
        a.keys().asSequence().sorted().forEach { appendLine("$it: ${dato(a, it)}") }
    }
    j.optJSONObject("sistema")?.let { s ->
        seccion("Teléfono")
        appendLine("Batería ${dato(s, "bateria_porcentaje", " %")} · ${dato(s, "bateria_grados", " °C")} · cargando: ${dato(s, "cargando")}")
        appendLine("Ahorro de energía: ${dato(s, "ahorro_de_energia")} · batería sin restricciones para Nepantla: ${dato(s, "sin_restriccion_de_bateria")} · restringida en segundo plano: ${dato(s, "restringida_en_segundo_plano")}")
        appendLine("Estado térmico: ${dato(s, "estado_termico")} (0 es normal)")
        appendLine("Memoria libre ${dato(s, "memoria_libre_mb", " MB")} de ${dato(s, "memoria_total_mb", " MB")} · poca memoria: ${dato(s, "poca_memoria")} · espacio libre ${dato(s, "espacio_libre_mb", " MB")}")
        appendLine("App abierta desde hace ${s.largoONulo("app_abierta_ms")?.let { textoDuracion(it) } ?: SIN_MEDIDA}")
    }
    if (j.has("cierres_anteriores")) {
        seccion("Por qué se cerró la app antes")
        val lista = j.optJSONArray("cierres_anteriores")
        if (lista == null) appendLine("Este Android no lo dice (desde Android 11)") else if (lista.length() == 0) appendLine("Sin cierres registrados")
        lista.objetos().forEach { c ->
            appendLine("${dato(c, "fecha")} · ${dato(c, "motivo")} · ${if (c.optBoolean("segundo_plano")) "en segundo plano" else "a la vista"} · estado ${dato(c, "estado")} · ${dato(c, "memoria_mb", " MB")}" +
                (c.textoONulo("descripcion")?.let { " · $it" } ?: ""))
        }
    }
    j.optJSONArray("paradas")?.let { p ->
        seccion("Por qué se detuvo la música")
        if (p.length() == 0) appendLine("Sin paradas registradas")
        for (i in 0 until p.length()) appendLine(p.optString(i))
    }
    j.textoONulo("ultimo_cierre")?.let { seccion("Último cierre por un error"); appendLine(it.trimEnd()) }
    j.textoONulo("ultimo_error")?.takeIf { it != j.textoONulo("ultimo_cierre") }?.let { seccion("Último error"); appendLine(it.trimEnd()) }
    j.optJSONObject("biblioteca")?.let { b ->
        seccion("Biblioteca")
        appendLine("${dato(b, "canciones")} canciones" + (b.textoONulo("problema")?.let { " · problema: $it" } ?: ""))
        b.optJSONArray("formatos").objetos().forEach { appendLine("${dato(it, "extension")}: ${dato(it, "cantidad")}" + if (it.optBoolean("soportado")) "" else " (Core no lo lee)") }
    }
    j.optJSONArray("consumo").objetos().mapNotNull { Medicion.leer(it) }.takeIf { it.isNotEmpty() }?.let { lista ->
        seccion("Consumo")
        lista.forEach { appendLine(textoMedicion(it)); appendLine(detalleMedicion(it)) }
    }
    j.optJSONArray("secciones").objetos().forEach { s ->
        seccion(s.optString("titulo"))
        s.optJSONArray("lineas")?.let { l -> for (i in 0 until l.length()) appendLine(l.optString(i)) }
    }
    j.optJSONArray("consola")?.let { consola ->
        seccion("Consola (${consola.length()})")
        consola.objetos().forEach { l ->
            appendLine("${hora(l.optLong("ms"))} ${l.optString("fuente")} ${l.optString("codigo")} ${l.optString("texto")}" + (l.optJSONObject("cancion")?.textoONulo("titulo")?.let { " · «$it»" } ?: ""))
        }
    }
}

// ---------- Privacidad de los informes ----------

private const val OCULTO = "(no incluido al exportar)"
// Estos eventos llevaban el título en su texto hasta la interfaz 0.9.1: así están en las grabaciones de antes
private val CODIGOS_CON_TITULO = setOf("EQ_PISTA_APLICADO", "SALTO_AUTOMATICO_POR_ERROR")
private val ENTRE_COMILLAS = Regex("«.*»")
// Un mensaje de Android puede traer la ruta del archivo: «/storage/…: open failed». Llega hasta los dos puntos, las comillas o el fin de línea
private val RUTA = Regex("""(?:file:/{1,3}|content://|(?<![\w/])/(?:storage|sdcard|mnt|data/media|data/data|data/user)/)[^\n:"»]*""")
private val DIRECCION = Regex("""https?://[^\s"»]+""")

fun sinTitulos(texto: String): String = texto.replace(ENTRE_COMILLAS, OCULTO)
fun sinRutas(texto: String): String = texto.replace(DIRECCION, "(dirección)").replace(RUTA, "(ruta)")

// Deja el informe como se va a compartir (lo cambia). Las rutas y direcciones nunca salen; los títulos, los nombres de
// archivo y los de las listas, solo con `incluirNombres`
fun limpiarInforme(o: JSONObject, incluirNombres: Boolean) {
    if (!incluirNombres) {
        for (clave in listOf("ultimo_error", "ultimo_cierre")) o.textoONulo(clave)?.let { o.put(clave, sinTitulos(it)) }
        if (o.optString("codigo") in CODIGOS_CON_TITULO) for (clave in listOf("texto", "descripcion")) o.textoONulo(clave)?.let { o.put(clave, sinTitulos(it)) }
        if (!o.isNull("playlist_origen") && o.has("playlist_origen")) o.put("playlist_origen", OCULTO)
    }
    for (k in o.keys().asSequence().toList()) when (val v = o.opt(k)) {
        is JSONObject -> if (k == "cancion" && !incluirNombres) o.put(k, JSONObject().put("oculta", true)) else limpiarInforme(v, incluirNombres)
        is JSONArray -> limpiarLista(v, incluirNombres)
        // El título de una canción se queda tal cual, aunque parezca una ruta
        is String -> if (k != "titulo" && k != "artista") sinRutas(v).let { if (it != v) o.put(k, it) }
    }
}

private fun limpiarLista(a: JSONArray, incluirNombres: Boolean) {
    for (i in 0 until a.length()) when (val v = a.opt(i)) {
        is JSONObject -> limpiarInforme(v, incluirNombres)
        is JSONArray -> limpiarLista(v, incluirNombres)
        is String -> sinRutas(v).let { if (it != v) a.put(i, it) }
    }
}
