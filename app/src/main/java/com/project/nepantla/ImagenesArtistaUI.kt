package com.project.nepantla

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.project.nepantla.artistas.Artista
import com.project.nepantla.artistas.ImagenArtista
import com.project.nepantla.artistas.resolutorPredeterminado
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

// ---------- Imágenes de artistas (lado Android) ----------
//
// La decisión de qué imagen toca vive en artistas/ImagenesArtista.kt (sin Android).
// Aquí solo se guardan las imágenes personalizadas y se dibuja el resultado.

object ImagenesArtistaPropias {
    // Artistas que tienen imagen personalizada (se lee la carpeta una vez; luego se mantiene)
    var ids by mutableStateOf(emptySet<String>())
        private set
    // Sube al reemplazar una imagen existente (el conjunto de ids no cambia en ese caso)
    var version by mutableIntStateOf(0)
        private set

    private fun carpeta(context: Context) = File(context.filesDir, "artistas").apply { mkdirs() }

    private fun nombreArchivo(id: String): String =
        Base64.encodeToString(id.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING) + ".jpg"

    private fun archivo(context: Context, id: String) = File(carpeta(context), nombreArchivo(id))

    fun iniciar(context: Context) {
        ids = carpeta(context).listFiles().orEmpty().mapNotNull { f ->
            runCatching {
                String(Base64.decode(f.nameWithoutExtension, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))
            }.getOrNull()
        }.toSet()
    }

    fun cargar(context: Context, id: String): ImageBitmap? =
        archivo(context, id).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path)?.asImageBitmap() }

    suspend fun guardar(context: Context, id: String, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            val mapa = leerImagenOrientada(context, uri, 1024) ?: return@withContext false
            archivo(context, id).outputStream().use { mapa.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            ids = ids + id
            version++
            true
        } catch (e: Exception) {
            false
        }
    }

    fun quitar(context: Context, id: String) {
        archivo(context, id).delete()
        ids = ids - id
        version++
    }
}

// Lo que hay que dibujar para un artista: la portada de una canción, un mapa de bits propio o nada
class ImagenResuelta(val idCancion: Long?, val bitmap: ImageBitmap?, val tipo: ImagenArtista)

@Composable
fun rememberImagenArtista(artista: Artista): ImagenResuelta {
    val context = LocalContext.current
    val ids = ImagenesArtistaPropias.ids
    val version = ImagenesArtistaPropias.version
    val usarPortadas = AjustesArtistas.usarPortadasDeAlbum
    val tipo = remember(artista, ids, usarPortadas) {
        resolutorPredeterminado({ it in ids }, { usarPortadas }).resolver(artista)
    }
    val bitmap by produceState<ImageBitmap?>(null, tipo, version) {
        value = if (tipo is ImagenArtista.Personalizada) {
            withContext(Dispatchers.IO) { ImagenesArtistaPropias.cargar(context, artista.id) }
        } else null
    }
    return ImagenResuelta((tipo as? ImagenArtista.PortadaDeAlbum)?.idCancion, bitmap, tipo)
}

// La imagen de un artista con la forma que se le pida (galleta, círculo…) y marcador con la inicial
@Composable
fun ImagenDeArtista(
    artista: Artista,
    tamano: Dp,
    forma: Shape,
    modifier: Modifier = Modifier,
    rellenar: Boolean = false,
    resolucionMax: Int = 256
) {
    val r = rememberImagenArtista(artista)
    if (r.bitmap != null) {
        Image(
            r.bitmap, null, contentScale = ContentScale.Crop,
            modifier = modifier.then(if (rellenar) Modifier.fillMaxSize() else Modifier.size(tamano)).clip(forma)
        )
    } else {
        Caratula(artista.nombre, tamano = tamano, esquinas = 0.dp, rellenar = rellenar, forma = forma,
            id = r.idCancion, resolucionMax = resolucionMax)
    }
}

const val TEXTO_SIN_VERIFICAR = "Sin verificar"

fun detalleArtista(a: Artista): String {
    val albumes = a.albumes.size
    val canciones = a.canciones.size
    val partes = ArrayList<String>(2)
    if (albumes > 0) partes += "$albumes ${if (albumes == 1) "álbum" else "álbumes"}"
    if (canciones > 0) partes += "$canciones ${if (canciones == 1) "canción" else "canciones"}"
    // Informativo, no una advertencia: es un crédito completo y no se sabe si es un grupo o varios artistas
    if (!a.verificado) partes += TEXTO_SIN_VERIFICAR
    return partes.joinToString(" · ")
}
