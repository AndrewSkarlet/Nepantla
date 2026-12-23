package com.project.nepantla.artistas

import com.project.nepantla.Cancion
import com.project.nepantla.GrupoAlbum
import com.project.nepantla.busqueda.Normalizacion
import com.project.nepantla.identidadAlbum

// ---------- Biblioteca de artistas: identidad, crédito y resolución ----------
//
// Cinco cosas distintas, nunca mezcladas:
//  1. CRÉDITO ORIGINAL — el texto de MediaStore (`Cancion.artista`, `Cancion.artistaAlbum`). No se toca.
//  2. IDENTIDAD — un artista de la biblioteca (`Artista`), una sola vez por clave normalizada.
//  3. PARTICIPANTES IDENTIFICADOS — las identidades que la resolución encuentra dentro de un crédito.
//  4. PARTICIPANTES SIN RESOLVER — partes del texto sin evidencia: se conservan como texto, NO se
//     convierten en identidades.
//  5. ALBUM ARTIST — se resuelve igual que un crédito y decide de quién es el álbum (discografía),
//     pero no excluye a los demás intérpretes de sus canciones.
//
// La resolución es una capa que RELACIONA créditos con identidades; nunca reescribe los metadatos.
//
// Cómo se decide si un texto como «Cachirula, Loojan, Doony Graff» es una colaboración o un nombre
// colectivo («Earth, Wind & Fire»): por EVIDENCIA, nunca por parecido de texto.
//  · Evidencia individual: hay canciones o álbumes acreditados solo a ese nombre.
//  · Evidencia externa: una coincidencia fiable de MusicBrainz (la aporta quien llama).
//  · Evidencia secundaria: aparece en 2 o más combinaciones distintas y con 3 o más compañeros
//    distintos (así se reconoce a quien nunca aparece solo, como Loojan). Con menos, es AMBIGUO y
//    no se resuelve.
// Si ninguna parte tiene evidencia, el crédito completo queda como UNA entrada «no verificada»
// con su nombre original (no se parte ni se inventa nada). Dos créditos así con EXACTAMENTE las
// mismas partes, en cualquier orden («A & B» y «B & A»), son la misma entrada; cada canción
// conserva su crédito original. Los nombres colectivos conocidos y los
// declarados a mano se protegen aunque sus integrantes aparezcan sueltos.

object NombresArtista {
    private val VARIOS = setOf(
        "various artists", "various artist", "various", "varios artistas", "varios", "va", "v a",
        "artistas varios", "varios interpretes"
    )

    // Nombres colectivos conocidos que llevan comas o «&»: no se dividen jamás
    private val COLECTIVOS_CONOCIDOS = setOf(
        "earth wind fire", "tyler the creator", "crosby stills nash young", "emerson lake palmer",
        "peter paul and mary", "florence the machine"
    )

    fun clave(nombre: String?): String = Normalizacion.normalizar(nombre.orEmpty())

    fun esVarios(nombre: String?): Boolean = clave(nombre) in VARIOS

    fun esColectivoConocido(nombre: String?): Boolean = clave(nombre) in COLECTIVOS_CONOCIDOS

    // Separadores: coma y punto y coma; y «&», «/», «+», «feat.», «ft.», «with», «con», «y», «and», «x»,
    // «vs» SOLO con espacios alrededor. La barra pegada no separa: «K/DA» y «AC/DC» son un nombre.
    private val SEPARADORES = Regex(
        """\s*[,;]\s*|\s+(?:&|/|\+|feat\.?|ft\.?|featuring|with|con|y|and|x|vs\.?)\s+""",
        RegexOption.IGNORE_CASE
    )
    private val ENTRE_PARENTESIS = Regex(
        """\s*[(\[]\s*(?:feat\.?|ft\.?|featuring|with|con)\s+([^)\]]*)[)\]]""",
        RegexOption.IGNORE_CASE
    )

    // Las partes de un crédito, solo para RELACIONAR con identidades (nunca crean artistas por sí solas)
    fun partes(credito: String): List<String> =
        credito.replace(ENTRE_PARENTESIS) { " feat. " + it.groupValues[1] }
            .split(SEPARADORES).map { it.trim() }.filter { it.isNotEmpty() }
}

// Correcciones manuales (futuras): alias → clave canónica, y nombres que son un solo nombre completo
interface CorreccionesArtistas {
    fun canonica(clave: String): String?
    fun esNombreCompleto(clave: String): Boolean = false
}

object SinCorrecciones : CorreccionesArtistas {
    override fun canonica(clave: String): String? = null
}

class CorreccionesEnMemoria(
    private val alias: Map<String, String> = emptyMap(),
    private val nombresCompletos: Set<String> = emptySet()
) : CorreccionesArtistas {
    override fun canonica(clave: String): String? = alias[clave]
    override fun esNombreCompleto(clave: String): Boolean = clave in nombresCompletos
}

// Por qué se reconoce a un artista como identidad
enum class Evidencia {
    INDIVIDUAL,      // tiene canciones o álbumes acreditados solo a él
    MUSICBRAINZ,     // una coincidencia fiable de MusicBrainz
    COLABORACIONES,  // aparece en varias combinaciones distintas (nunca solo)
    NOMBRE_COMPLETO, // nombre colectivo conocido o declarado a mano
    NINGUNA          // crédito completo sin evidencia sobre sus partes: «no verificado»
}

enum class TipoCredito {
    INDIVIDUAL,            // un solo nombre
    COLABORACION,          // varios nombres y al menos uno con evidencia
    ENTERO_NO_VERIFICADO,  // varios nombres sin evidencia en ninguno: se conserva entero
    VARIOS_ARTISTAS        // «Various Artists» y equivalentes: no es un artista
}

class Participante(val clave: String, val texto: String)

// Un nombre que aparece en créditos pero sin evidencia suficiente para ser identidad. Es lo que se
// puede confirmar después con una fuente externa (MusicBrainz); mientras tanto sigue siendo texto.
class CandidatoSinResolver(
    val clave: String,
    val nombre: String,
    val creditos: Int,            // en cuántas canciones aparece
    val albumes: List<String>     // títulos de álbum donde aparece (hasta 3), solo para desempatar
)

// La lectura de un crédito original (de pista o de Album Artist)
class CreditoResuelto(
    val textoOriginal: String,
    val tipo: TipoCredito,
    val participantes: List<Participante>,   // identidades encontradas, en el orden del texto
    val sinResolver: List<String>            // partes sin evidencia, tal como están escritas
) {
    // Cuántos intérpretes nombra (los no resueltos también cuentan)
    val interpretes: Int get() = participantes.size + sinResolver.size
}

class Artista(
    val id: String,                       // estable: «n:» + nombre normalizado; es la clave de navegación
    val clave: String,                    // el nombre normalizado
    val nombre: String,                   // cómo se muestra (la grafía más frecuente, o el texto original)
    val canciones: List<Cancion>,         // pistas donde tiene crédito de interpretación (solo, en colaboración o invitado)
    val albumes: List<GrupoAlbum>,        // álbumes de los que es dueño según el Album Artist
    val apareceEn: List<Cancion>,         // sus pistas en álbumes de otros: colaboraciones, participaciones y recopilaciones
    val evidencia: Evidencia = Evidencia.INDIVIDUAL,
    val verificado: Boolean = true        // false: crédito completo cuya identidad no está verificada
) {
    val cantidadCanciones: Int get() = canciones.size
}

class BibliotecaArtistas(
    val artistas: List<Artista>,
    // Cada texto de crédito (de pista o de Album Artist) tal como está en MediaStore → su resolución
    val creditos: Map<String, CreditoResuelto> = emptyMap(),
    private val duenos: Map<String, List<String>> = emptyMap(),              // clave de álbum → claves de sus dueños
    private val creditosDeAlbum: Map<String, CreditoResuelto> = emptyMap(),  // clave de álbum → su Album Artist resuelto
    // Nombres sin resolver, de más a menos frecuentes: candidatos a confirmar con evidencia externa
    val candidatos: List<CandidatoSinResolver> = emptyList()
) {
    val porId: Map<String, Artista> = artistas.associateBy { it.id }
    // Para pasar de un nombre mostrado (búsqueda) al artista. Los nombres mostrados son únicos:
    // salen de claves normalizadas distintas.
    val porNombre: Map<String, Artista> = artistas.associateBy { it.nombre }

    fun credito(c: Cancion): CreditoResuelto =
        creditos[c.artista] ?: CreditoResuelto(c.artista, TipoCredito.VARIOS_ARTISTAS, emptyList(), emptyList())

    fun creditoDeAlbum(c: Cancion): CreditoResuelto? = creditosDeAlbum[c.identidadAlbum]

    fun duenosDeAlbum(c: Cancion): List<String> = duenos[c.identidadAlbum].orEmpty()

    companion object {
        val VACIA = BibliotecaArtistas(emptyList())
        fun idDe(clave: String) = "n:$clave"
    }
}

// `albumes` agrupa todas las canciones de la biblioteca (es de donde se leen); `canciones` se
// conserva por compatibilidad. `evidenciaExterna(clave)`: coincidencia fiable de MusicBrainz.
@Suppress("UNUSED_PARAMETER")
fun agruparArtistas(
    canciones: List<Cancion>,
    albumes: List<GrupoAlbum>,
    correcciones: CorreccionesArtistas = SinCorrecciones,
    evidenciaExterna: (String) -> Boolean = { false }
): BibliotecaArtistas {
    fun claveDe(texto: String): String {
        val c = NombresArtista.clave(texto)
        val base = c.ifEmpty { texto.trim().lowercase() } // nombres solo con símbolos («???») no se pierden
        return correcciones.canonica(base) ?: base
    }

    fun esNombreCompleto(texto: String): Boolean {
        val c = NombresArtista.clave(texto)
        return NombresArtista.esColectivoConocido(texto) || correcciones.esNombreCompleto(c)
    }

    // Por canción y varias veces, con los mismos textos: se decide una vez cada uno
    val utiles = HashMap<String, Boolean>()
    fun util(texto: String?) = !texto.isNullOrBlank() && utiles.getOrPut(texto) { !NombresArtista.esVarios(texto) }

    // 1. Qué textos de crédito existen (de pista y de Album Artist) y cuántas veces
    val apariciones = LinkedHashMap<String, Int>()
    for (g in albumes) for (c in g.pistas) {
        if (util(c.artista)) apariciones.merge(c.artista, 1, Int::plus)
        if (util(c.artistaAlbum)) apariciones.merge(c.artistaAlbum!!, 1, Int::plus)
    }

    // 2. Cada texto, en partes (salvo los nombres completos protegidos)
    class Lectura(val partes: List<String>, val claves: List<String>)
    val lecturas = HashMap<String, Lectura>()
    fun leer(texto: String): Lectura = lecturas.getOrPut(texto) {
        val brutas = if (esNombreCompleto(texto)) listOf(texto.trim()) else NombresArtista.partes(texto).ifEmpty { listOf(texto.trim()) }
        val vistas = LinkedHashMap<String, String>() // sin repetir al mismo artista dentro de un crédito
        for (p in brutas) vistas.putIfAbsent(claveDe(p), p)
        Lectura(vistas.values.toList(), vistas.keys.toList())
    }

    // 3. Evidencia de cada nombre
    val solo = HashSet<String>()
    val firmas = HashMap<String, HashSet<Set<String>>>()
    val companeros = HashMap<String, HashSet<String>>()
    for (texto in apariciones.keys) {
        val l = leer(texto)
        if (l.claves.size == 1) solo += l.claves[0]
        else {
            val firma = l.claves.toSet()
            for (k in l.claves) {
                firmas.getOrPut(k) { HashSet() } += firma
                companeros.getOrPut(k) { HashSet() } += (firma - k)
            }
        }
    }
    fun evidenciaDe(k: String): Evidencia? = when {
        k in solo -> Evidencia.INDIVIDUAL
        evidenciaExterna(k) -> Evidencia.MUSICBRAINZ
        (firmas[k]?.size ?: 0) >= 2 && (companeros[k]?.size ?: 0) >= 3 -> Evidencia.COLABORACIONES
        else -> null
    }

    // 4. Resolución de cada crédito
    val creditos = LinkedHashMap<String, CreditoResuelto>()
    val clavesEnteras = HashSet<String>()      // identidades que son un crédito completo sin evidencia
    val clavesProtegidas = HashSet<String>()   // nombres completos protegidos
    fun resolver(texto: String): CreditoResuelto = creditos.getOrPut(texto) {
        val l = leer(texto)
        if (l.claves.size == 1) {
            if (esNombreCompleto(texto)) clavesProtegidas += l.claves[0]
            return@getOrPut CreditoResuelto(texto, TipoCredito.INDIVIDUAL, listOf(Participante(l.claves[0], l.partes[0])), emptyList())
        }
        val conEvidencia = l.claves.indices.filter { evidenciaDe(l.claves[it]) != null }
        if (conEvidencia.isEmpty()) {
            // La misma colaboración en otro orden es la MISMA entrada: se usa el conjunto de partes.
            // El «&» no sobrevive a la normalización, así que nunca choca con el nombre de otro artista.
            val entera = l.claves.sorted().joinToString(" & ")
            clavesEnteras += entera
            CreditoResuelto(texto, TipoCredito.ENTERO_NO_VERIFICADO, listOf(Participante(entera, texto.trim())), emptyList())
        } else {
            CreditoResuelto(
                texto, TipoCredito.COLABORACION,
                conEvidencia.map { Participante(l.claves[it], l.partes[it]) },
                l.partes.filterIndexed { i, _ -> i !in conEvidencia }
            )
        }
    }
    for (texto in apariciones.keys) resolver(texto)

    // 5. Nombre que se muestra: la grafía más usada de cada identidad
    val grafias = HashMap<String, HashMap<String, Int>>()
    for ((texto, veces) in apariciones) for (p in creditos.getValue(texto).participantes) {
        grafias.getOrPut(p.clave) { HashMap() }.merge(p.texto, veces, Int::plus)
    }
    fun nombreDe(k: String): String = grafias[k]?.entries
        ?.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenByDescending { it.key.first().isUpperCase() }.thenBy { it.key })
        ?.first()?.key ?: k

    // 6. Dueños de cada álbum (Album Artist) y reparto de canciones
    val duenos = HashMap<String, List<String>>()
    val creditosDeAlbum = HashMap<String, CreditoResuelto>()
    val propias = LinkedHashMap<String, LinkedHashMap<Long, Cancion>>()
    val aparece = LinkedHashMap<String, LinkedHashMap<Long, Cancion>>()
    val albumesDe = LinkedHashMap<String, ArrayList<GrupoAlbum>>()
    class Candidato(var nombre: String, val canciones: LinkedHashSet<Long> = LinkedHashSet(), val albumes: LinkedHashSet<String> = LinkedHashSet())
    val candidatosPorClave = LinkedHashMap<String, Candidato>()

    for (g in albumes) {
        val textosAa = g.pistas.mapNotNull { it.artistaAlbum?.takeIf { a -> a.isNotBlank() } }
        val participantesPorPista = g.pistas.map { c ->
            if (util(c.artista)) creditos.getValue(c.artista).participantes.map { it.clave } else emptyList()
        }
        val dueños: List<String> = when {
            textosAa.isNotEmpty() -> {
                val dominante = textosAa.groupingBy { it }.eachCount().maxByOrNull { it.value }!!.key
                if (NombresArtista.esVarios(dominante)) emptyList()
                else resolver(dominante).also { creditosDeAlbum[g.clave] = it }.participantes.map { it.clave }
            }
            // Sin Album Artist: los que cantan en TODAS las pistas (un álbum de varios intérpretes es una recopilación)
            else -> participantesPorPista.filter { it.isNotEmpty() }
                .reduceOrNull { a, b -> a.filter { it in b } }.orEmpty()
        }.distinct()
        duenos[g.clave] = dueños
        for (d in dueños) albumesDe.getOrPut(d) { ArrayList() } += g

        g.pistas.forEachIndexed { i, c ->
            if (util(c.artista)) for (texto in creditos.getValue(c.artista).sinResolver) {
                val k = claveDe(texto)
                val cand = candidatosPorClave.getOrPut(k) { Candidato(texto) }
                cand.canciones += c.id
                if (cand.albumes.size < 3 && g.nombre.isNotBlank()) cand.albumes += g.nombre
            }
            for (p in participantesPorPista[i].distinct()) {
                propias.getOrPut(p) { LinkedHashMap() }.putIfAbsent(c.id, c)
                // «Aparece en»: su participación en un álbum que no es suyo (colaboración, invitado o recopilación)
                if (p !in dueños) aparece.getOrPut(p) { LinkedHashMap() }.putIfAbsent(c.id, c)
            }
        }
    }

    // 7. Las identidades
    val claves = LinkedHashSet<String>().apply {
        creditos.values.forEach { cr -> cr.participantes.forEach { add(it.clave) } }
    }
    val artistas = claves.map { k ->
        val ev = evidenciaDe(k)
        val enteroSinEvidencia = k in clavesEnteras && ev == null
        Artista(
            id = BibliotecaArtistas.idDe(k),
            clave = k,
            nombre = nombreDe(k),
            canciones = propias[k]?.values?.toList().orEmpty(),
            albumes = albumesDe[k].orEmpty().sortedBy { it.nombre.lowercase() },
            apareceEn = aparece[k]?.values?.toList().orEmpty(),
            evidencia = when {
                k in clavesProtegidas -> Evidencia.NOMBRE_COMPLETO
                enteroSinEvidencia -> Evidencia.NINGUNA
                else -> ev ?: Evidencia.NINGUNA
            },
            verificado = !enteroSinEvidencia
        )
    }.map { it to Normalizacion.normalizar(it.nombre) }   // la clave se normaliza una vez por artista
        .sortedWith(compareBy<Pair<Artista, String>> { it.second }.thenBy { it.first.id })
        .map { it.first }

    val candidatos = candidatosPorClave.entries
        .filter { (k, _) -> k !in claves } // los Album Artist sin resolver (sin pista) no cuentan
        .map { (k, v) -> CandidatoSinResolver(k, v.nombre, v.canciones.size, v.albumes.toList()) }
        .sortedWith(compareByDescending<CandidatoSinResolver> { it.creditos }.thenBy { it.clave })

    return BibliotecaArtistas(artistas, creditos, duenos, creditosDeAlbum, candidatos)
}
