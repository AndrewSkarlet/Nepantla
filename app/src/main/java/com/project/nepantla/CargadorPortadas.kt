package com.project.nepantla

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

// ---------- Portadas para la notificación y la pantalla de bloqueo ----------
//
// Cada canción lleva artworkUri = nepantla://portada/<id de MediaStore>. Media3 pide
// la imagen aquí (fuera del hilo principal) para la notificación y la sesión.
// Se usa la misma caché de portadas que la app (Caratulas): si el reproductor ya
// la decodificó, no se vuelve a leer del archivo.
// Sin portada → el futuro falla y Media3 muestra la notificación sin imagen
// (nunca queda la portada de la canción anterior: Media3 la pide por cada URI).
@OptIn(UnstableApi::class)
class CargadorPortadas(context: Context, private val respaldo: BitmapLoader) : BitmapLoader {
    private val app = context.applicationContext
    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun supportsMimeType(mimeType: String): Boolean = respaldo.supportsMimeType(mimeType)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = respaldo.decodeBitmap(data)

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        val id = idDe(uri) ?: return respaldo.loadBitmap(uri)
        val futuro = SettableFuture.create<Bitmap>()
        alcance.launch {
            runCatching { Caratulas.cargar(app, id, TAMANO)?.asAndroidBitmap() }
                .onSuccess { b -> if (b != null) futuro.set(b) else futuro.setException(IllegalStateException("Sin portada")) }
                .onFailure { futuro.setException(it) }
        }.invokeOnCompletion { causa ->
            // Cancelado antes de empezar (servicio liberado): el futuro no queda colgado
            if (causa != null) futuro.setException(causa)
        }
        return futuro
    }

    // El servicio se destruye: se cancelan las cargas pendientes (RP8)
    fun liberar() = alcance.cancel()

    companion object {
        // 512 px: nítida en la notificación y en la pantalla de bloqueo, y pequeña
        // para el envío entre procesos (Android reduce las más grandes de todos modos)
        const val TAMANO = 512
        private const val ESQUEMA = "nepantla"
        private const val ANFITRION = "portada"

        fun uriDe(id: Long): Uri = Uri.Builder().scheme(ESQUEMA).authority(ANFITRION).appendPath(id.toString()).build()

        fun idDe(uri: Uri): Long? =
            if (uri.scheme == ESQUEMA && uri.authority == ANFITRION) uri.lastPathSegment?.toLongOrNull() else null
    }
}
