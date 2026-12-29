package com.project.nepantla.ui.theme

import android.content.Context
import android.os.Build
import androidx.compose.material3.ColorScheme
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

// Los colores de la app sin contar la portada. Fuera de Compose, también para el widget
fun esquemaBase(context: Context, oscuro: Boolean, tema: TemaPropio?, negro: Boolean = PreferenciasVisuales.amoled, dinamico: Boolean = true): ColorScheme {
    val e = when {
        dinamico && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> if (oscuro) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        oscuro -> DarkColorScheme
        else -> LightColorScheme
    }
    return conNegro(conTema(e, oscuro, tema), oscuro, negro)
}

@Composable
fun NepantlaTheme(
    darkTheme: Boolean = temaOscuro(),
    negro: Boolean = PreferenciasVisuales.amoled,
    dynamicColor: Boolean = true,
    // null = sin tema: Nepantla Expresive
    tema: TemaPropio? = TemasUsuario.elegido,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = esquemaBase(LocalContext.current, darkTheme, tema, negro, dynamicColor),
        shapes = formasDeTema(tema, MaterialTheme.shapes),
        typography = letraDeTema(tema, letraDeLaApp()),
        content = content
    )
}