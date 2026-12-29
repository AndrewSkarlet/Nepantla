package com.project.nepantla

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Parte de la pantalla que una solapa puede ocupar como máximo
private const val ALTO_MAXIMO_SOLAPA = 0.85f

// Alto del asa que Material dibuja arriba de la hoja (22 dp + 4 dp + 22 dp)
private val AltoAsa = 48.dp

// Toda solapa (hoja inferior) de la app pasa por aquí: nunca supera el 85 % del alto de la
// pantalla; lo que no quepa se desplaza por dentro.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Solapa(
    onCerrar: () -> Unit,
    // true: se abre de una vez a su alto, sin la posición intermedia
    completa: Boolean = false,
    // false: el contenido trae su propia lista desplazable (debe usar weight para caber)
    desplazable: Boolean = true,
    // El título: se queda quieto mientras lo demás se desplaza
    arriba: (@Composable ColumnScope.() -> Unit)? = null,
    contenido: @Composable ColumnScope.() -> Unit
) {
    val altoVentana = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val barraGestos = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val maximo = (altoVentana * ALTO_MAXIMO_SOLAPA - AltoAsa - barraGestos).coerceAtLeast(0.dp)

    ModalBottomSheet(
        onDismissRequest = onCerrar,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = completa)
    ) {
        BarrasDeHoja()
        Column(Modifier.fillMaxWidth().heightIn(max = maximo)) {
            arriba?.invoke(this)
            val scroll = rememberScrollState()
            Column(
                Modifier.weight(1f, fill = false).fillMaxWidth().then(if (desplazable) Modifier.fundirBajoElTitulo { scroll.value }.verticalScroll(scroll) else Modifier),
                content = contenido
            )
        }
    }
}

// La hoja de siempre: Solapa con 16 dp a los lados, la barra de gestos y `abajo` de margen al final, y
// TituloHoja arriba. Una sola para que todas las hojas midan igual (antes cada una armaba lo mismo)
@Composable
fun HojaConTitulo(
    titulo: String,
    subtitulo: String? = null,
    onCerrar: () -> Unit,
    completa: Boolean = false,
    abajo: Dp = 20.dp,
    contenido: @Composable ColumnScope.() -> Unit
) = Solapa(onCerrar, completa = completa, arriba = { Column(Modifier.padding(horizontal = 16.dp)) { TituloHoja(titulo, subtitulo) } }) {
    Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = abajo), content = contenido)
}
