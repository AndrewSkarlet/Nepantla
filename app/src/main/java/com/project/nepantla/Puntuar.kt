package com.project.nepantla

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

// ---------- Puntuar las canciones (Andrew, 28 dic 2026) ----------
//
// Tres formas, y una sola verdad: la favorita. «Me gusta» es favorita, y también 5 estrellas; así la lista Favoritas, la mezcla y
// los filtros sirven igual con las tres. Lo puntuado de una forma se conserva al cambiar a otra (Colecciones.kt).

enum class FormaDePuntuar(val titulo: String) {
    ME_GUSTA("Me gusta o no"), ESTRELLAS("Estrellas"), FAVORITAS("Solo favoritas");

    companion object { fun desdeClave(clave: String?) = entries.firstOrNull { it.name == clave } ?: FAVORITAS }
}

const val ESTRELLAS_MAXIMO = 5
// Solo las de 5 son favoritas; las de 4 van en su lista, «Preferentes» (Andrew, 28 dic 2026)
const val ESTRELLAS_DE_FAVORITA = 5
const val ESTRELLAS_DE_PREFERENTE = 4

// Pequeño, como lo pidió Andrew: el dibujo mide 20 dp, y se toca en 36
@Composable
private fun BotonDePuntuar(@DrawableRes icono: Int, descripcion: String, puesto: Boolean, volteado: Boolean = false, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val tinta by animateColorAsState(if (puesto) c.primary else c.onSurfaceVariant.copy(alpha = 0.6f), label = "tintaPuntuar")
    val escala by animateFloatAsState(if (puesto) 1.08f else 1f, spring(dampingRatio = 0.4f, stiffness = Spring.StiffnessMedium), label = "escalaPuntuar")
    Box(
        Modifier.size(width = 32.dp, height = 36.dp)
            .toggleable(puesto, remember { MutableInteractionSource() }, indication = null, role = Role.Checkbox) { onClick() }
            .semantics { contentDescription = descripcion },
        contentAlignment = Alignment.Center
    ) {
        Icon(painterResource(icono), null, Modifier.size(20.dp).graphicsLayer { scaleX = escala; scaleY = if (volteado) -escala else escala }, tint = tinta)
    }
}

@Composable
fun EstrellasDeCancion(puestas: Int, onCambio: (Int) -> Unit, modifier: Modifier = Modifier) = Row(modifier) {
    for (n in 1..ESTRELLAS_MAXIMO) BotonDePuntuar(
        if (n <= puestas) R.drawable.ic_estrella else R.drawable.ic_estrella_borde, if (n == 1) "1 estrella" else "$n estrellas", n <= puestas
    ) { onCambio(if (n == puestas) 0 else n) } // La misma otra vez la quita
}

@Composable
fun GustaDeCancion(gusta: Boolean?, onCambio: (Boolean?) -> Unit, modifier: Modifier = Modifier) = Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    BotonDePuntuar(R.drawable.ic_me_gusta, "Me gusta", gusta == true) { onCambio(if (gusta == true) null else true) }
    BotonDePuntuar(R.drawable.ic_me_gusta, "No me gusta", gusta == false, volteado = true) { onCambio(if (gusta == false) null else false) }
}

// Lo que toque según la forma elegida. Con «Solo favoritas», nada: cada pantalla ya tiene su corazón
@Composable
fun PuntuacionDeCancion(id: Long, colecciones: Colecciones, modifier: Modifier = Modifier) = when (colecciones.formaDePuntuar) {
    FormaDePuntuar.ESTRELLAS -> EstrellasDeCancion(colecciones.estrellasDe(id), { colecciones.fijarEstrellas(id, it) }, modifier)
    FormaDePuntuar.ME_GUSTA -> GustaDeCancion(colecciones.gusta(id), { colecciones.fijarGusta(id, it) }, modifier)
    FormaDePuntuar.FAVORITAS -> Unit
}

// ---------- Ajustes › Biblioteca › Puntuar canciones ----------

@Composable
internal fun AjustesPuntuar(colecciones: Colecciones) {
    val forma = colecciones.formaDePuntuar
    // De prueba: no puntúa ninguna canción
    var estrellas by remember { mutableIntStateOf(4) }
    var gusta by remember { mutableIntStateOf(1) }
    TarjetaFuncion("Pruébalo aquí", "Así sale en el reproductor, encima del título. Esto no puntúa ninguna canción.") {
        Box(Modifier.height(36.dp), contentAlignment = Alignment.CenterStart) {
            when (forma) {
                FormaDePuntuar.ESTRELLAS -> EstrellasDeCancion(estrellas, { estrellas = it })
                FormaDePuntuar.ME_GUSTA -> GustaDeCancion(when (gusta) { 1 -> true; -1 -> false; else -> null }, { gusta = when (it) { true -> 1; false -> -1; null -> 0 } })
                FormaDePuntuar.FAVORITAS -> Icon(painterResource(R.drawable.ic_favorite), "Favorita", Modifier.padding(start = 6.dp).size(22.dp), tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
    TarjetaFuncion("Cómo puntuar", "Al cambiar de forma no pierdes lo que ya puntuaste.") {
        val arriba = listOf(FormaDePuntuar.ME_GUSTA, FormaDePuntuar.ESTRELLAS)
        // Las opciones arriba y la de fábrica en grande abajo, como los demás grupos
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GrupoOpciones(arriba.map { Opcion(it.titulo) }, arriba.indexOf(forma)) { colecciones.cambiarFormaDePuntuar(arriba[it]) }
            GrupoOpciones(listOf(Opcion(FormaDePuntuar.FAVORITAS.titulo)), if (forma == FormaDePuntuar.FAVORITAS) 0 else -1) { colecciones.cambiarFormaDePuntuar(FormaDePuntuar.FAVORITAS) }
        }
    }
    val (toques, lista, mezcla) = when (forma) {
        FormaDePuntuar.ME_GUSTA -> Triple("Le pone «Me gusta», o se lo quita", "Las que te gustan", "Deja fuera las que no te gustan")
        FormaDePuntuar.ESTRELLAS -> Triple("Le pone 5 estrellas, o se las quita", "Las de 5 estrellas", "Prefiere las de 4 y 5 estrellas")
        FormaDePuntuar.FAVORITAS -> Triple("La marca como favorita, o la quita", "Las que tú marcas", "Toma en cuenta tus favoritas")
    }
    SeccionDeFilas("Qué cambia") {
        fila("toques") { FilaAjuste("Dos toques en la portada", toques, icono = R.drawable.ic_image) }
        fila("lista") { FilaAjuste("Tu lista Favoritas", lista, icono = R.drawable.ic_favorite) }
        if (forma == FormaDePuntuar.ESTRELLAS) fila("preferentes") { FilaAjuste("Tu lista Preferentes", "Las de 4 estrellas", icono = R.drawable.ic_estrella) }
        fila("mezcla") { FilaAjuste("Tu mezcla de hoy", mezcla, icono = R.drawable.ic_shuffle) }
    }
}

// La tarjeta del menú de una canción, en lugar de «Agregar a favoritos»
@Composable
internal fun TarjetaDePuntuacion(id: Long, colecciones: Colecciones) = GrupoDeFilas(lados = 0.dp) {
    fila("puntuacion") {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Tu puntuación", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            PuntuacionDeCancion(id, colecciones)
        }
    }
}

// En las filas de canciones: «4 ★» en chico
@Composable
internal fun EstrellasEnFila(cuantas: Int, modifier: Modifier = Modifier) = Row(
    modifier.semantics(mergeDescendants = true) { contentDescription = if (cuantas == 1) "1 estrella" else "$cuantas estrellas" }, verticalAlignment = Alignment.CenterVertically
) {
    Text("$cuantas", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
    Icon(painterResource(R.drawable.ic_estrella), null, Modifier.padding(start = 2.dp).size(14.dp), tint = MaterialTheme.colorScheme.primary)
}
