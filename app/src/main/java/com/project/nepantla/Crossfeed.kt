package com.project.nepantla

import android.content.Context
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.File

// ---------- Crossfeed para audífonos (0.32.0) ----------
//
// Lo hace Core (motor/src/crossfeed.rs). Aquí, cuánto y en qué salidas: con una bocina los dos canales ya se mezclan en el aire, y
// encima solo quitaría estéreo. Con cable y USB se dan por audífonos; en lo demás (Bluetooth no dice si es bocina), solo si se marca.

// El orden es el de Core: 0 = apagado
enum class NivelCrossfeed(val titulo: String, val ayuda: String) {
    APAGADO("Apagado", "Cada oído oye solo su canal."),
    SUAVE("Suave", "Un poco de los graves de cada lado llega al otro."),
    MEDIO("Medio", "Como tener las bocinas enfrente."),
    FUERTE("Fuerte", "Para discos viejos, con cada instrumento a un lado.");

    companion object { fun desdeClave(clave: String?) = entries.firstOrNull { it.name == clave } ?: APAGADO }
}

// `clave`: la de claveSalida. null = no se sabe qué salida es
fun esAudifonosDeFabrica(clave: String?): Boolean = clave != null && (clave == "CABLE" || clave.startsWith("USB|"))

fun esAudifonos(clave: String?, marca: Boolean?): Boolean = clave != null && (marca ?: esAudifonosDeFabrica(clave))

// Lo que se manda a Core
fun crossfeedVigente(nivel: NivelCrossfeed, clave: String?, marca: Boolean?, bitPerfect: Boolean): NivelCrossfeed =
    if (bitPerfect || !esAudifonos(clave, marca)) NivelCrossfeed.APAGADO else nivel

// Por qué suena o no ahora. null = apagado, nada que explicar
fun textoCrossfeed(nivel: NivelCrossfeed, salida: String?, clave: String?, marca: Boolean?, bitPerfect: Boolean): String? = when {
    nivel == NivelCrossfeed.APAGADO -> null
    bitPerfect -> "La regla de BitPerfect (Motor y mezcla) lo anula por ahora."
    clave == null -> "Pon una canción para saber por dónde suena."
    esAudifonos(clave, marca) -> "Se aplica ahora en ${salida ?: "esta salida"}."
    else -> "No se aplica en ${salida ?: "esta salida"}: no está marcada como audífonos."
}

// Lo que se marcó a mano, por salida. En un archivo que no entra en la copia de seguridad, como PerfilesSalida: lleva nombres de
// dispositivos
class MarcasAudifonos(guardadas: String? = null, private val guardar: (String) -> Unit = {}) {
    private val marcas = LinkedHashMap<String, Boolean>()

    init {
        runCatching { JSONObject(guardadas.orEmpty()) }.getOrNull()?.let { j -> j.keys().forEach { k -> (j.opt(k) as? Boolean)?.let { marcas[k] = it } } }
    }

    @Synchronized fun de(clave: String?): Boolean? = clave?.let { marcas[it] }

    // Igual que de fábrica = sin marca
    @Synchronized fun fijar(clave: String, si: Boolean) {
        if (si == esAudifonosDeFabrica(clave)) marcas.remove(clave) else marcas[clave] = si
        guardar(JSONObject(marcas as Map<*, *>).toString())
    }
}

object Audifonos {
    private val escritor by lazy { java.util.concurrent.Executors.newSingleThreadExecutor() }
    @Volatile private var marcas = MarcasAudifonos()
    private var iniciado = false
    // Sube con cada marca: las pantallas la leen para volver a dibujarse
    var version by mutableStateOf(0)
        private set

    @Synchronized fun iniciar(context: Context) {
        if (iniciado) return
        iniciado = true
        val archivo = AtomicFile(File(context.applicationContext.noBackupFilesDir, "audifonos.json"))
        marcas = MarcasAudifonos(runCatching { archivo.readFully().decodeToString() }.getOrNull()) { json ->
            escritor.execute {
                runCatching {
                    val salida = archivo.startWrite()
                    try { salida.write(json.encodeToByteArray()); archivo.finishWrite(salida) } catch (e: Exception) { archivo.failWrite(salida); throw e }
                }
            }
        }
    }

    fun marca(clave: String?): Boolean? = marcas.de(clave)

    fun fijar(clave: String, si: Boolean) {
        marcas.fijar(clave, si)
        version++
        AjustesAudio.aplicarCrossfeed()
    }

    // La salida de ahora, del caché del detector: (clave, nombre)
    fun salidaActual(d: DetectorSalida.Deteccion? = PropiedadesAudio.enCache("deteccion")): Pair<String, String>? {
        // En USB exclusivo, Android cree que suena por otra parte
        UsbDac.exclusivo?.let { return "USB|$it" to it }
        val nombre = DetectorSalida.nombreMostrado(d)
        val clave = claveSalida(d?.tipoDispositivo, nombre) ?: return null
        return clave to nombreDeSalida(d?.tipoDispositivo, nombre)
    }
}
