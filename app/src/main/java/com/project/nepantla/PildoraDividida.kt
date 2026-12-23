package com.project.nepantla

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalContentColor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Una de las dos mitades
class MitadPildora(
    @param:DrawableRes val icono: Int,
    val descripcion: String,
    val activo: Boolean = false,
    // Mantenerla presionada (null: nada)
    val onMantener: (() -> Unit)? = null,
    val onClick: () -> Unit
)

// Píldora partida a la mitad (como Mezclar | Repetir en el reproductor): por fuera es redonda
// y por donde se tocan las mitades, casi recta.
@Composable
fun PildoraDividida(
    izquierda: MitadPildora,
    derecha: MitadPildora,
    modifier: Modifier = Modifier,
    anchoMitad: Dp = 46.dp,
    alto: Dp = 46.dp,
    tamanoIcono: Dp = 22.dp,
    // Flotante: cada mitad lleva sombra para despegarse del contenido que pasa detrás
    flotante: Boolean = false,
    fondo: Color = MaterialTheme.colorScheme.secondaryContainer,
    tinta: Color = MaterialTheme.colorScheme.onSecondaryContainer
) {
    val exterior = if (alto < 52.dp) alto / 2 else 26.dp
    val interior = 8.dp
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), modifier = modifier) {
        listOf(izquierda, derecha).forEachIndexed { i, mitad ->
            val forma = if (i == 0) {
                RoundedCornerShape(topStart = exterior, bottomStart = exterior, topEnd = interior, bottomEnd = interior)
            } else {
                RoundedCornerShape(topStart = interior, bottomStart = interior, topEnd = exterior, bottomEnd = exterior)
            }
            val colorFondo by animateColorAsState(
                if (mitad.activo) MaterialTheme.colorScheme.primary else fondo, label = "fondoMitad"
            )
            val colorTinta by animateColorAsState(
                if (mitad.activo) MaterialTheme.colorScheme.onPrimary else tinta, label = "tintaMitad"
            )
            val icono: @Composable () -> Unit = {
                // El ícono cambia con un pequeño giro de escala al alternar
                AnimatedContent(
                    targetState = mitad.icono,
                    transitionSpec = { (scaleIn() + fadeIn()) togetherWith (scaleOut() + fadeOut()) },
                    label = "iconoMitad"
                ) { id ->
                    Icon(painterResource(id), contentDescription = mitad.descripcion, modifier = Modifier.size(tamanoIcono))
                }
            }
            val medidas = Modifier.then(if (flotante) Modifier.shadow(6.dp, forma) else Modifier).size(width = anchoMitad, height = alto)
            if (mitad.onMantener == null) FilledTonalIconButton(
                onClick = mitad.onClick,
                shape = forma,
                colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = colorFondo, contentColor = colorTinta),
                modifier = medidas,
                content = icono
            ) else Box(
                // El botón de Material no atiende la pulsación larga
                contentAlignment = Alignment.Center,
                modifier = medidas.clip(forma).background(colorFondo).combinedClickable(
                    role = Role.Button, onLongClickLabel = "Elegir", onLongClick = mitad.onMantener, onClick = mitad.onClick
                )
            ) { CompositionLocalProvider(LocalContentColor provides colorTinta) { icono() } }
        }
    }
}
