package com.project.nepantla

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import java.util.Locale

// ---------- La portada de una lista: cuatro juntas (Andrew, 28 dic 2026) ----------

// `album`: de él salen el color y la inicial cuando no hay portada
data class ParteDePortada(val id: Long, val album: String)

// De qué canciones salen: las cuatro primeras de álbumes distintos. Con menos de cuatro va una sola: repetirlas, o dejar un hueco,
// parecería un error
fun portadasDeLista(pistas: List<Cancion>): List<ParteDePortada> =
    pistas.asSequence().distinctBy { it.identidadAlbum }.take(4).map { ParteDePortada(it.id, it.album) }.toList().let { if (it.size == 4) it else it.take(1) }

@Composable
fun PortadaDeLista(nombre: String, partes: List<ParteDePortada>, tamano: Dp, esquinas: Dp, resolucionMax: Int = 1024) {
    if (partes.size < 4) Caratula(nombre, tamano = tamano, esquinas = esquinas, rellenar = true, id = partes.firstOrNull()?.id, resolucionMax = resolucionMax)
    else Column(Modifier.fillMaxSize().clip(RoundedCornerShape(esquinas))) {
        partes.take(4).chunked(2).forEach { par ->
            Row(Modifier.weight(1f)) {
                par.forEach { p ->
                    Box(Modifier.weight(1f)) { Caratula(p.album, tamano = tamano / 2, esquinas = CERO, rellenar = true, id = p.id, resolucionMax = minOf(resolucionMax, 512)) }
                }
            }
        }
    }
}

private val CERO = Dp(0f)

// Lo que una lista tiene distinto de lo general, en corto: «EQ Mis graves · mezclar 6 s». null: nada
fun resumenDeSonido(eq: String?, sonido: SonidoDeLista): String? = listOfNotNull(
    eq?.let { "EQ $it" },
    sonido.crossfadeS?.let { if (it == 0) "sin mezclar" else "mezclar $it s" },
    sonido.tempo?.let { t -> if (t.neutro) "velocidad normal" else textoResumenTempo(t) },
    sonido.modoRg?.let { if (it == ModoRg.APAGADO) "sin volumen parejo" else "volumen ${it.nombre.lowercase(Locale.ROOT)}" }
).takeIf { it.isNotEmpty() }?.joinToString(" · ")
