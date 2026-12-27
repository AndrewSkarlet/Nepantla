package com.project.nepantla.ui.theme

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.project.nepantla.PreferenciasVisuales
import com.project.nepantla.TemaPropio
import com.project.nepantla.TemasUsuario
import com.project.nepantla.conNegro
import com.project.nepantla.conTema
import com.project.nepantla.formasDeTema
import com.project.nepantla.letraDeLaApp
import com.project.nepantla.letraDeTema
import com.project.nepantla.temaOscuro

private val DarkColorScheme = darkColorScheme(
    primary = Purple80,
    secondary = PurpleGrey80,
    tertiary = Pink80
)

private val LightColorScheme = lightColorScheme(
    primary = Purple40,
    secondary = PurpleGrey40,
    tertiary = Pink40
)

@Composable
fun NepantlaTheme(
    darkTheme: Boolean = temaOscuro(),
    negro: Boolean = PreferenciasVisuales.amoled,
    dynamicColor: Boolean = true,
    // null = sin tema: como viene Nepantla
    tema: TemaPropio? = TemasUsuario.elegido,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = conNegro(conTema(colorScheme, darkTheme, tema), darkTheme, negro),
        shapes = formasDeTema(tema, MaterialTheme.shapes),
        typography = letraDeTema(tema, letraDeLaApp()),
        content = content
    )
}