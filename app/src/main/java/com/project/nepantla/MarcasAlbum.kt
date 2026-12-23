package com.project.nepantla

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.project.nepantla.busqueda.Normalizacion

// ---------- Qué es cada disco (Interfaz 1.2.0 #1) ----------
//
// Una sola regla para toda la app: las etiquetas sobre la portada, los filtros de Biblioteca y la página del
// artista. Lógica pura: la prueba MarcasAlbumTest.

enum class TipoDisco(val etiqueta: String) { ALBUM("Álbum"), EP("EP"), SINGLE("Single"), CANCION("Canción") }

private const val MEDIA_HORA_MS = 30 * 60_000L

// «Nombre - Single», «Nombre (Single)», «Nombre [EP]», «Nombre - EP», «… Sencillo»
private val MARCA_SENCILLO = Regex("""(?:^|[\s(\[-])(single|sencillo)(?:$|[\s)\]-])""", RegexOption.IGNORE_CASE)
private val MARCA_EP = Regex("""(?:^|[\s(\[-])ep(?:$|[\s)\]-])""", RegexOption.IGNORE_CASE)

// RELEASETYPE o «MusicBrainz Album Type»: «album», «single», «ep», «album; live». Otro valor solo
// («compilation», «soundtrack») no dice cuál de los tres es
fun tipoDeEtiqueta(texto: String?): TipoDisco? = texto?.split(';', ',', '/', '\u0000')?.firstNotNullOfOrNull {
    when (it.trim().lowercase()) {
        "album" -> TipoDisco.ALBUM
        "single" -> TipoDisco.SINGLE
        "ep" -> TipoDisco.EP
        else -> null
    }
}

fun esAlbumDesconocido(nombre: String): Boolean = nombre.isBlank() || nombre == "Álbum desconocido" || nombre == "<unknown>"

// `pistas`: todas las del álbum que hay en la biblioteca. En este orden:
//  1. La etiqueta del archivo.
//  2. Canción: no tiene álbum, o es la única y el álbum se llama como ella.
//  3. Lo que dice el nombre del álbum («… - Single», «… EP»).
//  4. Cuántas pistas hay, si juntas duran menos de media hora: 1 a 3 single, 4 a 6 EP.
//  5. Lo demás, álbum.
fun tipoDeDisco(album: String, pistas: List<Cancion>): TipoDisco {
    pistas.firstNotNullOfOrNull { tipoDeEtiqueta(it.tipoLanzamiento) }?.let { return it }
    if (esAlbumDesconocido(album)) return TipoDisco.CANCION
    if (pistas.size == 1 && Normalizacion.normalizar(pistas[0].titulo) == Normalizacion.normalizar(album)) return TipoDisco.CANCION
    if (MARCA_SENCILLO.containsMatchIn(album)) return TipoDisco.SINGLE
    if (MARCA_EP.containsMatchIn(album)) return TipoDisco.EP
    return tipoPorCantidad(pistas)
}

fun tipoPorCantidad(pistas: List<Cancion>): TipoDisco = when {
    pistas.sumOf { it.duracionMs } >= MEDIA_HORA_MS -> TipoDisco.ALBUM
    pistas.size <= 3 -> TipoDisco.SINGLE
    pistas.size <= 6 -> TipoDisco.EP
    else -> TipoDisco.ALBUM
}

// Lo que se marca de un álbum en Biblioteca. Sale del álbum COMPLETO, no de lo que dejan los filtros
data class MarcasAlbum(val tipo: TipoDisco) {
    // Sobre la portada, en la cuadrícula: lo normal (un álbum) no se marca
    val sobrePortada: String? get() = tipo.etiqueta.takeIf { tipo == TipoDisco.SINGLE || tipo == TipoDisco.EP }
}

fun marcasDe(g: GrupoAlbum) = MarcasAlbum(tipoDeDisco(g.nombre, g.pistas))
fun marcasDeAlbumes(albumes: List<GrupoAlbum>): Map<String, MarcasAlbum> = albumes.associate { it.clave to marcasDe(it) }

// El álbum de todas, si es el mismo («Ir al álbum» en la selección múltiple)
fun albumEnComun(canciones: List<Cancion>): String? = canciones.map { it.identidadAlbum }.distinct().singleOrNull()

// Pastilla sobre la portada: siempre oscura, se lee encima de cualquier imagen
@Composable
fun EtiquetaPortada(texto: String, modifier: Modifier = Modifier) {
    Text(
        texto, color = Color(0xFFF5EFE7), maxLines = 1, softWrap = false,
        style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
        modifier = modifier.background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(10.dp)).padding(horizontal = 9.dp, vertical = 3.dp)
    )
}
