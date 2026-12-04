package com.project.nepantla

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import kotlinx.coroutines.delay

// Las hojas (ModalBottomSheet) y los diálogos abren su PROPIA ventana, con sus
// propios íconos de barra de estado: en modo claro salían oscuros y se perdían
// contra el velo oscuro de atrás. Esto los pone blancos mientras están abiertos.
//
// Android solo permite íconos blancos o negros (no hay transición intermedia),
// así que el cambio se retrasa un poco para que coincida con el oscurecimiento
// del velo y no se vea de golpe.
@Composable
fun BarrasDeHoja(ajustarBordes: Boolean = true) {
    val vista = LocalView.current
    val oscuro = MaterialTheme.colorScheme.onSurface.luminance() > 0.5f
    LaunchedEffect(oscuro) {
        delay(140)
        val ventana = generateSequence(vista.parent) { it.parent }
            .filterIsInstance<DialogWindowProvider>()
            .firstOrNull()?.window
            ?: return@LaunchedEffect
        if (ajustarBordes) WindowCompat.setDecorFitsSystemWindows(ventana, false)
        WindowCompat.getInsetsController(ventana, vista).apply {
            isAppearanceLightStatusBars = false          // Íconos blancos sobre el velo
            isAppearanceLightNavigationBars = !oscuro     // Barra de gestos legible sobre la hoja
        }
    }
}
