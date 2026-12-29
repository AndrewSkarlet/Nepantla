package com.project.nepantla

import org.json.JSONObject

// ---------- El sonido propio de una lista (interfaz 0.14.0) ----------
//
// Velocidad y tono, cambio de canción y volumen parejo de una lista «Avanzada». Rigen mientras suena una canción que vino de ella
// (MediaItem.playlistOrigen), y al salir vuelve el general, que no se toca. El ecualizador va aparte (PrecedenciaEq.kt).
// Lógica pura: la prueban las pruebas unitarias.

// null = esa parte usa el general
data class SonidoDeLista(val tempo: AjusteTempo? = null, val crossfadeS: Int? = null, val modoRg: ModoRg? = null) {
    companion object { val GENERAL = SonidoDeLista() }
}

// Simple: ninguno, suena con los ajustes generales
fun sonidoAlGuardar(avanzada: Boolean, elegido: SonidoDeLista): SonidoDeLista = if (avanzada) elegido else SonidoDeLista.GENERAL

// Con velocidad 1 y tono 0 da igual si se mantiene el tono: suenan lo mismo
fun mismoTempo(a: AjusteTempo, b: AjusteTempo): Boolean = a == b || a.neutro && b.neutro

private fun leerTempo(j: JSONObject): AjusteTempo =
    AjusteTempo(j.optDouble("velocidad", 1.0).toFloat(), j.optDouble("semitonos", 0.0).toFloat(), j.optBoolean("mantener_tono", true)).acotado()

private fun escribirTempo(t: AjusteTempo): JSONObject =
    JSONObject().put("velocidad", t.velocidad.toDouble()).put("semitonos", t.semitonos.toDouble()).put("mantener_tono", t.mantenerTono)

// ----- La velocidad y el tono propios de una canción («Recordar para esta canción»): id → los suyos -----

fun leerTempos(texto: String?): Map<Long, AjusteTempo> = runCatching {
    val j = JSONObject(texto ?: return emptyMap())
    j.keys().asSequence().mapNotNull { k -> k.toLongOrNull()?.let { id -> j.optJSONObject(k)?.let { id to leerTempo(it) } } }.toMap()
}.getOrDefault(emptyMap())

fun escribirTempos(tempos: Map<Long, AjusteTempo>): String = JSONObject().apply { for ((id, t) in tempos) put("$id", escribirTempo(t)) }.toString()

fun leerSonidos(texto: String?): Map<String, SonidoDeLista> = runCatching {
    val j = JSONObject(texto ?: return emptyMap())
    val m = LinkedHashMap<String, SonidoDeLista>()
    for (nombre in j.keys()) {
        val s = j.optJSONObject(nombre) ?: continue
        val sonido = SonidoDeLista(
            tempo = s.optJSONObject("tempo")?.let(::leerTempo),
            crossfadeS = (s.opt("mezcla_s") as? Number)?.toInt()?.coerceIn(0, CROSSFADE_MAXIMO_S),
            // Uno que no se conozca es «el general», no «Automático» (lo que da ModoRg.desdeClave)
            modoRg = (s.opt("volumen_parejo") as? String)?.let { c -> ModoRg.entries.firstOrNull { it.clave == c } }
        )
        if (sonido != SonidoDeLista.GENERAL) m[nombre] = sonido
    }
    m
}.getOrDefault(emptyMap())

fun escribirSonidos(sonidos: Map<String, SonidoDeLista>): String = JSONObject().apply {
    for ((nombre, s) in sonidos) put(nombre, JSONObject().apply {
        s.tempo?.let { put("tempo", escribirTempo(it)) }
        s.crossfadeS?.let { put("mezcla_s", it) }
        s.modoRg?.let { put("volumen_parejo", it.clave) }
    })
}.toString()

// ----- Lo que dice cada fila de Editar lista -----

fun textoTempoDeLista(t: AjusteTempo?): String = if (t == null) USAR_EL_GENERAL else textoResumenTempo(t) ?: "Normal"

fun textoMezclaDeLista(segundos: Int?): String = when (segundos) {
    null -> USAR_EL_GENERAL
    0 -> "Sin pausas"
    else -> "Mezclar · $segundos s"
}

fun textoVolumenDeLista(modo: ModoRg?): String = modo?.nombre ?: USAR_EL_GENERAL
