package com.project.nepantla

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// ---------- La fila de la canción que suena ----------
//
// Lo comparten el álbum, Canciones, la búsqueda, el artista y los audiolibros: al escoger una canción, la animación es la misma en
// todos (Andrew, 27 dic 2026). La fila se vuelve píldora sin moverse ni encogerse, y su botón se convierte en las barritas.

// Las esquinas del grupo de filas pegadas; la que suena, redonda del todo (50 dp basta: Compose limita el radio a la mitad del alto)
@Composable
internal fun formaDeFila(suena: Boolean, posicion: Int, total: Int, grande: Dp = esquina(28)): RoundedCornerShape {
    val chica = esquina(6)
    val resorte = spring<Dp>(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow)
    val arriba by animateDpAsState(if (suena) 50.dp else if (posicion == 0) grande else chica, resorte, label = "esquinasArriba")
    val abajo by animateDpAsState(if (suena) 50.dp else if (posicion == total - 1) grande else chica, resorte, label = "esquinasAbajo")
    // El resorte rebota y puede pasar por valores negativos un instante
    return arriba.coerceAtLeast(0.dp).let { a -> abajo.coerceAtLeast(0.dp).let { b -> RoundedCornerShape(topStart = a, topEnd = a, bottomStart = b, bottomEnd = b) } }
}

// La que suena, apenas teñida del acento
@Composable
internal fun fondoDeFila(suena: Boolean, seleccionada: Boolean, normal: Color): Color = when {
    seleccionada -> MaterialTheme.colorScheme.secondaryContainer
    suena -> lerp(normal, MaterialTheme.colorScheme.primary, 0.14f)
    else -> normal
}

// El botón de la derecha. En la que suena pierde su fondo y quedan solo las barritas (no compiten con el de Pausa); tocarlo pausa o
// reanuda
@Composable
internal fun BotonDePista(suena: Boolean, reproduciendo: Boolean, onReproducir: () -> Unit, onAlternar: () -> Unit, modifier: Modifier = Modifier) {
    val colores = MaterialTheme.colorScheme
    val fondo by animateColorAsState(if (suena) Color.Transparent else colores.secondaryContainer, tween(380), label = "colorBotonPista")
    val tinta by animateColorAsState(if (suena) colores.primary else colores.onSecondaryContainer, tween(380), label = "colorIconoPista")
    FilledTonalIconButton(
        onClick = { if (suena) onAlternar() else onReproducir() },
        shape = CircleShape,
        colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = fondo, contentColor = tinta),
        modifier = modifier.size(52.dp)
    ) {
        AnimatedContent(
            targetState = suena,
            // Lo que sale se encoge y desvanece; lo que entra crece un poco después, sin rebote brusco
            transitionSpec = {
                (fadeIn(tween(260, delayMillis = 90)) + scaleIn(tween(320, delayMillis = 90), initialScale = 0.55f)) togetherWith
                    (fadeOut(tween(160)) + scaleOut(tween(200), targetScale = 0.55f)) using SizeTransform(clip = false)
            },
            label = "iconoPista"
        ) { sonando ->
            if (sonando) BarrasEcualizador(animando = reproduciendo, color = tinta, modifier = Modifier.size(24.dp))
            else Icon(painterResource(R.drawable.ic_play), contentDescription = "Reproducir", modifier = Modifier.size(22.dp))
        }
    }
}
