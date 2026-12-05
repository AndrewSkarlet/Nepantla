package com.project.nepantla

import android.graphics.Bitmap
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.utilities.DynamicScheme
import com.google.android.material.color.utilities.Hct
import com.google.android.material.color.utilities.QuantizerCelebi
import com.google.android.material.color.utilities.SchemeContent
import com.google.android.material.color.utilities.SchemeExpressive
import com.google.android.material.color.utilities.SchemeFidelity
import com.google.android.material.color.utilities.SchemeMonochrome
import com.google.android.material.color.utilities.SchemeTonalSpot
import com.google.android.material.color.utilities.SchemeVibrant
import com.google.android.material.color.utilities.Score

// ---------- Motor de color HCT (Material You) ----------
//
// HCT (tono, croma y luz) es un espacio de color perceptual: un "tono 40" se ve
// igual de oscuro sea rojo, azul o amarillo. Por eso los esquemas salen parejos
// y sin colores lodosos, a diferencia de HSL (el motor clásico).

// Semilla elegida por Score: el mismo algoritmo que usa Android con tu fondo de pantalla
fun semillaHct(bitmap: Bitmap): Int? = try {
    val chico = Bitmap.createScaledBitmap(bitmap, 112, 112, false)
    val pixeles = IntArray(chico.width * chico.height)
    chico.getPixels(pixeles, 0, chico.width, 0, 0, chico.width, chico.height)
    val conteo = QuantizerCelebi.quantize(pixeles, 128)
    Score.score(conteo).firstOrNull()
} catch (e: Exception) {
    null
}

fun esquemaHct(semilla: Color, base: ColorScheme, oscuro: Boolean, estilo: EstiloColor): ColorScheme {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(semilla.toArgb(), hsl)
    val neutra = hsl[1] < 0.06f
    val fuente = Hct.fromInt(semilla.toArgb())
    // Semilla gris (portada blanco y negro): esquema monocromático
    val esquema: DynamicScheme = when {
        neutra -> SchemeMonochrome(fuente, oscuro, 0.0)
        estilo == EstiloColor.FIEL -> SchemeFidelity(fuente, oscuro, 0.0)
        estilo == EstiloColor.CONTENIDO -> SchemeContent(fuente, oscuro, 0.0)
        estilo == EstiloColor.VIBRANTE -> SchemeVibrant(fuente, oscuro, 0.0)
        estilo == EstiloColor.EXPRESIVO -> SchemeExpressive(fuente, oscuro, 0.0)
        else -> SchemeTonalSpot(fuente, oscuro, 0.0)
    }
    fun p(t: Int) = Color(esquema.primaryPalette.tone(t))
    fun s(t: Int) = Color(esquema.secondaryPalette.tone(t))
    fun t3(t: Int) = Color(esquema.tertiaryPalette.tone(t))
    fun n(t: Int) = Color(esquema.neutralPalette.tone(t))
    fun nv(t: Int) = Color(esquema.neutralVariantPalette.tone(t))

    // En "Fiel" y "Contenido" el contenedor principal es el color de la portada tal cual,
    // con texto claro u oscuro según qué tan luminoso sea
    val contenedorFiel = (estilo == EstiloColor.FIEL || estilo == EstiloColor.CONTENIDO) && !neutra
    val sobreContenedorFiel = if (fuente.tone > 60) p(10) else p(95)

    return if (oscuro) {
        base.copy(
            primary = p(80), onPrimary = p(20),
            primaryContainer = if (contenedorFiel) semilla else p(30),
            onPrimaryContainer = if (contenedorFiel) sobreContenedorFiel else p(90),
            inversePrimary = p(40),
            secondary = s(80), onSecondary = s(20), secondaryContainer = s(30), onSecondaryContainer = s(90),
            tertiary = t3(80), onTertiary = t3(20), tertiaryContainer = t3(30), onTertiaryContainer = t3(90),
            background = n(6), onBackground = n(90),
            surface = n(6), onSurface = n(90),
            surfaceVariant = nv(30), onSurfaceVariant = nv(80),
            surfaceTint = p(80),
            inverseSurface = n(90), inverseOnSurface = n(20),
            outline = nv(60), outlineVariant = nv(30),
            surfaceBright = n(24), surfaceDim = n(6),
            surfaceContainerLowest = n(4), surfaceContainerLow = n(10), surfaceContainer = n(12),
            surfaceContainerHigh = n(17), surfaceContainerHighest = n(22)
        )
    } else {
        base.copy(
            primary = p(40), onPrimary = p(100),
            primaryContainer = if (contenedorFiel) semilla else p(90),
            onPrimaryContainer = if (contenedorFiel) sobreContenedorFiel else p(10),
            inversePrimary = p(80),
            secondary = s(40), onSecondary = s(100), secondaryContainer = s(90), onSecondaryContainer = s(10),
            tertiary = t3(40), onTertiary = t3(100), tertiaryContainer = t3(90), onTertiaryContainer = t3(10),
            background = n(98), onBackground = n(10),
            surface = n(98), onSurface = n(10),
            surfaceVariant = nv(90), onSurfaceVariant = nv(30),
            surfaceTint = p(40),
            inverseSurface = n(20), inverseOnSurface = n(95),
            outline = nv(50), outlineVariant = nv(80),
            surfaceBright = n(98), surfaceDim = n(87),
            surfaceContainerLowest = n(100), surfaceContainerLow = n(96), surfaceContainer = n(94),
            surfaceContainerHigh = n(92), surfaceContainerHighest = n(90)
        )
    }
}
