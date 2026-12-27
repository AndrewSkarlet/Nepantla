package com.project.nepantla

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import kotlin.math.hypot
import kotlin.math.max

// ---------- La animación al cambiar de tema ----------
//
// Animar cada color por separado no alcanza: también cambian la letra, las esquinas y el acomodo. Se toma una foto de la
// pantalla, se cambia todo debajo de ella, y un círculo que crece desde donde se tocó descubre lo nuevo.

private const val ESPERA_FOTO_MS = 300L

object CambioDeTema {
    internal var foto by mutableStateOf<ImageBitmap?>(null)
        private set
    // Dónde se tocó por última vez, en la ventana de la app
    internal var toque: Offset? = null
    // Lo que falta de hacer mientras sale la foto, en su orden: dos toques seguidos no se cruzan
    private val pendientes = ArrayList<() -> Unit>()
    private val principal = Handler(Looper.getMainLooper())

    // Con las animaciones apagadas, o si la foto no sale, el cambio es de golpe: nunca se queda sin hacer
    fun con(context: Context, cambiar: () -> Unit) {
        if (pendientes.isNotEmpty()) { pendientes += cambiar; return }
        val ventana = actividadDe(context)?.window
        val vista = ventana?.peekDecorView()
        if (EscalaAnimaciones.scaleFactor == 0f || vista == null || vista.width <= 0 || vista.height <= 0 || foto != null) return cambiar()
        val copia = try { Bitmap.createBitmap(vista.width, vista.height, Bitmap.Config.ARGB_8888) } catch (e: OutOfMemoryError) { return cambiar() }
        pendientes += cambiar
        var hecho = false
        fun aplicar(b: Bitmap?) {
            if (hecho) return
            hecho = true
            foto = b?.asImageBitmap()
            val hacer = pendientes.toList()
            pendientes.clear()
            hacer.forEach { it() }
        }
        try {
            PixelCopy.request(ventana, copia, { r -> aplicar(copia.takeIf { r == PixelCopy.SUCCESS }) }, principal)
            principal.postDelayed({ aplicar(null) }, ESPERA_FOTO_MS)
        } catch (e: IllegalArgumentException) { aplicar(null) } // la ventana ya no tiene dónde dibujar
    }

    internal fun terminar() { foto = null }

    private tailrec fun actividadDe(c: Context?): Activity? = when (c) {
        is Activity -> c
        is ContextWrapper -> actividadDe(c.baseContext)
        else -> null
    }
}

// Encima de toda la app. No recibe toques: lo de abajo ya se puede usar
@Composable
fun CapaCambioDeTema() {
    val foto = CambioDeTema.foto ?: return
    val avance = remember(foto) { Animatable(0f) }
    val centro = remember(foto) { CambioDeTema.toque }
    LaunchedEffect(foto) {
        try {
            // El primer cuadro con el tema nuevo es el pesado: que no se coma el principio de la animación
            repeat(2) { withFrameNanos { } }
            avance.animateTo(1f, tween(560, easing = FastOutSlowInEasing))
        } finally { CambioDeTema.terminar() }
    }
    val hueco = remember { Path() }
    Canvas(Modifier.fillMaxSize()) {
        val c = centro ?: center
        val radio = hypot(max(c.x, size.width - c.x), max(c.y, size.height - c.y)) * avance.value
        hueco.rewind()
        hueco.addOval(Rect(c, radio))
        clipPath(hueco, ClipOp.Difference) { drawImage(foto) }
    }
}
