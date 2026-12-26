package com.project.nepantla

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Locale

// ---------- Nepantla Depuración (Interfaz 1.2.0 #8) ----------
//
// La sección secreta de Ajustes: se activa con 7 toques en «Versión de la app». Aquí, lo que recuerda y los
// cálculos (sin Android, los prueba DepuracionTest). La pantalla, en PantallaDepuracion.kt.
// Todo sale de lo que Core ya mide (MotorNepantla.estado()); lo que no informa se ve como «—», nunca como 0.

object Depuracion {
    private const val PREFS = "nepantla_depuracion"
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var activa by mutableStateOf(false)
        private set
    // «Grabación de sesión»: apagada, ni la cápsula ni su panel muestran nada de grabar
    var grabacion by mutableStateOf(false)
        private set

    fun iniciar(c: Context) {
        activa = prefs(c).getBoolean("activa", false)
        grabacion = activa && prefs(c).getBoolean("grabacion", false)
        ConsolaDepuracion.encendida = activa
    }

    fun activar(c: Context) {
        activa = true
        ConsolaDepuracion.encendida = true
        prefs(c).edit().putBoolean("activa", true).apply()
    }

    // Al ocultarla no queda nada suyo encendido
    fun ocultar(c: Context) {
        fijarGrabacion(c, false)
        activa = false
        ConsolaDepuracion.encendida = false
        prefs(c).edit().putBoolean("activa", false).apply()
    }

    // Si se estaba grabando, se detiene y se guarda
    fun fijarGrabacion(c: Context, si: Boolean) {
        if (!si) DiagnosticoReproduccion.detener(c)
        grabacion = si
        prefs(c).edit().putBoolean("grabacion", si).apply()
    }
}

const val TOQUES_PARA_DEPURAR = 7

// Lo que se avisa en cada toque; null = todavía nada
fun avisoDeToques(toques: Int): String? = when (val faltan = TOQUES_PARA_DEPURAR - toques) {
    in Int.MIN_VALUE..0 -> "Nepantla Depuración activada"
    1 -> "Te falta 1 toque"
    in 2..4 -> "Te faltan $faltan toques"
    else -> null
}

// ---------- Consola ----------

enum class FuenteConsola(val titulo: String) { MOTOR("Motor"), APP("App") }

data class LineaConsola(val ms: Long, val fuente: FuenteConsola, val aviso: Boolean, val codigo: String, val texto: String, val cancion: String? = null) {
    // Con el título aparte se puede quitar al exportar
    val conCancion: String get() = texto + (cancion?.let { " · «$it»" } ?: "")
}

enum class FiltroConsola(val titulo: String) {
    TODO("Todo"), MOTOR("Motor"), APP("App"), AVISOS("Avisos");

    fun deja(l: LineaConsola) = when (this) {
        TODO -> true
        MOTOR -> l.fuente == FuenteConsola.MOTOR
        APP -> l.fuente == FuenteConsola.APP
        AVISOS -> l.aviso
    }
}

// Los eventos del motor («nativeEventos»). `inicio`: la hora a la que se cargó; ellos cuentan desde ahí
fun lineasDelMotor(eventos: JSONArray, inicio: Long): List<LineaConsola> = (0 until eventos.length()).map { i ->
    val e = eventos.getJSONObject(i)
    LineaConsola(inicio + e.optLong("t_ms"), FuenteConsola.MOTOR, e.optString("nivel") in setOf("ADVERTENCIA", "ERROR"), e.optString("codigo"), e.optString("descripcion"))
}

// Lo que cuenta la app (DiagnosticoReproduccion.registrar), se grabe o no la sesión: los últimos, en memoria. Y lo
// que se quitó con «Limpiar»
object ConsolaDepuracion {
    private const val MAXIMO = 300
    @Volatile var encendida = false
    private val app = ArrayDeque<LineaConsola>()
    @Volatile var limpiadaMs = 0L

    // Desde cualquier hilo
    fun anotar(categoria: String, nivel: NivelDiag, codigo: String, descripcion: String, cancion: String? = null) {
        if (!encendida) return
        synchronized(app) {
            if (app.size >= MAXIMO) app.removeFirst()
            app.addLast(LineaConsola(System.currentTimeMillis(), FuenteConsola.APP, nivel != NivelDiag.INFO, codigo, "$categoria: $descripcion", cancion))
        }
    }

    fun deLaApp(): List<LineaConsola> = synchronized(app) { app.toList() }
}

// ---------- Lo que mide el motor ----------

const val SIN_MEDIDA = "—"

private fun JSONObject?.en(vararg claves: String): JSONObject? = claves.fold(this) { o, k -> o?.optJSONObject(k) }
private fun miles(n: Long?): String = n?.let { NumberFormat.getIntegerInstance(Locale.forLanguageTag("es-MX")).format(it) } ?: SIN_MEDIDA
private fun decimal(n: Double?, unidad: String = "", cifras: Int = 1): String = n?.let { String.format(Locale.US, "%.${cifras}f", it) + unidad } ?: SIN_MEDIDA
private fun conUnidad(n: Long?, unidad: String) = n?.let { miles(it) + unidad } ?: SIN_MEDIDA
private fun khz(n: Long?) = n?.takeIf { it > 0 }?.let { textoKhz(it.toInt()) }

// Core conserva la última sesión al detenerse, para poder exportar su informe: que haya foto no quiere decir que suene
enum class MomentoMotor(val aviso: String?) {
    NADA("Nada en reproducción. Las cuentas de abajo son de lo último que sonó."),
    EN_PAUSA("En pausa: el búfer guarda lo que sigue y el decodificador descansa."),
    ACTIVO(null)
}

fun momentoDelMotor(foto: JSONObject?): MomentoMotor = when {
    foto == null || !foto.has("sesion") -> MomentoMotor.NADA
    foto.textoONulo("estado") in setOf(null, "INACTIVO", "COMPLETADO", "DETENIENDO", "DETENIDO", "ERROR_FATAL") -> MomentoMotor.NADA
    foto.optString("estado") == "EN_PAUSA" -> MomentoMotor.EN_PAUSA
    else -> MomentoMotor.ACTIVO
}

// Qué parte del tiempo trabajó el decodificador (leer, decodificar y remuestrear) entre dos fotos de la misma
// sesión, en % de un núcleo. Trabaja a ratos (llena 1 s de búfer): entre las dos conviene que pasen varios segundos
fun cargaDelMotor(antes: JSONObject?, ahora: JSONObject?): Double? {
    if (momentoDelMotor(ahora) == MomentoMotor.NADA) return null
    if (antes == null || ahora == null || antes.optLong("sesion", -1) != ahora.optLong("sesion", -2)) return null
    fun trabajo(f: JSONObject) = f.en("metricas")?.let { m -> listOf("lectura", "decodificacion", "remuestreo").sumOf { m.en(it)?.optLong("ms") ?: 0L } }
    val tiempo = ahora.optLong("tiempo_sesion_ms") - antes.optLong("tiempo_sesion_ms")
    val hecho = (trabajo(ahora) ?: return null) - (trabajo(antes) ?: return null)
    return if (tiempo <= 0 || hecho < 0) null else hecho * 100.0 / tiempo
}

// Core da la de la última ventana que decodificó, y ahí se queda: en pausa, detenido o con la canción ya decodificada
// (VACIANDO) no es de ahora
fun velocidadDecodificacion(foto: JSONObject?): Double? = foto.en("metricas", "decodificacion")
    ?.takeIf { momentoDelMotor(foto) == MomentoMotor.ACTIVO && foto?.optString("estado") != "VACIANDO" }
    ?.let { it.decimalONulo("factor_tiempo_real_ventana") ?: it.decimalONulo("factor_tiempo_real_promedio") }

// En pausa sí hay: lo que sigue está guardado. Detenido ya no hay búfer
fun ocupacionBufer(foto: JSONObject?): Double? = foto.en("metricas", "bufer")
    ?.takeIf { momentoDelMotor(foto) != MomentoMotor.NADA }?.decimalONulo("ocupacion_porcentaje")

fun latenciaDelMotor(foto: JSONObject?): Double? = foto.en("salida")
    ?.takeIf { momentoDelMotor(foto) != MomentoMotor.NADA }?.decimalONulo("latencia_estimada_ms")

fun subdesbordamientos(foto: JSONObject?): Long? = foto.en("metricas")?.let {
    (it.en("salida")?.largoONulo("subdesbordamientos_motor") ?: 0) + (it.en("backend", "subdesbordamientos")?.largoONulo("valor") ?: 0)
}

// Las etapas por las que pasa el audio, de la que suena
fun tuberia(foto: JSONObject?): List<Pair<String, String>> {
    fun juntos(vararg partes: String?) = partes.filterNot { it.isNullOrBlank() }.joinToString(" · ").ifEmpty { SIN_MEDIDA }
    val origen = foto.en("origen"); val rem = foto.en("remuestreo"); val salida = foto.en("salida")
    val procesado = buildList {
        // Core lo dice como «Ecualizador», «ReplayGain −3.20 dB»…
        foto.en("dsp")?.optJSONArray("modulos")?.let { m -> for (i in 0 until m.length()) add(m.optString(i)) }
        if (foto.en("tempo")?.optBoolean("activo") == true) add("Velocidad y tono")
    }
    return listOf(
        "Archivo" to juntos((origen?.textoONulo("codec") ?: origen?.textoONulo("contenedor"))?.uppercase(), origen?.largoONulo("bits")?.let { "$it bits" }, khz(origen?.largoONulo("frecuencia"))),
        "Decodificador" to juntos(foto.en("decodificador")?.textoONulo("nombre"), foto.en("decodificador")?.textoONulo("version")),
        "Procesado" to if (foto?.has("sesion") == true) procesado.joinToString(" · ").ifEmpty { "Nada" } else SIN_MEDIDA,
        "Remuestreador" to when (rem?.textoONulo("estado")) {
            null -> SIN_MEDIDA
            "ACTIVO" -> juntos(rem.textoONulo("motor"), khz(rem.largoONulo("salida_hz")))
            "NO_NECESARIO" -> "No hace falta"
            else -> rem.optString("estado")
        },
        "Salida" to juntos(salida?.textoONulo("backend"), textoFormatoCorto(salida?.textoONulo("formato_aceptado")), khz(salida?.largoONulo("frecuencia_aceptada")))
    )
}

// Lo pedido a la salida y lo que dio Android. `distinto`: no coincide
data class PedidoYObtenido(val nombre: String, val pedido: String, val obtenido: String, val distinto: Boolean)

fun pedidoYObtenido(foto: JSONObject?): List<PedidoYObtenido> {
    val s = foto.en("salida") ?: return emptyList()
    fun fila(nombre: String, pedido: String?, obtenido: String?) =
        PedidoYObtenido(nombre, pedido ?: SIN_MEDIDA, obtenido ?: SIN_MEDIDA, pedido != null && obtenido != null && pedido != obtenido)
    val modo = { t: String? -> t?.lowercase()?.replaceFirstChar { it.uppercase() }?.replace('_', ' ') }
    return listOf(
        fila("Frecuencia", khz(s.largoONulo("frecuencia_solicitada")), khz(s.largoONulo("frecuencia_aceptada"))),
        fila("Formato", textoFormatoCorto(s.textoONulo("formato_solicitado")), textoFormatoCorto(s.textoONulo("formato_aceptado"))),
        fila("Canales", s.largoONulo("canales_solicitados")?.toString(), s.largoONulo("canales_aceptados")?.toString()),
        fila("Modo", null, modo(s.textoONulo("modo_compartido"))),
        fila("Rendimiento", null, modo(s.textoONulo("modo_rendimiento"))),
        fila("Ráfaga", null, s.largoONulo("frames_por_rafaga")?.let { "$it frames" }),
        fila("Búfer de Android", null, s.largoONulo("capacidad_bufer_frames")?.let { "$it frames" })
    )
}

class GrupoContadores(val titulo: String, val filas: List<Pair<String, String>>)

// Todos los números, por etapa
fun contadores(foto: JSONObject?): List<GrupoContadores> {
    val m = foto.en("metricas") ?: return emptyList()
    val lec = m.en("lectura"); val dec = m.en("decodificacion"); val buf = m.en("bufer"); val sal = m.en("salida"); val rem = m.en("remuestreo")
    fun n(o: JSONObject?, k: String) = miles(o?.largoONulo(k))
    val hz = foto.en("salida")?.largoONulo("frecuencia_aceptada")
    return listOf(
        GrupoContadores("Búfer", listOf(
            "Ocupado" to juntar(n(buf, "ocupado_frames"), buf?.decimalONulo("ocupacion_porcentaje")?.let { decimal(it, " %", 0) }, buf?.largoONulo("audio_ms")?.let { "$it ms" }),
            "Capacidad" to conUnidad(buf?.largoONulo("capacidad_frames"), " frames"),
            "Ocupación promedio" to decimal(buf?.decimalONulo("ocupacion_promedio_porcentaje"), " %", 0),
            "Veces lleno" to n(buf, "esperas_bufer_lleno"),
            "Recuperaciones" to n(buf, "recuperaciones")
        )),
        GrupoContadores("Frames", listOf(
            "Totales de la canción" to miles(foto.en("origen")?.largoONulo("duracion_frames")),
            "Decodificados" to n(dec, "frames_decodificados"),
            "Escritos en el búfer" to n(buf, "frames_escritos"),
            "Leídos del búfer" to n(sal, "frames_consumidos"),
            "Entregados a Android" to n(sal, "frames_escritos"),
            "De silencio" to n(sal, "frames_silencio")
        )),
        GrupoContadores("Salida", listOf(
            "Callbacks" to n(sal, "callbacks"),
            "Callbacks en silencio" to n(sal, "callbacks_en_silencio"),
            "Frames por callback" to juntar(sal?.largoONulo("frames_por_callback_min")?.let { "mín $it" }, sal?.largoONulo("frames_por_callback_max")?.let { "máx $it" },
                sal?.decimalONulo("frames_por_callback_promedio")?.let { p -> "prom ${Math.round(p)}" + (hz?.takeIf { it > 0 }?.let { " (${decimal(p * 1000 / it)} ms)" } ?: "") }),
            "Subdesbordamientos del motor" to n(sal, "subdesbordamientos_motor"),
            "Subdesbordamientos de Android" to miles(m.en("backend", "subdesbordamientos")?.largoONulo("valor"))
        )),
        GrupoContadores("Remuestreo", listOf(
            "Activo" to when { rem == null -> SIN_MEDIDA; rem.optBoolean("activo") -> "Sí"; else -> "No" },
            "Entraron" to conUnidad(rem?.largoONulo("frames_entrada"), " frames"),
            "Salieron" to conUnidad(rem?.largoONulo("frames_salida"), " frames"),
            "Velocidad" to (rem?.decimalONulo("factor_tiempo_real")?.let { "${Math.round(it)}x" } ?: SIN_MEDIDA)
        )),
        GrupoContadores("Tiempo por etapa", listOf(
            "Abrir la salida" to conUnidad(m.en("general")?.largoONulo("ms_inicializacion"), " ms"),
            "Lectura" to conUnidad(lec?.largoONulo("ms"), " ms"),
            "Decodificación" to conUnidad(dec?.largoONulo("ms"), " ms"),
            "Por paquete" to juntar(dec?.decimalONulo("ms_promedio_paquete")?.let { "prom " + decimal(it, " ms", 2) }, dec?.decimalONulo("ms_max_paquete")?.let { "máx " + decimal(it, " ms", 2) }),
            "Remuestreo" to conUnidad(rem?.largoONulo("ms"), " ms"),
            "Sesión" to (foto?.largoONulo("tiempo_sesion_ms")?.let { textoDuracion(it) } ?: SIN_MEDIDA)
        )),
        GrupoContadores("Errores", listOf(
            "De lectura" to n(lec, "errores"),
            "De decodificación" to juntar(n(dec, "errores"), dec?.largoONulo("paquetes_danados")?.takeIf { it > 0 }?.let { "$it paquetes dañados" }),
            "De salida" to n(sal, "errores"),
            "Recuperables y fatales" to juntar(n(m.en("general"), "errores_recuperables"), n(m.en("general"), "errores_fatales"))
        ))
    )
}

private fun juntar(vararg partes: String?): String = partes.filterNotNull().joinToString(" · ").ifEmpty { SIN_MEDIDA }

// Los últimos valores de una gráfica. null: en ese momento no se midió, y se ve como un hueco
class SerieMotor(private val maximo: Int = 24) {
    private val valores = ArrayDeque<Double?>()
    fun agregar(v: Double?) {
        if (valores.size >= maximo) valores.removeFirst()
        valores.addLast(v)
    }
    fun vaciar() = valores.clear()
    fun lista(): List<Double?> = valores.toList()
}
