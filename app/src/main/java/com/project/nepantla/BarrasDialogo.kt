package com.project.nepantla

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat

// Las hojas (ModalBottomSheet) y los diálogos abren su PROPIA ventana, con sus
// propios íconos de barra de estado. Aquí se copian, al instante y sin retraso,
// los íconos que ya tiene la pantalla de atrás (los que marca la portada en el
// reproductor, los del tema en el resto): así no parpadean al abrir una hoja.
@Composable
fun BarrasDeHoja(ajustarBordes: Boolean = true, iconosOscuros: Boolean? = null) {
    val vista = LocalView.current
    val oscuro = MaterialTheme.colorScheme.onSurface.luminance() > 0.5f
    val iconosClaros = EstadoUI.iconosClarosActuales
    SideEffect {
        val ventana = generateSequence(vista.parent) { it.parent }
            .filterIsInstance<DialogWindowProvider>()
            .firstOrNull()?.window ?: return@SideEffect
        if (ajustarBordes) WindowCompat.setDecorFitsSystemWindows(ventana, false)
        WindowCompat.getInsetsController(ventana, vista).apply {
            // iconosOscuros: la pantalla decide (p. ej. el Laboratorio con su propio tema)
            isAppearanceLightStatusBars = iconosOscuros ?: !iconosClaros
            isAppearanceLightNavigationBars = !oscuro // Barra de gestos legible sobre la hoja
        }
    }
}
