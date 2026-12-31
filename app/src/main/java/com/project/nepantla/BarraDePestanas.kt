package com.project.nepantla

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState

// ---------- La barra de pestañas, sola o en el muelle ----------
//
// El muelle (rediseño, 28 dic 2026) es una sola pieza de vidrio con lo que suena y, debajo, las cinco pestañas. Un tema que diga cómo
// quiere su mini reproductor o su barra los conserva separados, como antes. Cuáles pestañas salen, en AcomodoTema.kt.

fun usaMuelle(tema: TemaPropio?): Boolean = tema?.mini?.estilo == null && tema?.navegacion?.estilo == null

@Composable
fun Muelle(
    pestana: Pestana, onPestana: (Pestana) -> Unit, estadoDesenfoque: HazeState?, hayMini: Boolean, modifier: Modifier = Modifier, mini: @Composable () -> Unit
) {
    val forma = RoundedCornerShape(esquina(32))
    Column(
        modifier.navigationBarsPadding().padding(start = 8.dp, end = 8.dp, bottom = 8.dp).widthIn(max = 560.dp).fillMaxWidth()
            .shadow(12.dp, forma).clip(forma).vidrioEsmerilado(estadoDesenfoque)
    ) {
        AnimatedVisibility(hayMini, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) { mini() }
        // 80 dp mide la de Material; en el muelle, con el mini encima, sería demasiado
        Pestanas(pestana, onPestana, Modifier.height(68.dp), WindowInsets(0), enMuelle = true)
    }
}

@Composable
fun BarraDePestanas(pestana: Pestana, onPestana: (Pestana) -> Unit, estadoDesenfoque: HazeState?, modifier: Modifier = Modifier) {
    val delTema = TemasUsuario.elegido?.navegacion
    val flotante = delTema?.estilo == EstiloNavegacionTema.FLOTANTE
    val liso = (LocalFondoBase.current ?: MaterialTheme.colorScheme.background).copy(alpha = 1f)
    Pestanas(
        pestana, onPestana,
        modifier.then(
            if (flotante) Modifier.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 8.dp).widthIn(max = 560.dp).height(68.dp).clip(CircleShape)
            else Modifier
        ).then(if (delTema?.fondo == FondoBarraTema.LISO) Modifier.background(liso) else Modifier.vidrioEsmerilado(estadoDesenfoque)),
        if (flotante) WindowInsets(0) else WindowInsets.navigationBars, enMuelle = false
    )
}

@Composable
private fun Pestanas(pestana: Pestana, onPestana: (Pestana) -> Unit, modifier: Modifier, bordes: WindowInsets, enMuelle: Boolean) {
    val tema = TemasUsuario.elegido
    val delTema = tema?.navegacion ?: NavegacionTema()
    val conEtiquetas = delTema.etiquetas != false
    val c = MaterialTheme.colorScheme
    val conFondo = delTema.indicador != false
    NavigationBar(containerColor = Color.Transparent, tonalElevation = 0.dp, windowInsets = bordes, modifier = modifier) {
        pestanasDeTema(tema).forEach { pieza ->
            val p = pieza.pestana
            val nombre = nombreDePestana(tema, pieza)
            val seleccionado = pestana == p
            val escalaTexto by animateFloatAsState(
                if (seleccionado) 1.08f else 1.0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow), label = "escalaTexto"
            )
            // En el muelle el ícono elegido va sobre el color de la portada; suelta, sobre un tono neutro
            val lleno = enMuelle && conFondo
            val colorTexto by animateColorAsState(
                when { !seleccionado -> c.onSurfaceVariant; lleno -> c.onSurface; else -> tintaDelTema(delTema.color) }, tween(220), label = "colorTexto"
            )
            val colorIcono by animateColorAsState(
                when { !seleccionado -> c.onSurfaceVariant; lleno -> c.onPrimary; else -> tintaDelTema(delTema.color) }, tween(220), label = "colorIcono"
            )
            NavigationBarItem(
                selected = seleccionado,
                onClick = {
                    when {
                        // Buscar no tiene pantalla propia: abre la búsqueda de Biblioteca
                        p == null -> { EstadoUI.buscarPedido = true; onPestana(Pestana.BIBLIOTECA) }
                        seleccionado -> EstadoUI.reseleccion++
                        else -> onPestana(p)
                    }
                },
                colors = NavigationBarItemDefaults.colors(
                    indicatorColor = when { !conFondo -> Color.Transparent; enMuelle -> c.primary; else -> c.onSurface.copy(alpha = 0.12f) }
                ),
                // Sin su nombre a la vista, TalkBack lo sigue diciendo
                modifier = if (conEtiquetas) Modifier else Modifier.semantics { contentDescription = nombre },
                icon = {
                    when (p) {
                        Pestana.INICIO -> IconoInicioAnimado(seleccionado, colorIcono, colorPuerta = if (lleno) c.primary else c.secondaryContainer)
                        Pestana.BIBLIOTECA -> IconoBibliotecaAnimado(seleccionado, colorIcono)
                        Pestana.RADIO -> IconoRadioAnimado(seleccionado, colorIcono)
                        Pestana.SONIDO -> IconoSonidoAnimado(seleccionado, colorIcono)
                        Pestana.AJUSTES -> IconoAjustesAnimado(seleccionado, colorIcono)
                        null -> Icon(painterResource(R.drawable.ic_search), null, Modifier.size(26.dp), tint = colorIcono)
                    }
                },
                label = if (!conEtiquetas) null else {
                    {
                        Text(
                            nombre, color = colorTexto, fontWeight = if (seleccionado) FontWeight.Bold else FontWeight.Medium, maxLines = 1, softWrap = false,
                            modifier = Modifier.graphicsLayer(scaleX = escalaTexto, scaleY = escalaTexto)
                        )
                    }
                }
            )
        }
    }
}

// El de una pestaña fuera de la barra: quieto, para una fila de Ajustes
@DrawableRes
internal fun iconoDePestana(p: Pestana): Int = when (p) {
    Pestana.INICIO -> R.drawable.ic_sparkle
    Pestana.BIBLIOTECA -> R.drawable.ic_album
    Pestana.SONIDO -> R.drawable.ic_equalizer
    Pestana.RADIO -> R.drawable.ic_cast
    Pestana.AJUSTES -> R.drawable.ic_tune
}
