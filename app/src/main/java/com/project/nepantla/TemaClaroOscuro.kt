package com.project.nepantla

import android.app.Activity
import android.app.UiModeManager
import android.content.res.Resources
import android.graphics.drawable.ColorDrawable
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

// ---------- Día, noche y negro AMOLED (Interfaz 1.2.0 #7) ----------

enum class ModoTema(val titulo: String) {
    DIA("Día"), NOCHE("Noche"), AUTOMATICO("Automático");

    fun oscuro(sistema: Boolean) = when (this) { DIA -> false; NOCHE -> true; AUTOMATICO -> sistema }
}

// El modo que manda: un tema que es siempre de noche va antes que el de Apariencia
fun modoConTema(elegido: ModoTema, tema: TemaPropio?, claro: Boolean): ModoTema =
    if (tema?.modo != ModoDeTema.NOCHE) elegido else if (claro) ModoTema.DIA else ModoTema.NOCHE

fun modoEnUso(): ModoTema = modoConTema(PreferenciasVisuales.tema, TemasUsuario.elegido, TemasUsuario.claro)

@Composable
fun temaOscuro(): Boolean = modoEnUso().oscuro(isSystemInDarkTheme())

// ¿El fondo es negro del todo? Con la portada detrás, el negro va debajo de ella, como en los demás modos
fun fondoNegroPuro(oscuro: Boolean, amoled: Boolean, conPortada: Boolean): Boolean = oscuro && amoled && !conPortada

fun detalleNegroAmoled(conPortada: Boolean): String =
    if (conPortada) "Tarjetas y listas en negro, con la portada detrás. Para un fondo negro puro, quita la portada"
    else "Fondo negro puro. Ahorra batería en pantallas OLED"

// Fondo y superficies en negro; las tarjetas y los botones, apenas más claros: del todo negros no se distinguirían
fun negroPuro(e: ColorScheme): ColorScheme = e.copy(
    background = Color.Black, surface = Color.Black, surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black, surfaceContainerLow = Color.Black,
    surfaceContainer = Color(0xFF0E0E0E), surfaceContainerHigh = Color(0xFF151515), surfaceContainerHighest = Color(0xFF1C1C1C),
    surfaceVariant = Color(0xFF1C1C1C), surfaceBright = Color(0xFF242424)
)

fun conNegro(e: ColorScheme, oscuro: Boolean, amoled: Boolean): ColorScheme = if (oscuro && amoled) negroPuro(e) else e

// La ventana que Android pinta antes que la app. Desde Android 12 recuerda el modo y el tema de la app, así que
// también acierta al abrirla con la app cerrada; antes sigue al sistema y se corrige aquí
fun prepararVentana(activity: Activity) {
    val sistema = activity.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
    val oscuro = modoEnUso().oscuro(sistema)
    val negro = PreferenciasVisuales.amoled
    activity.window.setBackgroundDrawable(ColorDrawable(
        if (oscuro && negro) 0xFF000000.toInt() else fondoDeTema(oscuro)?.toArgb() ?: if (oscuro) 0xFF111114.toInt() else 0xFFF6F5F8.toInt()
    ))
    if (Build.VERSION.SDK_INT >= 31) runCatching {
        activity.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(
            when (modoEnUso()) {
                ModoTema.DIA -> UiModeManager.MODE_NIGHT_NO
                ModoTema.NOCHE -> UiModeManager.MODE_NIGHT_YES
                ModoTema.AUTOMATICO -> UiModeManager.MODE_NIGHT_AUTO
            }
        )
        activity.splashScreen.setSplashScreenTheme(if (negro) R.style.Theme_Nepantla_Negro else Resources.ID_NULL)
    }
}
