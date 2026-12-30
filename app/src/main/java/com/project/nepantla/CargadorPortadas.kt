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
// 0.13.0: sin el respaldo de Media3 (DataSourceBitmapLoader, de media3-datasource, que llegaba con
// ExoPlayer). Los bytes incrustados y las URI content:// o file:// se decodifican aquí con
// BitmapFactory, reducidas a TAMANO.
@OptIn(UnstableApi::class)
class CargadorPortadas(context: Context) : BitmapLoader {
    private val app = context.applicationContext
    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun supportsMimeType(mimeType: String): Boolean = mimeType.startsWith("image/")

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> =
        enFondo { decodificarReducida(data) }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        val id = idDe(uri) ?: return enFondo {
            app.contentResolver.openInputStream(uri)?.use { decodificarReducida(it.readBytes()) }
        }
        val futuro = SettableFuture.create<Bitmap>()
        alcance.launch {
            runCatching { Caratulas.cargar(app, id, TAMANO)?.asAndroidBitmap()?.let { conTinteDeTema(it, TemasUsuario.elegido) } }
                .onSuccess { b -> if (b != null) futuro.set(b) else futuro.setException(IllegalStateException("Sin portada")) }
                .onFailure { futuro.setException(it) }
        }.invokeOnCompletion { causa ->
            // Cancelado antes de empezar (servicio liberado): el futuro no queda colgado
            if (causa != null) futuro.setException(causa)
        }
        return futuro
    }

    // Corre `trabajo` fuera del hilo principal; null o error = el futuro falla (sin portada)
    private fun enFondo(trabajo: () -> Bitmap?): ListenableFuture<Bitmap> {
        val futuro = SettableFuture.create<Bitmap>()
        alcance.launch {
            runCatching(trabajo)
                .onSuccess { b -> if (b != null) futuro.set(b) else futuro.setException(IllegalStateException("Sin portada")) }
                .onFailure { futuro.setException(it) }
        }.invokeOnCompletion { causa -> if (causa != null) futuro.setException(causa) }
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

        // Decodifica reduciendo por potencias de 2 hasta que el lado mayor quede cerca de TAMANO
        fun decodificarReducida(bytes: ByteArray): Bitmap? {
            val limites = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, limites)
            val opciones = android.graphics.BitmapFactory.Options().apply {
                inSampleSize = escalaReduccion(maxOf(limites.outWidth, limites.outHeight), TAMANO)
            }
            return android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opciones)
        }

        // Mayor potencia de 2 que deja el lado mayor en TAMANO o más (BitmapFactory.inSampleSize)
        fun escalaReduccion(ladoMayor: Int, objetivo: Int): Int {
            var escala = 1
            while (ladoMayor / (escala * 2) >= objetivo) escala *= 2
            return escala
        }
    }
}
