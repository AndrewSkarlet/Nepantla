package com.project.nepantla.sonda.pruebas

import com.project.nepantla.sonda.acceso.EjecutorShell
import org.json.JSONObject

/**
 * Estado de los controles del DAC ESS (Quad DAC del LG) según tinymix.
 * [activo]: true si "Es9218 Bypass" está en Off, false si está en On.
 * [estadoChip]: "Es9018 State" (en el G8: "Bypass" en reposo, "Hifi" con un stream a los audífonos).
 */
class EstadoEss(val controles: Map<String, String>) {
    val bypass: Boolean? get() = controles[BYPASS]?.let { it.equals("On", ignoreCase = true) }
    val activo: Boolean? get() = bypass?.not()
    val estadoChip: String? get() = controles[ESTADO]
    val estadoHifi: Boolean? get() = estadoChip?.equals("Hifi", ignoreCase = true)

    fun toJson() = JSONObject().apply {
        put("bypass", bypass ?: JSONObject.NULL)
        put("activo", activo ?: JSONObject.NULL)
        put("estadoChip", estadoChip ?: JSONObject.NULL)
        put("controles", JSONObject(controles as Map<*, *>))
    }

    companion object {
        const val BYPASS = "Es9218 Bypass"
        const val ESTADO = "Es9018 State"
    }
}

/**
 * Lee los controles del ESS con tinymix (nivel 3).
 *
 * SOLO LECTURA: tinymix con un solo argumento (el nombre del control) imprime su valor; con un
 * segundo argumento lo cambiaría. El comando se arma solo desde [CONTROLES] (una lista fija) y
 * cada línea lleva exactamente un argumento entre comillas: nunca se escribe un valor.
 */
object MezcladorEss {
    /** Separa, en la captura de cada prueba, la parte de tinymix. */
    const val MARCA = "@@SONDA_TINYMIX@@"

    /** Controles que se leen (nombres exactos del G8). Los *_HARMONIC son uno por modo del DAC. */
    val CONTROLES = listOf(
        EstadoEss.BYPASS,
        EstadoEss.ESTADO,
        "Es9018 Chip State",
        "HiFi Function",
        "RX HPH Mode",
        "HiFi Filter",
        "HIFI Custom Filter",
        "LGE ESS DIGITAL FILTER SETTING",
        "Es9018 AVC Volume",
        "Es9018 HEADSET TYPE",
        "Es9018 Dop",
        "Es9218 AUTO_MUTE",
        "LGE ESS FADE INOUT",
        "Es9218 NORMAL_HARMONIC LEFT",
        "Es9218 NORMAL_HARMONIC RIGHT",
        "Es9218 ADVANCE_HARMONIC LEFT",
        "Es9218 ADVANCE_HARMONIC RIGHT",
        // Así en el G8: el izquierdo con "ES9218" y el derecho con "Es9218"
        "ES9218 AUX_HARMONIC LEFT",
        "Es9218 AUX_HARMONIC RIGHT",
        "HPH Type",
        "HPHL Impedance",
        "HPHR Impedance",
        "DAC Down Conversion(1:Down Con,0:Normal)",
        "SDO data selection(1:DAC(48kHz only,0:DAC)",
    )

    /** Una línea de lectura: tinymix 'nombre'. Rechaza nombres que pudieran romper las comillas. */
    fun lectura(nombre: String): String {
        require(nombre.isNotBlank() && '\'' !in nombre && '\n' !in nombre) { "Nombre de control no válido: $nombre" }
        return "tinymix '$nombre' 2>/dev/null"
    }

    /** Todas las lecturas, una por línea (sin escribir nada). */
    fun comando(): String = CONTROLES.joinToString("; ") { lectura(it) }

    /** Lee en reposo (nivel 3). null si falla o si no hay ningún control del ESS. */
    fun leer(ejecutor: EjecutorShell): EstadoEss? {
        val r = ejecutor.ejecutar(comando(), 5_000)
        return parsear(r.salida).takeIf { it.controles.isNotEmpty() }
    }

    /**
     * Interpreta la salida de "tinymix 'nombre'":
     *   "Es9218 Bypass: On"                                 → On
     *   "RX HPH Mode: CLS_H_INVALID >CLS_H_HIFI CLS_H_LP"    → CLS_H_HIFI (el marcado con ">")
     *   "Es9218 NORMAL_HARMONIC LEFT: -1 -1 -1 -1 (dsrange 0->256)" → -1 -1 -1 -1
     * Solo se aceptan los nombres de [CONTROLES].
     */
    fun parsear(texto: String): EstadoEss {
        val mapa = linkedMapOf<String, String>()
        texto.lines().forEach { linea ->
            val nombre = CONTROLES.firstOrNull { linea.startsWith("$it: ") } ?: return@forEach
            var valor = linea.removePrefix("$nombre: ").trim()
            val elegido = valor.split(' ').firstOrNull { it.startsWith(">") }
            valor = when {
                elegido != null -> elegido.removePrefix(">")
                else -> valor.substringBefore(" (dsrange").trim()
            }
            mapa[nombre] = valor
        }
        return EstadoEss(mapa)
    }
}
