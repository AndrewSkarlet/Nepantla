package com.project.nepantla

import android.content.Context
import java.io.File
import java.util.Locale
import kotlin.math.abs

// ---------- Informe de BPM y tonalidad de unas cuantas canciones (0.28.0) ----------
//
// Para comparar lo que detecta Core con lo que dicen las etiquetas y con lo que tú oyes: el CSV lleva dos columnas
// vacías, «BPM real» y «Tonalidad real». Lo que ya corregiste a mano sale ahí puesto.

const val CANCIONES_DEL_INFORME = 30

class FilaInforme(
    val cancion: Cancion, val formato: String?, val bpm: Deteccion<Double>?, val tonalidad: Deteccion<Tonalidad>?,
    val energia: Double?, val lufs: Double?, val rango: Double?, val real: CorreccionMusical, val estado: RevisionArchivo?
)

// Dos de cada tres, las que más escuchas (sabes cómo suenan), con dos por artista como mucho; el resto, repartidas
// por toda la biblioteca. Las mismas mientras no cambie lo que escuchas
fun elegirParaInforme(canciones: List<Cancion>, veces: Map<Long, Int>, cuantas: Int = CANCIONES_DEL_INFORME): List<Cancion> {
    val porArtista = HashMap<String, Int>()
    val conocidas = canciones.filter { (veces[it.id] ?: 0) > 0 }.sortedWith(compareByDescending<Cancion> { veces[it.id] }.thenBy { it.id })
        .filter { porArtista.merge(it.artista.lowercase(Locale.ROOT), 1, Int::plus)!! <= 2 }.take(cuantas * 2 / 3)
    val puestas = conocidas.mapTo(HashSet()) { it.id }
    val resto = canciones.filter { it.id !in puestas }.sortedWith(compareBy({ it.artista.lowercase(Locale.ROOT) }, { it.id }))
    val faltan = minOf(cuantas - conocidas.size, resto.size)
    return conocidas + (0 until faltan).map { resto[(it.toLong() * resto.size / faltan).toInt()] }
}

enum class Coincide(val texto: String) {
    SI("sí"), OCTAVA("doble o mitad"), CERCA("cerca"), NO("no")
}

// Como en las pruebas de detectores: ±4 % es acertar
fun comparaBpm(detectado: Double, real: Double): Coincide {
    fun igual(a: Double) = abs(a / real - 1) <= 0.04
    return when { igual(detectado) -> Coincide.SI; igual(detectado * 2) || igual(detectado / 2) -> Coincide.OCTAVA; else -> Coincide.NO }
}

// Cerca: la relativa o una quinta, los errores más comunes
fun comparaTonalidad(detectada: Tonalidad, real: Tonalidad): Coincide =
    when { detectada == real -> Coincide.SI; detectada.compatibleCon(real) >= 0.8 -> Coincide.CERCA; else -> Coincide.NO }

private fun num(v: Double?, decimales: Int = 1) = v?.let { String.format(Locale.US, "%.${decimales}f", it) } ?: ""
private fun porCiento(v: Double?) = v?.let { "${Math.round(it * 100)}%" } ?: ""

private val COLUMNAS = listOf(
    "N", "Título", "Artista", "Duración", "Formato", "BPM Nepantla", "Confianza BPM", "BPM etiqueta", "¿Coincide BPM?", "Tonalidad Nepantla", "Camelot",
    "Confianza tonalidad", "Tonalidad etiqueta", "¿Coincide tonalidad?", "Energía", "LUFS", "Rango dinámico", "BPM real", "Tonalidad real", "Nota"
)

fun informeCsv(filas: List<FilaInforme>): String {
    fun celda(s: String) = if (s.any { it == ',' || it == '"' || it == '\n' }) "\"${s.replace("\"", "\"\"")}\"" else s
    return (listOf(COLUMNAS) + filas.mapIndexed { i, f ->
        val (b, t) = f.bpm to f.tonalidad
        listOf(
            "${i + 1}", f.cancion.titulo, f.cancion.artista, "%d:%02d".format(f.cancion.duracionMs / 60_000, f.cancion.duracionMs / 1000 % 60), f.formato ?: "",
            num(b?.valor), porCiento(b?.valor?.let { _ -> b.confianza }), num(b?.etiqueta), b?.valor?.let { v -> b.etiqueta?.let { comparaBpm(v, it).texto } } ?: "",
            t?.valor?.nombre ?: "", t?.valor?.camelot ?: "", porCiento(t?.valor?.let { _ -> t.confianza }), t?.etiqueta?.nombre ?: "",
            t?.valor?.let { v -> t.etiqueta?.let { comparaTonalidad(v, it).texto } } ?: "",
            num(f.energia, 2), num(f.lufs), num(f.rango), num(f.real.bpm), f.real.tonalidad?.nombre ?: "",
            f.estado?.takeIf { it.estado != EstadoArchivo.BIEN }?.let { e -> e.motivo?.texto ?: "Formato no compatible" } ?: if (f.estado == null) "Sin analizar" else ""
        )
    }).joinToString("\n", postfix = "\n") { it.joinToString(",", transform = ::celda) }
}

// Cuánto acierta, contra lo corregido a mano y, si no hay, contra la etiqueta
fun resumenDelInforme(filas: List<FilaInforme>): String {
    val bpm = filas.mapNotNull { f -> f.bpm?.valor?.let { v -> (f.real.bpm ?: f.bpm.etiqueta)?.let { comparaBpm(v, it) } } }
    val tono = filas.mapNotNull { f -> f.tonalidad?.valor?.let { v -> (f.real.tonalidad ?: f.tonalidad.etiqueta)?.let { comparaTonalidad(v, it) } } }
    fun linea(que: String, l: List<Coincide>, casi: Coincide) =
        if (l.isEmpty()) "$que: ninguna trae con qué comparar"
        else "$que: ${l.count { it == Coincide.SI }} de ${l.size} bien, ${l.count { it == casi }} ${casi.texto}, ${l.count { it == Coincide.NO }} mal"
    return listOf(
        "${filas.size} canciones · ${filas.firstNotNullOfOrNull { it.bpm?.detector } ?: "sin analizar"} · Core ${MotorNepantla.version() ?: "?"}",
        linea("BPM (±4 %)", bpm, Coincide.OCTAVA), linea("Tonalidad", tono, Coincide.CERCA)
    ).joinToString("\n")
}

// Arma los dos archivos (para compartir). En un hilo de fondo
fun escribirInformeMusical(c: Context, ids: List<Long>): List<File> {
    val t = BibliotecaCompartida.fuente(c).tablas
    val porId = BibliotecaCompartida.de(c).estado.value.datos.porId
    val etiquetas = t.etiquetas()
    val filas = ids.mapNotNull { id ->
        val cancion = porId[id] ?: return@mapNotNull null
        val a = t.analisisDe(id)
        FilaInforme(
            cancion, etiquetas[id]?.formato, a[ClaseAnalisis.BPM]?.let(::leerBpm), a[ClaseAnalisis.TONALIDAD]?.let(::leerTonalidad),
            a[ClaseAnalisis.ENERGIA]?.toDoubleOrNull(), a[ClaseAnalisis.SONORIDAD]?.let { leerSonoridad(it).lufs }, a[ClaseAnalisis.RANGO]?.toDoubleOrNull(),
            CorreccionesMusicales.de(c, id), a[ClaseAnalisis.DANADO]?.let(::leerRevision)
        )
    }
    return listOf(
        // La marca del principio es para que Excel lea los acentos
        ContextoInforme.copiaTemporal(c, "bpm-y-tonalidad.csv", "\uFEFF" + informeCsv(filas)),
        ContextoInforme.copiaTemporal(c, "bpm-y-tonalidad-resumen.txt", resumenDelInforme(filas) + "\n")
    )
}
