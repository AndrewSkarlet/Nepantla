package com.project.nepantla.sonda.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

/** Tema de la Sonda: colores del sistema (Material You) desde Android 12; antes, los de Material 3. */
@Composable
fun TemaSonda(contenido: @Composable () -> Unit) {
    val oscuro = isSystemInDarkTheme()
    val contexto = LocalContext.current
    val esquema = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (oscuro) dynamicDarkColorScheme(contexto) else dynamicLightColorScheme(contexto)
    } else if (oscuro) darkColorScheme() else lightColorScheme()
    MaterialTheme(colorScheme = esquema, content = contenido)
}
