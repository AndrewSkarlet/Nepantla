package com.project.nepantla

import com.project.nepantla.artistas.ClasificadorLanzamientos
import com.project.nepantla.artistas.NombresArtista
import com.project.nepantla.artistas.TipoLanzamiento

// ---------- Filtros avanzados de Biblioteca (sin Android) ----------
//
// Se aplican a las canciones y de ahí salen los álbumes y artistas que se ven. Lo que MediaStore
// no da (formato, frecuencia, portada) lo aporta el análisis de archivos (AnalisisArchivos).

enum class TipoAlbum(val titulo: String) {
    ALBUM("Álbum"), EP("EP"), SENCILLO("Sencillo"), RECOPILACION("Recopilación")
}

enum class FiltroPortada(val titulo: String) { TODAS("Todas"), CON("Con portada"), SIN("Sin portada") }

// Lo que se lee del archivo
data class PerfilArchivo(val formato: String, val tasaHz: Int, val conPortada: Boolean)

data class FiltrosAvanzados(
    val tipos: Set<TipoAlbum> = emptySet(),
    val artistaId: String? = null,
    val artistaNombre: String? = null,
    val generos: Set<String> = emptySet(),
    val anioDesde: Int? = null,
    val anioHasta: Int? = null,
    val soloFavoritos: Boolean = false,
    // Desde cuántas estrellas (Puntuar.kt); 0, las que aún no tienen ninguna. null: todas
    val estrellasDesde: Int? = null,
    val portada: FiltroPortada = FiltroPortada.TODAS,
    val formatos: Set<String> = emptySet(),
    val frecuenciasHz: Set<Int> = emptySet(),
    // No filtra canciones: cambia lo que se mira (audiolibros en vez de música)
    val soloAudiolibros: Boolean = false,
    // null: la de este teléfono y la compartida, mezcladas
    val origen: FiltroOrigen? = null
) {
    val activo: Boolean get() = this != FiltrosAvanzados()
    val cantidadActivos: Int get() = listOf(
        tipos.isNotEmpty(), artistaId != null, generos.isNotEmpty(), anioDesde != null || anioHasta != null,
        soloFavoritos, estrellasDesde != null, portada != FiltroPortada.TODAS, formatos.isNotEmpty(), frecuenciasHz.isNotEmpty(), soloAudiolibros, origen != null
    ).count { it }
    // Estos filtros necesitan leer los archivos
    val necesitaAnalisis: Boolean get() = portada != FiltroPortada.TODAS || formatos.isNotEmpty() || frecuenciasHz.isNotEmpty()
    val necesitaExtras: Boolean get() = generos.isNotEmpty() || anioDesde != null || anioHasta != null
}

// Cada filtro puesto, con cómo quedan los demás al quitarlo: las etiquetas de Biblioteca
fun etiquetasDe(f: FiltrosAvanzados): List<Pair<String, FiltrosAvanzados>> = buildList {
    if (f.soloAudiolibros) add("Audiolibros" to f.copy(soloAudiolibros = false))
    f.origen?.let { add(it.titulo to f.copy(origen = null)) }
    f.tipos.sorted().forEach { add(it.titulo to f.copy(tipos = f.tipos - it)) }
    if (f.artistaId != null) add((f.artistaNombre ?: "Un artista") to f.copy(artistaId = null, artistaNombre = null))
    f.generos.forEach { add(it to f.copy(generos = f.generos - it)) }
    if (f.anioDesde != null || f.anioHasta != null) add(
        when { f.anioHasta == null -> "Desde ${f.anioDesde}"; f.anioDesde == null -> "Hasta ${f.anioHasta}"; f.anioDesde == f.anioHasta -> "${f.anioDesde}"; else -> "${f.anioDesde} a ${f.anioHasta}" }
            to f.copy(anioDesde = null, anioHasta = null)
    )
    if (f.soloFavoritos) add("Favoritos" to f.copy(soloFavoritos = false))
    f.estrellasDesde?.let { add((when (it) { 0 -> "Sin puntuar"; 1 -> "Con estrellas"; 5 -> "5 estrellas"; else -> "$it o más estrellas" }) to f.copy(estrellasDesde = null)) }
    if (f.portada != FiltroPortada.TODAS) add(f.portada.titulo to f.copy(portada = FiltroPortada.TODAS))
    f.formatos.forEach { add(it to f.copy(formatos = f.formatos - it)) }
    f.frecuenciasHz.sorted().forEach { add(textoKhz(it) to f.copy(frecuenciasHz = f.frecuenciasHz - it)) }
}

class ContextoFiltro(
    val extras: Map<Long, ExtrasCancion>,
    val perfiles: Map<Long, PerfilArchivo>,
    val esFavorito: (Long) -> Boolean,
    val tipoDeAlbum: Map<String, TipoAlbum>,           // clave de álbum → tipo (del álbum COMPLETO)
    val cancionesDelArtista: Set<Long>? = null,         // ids de las canciones del artista elegido
    val origenes: Map<Long, String> = emptyMap(),       // las compartidas: id → teléfono (ConectarTelefonos.kt)
    val estrellas: (Long) -> Int = { 0 }
)

// Una recopilación: su Album Artist es «Various Artists» (o similar), o no tiene y hay varios intérpretes
fun clasificarAlbum(g: GrupoAlbum): TipoAlbum {
    val albumArtists = g.pistas.mapNotNull { it.artistaAlbum?.takeIf { a -> a.isNotBlank() } }
    val recopilacion = if (albumArtists.isNotEmpty()) albumArtists.any { NombresArtista.esVarios(it) }
    else g.pistas.map { NombresArtista.clave(it.artista) }.toSet().size > 1
    if (recopilacion) return TipoAlbum.RECOPILACION
    return when (ClasificadorLanzamientos.tipo(g)) {
        TipoLanzamiento.ALBUM -> TipoAlbum.ALBUM
        TipoLanzamiento.EP -> TipoAlbum.EP
        TipoLanzamiento.SENCILLO -> TipoAlbum.SENCILLO
    }
}

fun tiposDeAlbumes(albumes: List<GrupoAlbum>): Map<String, TipoAlbum> = albumes.associate { it.clave to clasificarAlbum(it) }

// Las etiquetas de género suelen traer varios valores juntos («Latin; Pop; Pop Latino»). Se
// separan por «;» y «,» (no por «/»: «Hip-Hop/Rap» es un solo género).
fun generosDe(texto: String?): List<String> =
    texto?.split(';', ',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.distinctBy { it.lowercase() } ?: emptyList()

// Cada género una sola vez (con la grafía más usada) y en cuántas canciones aparece, de más a menos
fun contarGeneros(extras: Collection<ExtrasCancion>): List<Pair<String, Int>> {
    val veces = HashMap<String, Int>()
    val grafia = HashMap<String, HashMap<String, Int>>()
    for (e in extras) for (g in generosDe(e.genero)) {
        val k = g.lowercase()
        veces[k] = (veces[k] ?: 0) + 1
        grafia.getOrPut(k) { HashMap() }.merge(g, 1, Int::plus)
    }
    return veces.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .map { (k, n) -> (grafia[k]!!.entries.maxWithOrNull(compareBy<Map.Entry<String, Int>>({ it.value }, { if (it.key.first().isUpperCase()) 1 else 0 }))!!.key) to n }
}

fun FiltrosAvanzados.coincide(c: Cancion, ctx: ContextoFiltro): Boolean {
    if (!coincideOrigen(origen, c.id in ctx.origenes)) return false
    if (tipos.isNotEmpty() && ctx.tipoDeAlbum[c.identidadAlbum] !in tipos) return false
    if (artistaId != null && ctx.cancionesDelArtista?.contains(c.id) != true) return false
    if (soloFavoritos && !ctx.esFavorito(c.id)) return false
    if (estrellasDesde != null) { val n = ctx.estrellas(c.id); if (if (estrellasDesde == 0) n != 0 else n < estrellasDesde) return false }
    if (generos.isNotEmpty()) {
        val propios = generosDe(ctx.extras[c.id]?.genero)
        if (generos.none { f -> propios.any { it.equals(f, ignoreCase = true) } }) return false
    }
    if (anioDesde != null || anioHasta != null) {
        val a = ctx.extras[c.id]?.anio ?: 0
        if (a <= 0) return false
        if (anioDesde != null && a < anioDesde) return false
        if (anioHasta != null && a > anioHasta) return false
    }
    if (necesitaAnalisis) {
        val p = ctx.perfiles[UrisCanciones.archivoDe(c.id)] ?: return false // aún sin analizar: no se puede afirmar que coincide
        when (portada) { FiltroPortada.CON -> if (!p.conPortada) return false; FiltroPortada.SIN -> if (p.conPortada) return false; else -> {} }
        if (formatos.isNotEmpty() && formatos.none { it.equals(p.formato, ignoreCase = true) }) return false
        if (frecuenciasHz.isNotEmpty() && p.tasaHz !in frecuenciasHz) return false
    }
    return true
}

fun filtrarCanciones(canciones: List<Cancion>, f: FiltrosAvanzados, ctx: ContextoFiltro): List<Cancion> =
    if (!f.activo) canciones else canciones.filter { f.coincide(it, ctx) }

// Los álbumes con lo que quede de sus pistas; los que se quedan sin pistas desaparecen
fun filtrarAlbumes(albumes: List<GrupoAlbum>, f: FiltrosAvanzados, ctx: ContextoFiltro): List<GrupoAlbum> {
    if (!f.activo) return albumes
    return albumes.mapNotNull { g ->
        val quedan = g.pistas.filter { f.coincide(it, ctx) }
        when {
            quedan.isEmpty() -> null
            quedan.size == g.pistas.size -> g
            else -> GrupoAlbum(g.clave, g.nombre, quedan)
        }
    }
}

// Frecuencias que se ofrecen, en Hz
val FRECUENCIAS_COMUNES_HZ = listOf(44_100, 48_000, 88_200, 96_000, 176_400, 192_000, 352_800, 384_000)
