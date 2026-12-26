package com.project.nepantla

import android.content.Context
import android.content.SharedPreferences

// ---------- BPM, tonalidad y energía de una canción (0.28.0) ----------
//
// Manda lo que pusiste a mano; si no, lo que dice la etiqueta del archivo; si no, lo que detectó Core.

enum class OrigenDato { MANO, ETIQUETA, DETECTADO }

// `confianza`: 0 a 1. La de lo detectado la da la librería; sirve para comparar, no es una probabilidad
data class Dato<T>(val valor: T, val confianza: Double, val origen: OrigenDato)

data class PerfilMusical(val bpm: Dato<Double>? = null, val tonalidad: Dato<Tonalidad>? = null, val energia: Double? = null)

data class CorreccionMusical(val bpm: Double? = null, val tonalidad: Tonalidad? = null) {
    val vacia: Boolean get() = bpm == null && tonalidad == null
}

// Una etiqueta la pudo escribir otro programa que también adivina
private const val CONFIANZA_ETIQUETA = 0.9

private fun <T> elegir(mano: T?, d: Deteccion<T>?): Dato<T>? =
    mano?.let { Dato(it, 1.0, OrigenDato.MANO) }
        ?: d?.etiqueta?.let { Dato(it, CONFIANZA_ETIQUETA, OrigenDato.ETIQUETA) }
        ?: d?.valor?.let { Dato(it, d.confianza, OrigenDato.DETECTADO) }

fun perfilMusical(c: CorreccionMusical?, bpm: String?, tonalidad: String?, energia: String?): PerfilMusical =
    PerfilMusical(elegir(c?.bpm, bpm?.let(::leerBpm)), elegir(c?.tonalidad, tonalidad?.let(::leerTonalidad)), energia?.toDoubleOrNull())

val BPM_VALIDOS = 20.0..400.0

// «128», «127,98». null = no es un BPM
fun leerBpmEscrito(texto: String): Double? = texto.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in BPM_VALIDOS }

// El BPM escrito, o el que vale hoy si el campo está vacío, al doble o a la mitad: es como más se equivoca el detector. null = no hay, o
// se sale de lo válido
fun bpmPorVeces(escrito: String, actual: Double?, veces: Double): Double? =
    (if (escrito.isBlank()) actual else leerBpmEscrito(escrito))?.let { it * veces }?.takeIf { it in BPM_VALIDOS }

fun textoBpm(v: Double): String = String.format(java.util.Locale.US, "%.1f", v).removeSuffix(".0")

// ---------- Lo corregido a mano ----------
//
// Es tuyo y no se puede volver a calcular: va aparte de la base de la biblioteca, entra en la copia de seguridad, y
// ni reconstruir ni un archivo que cambia lo borran. Por id, como los favoritos y las playlists.
object CorreccionesMusicales {
    private const val PREFS = "nepantla_correcciones_musica"

    private fun prefs(c: Context): SharedPreferences = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // null = quitar la corrección: vuelve a valer la etiqueta o lo detectado
    fun fijarBpm(c: Context, id: Long, bpm: Double?) = fijar(c, id, de(c, id).copy(bpm = bpm?.takeIf { it in BPM_VALIDOS }))
    fun fijarTonalidad(c: Context, id: Long, t: Tonalidad?) = fijar(c, id, de(c, id).copy(tonalidad = t))

    fun de(c: Context, id: Long): CorreccionMusical = leer(prefs(c).getString(id.toString(), null))

    fun todas(c: Context): Map<Long, CorreccionMusical> =
        prefs(c).all.mapNotNull { (k, v) -> k.toLongOrNull()?.let { it to leer(v as? String) } }.filter { !it.second.vacia }.toMap()

    // El archivo es el mismo y Android le dio otro id
    fun mudar(c: Context, ids: Map<Long, Long>) {
        val antes = todas(c).filterKeys { it in ids }
        if (antes.isEmpty()) return
        val e = prefs(c).edit()
        antes.keys.forEach { e.remove(it.toString()) }
        antes.forEach { (id, x) -> e.putString(ids.getValue(id).toString(), escribir(x)) }
        e.commit()
    }

    private fun fijar(c: Context, id: Long, x: CorreccionMusical) {
        val e = prefs(c).edit()
        if (x.vacia) e.remove(id.toString()) else e.putString(id.toString(), escribir(x))
        e.apply()
    }

    fun escribir(x: CorreccionMusical): String = "${x.bpm ?: ""};${x.tonalidad?.nombre ?: ""}"

    fun leer(texto: String?): CorreccionMusical {
        val p = texto.orEmpty().split(';')
        return CorreccionMusical(p[0].toDoubleOrNull()?.takeIf { it in BPM_VALIDOS }, p.getOrNull(1)?.let(Tonalidad::deTexto))
    }
}

// De toda la biblioteca, lo que manda de cada canción. En un hilo de fondo
fun perfilesMusicales(c: Context): Map<Long, PerfilMusical> {
    val t = BibliotecaCompartida.fuente(c).tablas
    val (bpm, tono, energia) = listOf(ClaseAnalisis.BPM, ClaseAnalisis.TONALIDAD, ClaseAnalisis.ENERGIA).map { t.analisis(it) }
    val mano = CorreccionesMusicales.todas(c)
    return (bpm.keys + tono.keys + energia.keys + mano.keys).associateWith { perfilMusical(mano[it], bpm[it], tono[it], energia[it]) }
}

fun perfilMusicalDe(c: Context, id: Long): PerfilMusical {
    val a = BibliotecaCompartida.fuente(c).tablas.analisisDe(id)
    return perfilMusical(CorreccionesMusicales.de(c, id), a[ClaseAnalisis.BPM], a[ClaseAnalisis.TONALIDAD], a[ClaseAnalisis.ENERGIA])
}
