package com.project.nepantla.artistas

import com.project.nepantla.Cancion
import com.project.nepantla.GrupoAlbum
import com.project.nepantla.busqueda.Normalizacion

// ---------- Biblioteca de artistas ----------
//
// Una sola entrada por artista, sin importar cuántas canciones o álbumes tenga ni cómo
// vengan escritos (mayúsculas, acentos, puntuación). No usa nada de Android.
//
// Qué es cada cosa:
//  · Artist       → el crédito de cada canción (`Cancion.artista`).
//  · Album Artist → el dueño del álbum (`Cancion.artistaAlbum`); agrupa los álbumes.
//  · Featured     → quien aparece en el crédito de una canción que no es suya: va a «Aparece en».
//  · Composer     → no agrupa artistas; llega aparte (metadatos secundarios).
//
// Reglas de identidad:
//  · Dos nombres son el mismo artista solo si son iguales una vez normalizados, o si una
//    corrección manual (futura) lo dice. NUNCA se fusiona por parecido.
//  · Los créditos no se parten a ciegas por comas, «&» o «feat.». Una cadena «A, B» solo se
//    reparte entre A y B si TODAS sus partes ya existen como artistas por sí mismas y la
//    cadena completa no es el nombre de un álbum artist (así «Earth, Wind & Fire» o
//    «Tyler, The Creator» se quedan enteros). Nunca se crean artistas a partir de partes.
//  · «Various Artists» y equivalentes no son artistas: marcan una recopilación.

object NombresArtista {
    private val VARIOS = setOf(
        "various artists", "various artist", "various", "varios artistas", "varios", "va", "v a",
        "artistas varios", "varios interpretes"
    )

    fun clave(nombre: String?): String = Normalizacion.normalizar(nombre.orEmpty())

    fun esVarios(nombre: String?): Boolean = clave(nombre) in VARIOS

    private val SEPARADORES = Regex(
        """\s*(?:,|;|/|\+|&|\bfeat\.?|\bft\.?|\bfeaturing\b|\bwith\b|\bcon\b|\by\b|\band\b|\bx\b|\bvs\.?)\s*""",
        RegexOption.IGNORE_CASE
    )

    // Las partes de un crédito, solo para ENLAZAR con artistas que ya existen
    fun partes(credito: String): List<String> =
        credito.split(SEPARADORES).map { it.trim() }.filter { it.isNotEmpty() }
}

// Correcciones manuales: qué clave debe tratarse como otra (alias → canónica). Hoy no hay
// ninguna; cuando existan se guardarán en el teléfono y se pasan aquí.
fun interface CorreccionesArtistas {
    fun canonica(clave: String): String?
}

object SinCorrecciones : CorreccionesArtistas {
    override fun canonica(clave: String): String? = null
}

class CorreccionesEnMemoria(private val alias: Map<String, String>) : CorreccionesArtistas {
    override fun canonica(clave: String): String? = alias[clave]
}

class Artista(
    val id: String,                       // estable: «n:» + nombre normalizado; es la clave de navegación
    val clave: String,                    // el nombre normalizado
    val nombre: String,                   // cómo se muestra (la grafía más frecuente)
    val canciones: List<Cancion>,         // las suyas: crédito principal
    val albumes: List<GrupoAlbum>,        // los álbumes de los que es Album Artist
    val apareceEn: List<Cancion>          // créditos suyos en álbumes de otros o en recopilaciones
) {
    val cantidadCanciones: Int get() = canciones.size
}

class BibliotecaArtistas(val artistas: List<Artista>) {
    val porId: Map<String, Artista> = artistas.associateBy { it.id }
    // Para pasar de un nombre mostrado (búsqueda) al artista. Los nombres mostrados son únicos:
    // salen de claves normalizadas distintas.
    val porNombre: Map<String, Artista> = artistas.associateBy { it.nombre }

    companion object {
        val VACIA = BibliotecaArtistas(emptyList())
        fun idDe(clave: String) = "n:$clave"
    }
}

fun agruparArtistas(
    canciones: List<Cancion>,
    albumes: List<GrupoAlbum>,
    correcciones: CorreccionesArtistas = SinCorrecciones
): BibliotecaArtistas {
    fun clave(nombre: String?): String {
        val c = NombresArtista.clave(nombre)
        return correcciones.canonica(c) ?: c
    }

    // 1. Dueño de cada álbum (Album Artist). null = recopilación o artistas variados.
    val duenoDeAlbum = HashMap<String, String?>()
    val nombresCrudos = HashMap<String, HashMap<String, Int>>() // clave → grafía → veces
    fun contar(clave: String, crudo: String) {
        if (clave.isEmpty()) return
        val m = nombresCrudos.getOrPut(clave) { HashMap() }
        m[crudo] = (m[crudo] ?: 0) + 1
    }
    for (g in albumes) {
        val albumArtists = g.pistas.mapNotNull { it.artistaAlbum?.takeIf { a -> a.isNotBlank() } }
        val dueno: String? = if (albumArtists.isNotEmpty()) {
            val crudo = albumArtists.groupingBy { it }.eachCount().maxByOrNull { it.value }!!.key
            if (NombresArtista.esVarios(crudo)) null else clave(crudo).also { contar(it, crudo) }
        } else {
            // Sin Album Artist: es del artista si todas las pistas son del mismo; si no, es una recopilación
            val claves = g.pistas.map { clave(it.artista) }.toSet()
            if (claves.size == 1 && claves.first().isNotEmpty() && !NombresArtista.esVarios(g.pistas.first().artista)) {
                claves.first()
            } else null
        }
        duenoDeAlbum[g.clave] = dueno?.takeIf { it.isNotEmpty() }
    }
    val duenos = duenoDeAlbum.values.filterNotNull().toSet()

    // 2. Créditos conocidos (para repartir «A, B» solo entre artistas que ya existen)
    val creditos = canciones.map { it.artista }.distinct()
    val conocidos = HashSet<String>().apply {
        addAll(duenos)
        creditos.filterNot { NombresArtista.esVarios(it) }.forEach { add(clave(it)) }
    }
    class Reparto(val principal: String, val otros: List<String>)
    val repartoCache = HashMap<String, Reparto?>()
    fun reparto(credito: String): Reparto? = repartoCache.getOrPut(credito) {
        val c = clave(credito)
        if (c in duenos) return@getOrPut null // el nombre completo es un álbum artist: se queda entero
        val partes = NombresArtista.partes(credito)
        if (partes.size < 2) return@getOrPut null
        val claves = partes.map { clave(it) }
        if (claves.all { it in conocidos && it != c }) Reparto(claves.first(), claves.drop(1)) else null
    }
    // Partes de un crédito que coinciden con artistas conocidos (para «Aparece en»), sin crearlos
    fun enlaces(credito: String): List<String> {
        val c = clave(credito)
        if (c in duenos) return emptyList()
        return NombresArtista.partes(credito).map { clave(it) }.filter { it.isNotEmpty() && it != c && it in conocidos }
    }

    // 3. Cada canción: de quién es y quiénes aparecen
    val propias = HashMap<String, ArrayList<Cancion>>()
    val aparece = HashMap<String, ArrayList<Cancion>>()
    val albumesDe = HashMap<String, ArrayList<GrupoAlbum>>()
    for (g in albumes) duenoDeAlbum[g.clave]?.let { albumesDe.getOrPut(it) { ArrayList() } += g }

    for (g in albumes) {
        val dueno = duenoDeAlbum[g.clave]
        for (c in g.pistas) {
            if (NombresArtista.esVarios(c.artista)) continue // una pista acreditada a «Varios artistas» no es de nadie
            val credito = c.artista
            val claveCredito = clave(credito)
            val partes = NombresArtista.partes(credito).map { clave(it) }
            val principal: String
            val extra = ArrayList<String>()
            when {
                // En el álbum de A, «A feat. B» es de A
                dueno != null && (claveCredito == dueno || dueno in partes) -> {
                    principal = dueno
                    if (claveCredito != dueno) extra += enlaces(credito).filter { it != dueno }
                }
                reparto(credito) != null -> {
                    val r = reparto(credito)!!
                    principal = r.principal
                    extra += r.otros
                }
                else -> {
                    principal = claveCredito
                    extra += enlaces(credito)
                }
            }
            if (principal.isEmpty()) continue
            propias.getOrPut(principal) { ArrayList() } += c
            if (claveCredito != principal) contar(principal, NombresArtista.partes(credito).firstOrNull { clave(it) == principal } ?: credito)
            else contar(principal, credito)
            // «Aparece en»: su crédito está en un álbum que no es suyo
            if (dueno != principal) aparece.getOrPut(principal) { ArrayList() } += c
            for (e in extra.distinct()) if (e != principal) aparece.getOrPut(e) { ArrayList() } += c
        }
    }

    // 4. Un artista por clave con al menos una canción propia o un álbum propio
    val claves = (propias.keys + albumesDe.keys).toSet()
    val artistas = claves.map { k ->
        val nombre = nombresCrudos[k]?.entries
            ?.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            ?.first()?.key ?: k
        Artista(
            id = BibliotecaArtistas.idDe(k),
            clave = k,
            nombre = nombre,
            canciones = propias[k].orEmpty().distinctBy { it.id },
            albumes = albumesDe[k].orEmpty().sortedBy { it.nombre.lowercase() },
            apareceEn = aparece[k].orEmpty().distinctBy { it.id }
        )
    }.sortedWith(compareBy<Artista> { Normalizacion.normalizar(it.nombre) }.thenBy { it.id })
    return BibliotecaArtistas(artistas)
}
