package com.project.nepantla

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.project.nepantla.ui.theme.NepantlaTheme

// PlaylistDJ (experimento). Tiene su propia Activity porque va acostada y a pantalla completa, y el resto de la app siempre
// va de pie: girar la principal obligaría a todas sus pantallas a caber acostadas.
class ActividadConsola : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        PreferenciasVisuales.iniciar(this)
        super.onCreate(savedInstanceState)
        // Android cerró la app y la vuelve a armar: las canciones ya no están en memoria, y se regresa a la app
        if (savedInstanceState != null) { finish(); return }
        MotorNepantla.iniciar(this)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        val biblioteca = BibliotecaCompartida.de(this)
        setContent {
            // Sin el tema elegido: todo cabe justo, y sus colores distinguen los dos platos
            // Siempre oscura, como las consolas: se usa con poca luz y las ondas se distinguen mejor
            NepantlaTheme(darkTheme = true, tema = null) {
                val estado by remember { biblioteca.estado }.collectAsState()
                PantallaConsolaDj(estado.datos.canciones, onSalir = ::finish)
            }
        }
    }
}
