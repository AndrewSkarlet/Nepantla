package com.project.nepantla

import android.content.Context
import android.provider.Settings
import android.view.View
import androidx.compose.runtime.CompositionContext
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.lifecycle.Lifecycle

// ---------- «Animaciones» en Apariencia (Interfaz 1.2.0 #15) ----------
//
// Apagadas, todo llega a su sitio de golpe: es lo mismo que hace Android con «Quitar animaciones», pero solo en la app.
// Vale para cada animación de Compose (también las de hojas y diálogos) sin tocarlas una por una. Las ondas, las barras
// y la insignia van con su propio reloj (RelojAnimacion.kt), que tampoco avanza.

// `sistema`: la velocidad que el usuario eligió en Android; encendidas, se respeta
fun escalaDeAnimacion(encendidas: Boolean, sistema: Float): Float = if (encendidas) sistema.coerceAtLeast(0f) else 0f

object EscalaAnimaciones : MotionDurationScale {
    @Volatile private var sistema = 1f

    override val scaleFactor: Float get() = escalaDeAnimacion(PreferenciasVisuales.animaciones, sistema)

    // Al volver a la app: pudo cambiarse en los ajustes de Android
    fun leerSistema(context: Context) {
        sistema = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }
}

// Para setContent(parent = …)
@OptIn(ExperimentalComposeUiApi::class)
fun composicionConEscala(raiz: View, ciclo: Lifecycle): CompositionContext =
    raiz.createLifecycleAwareWindowRecomposer(EscalaAnimaciones, ciclo)
