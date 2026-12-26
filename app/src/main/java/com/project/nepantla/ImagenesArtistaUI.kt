package com.project.nepantla

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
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
import com.project.nepantla.artistas.FuenteFotografiaExterna
import com.project.nepantla.artistas.FuentePortadaDeAlbum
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

// Lo que hay que dibujar para un artista: la portada de una canción, un mapa de bits (propio o de internet) o nada.
// `idColor`: la canción de la que sale el color de su página; con foto de internet, la de uno de sus álbumes
class ImagenResuelta(val idCancion: Long?, val bitmap: ImageBitmap?, val tipo: ImagenArtista, val idColor: Long? = idCancion)

const val LADO_FOTO_GRANDE = 960
private const val LADO_FOTO = 320

@Composable
fun rememberImagenArtista(artista: Artista, ladoFoto: Int = LADO_FOTO): ImagenResuelta {
    val context = LocalContext.current
    val ids = ImagenesArtistaPropias.ids
    val version = ImagenesArtistaPropias.version
    val usarPortadas = AjustesArtistas.usarPortadasDeAlbum
    val conFoto = FichasInternet.deArtista(artista)?.conImagen == true
    val tipo = remember(artista, ids, usarPortadas, conFoto) {
        val deInternet = FuenteFotografiaExterna { if (conFoto) ImagenArtista.Externa("Wikimedia Commons", it.clave) else null }
        resolutorPredeterminado({ it in ids }, { usarPortadas }, listOf(deInternet)).resolver(artista)
    }
    val bitmap by produceState<ImageBitmap?>((tipo as? ImagenArtista.Externa)?.let { FichasInternet.fotoEnMemoria(it.referencia, ladoFoto) }, tipo, version) {
        value = when (tipo) {
            is ImagenArtista.Personalizada -> withContext(Dispatchers.IO) { ImagenesArtistaPropias.cargar(context, artista.id) }
            is ImagenArtista.Externa -> FichasInternet.foto(context, tipo.referencia, ladoFoto)
            else -> null
        }
    }
    val idCancion = (tipo as? ImagenArtista.PortadaDeAlbum)?.idCancion
    val idColor = idCancion ?: if (conFoto && tipo is ImagenArtista.Externa) remember(artista) { FuentePortadaDeAlbum.elegirPortada(artista)?.idCancion } else null
    return ImagenResuelta(idCancion, bitmap, tipo, idColor)
}

// La imagen de un artista con la forma que se le pida (galleta, círculo…) y marcador con la inicial
@Composable
fun ImagenDeArtista(
    artista: Artista,
    tamano: Dp,
    forma: Shape,
    modifier: Modifier = Modifier,
    rellenar: Boolean = false,
    resolucionMax: Int = 256,
    ladoFoto: Int = LADO_FOTO
) {
    val r = rememberImagenArtista(artista, ladoFoto)
    if (r.bitmap != null) {
        Image(
            r.bitmap, null, contentScale = ContentScale.Crop,
            // En una foto vertical la cara está arriba: centrada se cortaría
            alignment = if (r.tipo is ImagenArtista.Externa) BiasAlignment(0f, -0.6f) else Alignment.Center,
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
