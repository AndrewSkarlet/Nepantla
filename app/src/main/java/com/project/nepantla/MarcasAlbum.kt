package com.project.nepantla

import androidx.annotation.DrawableRes
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.Alignment
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Arrangement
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

// Android le pone de álbum el nombre de su carpeta («Download») a un archivo sin etiquetas
private fun sinEtiquetas(c: Cancion): Boolean =
    c.artista == "Artista desconocido" && rutaDeArchivo(c.ruta)?.substringBeforeLast('/')?.substringAfterLast('/') == c.album

// `pistas`: todas las del álbum que hay en la biblioteca. En este orden:
//  1. La etiqueta del archivo.
//  2. Canción: no tiene álbum, o es la única y el álbum se llama como ella.
//  3. Lo que dice el nombre del álbum («… - Single», «… EP»).
//  4. Cuántas pistas hay, si juntas duran menos de media hora: 1 a 3 single, 4 a 6 EP.
//  5. Lo demás, álbum.
fun tipoDeDisco(album: String, pistas: List<Cancion>): TipoDisco {
    pistas.firstNotNullOfOrNull { tipoDeEtiqueta(it.tipoLanzamiento) }?.let { return it }
    if (esAlbumDesconocido(album) || pistas.all { sinEtiquetas(it) }) return TipoDisco.CANCION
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

// ---------- Vinilo, lados y discos (#3) ----------

private val NOMBRE_DE_VINILO = Regex("""vinyl|vinilo|needledrop|\blp[ _-]?rip\b""", RegexOption.IGNORE_CASE)

// La ruta de un archivo, tenga la forma que tenga en la base: «/storage/emulated/0/Music/a.flac» o «primary:Music/a.ape»
fun rutaDeArchivo(ruta: String?): String? = when {
    ruta == null || ruta.startsWith("content:") -> null
    ruta.startsWith("file://") -> ruta.removePrefix("file://")
    ruta.startsWith("/") -> ruta
    ruta.startsWith("primary:") -> "/storage/emulated/0/" + ruta.removePrefix("primary:")
    ':' in ruta -> "/storage/" + ruta.substringBefore(':') + "/" + ruta.substringAfter(':')
    else -> null
}

// Lo dice la etiqueta MEDIA, o el nombre del álbum, del archivo o de su carpeta (y la que la contiene: «Luz [Vinyl]/Lado A»)
fun esVinilo(album: String, pistas: List<Cancion>): Boolean {
    if (pistas.any { c -> c.medio?.let { it.contains("vinyl", true) || it.contains("vinilo", true) } == true }) return true
    // En el montón de las que no tienen álbum, el nombre de una no dice nada de las demás
    if (esAlbumDesconocido(album)) return false
    return NOMBRE_DE_VINILO.containsMatchIn(album) || pistas.any { c ->
        rutaDeArchivo(c.ruta)?.split('/')?.takeLast(3)?.any { NOMBRE_DE_VINILO.containsMatchIn(it) } == true
    }
}

// «A1», «B12 - Título», «c2. Título»
private val LUGAR_EN_VINILO = Regex("""^([A-Za-z])(\d{1,2})(?:$|[\s._)\]-].*)""")

data class LugarEnVinilo(val lado: Char, val numero: Int)

fun lugarEnVinilo(c: Cancion): LugarEnVinilo? =
    listOfNotNull(c.titulo, rutaDeArchivo(c.ruta)?.substringAfterLast('/')?.substringBeforeLast('.')).firstNotNullOfOrNull { texto ->
        LUGAR_EN_VINILO.matchEntire(texto.trim())?.let { LugarEnVinilo(it.groupValues[1][0].uppercaseChar(), it.groupValues[2].toInt()) }
    }

// Un tramo del álbum con su encabezado: «Disco 2», «Lado B», «Disco 1 · Lado A»
data class TramoAlbum(val titulo: String, val pistas: List<Cancion>)

// Los tramos, en orden. Vacío: el álbum no se divide. Los lados solo valen si TODAS las pistas dicen el suyo
fun tramosDeAlbum(pistas: List<Cancion>, vinilo: Boolean): List<TramoAlbum> {
    val lugares = if (vinilo) pistas.associate { it.id to lugarEnVinilo(it) } else emptyMap()
    val variosDiscos = pistas.mapTo(HashSet()) { discoParaOrdenar(it.disco) }.size > 1
    if (lugares.isNotEmpty() && lugares.values.none { it == null }) {
        // Dos lados por disco, si el archivo no dice el número
        val disco = { c: Cancion -> if (variosDiscos) discoParaOrdenar(c.disco) else (lugares.getValue(c.id)!!.lado - 'A') / 2 + 1 }
        val conDisco = pistas.mapTo(HashSet(), disco).size > 1
        return pistas.groupBy { disco(it) to lugares.getValue(it.id)!!.lado }.toSortedMap(compareBy({ it.first }, { it.second }))
            .map { (k, l) -> TramoAlbum((if (conDisco) "Disco ${k.first} · " else "") + "Lado ${k.second}", l.sortedBy { lugares.getValue(it.id)!!.numero }) }
    }
    if (!variosDiscos) return emptyList()
    return pistas.groupBy { discoParaOrdenar(it.disco) }.toSortedMap().map { (n, l) -> TramoAlbum("Disco $n", ordenarPistasDeAlbum(l)) }
}

// En qué orden suena el álbum
fun pistasEnOrden(pistas: List<Cancion>, vinilo: Boolean): List<Cancion> =
    tramosDeAlbum(pistas, vinilo).flatMap { it.pistas }.ifEmpty { ordenarPistasDeAlbum(pistas) }

// Cuántos discos de este álbum hay en la biblioteca
fun cuantosDiscos(pistas: List<Cancion>, vinilo: Boolean): Int =
    tramosDeAlbum(pistas, vinilo).mapNotNull { t -> t.titulo.removePrefix("Disco ").takeIf { it != t.titulo }?.substringBefore(' ') }.distinct().size.coerceAtLeast(1)

// Lo que se marca de un álbum en Biblioteca. Sale del álbum COMPLETO, no de lo que dejan los filtros
data class MarcasAlbum(val tipo: TipoDisco, val vinilo: Boolean = false, val discos: Int = 1) {
    // Sobre la portada, en la cuadrícula: lo normal (un álbum) no se marca
    val sobrePortada: String? get() = tipo.etiqueta.takeIf { tipo == TipoDisco.SINGLE || tipo == TipoDisco.EP }
    val textoDiscos: String? get() = if (discos > 1) "$discos discos" else null
}

const val VINYL_RIP = "Vinyl rip"

// El de los separadores del álbum y las etiquetas de Biblioteca
@DrawableRes
fun iconoDeDisco(vinilo: Boolean): Int = if (vinilo) R.drawable.ic_vinyl else R.drawable.ic_album

fun marcasDe(g: GrupoAlbum): MarcasAlbum {
    val vinilo = esVinilo(g.nombre, g.pistas)
    return MarcasAlbum(tipoDeDisco(g.nombre, g.pistas), vinilo, if (esAlbumDesconocido(g.nombre)) 1 else cuantosDiscos(g.pistas, vinilo))
}
fun marcasDeAlbumes(albumes: List<GrupoAlbum>): Map<String, MarcasAlbum> = albumes.associate { it.clave to marcasDe(it) }

// El álbum de todas, si es el mismo («Ir al álbum» en la selección múltiple)
fun albumEnComun(canciones: List<Cancion>): String? = canciones.map { it.identidadAlbum }.distinct().singleOrNull()

// Pastilla sobre la portada: siempre oscura, se lee encima de cualquier imagen. Sin texto, solo el ícono
@Composable
fun EtiquetaPortada(texto: String?, modifier: Modifier = Modifier, icono: Int? = null, descripcion: String? = null) {
    val color = Color(0xFFF5EFE7)
    Row(
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier.background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(10.dp))
            .padding(horizontal = if (texto == null) 4.dp else 8.dp, vertical = if (texto == null) 4.dp else 3.dp)
    ) {
        icono?.let { Icon(painterResource(it), descripcion, tint = color, modifier = Modifier.size(14.dp)) }
        texto?.let { Text(it, color = color, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold) }
    }
}

// Las de un álbum en la cuadrícula: qué es, si es un vinilo y cuántos discos tiene. `compactas`: portadas chicas
@Composable
fun BoxScope.EtiquetasDeAlbum(marcas: MarcasAlbum, compactas: Boolean) {
    val margen = if (compactas) 5.dp else 8.dp
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.align(Alignment.TopStart).padding(margen)) {
        marcas.sobrePortada?.let { EtiquetaPortada(it) }
        if (marcas.vinilo) EtiquetaPortada(VINYL_RIP.takeUnless { compactas }, icono = R.drawable.ic_vinyl, descripcion = VINYL_RIP.takeIf { compactas })
    }
    marcas.textoDiscos?.let {
        EtiquetaPortada(
            if (compactas) "${marcas.discos}" else it, Modifier.align(Alignment.BottomStart).padding(margen), R.drawable.ic_album,
            descripcion = "Discos".takeIf { compactas }
        )
    }
}

// Lo mismo en una fila de la lista: texto con sus íconos, sin pastilla
@Composable
fun FilaMarcasAlbum(marcas: MarcasAlbum, color: Color, modifier: Modifier = Modifier) {
    val partes = listOfNotNull(
        marcas.sobrePortada?.let { it to null },
        if (marcas.vinilo) VINYL_RIP to R.drawable.ic_vinyl else null,
        marcas.textoDiscos?.let { it to R.drawable.ic_album }
    )
    if (partes.isEmpty()) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = modifier) {
        partes.forEach { (texto, icono) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                icono?.let { Icon(painterResource(it), null, tint = color, modifier = Modifier.size(14.dp)) }
                Text(texto, color = color, style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
    }
}
