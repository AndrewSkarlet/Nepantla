package com.project.nepantla

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.content.Context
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
// Lo exporta Nepantla Depuración («Exportar reporte»); lo que no sabe el motor lo pone ReporteDepuracion.
// Privacidad: incluye el título de la canción (se puede quitar al exportar); nunca rutas.
// Solo los nombres de dispositivos Bluetooth se cambian por «Bluetooth» por defecto.
object InformeDiagnostico {
    // 4 (0.13.0): el motor informa el ecualizador, bit_perfecta y el adelanto descartado; la
    // app agrega el perfil guardado. Los informes del esquema 3 se siguen leyendo (lo que
    // falta sale como «no informado»).
    // 5 (interfaz 0.9.1): también sin sesión del motor («motor» es null), y con lo de ReporteDepuracion.
    const val VERSION_ESQUEMA = 5

    class Informe(val json: JSONObject, val texto: String, val nombreBase: String)

    // Crea el informe completo, con la canción (cancionDe). Antes de compartir pasa por paraCompartir(), que
    // la quita si así se pide. Fuera del hilo principal.
    fun crear(
        context: Context, cancion: JSONObject?, carga: Double? = null, lineas: List<LineaConsola> = emptyList(), secciones: List<SeccionReporte> = emptyList()
    ): Informe {
        val motor = MotorNepantla.informe()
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
            put("dispositivo", ContextoInforme.datosDispositivo())
            put("audio_android", ContextoInforme.datosAudio(context))
            put("privacidad", JSONObject().apply {
                put("nombre_de_archivo_incluido", cancion != null)
                put("rutas_incluidas", false)
            })
            put("cancion", cancion ?: JSONObject.NULL)
            put("motor", motor ?: JSONObject.NULL)
            put("hilo_principal", MedidorHiloPrincipal.resumen())
            put("perfil_salida", PerfilesSalida.aJson(motor?.optJSONObject("salida")?.textoONulo("formato_aceptado")))
            // El perfil del ecualizador que tiene guardado la app (JSON v1; null = ninguno)
            put("ecualizador_app", JSONObject().put("perfil", AjustesAudio.perfilEcualizador.ifEmpty { null } ?: JSONObject.NULL))
        }
        ReporteDepuracion.agregar(context, json, MotorNepantla.estado(), carga, lineas, secciones)
        val nombreBase = "nepantla-diagnostico-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(ahora)
        return Informe(json, aTexto(json), nombreBase)
    }

    // Copia lista para compartir: sin nombre de canción salvo que se pida
    // y sin nombres Bluetooth salvo que se pidan (corrección 5); los de chips USB quedan
    fun paraCompartir(original: Informe, incluirNombre: Boolean, incluirDispositivos: Boolean = false): Informe {
        val base = JSONObject(original.json.toString())
        val copia = if (incluirDispositivos) base else PrivacidadDispositivos.json(base)
        copia.optJSONObject("privacidad")?.put("nombres_de_dispositivos_incluidos", incluirDispositivos)
        if (!incluirNombre) {
            val habia = !copia.isNull("cancion")
            copia.put("cancion", JSONObject.NULL)
            copia.optJSONObject("privacidad")?.put("nombre_de_archivo_incluido", false)
            copia.optJSONObject("privacidad")?.put("nombre_quitado_al_exportar", habia)
        }
        limpiarInforme(copia, incluirNombre)
        return Informe(copia, aTexto(copia), original.nombreBase)
    }

    // ---------- Texto legible ----------

    private fun v(o: JSONObject?, clave: String, unidad: String = ""): String =
        if (o == null || o.isNull(clave)) "desconocido" else o.opt(clave).let { x ->
            when (x) {
                is Double -> String.format(Locale.US, "%.2f", x)
                else -> "$x"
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

    private fun motor0(j: JSONObject): JSONObject? = j.optJSONObject("motor")

    fun aTexto(j: JSONObject): String = textoDelMotor(j) + textoReporteDepuracion(j)

    private fun textoDelMotor(j: JSONObject): String = buildString {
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
        audio?.optJSONArray("reproducciones_activas")?.let { a ->
            val lista = (0 until a.length()).map { a.getJSONObject(it) }
            val id = motor0(j)?.optJSONObject("salida")?.let { if (it.isNull("dispositivo_id")) null else it.optInt("dispositivo_id") }
            appendLine("Uso según Android (AudioPlaybackConfiguration): ${textoUsoAndroid(lista, id)}")
        }
        audio?.optJSONArray("dispositivos_salida")?.let { a ->
            for (i in 0 until a.length()) a.getJSONObject(i).let { d ->
                appendLine("  Salida ${d.textoONulo("nombre")?.let { "$it · " } ?: ""}${d.optString("tipo")}: ${d.optJSONArray("frecuencias")?.join(", ")} Hz · ${d.optJSONArray("codificaciones")?.join(", ")?.replace("\"", "")}")
            }
        }
        appendLine("Canción: ${textoCancion(j.optJSONObject("cancion"), j.optJSONObject("privacidad")?.optBoolean("nombre_quitado_al_exportar") == true)}")
        appendLine()
        if (motor == null) { appendLine("Sin datos del motor"); return@buildString }
        appendLine("== Sesión ${motor.optLong("id_sesion")} ==")
        appendLine("Backend: ${v(motor, "backend_salida")}")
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
        appendLine("ReplayGain: ${textoGanancia(motor.optJSONObject("remuestreo")?.optJSONObject("ganancia"))}")
        motor.optJSONObject("remuestreo")?.optJSONObject("ganancia")?.let { g ->
            appendLine("  Modo ${g.optString("modo")} · preamp ${g.optDouble("preamp_db")} dB · referencia ${g.optDouble("referencia_lufs")} LUFS · pico ${if (g.isNull("pico")) "desconocido" else g.optDouble("pico").toString()}")
            g.textoONulo("fuente")?.let { appendLine("  Fuente: $it") }
        }
        appendLine("Salida (${v(salida, "backend")}):")
        appendLine("  Frecuencia pedida ${v(salida, "frecuencia_solicitada", " Hz")} · aceptada ${v(salida, "frecuencia_aceptada", " Hz")}")
        appendLine("  Formato pedido ${v(salida, "formato_solicitado")} · aceptado ${v(salida, "formato_aceptado")}")
        appendLine("  Modo ${v(salida, "modo_compartido")} · rendimiento ${v(salida, "modo_rendimiento")} · ráfaga ${v(salida, "frames_por_rafaga")} frames")
        appendLine("  Mezclador (sondeo) ${v(salida, "frecuencia_mezclador_sondeo", " Hz")} · latencia ${v(salida, "latencia_estimada_ms", " ms")} [estimado]")
        appendLine("  Dispositivo (id) ${v(salida, "dispositivo_id")}")
        appendLine("Hardware según Android (lo que recibe el HAL, no el DAC):")
        appendLine("  Flujo que suena: ${textoHardware(salida)}")
        appendLine("  Sondeo: ${textoHardware(motor.optJSONObject("ultimo_sondeo"))}")
        j.optJSONObject("perfil_salida")?.let { p ->
            appendLine("Perfil de la salida: ${v(p, "salida")} · ${v(p, "formato")} (${v(p, "origen")})")
            appendLine("  Flujo ${v(p, "formato_flujo")} · sondeo ${v(p, "formato_sondeo")} · Core entrega ${v(p, "formato_entregado")}")
            appendLine("  Baja los bits: ${v(p, "baja_los_bits")}")
        }
        salida?.optJSONArray("notas")?.let { n -> for (i in 0 until n.length()) appendLine("  Nota: ${n.getString(i)}") }
        motor.optJSONArray("conversiones_aplicadas")?.let { c ->
            appendLine("Conversiones:")
            for (i in 0 until c.length()) appendLine("  • ${c.getString(i)}")
        }
        appendLine("Ecualizador:")
        lineasEcualizador(motor.optJSONObject("ecualizador")).forEach { appendLine("  $it") }
        appendLine("Bit-perfect: ${textoBitPerfecta(motor)}")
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
        // Nivel antes de convertir a 32 bits (f64, después de SoXR y del margen si hay remuestreo)
        val nivel = m?.optJSONObject("nivel")
        appendLine("Nivel antes de 32 bits [medido en f64]:")
        appendLine("  ${etiquetaPicoSalida(rem, motor.optJSONObject("ecualizador"))}: ${textoPicoSalida(rem, nivel)}")
        appendLine("  Nivel RMS: ${textoRmsSalida(rem, nivel)}")
        appendLine("  Muestras saturadas: ${textoMuestrasSaturadas(rem, nivel)}")
        appendLine("  Muestras limitadas: ${textoMuestrasLimitadas(rem, nivel)}")
        appendLine("  Margen: ${textoMargenAplicado(rem)}")
        appendLine("Búsquedas: ${textoBusquedas(m?.optJSONObject("busquedas"))} [medido: de pedirla a volver a sonar]")
        appendLine("Hilo principal: ${j.textoONulo("hilo_principal") ?: "desconocido"} [medido en la app]")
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
        // Esquema 4: lo que el decodificador tenía por adelantado y se tiró al detener o buscar
        if (cie?.has("frames_adelanto_descartados") == true) {
            appendLine("Adelanto del decodificador tirado al detener o buscar: ${v(cie, "frames_adelanto_descartados")} frames (no tocaba sonar; entra en la cuenta)")
        }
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
        // Con la consola ya van ahí, junto con los de la app
        motor.optJSONArray("eventos")?.takeIf { !j.has("consola") }?.let { e ->
            appendLine()
            appendLine("== Eventos (${e.length()}) ==")
            for (i in 0 until e.length()) e.getJSONObject(i).let {
                appendLine("${it.optLong("t_ms").toString().padStart(7)} ms  ${it.optString("nivel").padEnd(11)} ${it.optString("modulo").padEnd(13)} ${it.optString("codigo")}: ${it.optString("descripcion")}")
            }
        }
    }

    // 0.25.0: lo que usa el hardware del flujo `flujo` (el que suena o el del sondeo) y con qué modo se abrió
    internal fun textoHardware(flujo: JSONObject?): String {
        val h = flujo?.optJSONObject("hardware")
        val datos = listOfNotNull(h?.largoONulo("frecuencia")?.let { "$it Hz" }, h?.textoONulo("formato"), h?.largoONulo("canales")?.let { "$it canales" })
        if (datos.isEmpty()) return "No disponible"
        return datos.joinToString(" · ") + " (rendimiento ${v(flujo, "modo_rendimiento")}, dispositivo ${v(flujo, "dispositivo_id")})"
    }

    private fun cuadra(o: JSONObject?, clave: String) = when {
        o == null || o.isNull(clave) -> "sesión sin terminar"
        o.optBoolean(clave) -> "cuadra"
        else -> "NO CUADRA (revisar)"
    }

    // ---------- Guardar y compartir ----------

    private fun guardar(context: Context, informe: Informe): Pair<File, File> =
        ContextoInforme.copiaTemporal(context, "${informe.nombreBase}.nadreport", informe.json.toString(2)) to
            ContextoInforme.copiaTemporal(context, "${informe.nombreBase}.txt", informe.texto)

    // Preparar y escribir las copias es E/S: va en Dispatchers.IO. La hoja de compartir
    // del sistema se abre después, en el hilo de quien llama (Main).
    suspend fun compartir(context: Context, original: Informe, incluirNombre: Boolean, incluirDispositivos: Boolean = false) {
        val (json, txt) = withContext(Dispatchers.IO) {
            PrivacidadDispositivos.recordarConectados(context)
            guardar(context, paraCompartir(original, incluirNombre, incluirDispositivos))
        }
        ContextoInforme.compartirArchivos(context, listOf(json, txt), "Diagnóstico de audio de Nepantla", "Compartir informe")
    }
}
