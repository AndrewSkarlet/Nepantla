package com.project.nepantla

import android.content.Context
import android.os.Build
import android.util.AtomicFile
import java.io.File
import org.json.JSONObject

// ---------- Formato de la salida según el hardware (0.26.0) ----------
//
// Core entrega 16 bits con dither si la salida trabaja a 16; si no, float: Android mezcla en float y
// al bajar a 16 redondea sin dither. Desde Android 14 el formato se lee (AAudioStream_getHardware*);
// antes, o si Android no lo dice, vale el perfil medido del teléfono (PerfilesAudio). La frecuencia no
// se decide aquí: es la del sondeo, que se repite en cada cambio de salida.

// Lo que se leyó del hardware con un flujo: el que suena (`ruta_salida` del motor) o el sondeo
data class LecturaHardware(val formato: String?, val canales: Int?, val dispositivoId: Int?, val frecuenciaHz: Int? = null) {
    // ¿Se leyó en el dispositivo `id`? Sin id en alguno de los dos no se puede contradecir
    fun esDe(id: Int?): Boolean = dispositivoId == null || dispositivoId <= 0 || id == null || dispositivoId == id
}

fun leerHardware(flujo: JSONObject?): LecturaHardware? {
    val h = flujo?.optJSONObject("hardware") ?: return null
    return LecturaHardware(
        // AAudio contesta que no lo reconoce: es como no saberlo
        formato = h.textoONulo("formato")?.takeIf { it != "NO_RECONOCIDO_POR_AAUDIO" },
        canales = h.largoONulo("canales")?.toInt(),
        dispositivoId = flujo.largoONulo("dispositivo_id")?.toInt(),
        frecuenciaHz = h.largoONulo("frecuencia")?.toInt()
    )
}

// ¿Lo que suena va por un mezclador a otra frecuencia que la del plan? Entonces Android está convirtiendo y hay que
// volver a sondear: pasa si el sondeo se hizo viejo (otro códec Bluetooth, un ajuste de sonido de la marca). Con una
// frecuencia elegida a mano no: ahí se pidió así. Menos de 44.1 kHz es una llamada, que se acaba sola
fun frecuenciaVieja(plan: ReglaSalida.Plan?, flujoHz: Int?): Boolean =
    plan?.mezcladorHz != null && plan.frecuenciaFija == null && !plan.frecuenciaPista &&
        flujoHz != null && flujoHz >= 44_100 && flujoHz != plan.mezcladorHz

enum class OrigenFormato(val texto: String) {
    FLUJO("leído del flujo que suena"),
    SONDEO("leído del sondeo"),
    PERFIL_TELEFONO("perfil medido del teléfono"),
    SIN_DATO("Android no lo dice")
}

// `formato`: clave del motor (ENTERO_16, ENTERO_24_O_8_24, ENTERO_32, FLOTANTE_32) o null si no se sabe
data class FormatoHardware(val formato: String?, val origen: OrigenFormato) {
    val bits16: Boolean get() = formato == "ENTERO_16"
}

// Manda lo aprendido del flujo real si el sondeo sigue diciendo lo de entonces (o no dice nada); luego el
// sondeo, y al final el perfil medido del teléfono, que vale para todas sus salidas por igual
fun formatoDelHardware(aprendido: PerfilSalida?, sondeo: String?, telefono: PerfilAudio?): FormatoHardware = when {
    aprendido != null && (sondeo == null || sondeo == aprendido.formatoSondeo) -> FormatoHardware(aprendido.formato, OrigenFormato.FLUJO)
    sondeo != null -> FormatoHardware(sondeo, OrigenFormato.SONDEO)
    telefono?.mezcladorBits != null -> FormatoHardware("ENTERO_${telefono.mezcladorBits}", OrigenFormato.PERFIL_TELEFONO)
    else -> FormatoHardware(null, OrigenFormato.SIN_DATO)
}

// «16 bits», «24 bits», «32 float»
fun textoFormatoHardware(clave: String?): String? = when (clave) {
    // AAudio no distingue el entero de 24 empacado del de 24 en 32
    "ENTERO_24_O_8_24" -> "24 bits"
    else -> textoFormatoCorto(clave)
}

// Quién baja los bits de la pista, según lo que Core entrega (formato_entregado) y lo que usa la salida.
// null = no se sabe
fun quienBajaLosBits(entregado: String?, hardware: FormatoHardware): String? {
    val salida = textoFormatoHardware(hardware.formato) ?: return null
    return when {
        entregado == null -> null
        hardware.bits16 && entregado == "ENTERO_16" -> "Core, a 16 bits: con dither, o exacto si la pista ya es de 16 y no se procesa"
        hardware.bits16 -> "Android, a 16 bits y sin dither"
        salida == "24 bits" && entregado in setOf("ENTERO_32", "FLOTANTE_32") -> "Android, a 24 bits"
        else -> "Nadie: la salida es de $salida"
    }
}

// «Altavoz · 16 bits, leído del flujo que suena»
fun textoPerfilSalida(nombre: String, f: FormatoHardware): String =
    "$nombre · " + (textoFormatoHardware(f.formato)?.let { "$it, ${f.origen.texto}" } ?: "formato desconocido: ${f.origen.texto}")

// Para el panel de diagnóstico y los informes
fun jsonPerfilSalida(d: DetectorSalida.Deteccion?, aprendido: PerfilSalida?, entregado: String?): JSONObject = JSONObject().apply {
    val f = d?.let { formatoDelHardware(aprendido, it.formatoSondeo, it.perfil) }
    fun poner(clave: String, valor: Any?) = put(clave, valor ?: JSONObject.NULL)
    poner("salida", d?.takeIf { it.tipoDispositivo != null }?.let { nombreDeSalida(it.tipoDispositivo, DetectorSalida.nombreMostrado(it)) })
    poner("formato", f?.formato)
    poner("origen", f?.origen?.texto)
    poner("formato_flujo", aprendido?.formato)
    poner("formato_sondeo", d?.formatoSondeo)
    poner("formato_entregado", entregado)
    poner("baja_los_bits", f?.let { quienBajaLosBits(entregado, it) })
}

// ---------- Perfil por salida ----------
//
// El sondeo dura un instante y no lleva frecuencia: puede pasar por otro mezclador que el flujo que suena. Por cada salida
// (tipo y nombre) se guarda qué dijo el flujo real y qué decía entonces el sondeo: si el sondeo vuelve a
// decir lo mismo, manda lo del flujo; si dice otra cosa (la salida cambió, p. ej. otro códec Bluetooth),
// lo aprendido no vale y manda el sondeo hasta volver a abrir. Con otra versión de Android se aprende de
// nuevo. La frecuencia no se guarda. Lo aprendido se usa en la siguiente apertura: no se corta la música.

data class PerfilSalida(
    val clave: String,
    // Para mostrar: «Audífonos USB · FiiO KA3»
    val salida: String,
    val formato: String,
    val canales: Int?,
    val formatoSondeo: String?,
    val sistema: String,
    val aprendidoMs: Long
) {
    fun aJson(): JSONObject = JSONObject().put("clave", clave).put("salida", salida).put("formato", formato)
        .put("canales", canales ?: JSONObject.NULL).put("formato_sondeo", formatoSondeo ?: JSONObject.NULL)
        .put("sistema", sistema).put("aprendido_ms", aprendidoMs)

    companion object {
        fun leer(j: JSONObject?): PerfilSalida? {
            return PerfilSalida(
                clave = j?.textoONulo("clave") ?: return null,
                salida = j.textoONulo("salida") ?: return null,
                formato = j.textoONulo("formato") ?: return null,
                canales = j.largoONulo("canales")?.toInt(),
                formatoSondeo = j.textoONulo("formato_sondeo"),
                sistema = j.textoONulo("sistema") ?: return null,
                aprendidoMs = j.largoONulo("aprendido_ms") ?: 0
            )
        }
    }
}

// Los tipos USB cuentan como uno (el mismo DAC puede salir como dispositivo o como diadema). En altavoz,
// auricular y cable el nombre no dice nada: basta el tipo. null = no se sabe qué salida es
fun claveSalida(tipo: Int?, nombre: String?): String? {
    val n = nombre?.trim()?.lowercase().orEmpty()
    return when (tipo) {
        null -> null
        ReglaSalida.ALTAVOZ, 24 -> "ALTAVOZ" // 24: BUILTIN_SPEAKER_SAFE
        ReglaSalida.AURICULAR -> "AURICULAR"
        ReglaSalida.DIADEMA_CABLE, ReglaSalida.AUDIFONOS_CABLE -> "CABLE"
        ReglaSalida.USB_DISPOSITIVO, ReglaSalida.USB_ACCESORIO, ReglaSalida.USB_DIADEMA -> "USB|$n"
        else -> "$tipo|$n"
    }
}

fun nombreDeSalida(tipo: Int?, nombre: String?): String {
    val t = ReglaSalida.nombreTipo(tipo)
    return if (nombre.isNullOrBlank() || nombre == t) t else "$t · $nombre"
}

// Los perfiles en memoria (sin Android: lo prueban las pruebas unitarias)
class LibretaSalidas(private val sistema: String, guardados: String? = null, private val guardar: (String) -> Unit = {}) {
    private val perfiles = LinkedHashMap<String, PerfilSalida>()

    init {
        runCatching { JSONObject(guardados.orEmpty()).optJSONArray("salidas") }.getOrNull()?.let { a ->
            for (i in 0 until a.length()) PerfilSalida.leer(a.optJSONObject(i))?.let { perfiles[it.clave] = it }
        }
    }

    @Synchronized
    fun de(tipo: Int?, nombre: String?): PerfilSalida? = claveSalida(tipo, nombre)?.let { perfiles[it] }?.takeIf { it.sistema == sistema }

    // Para mostrarlas (Perfil › Mis dispositivos)
    @Synchronized
    fun todas(): List<PerfilSalida> = perfiles.values.toList()

    // `flujo`: lo leído del flujo que suena. Devuelve el perfil si es nuevo o cambió
    @Synchronized
    fun aprender(d: DetectorSalida.Deteccion, flujo: LecturaHardware?, ahoraMs: Long): PerfilSalida? {
        val formato = flujo?.formato ?: return null
        val nombre = DetectorSalida.nombreMostrado(d)
        val clave = claveSalida(d.tipoDispositivo, nombre) ?: return null
        // Un flujo que todavía va al dispositivo anterior no dice nada de este
        if (!flujo.esDe(d.dispositivoId)) return null
        val nuevo = PerfilSalida(clave, nombreDeSalida(d.tipoDispositivo, nombre), formato, flujo.canales, d.formatoSondeo, sistema, ahoraMs)
        if (perfiles[clave]?.copy(aprendidoMs = ahoraMs) == nuevo) return null
        // Al final los más recientes: si hay demasiados sale el más viejo
        perfiles.remove(clave)
        perfiles[clave] = nuevo
        while (perfiles.size > MAXIMO) perfiles.remove(perfiles.keys.first())
        guardar(JSONObject().put("version", 1).put("salidas", org.json.JSONArray(perfiles.values.map { it.aJson() })).toString())
        return nuevo
    }

    companion object { const val MAXIMO = 40 }
}

// La libreta de este teléfono. En un archivo que no entra en la copia de seguridad: los nombres de los
// dispositivos no salen de aquí, y en otro teléfono lo aprendido no serviría
object PerfilesSalida {
    private const val ARCHIVO = "perfiles_salida.json"
    @Volatile private var libreta: LibretaSalidas? = null
    private val escritor by lazy { java.util.concurrent.Executors.newSingleThreadExecutor() }

    // Lee el archivo la primera vez: llamar fuera del hilo principal (lo hace DetectorSalida.detectar)
    @Synchronized
    fun iniciar(context: Context) {
        if (libreta != null) return
        val archivo = AtomicFile(File(context.applicationContext.noBackupFilesDir, ARCHIVO))
        libreta = LibretaSalidas(
            sistema = "${Build.VERSION.RELEASE} · ${Build.DISPLAY} · ${Build.VERSION.INCREMENTAL}",
            guardados = runCatching { archivo.readFully().decodeToString() }.getOrNull()
        ) { json ->
            escritor.execute {
                runCatching {
                    val salida = archivo.startWrite()
                    try { salida.write(json.encodeToByteArray()); archivo.finishWrite(salida) } catch (e: Exception) { archivo.failWrite(salida); throw e }
                }
            }
        }
    }

    // Lee el archivo si hace falta: fuera del hilo principal
    fun todas(context: Context): List<PerfilSalida> { iniciar(context); return libreta?.todas().orEmpty() }

    fun de(d: DetectorSalida.Deteccion): PerfilSalida? = libreta?.de(d.tipoDispositivo, DetectorSalida.nombreMostrado(d))

    // Lo de la salida detectada ahora; `entregado`: lo que AAudio aceptó de Core (null = nada suena)
    fun aJson(entregado: String?): JSONObject {
        val d = PropiedadesAudio.enCache<DetectorSalida.Deteccion>("deteccion")
        return jsonPerfilSalida(d, d?.let(::de), entregado)
    }

    fun aprender(d: DetectorSalida.Deteccion, flujo: LecturaHardware?): PerfilSalida? =
        libreta?.aprender(d, flujo, System.currentTimeMillis())
}
