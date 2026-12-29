package com.project.nepantla

import org.json.JSONObject

// ---------- Lo que se sabe del audio de cada canción (0.28.0) ----------
//
// Core decodifica cada archivo completo una vez (MotorNepantla.analizarArchivo) y cada dato va en su fila de la
// tabla `analisis`. Vale mientras el archivo tenga el mismo tamaño y la misma fecha.
//
// Un dato que cambia de forma de calcularse sube su versión: las canciones con la versión de antes se vuelven a
// analizar. Los nombres se guardan en la base: no cambiarlos.
//
// `aparte`: si falta no vuelve a analizar la biblioteca entera; se mide al abrir la revisión de esa canción.
enum class ClaseAnalisis(val version: Int, val aparte: Boolean = false) {
    DANADO(1),      // estado;motivo;parcial;daños, y debajo una línea por detalle
    SONORIDAD(1),   // LUFS;rango (LU);pico real;pico de muestra
    RECORTE(1),     // muestras recortadas
    RANGO(1),       // rango dinámico (dB, medidor DR)
    ENERGIA(1),     // 0 a 1
    HUELLA(1),      // Chromaprint (AcoustID)
    BPM(3),         // detectado;confianza;el de la etiqueta;detector;el otro;confianza en la cuenta. 3 = trae los dos últimos
    TONALIDAD(2),   // detectada;confianza;la de la etiqueta;detector. 2 = Nepantla Cuiclatl en lugar de stratum-dsp
    // El espectro y lo que hace falta para la revisión de calidad (RevisionCalidad.kt)
    CALIDAD(1, aparte = true);

    companion object { val DE_LA_BIBLIOTECA = entries.filter { !it.aparte } }
}

enum class EstadoArchivo {
    BIEN, DANADO,
    NO_COMPATIBLE,  // Core no lee ese formato: no se sabe
    SIN_ANALIZAR    // La app se cerró varias veces con él: se deja
}

enum class MotivoDano(val texto: String) {
    NO_ABRE("No se puede abrir"),
    INCOMPLETO("Está cortado"),
    DATOS_DANADOS("Tiene partes dañadas"),
    NO_SE_DECODIFICA("No se puede decodificar entero"),
    SUMA_DISTINTA("El audio no es el que se guardó (MD5)")
}

data class RevisionArchivo(
    val estado: EstadoArchivo, val motivo: MotivoDano? = null, val parcial: Boolean = false, val danos: Int = 0, val detalles: List<String> = emptyList()
)

data class SonoridadMedida(val lufs: Double?, val rangoLu: Double?, val picoReal: Double?, val picoMuestra: Double?)

// Lo que dijo el detector y lo que dice la etiqueta del archivo, si trae
data class Deteccion<T>(
    val valor: T?, val confianza: Double, val etiqueta: T?, val detector: String?,
    // Solo el BPM: el que sigue si se contó mal (el doble, la mitad o tres por cada dos), y de 0 a 1 qué tan seguro es que `valor`
    // sea el bueno. `confianza` dice otra cosa: qué tan marcado está el ritmo
    val otro: T? = null, val confianzaCuenta: Double? = null
)

// ---------- Del informe de Core a las filas ----------

private fun JSONObject.campo(clave: String): String = if (isNull(clave)) "" else get(clave).toString()

fun filasDeInforme(j: JSONObject): Map<ClaseAnalisis, String> {
    fun juntos(vararg claves: String) = claves.joinToString(";") { j.campo(it) }
    val detalles = j.optJSONArray("detalles")?.let { a -> (0 until a.length()).map { a.getString(it).replace('\n', ' ') } }.orEmpty()
    return mapOf(
        ClaseAnalisis.DANADO to (listOf(juntos("estado", "motivo", "parcial", "danos")) + detalles).joinToString("\n"),
        ClaseAnalisis.SONORIDAD to juntos("lufs", "rango_sonoridad_lu", "pico_real", "pico_muestra"),
        ClaseAnalisis.RECORTE to j.campo("muestras_recortadas"),
        ClaseAnalisis.RANGO to j.campo("rango_dinamico_db"),
        ClaseAnalisis.ENERGIA to j.campo("energia"),
        ClaseAnalisis.HUELLA to j.campo("huella"),
        ClaseAnalisis.BPM to juntos("bpm", "bpm_confianza", "bpm_etiqueta", "detector", "bpm_otro", "bpm_confianza_cuenta"),
        ClaseAnalisis.TONALIDAD to juntos("tonalidad", "tonalidad_confianza", "tonalidad_etiqueta", "detector"),
        ClaseAnalisis.CALIDAD to filaDeCalidad(j)
    )
}

// Todas las clases, sin datos: ese archivo ya no se vuelve a intentar mientras no cambie
fun filasSinAnalizar(): Map<ClaseAnalisis, String> =
    ClaseAnalisis.entries.associateWith { if (it == ClaseAnalisis.DANADO) "${EstadoArchivo.SIN_ANALIZAR};;;" else "" }

// ---------- De las filas a los datos ----------

fun leerRevision(texto: String): RevisionArchivo? {
    val lineas = texto.split('\n')
    val c = lineas[0].split(';')
    val estado = EstadoArchivo.entries.firstOrNull { it.name == c[0] } ?: return null
    return RevisionArchivo(
        estado, MotivoDano.entries.firstOrNull { it.name == c.getOrNull(1) }, c.getOrNull(2) == "true", c.getOrNull(3)?.toIntOrNull() ?: 0, lineas.drop(1)
    )
}

fun leerSonoridad(texto: String): SonoridadMedida {
    val c = texto.split(';').map { it.toDoubleOrNull() }
    return SonoridadMedida(c.getOrNull(0), c.getOrNull(1), c.getOrNull(2), c.getOrNull(3))
}

private fun <T> leerDeteccion(texto: String, valor: (String) -> T?): Deteccion<T> {
    val c = texto.split(';')
    fun de(i: Int) = c.getOrNull(i)?.takeIf { it.isNotEmpty() }
    return Deteccion(de(0)?.let(valor), de(1)?.toDoubleOrNull() ?: 0.0, de(2)?.let(valor), de(3), de(4)?.let(valor), de(5)?.toDoubleOrNull())
}

// Hasta la 0.34.6 se doblaba lo menor de 70, porque el detector de antes solía contar la mitad. Cuiclatl ya prefiere lo cercano a
// 125: si aun así dice 60, casi siempre es una canción lenta
fun leerBpm(texto: String): Deteccion<Double> = leerDeteccion(texto) { it.toDoubleOrNull() }

fun leerTonalidad(texto: String): Deteccion<Tonalidad> = leerDeteccion(texto) { Tonalidad.deTexto(it) }

// ---------- Tonalidad ----------

// `tonica`: 0 = Do … 11 = Si
data class Tonalidad(val tonica: Int, val menor: Boolean) {
    // «Am», «F#», «Bb»: igual que en Core (musical::Tonalidad)
    val nombre: String get() = if (menor) MENORES[tonica] + "m" else MAYORES[tonica]

    // Lugar en la rueda de quintas: 1 a 12. Mayor y menor con las mismas notas comparten número
    private val numero: Int get() = Math.floorMod((if (menor) tonica - 9 else tonica) * 7 + 7, 12) + 1

    // Rueda Camelot, la de los programas de DJ: «8A» = la menor, «8B» = do mayor
    val camelot: String get() = "$numero${if (menor) 'A' else 'B'}"

    // 1 = la misma; cerca de 1 = suenan bien juntas; 0 = chocan
    fun compatibleCon(o: Tonalidad): Double {
        val pasos = Math.floorMod(numero - o.numero, 12).let { minOf(it, 12 - it) }
        return when {
            this == o -> 1.0
            pasos == 0 -> 0.9                       // relativa: las mismas notas
            pasos == 1 && menor == o.menor -> 0.8   // a una quinta: cambia una nota
            pasos == 1 -> 0.4
            tonica == o.tonica -> 0.4               // la misma tónica, mayor y menor
            pasos == 2 && menor == o.menor -> 0.3
            else -> 0.0
        }
    }

    companion object {
        private val MAYORES = listOf("C", "Db", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B")
        private val MENORES = listOf("C", "C#", "D", "Eb", "E", "F", "F#", "G", "G#", "A", "Bb", "B")
        val TODAS: List<Tonalidad> = (0..23).map { Tonalidad(it % 12, it >= 12) }

        private val RUEDA = Regex("(\\d{1,2})\\s*([abdmABDM])")
        private val NOTA = Regex("([A-Ga-g])([#b♯♭]?)[\\s-]*(\\S*)")

        // «Am», «la menor» no: notas en cifrado («A minor», «G#m», «Bb»), Camelot («8A») u Open Key («1m»)
        fun deTexto(texto: String): Tonalidad? {
            val s = texto.trim()
            RUEDA.matchEntire(s)?.let { m ->
                val n = m.groupValues[1].toInt().takeIf { it in 1..12 } ?: return null
                val letra = m.groupValues[2].lowercase()
                val quintas = if (letra == "a" || letra == "b") n - 8 else n - 1
                val menor = letra == "a" || letra == "m"
                return Tonalidad(Math.floorMod(quintas * 7 + if (menor) 9 else 0, 12), menor)
            }
            val m = NOTA.matchEntire(s) ?: return null
            val base = mapOf('C' to 0, 'D' to 2, 'E' to 4, 'F' to 5, 'G' to 7, 'A' to 9, 'B' to 11).getValue(m.groupValues[1][0].uppercaseChar())
            val altera = when (m.groupValues[2]) { "#", "♯" -> 1; "b", "♭" -> -1; else -> 0 }
            val modo = m.groupValues[3]
            val menor = when {
                modo == "" || modo == "M" -> false
                modo == "m" -> true
                modo.lowercase() in setOf("maj", "major", "mayor") -> false
                modo.lowercase() in setOf("min", "minor", "menor") -> true
                else -> return null
            }
            return Tonalidad(Math.floorMod(base + altera, 12), menor)
        }
    }
}
