package com.project.nepantla

import android.content.Context
import com.project.nepantla.busqueda.Normalizacion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ln1p
import kotlin.math.log2
import kotlin.math.sqrt

// ---------- Canciones parecidas (0.28.0) ----------
//
// `cancionesParecidas(context, id)` es lo que llama la interfaz. Compara cinco cosas y da de 0 a 1:
//
//   BPM         cerca del mismo ritmo; al doble o a la mitad también, algo menos
//   Tonalidad   que suenen bien juntas (rueda Camelot)
//   Energía     igual de intensas
//   Género      comparten alguno
//   Historial   las escuchas en los mismos meses, y las escuchas más
//
// BPM y tonalidad cuentan según su confianza. Lo que no se sabe de la canción de partida no se compara; lo que no
// se sabe de la otra cuenta como poco parecido, para que no gane una canción por no tener datos.

enum class RasgoParecido(val peso: Double) { BPM(0.25), TONALIDAD(0.20), ENERGIA(0.25), GENERO(0.20), HISTORIAL(0.10) }

class DatosParecido(
    val cancion: Cancion, val musica: PerfilMusical = PerfilMusical(), val generos: Set<String> = emptySet(),
    val veces: Int = 0, val meses: Set<String> = emptySet()
)

// `rasgos`: cuánto se parece en cada cosa (solo las que se pudieron comparar), para decir por qué salió
class Parecida(val cancion: Cancion, val puntos: Double, val rasgos: Map<RasgoParecido, Double>)

private const val SIN_DATO = 0.25

// Distancia en octavas: 0.15 ≈ 11 %. Al doble o a la mitad se cuenta igual, con descuento: el detector también se
// equivoca así
fun parecidoBpm(a: Double, b: Double): Double {
    fun cerca(octavas: Double) = (1 - abs(octavas) / 0.15).coerceAtLeast(0.0)
    val d = log2(b / a)
    return maxOf(cerca(d), 0.8 * cerca(d - 1), 0.8 * cerca(d + 1))
}

// `fuera`: las que no pueden salir, ni en otro disco
fun parecidas(
    de: DatosParecido, candidatas: Collection<DatosParecido>, limite: Int = 30, porArtista: Int = 3, fuera: Set<Long> = emptySet()
): List<Parecida> {
    val maxVeces = candidatas.maxOfOrNull { it.veces } ?: 0
    fun clave(c: Cancion) = Normalizacion.normalizar(c.titulo) to Normalizacion.normalizar(c.artista)
    val suClave = clave(de.cancion)

    fun comparar(o: DatosParecido): Parecida? {
        val rasgos = LinkedHashMap<RasgoParecido, Double>()
        var suma = 0.0
        var pesos = 0.0
        // `suyo` null = no se sabe de la candidata
        fun contar(r: RasgoParecido, confianza: Double, suyo: Double?) {
            val peso = r.peso * confianza.coerceIn(0.2, 1.0)
            pesos += peso
            suma += peso * (suyo ?: SIN_DATO)
            if (suyo != null) rasgos[r] = suyo
        }
        fun juntas(a: Dato<*>, b: Dato<*>?) = sqrt(a.confianza * (b?.confianza ?: a.confianza))
        de.musica.bpm?.let { a -> contar(RasgoParecido.BPM, juntas(a, o.musica.bpm), o.musica.bpm?.let { parecidoBpm(a.valor, it.valor) }) }
        de.musica.tonalidad?.let { a -> contar(RasgoParecido.TONALIDAD, juntas(a, o.musica.tonalidad), o.musica.tonalidad?.valor?.compatibleCon(a.valor)) }
        de.musica.energia?.let { a -> contar(RasgoParecido.ENERGIA, 1.0, o.musica.energia?.let { (1 - abs(it - a) / 0.4).coerceAtLeast(0.0) }) }
        if (de.generos.isNotEmpty()) contar(
            RasgoParecido.GENERO, 1.0,
            o.generos.takeIf { it.isNotEmpty() }?.let { g -> (g intersect de.generos).size.toDouble() / minOf(g.size, de.generos.size) }
        )
        // Sin nada que comparar además del historial no se inventa un parecido
        if (pesos == 0.0) return null
        if (maxVeces > 0) {
            val meses = if (de.meses.isEmpty()) 0.0 else (o.meses intersect de.meses).size.toDouble() / de.meses.size
            contar(RasgoParecido.HISTORIAL, 1.0, 0.6 * meses + 0.4 * ln1p(o.veces.toDouble()) / ln1p(maxVeces.toDouble()))
        }
        return Parecida(o.cancion, suma / pesos, rasgos)
    }

    val artistas = HashMap<String, Int>()
    val vistas = hashSetOf(suClave)
    if (fuera.isNotEmpty()) candidatas.forEach { if (it.cancion.id in fuera) vistas += clave(it.cancion) }
    return candidatas.asSequence().filter { it.cancion.id != de.cancion.id && it.cancion.id !in fuera }.mapNotNull(::comparar)
        .sortedWith(compareByDescending<Parecida> { it.puntos }.thenBy { it.cancion.id })
        // La misma canción en otro disco no es «parecida», y un artista no llena la lista
        .filter { p -> clave(p.cancion).let { k -> vistas.add(k) && artistas.merge(k.second, 1, Int::plus)!! <= porArtista } }
        .take(limite).toList()
}

// Lo que se sabe de cada canción de la biblioteca, para compararlas. Sin las que no se pueden abrir. En un hilo de fondo
fun datosParaComparar(context: Context): List<DatosParecido> {
    val t = BibliotecaCompartida.fuente(context).tablas
    val perfiles = perfilesMusicales(context)
    val generos = t.generos()
    val veces = Historial.veces(context)
    val meses = HashMap<Long, MutableSet<String>>()
    Historial.porMeses(context).forEach { (mes, escuchas) -> escuchas.keys.forEach { meses.getOrPut(it) { HashSet() } += mes } }
    val rotas = cancionesRotas(t)
    return BibliotecaCompartida.de(context).estado.value.datos.unicas.filter { UrisCanciones.archivoDe(it.id) !in rotas }.map { c ->
        DatosParecido(
            c, perfiles[c.id] ?: PerfilMusical(), generosDe(generos[c.id]).mapTo(HashSet()) { Normalizacion.normalizar(it) }, veces[c.id] ?: 0, meses[c.id].orEmpty()
        )
    }
}

// Las más parecidas a la canción `id`, de más a menos. Vacía si no está en la biblioteca, no se puede abrir o no se
// sabe nada de ella
suspend fun cancionesParecidas(
    context: Context, id: Long, limite: Int = 30, porArtista: Int = 3, fuera: Set<Long> = emptySet()
): List<Parecida> = withContext(Dispatchers.IO) {
    val datos = datosParaComparar(context)
    val de = datos.firstOrNull { it.cancion.id == id } ?: return@withContext emptyList()
    withContext(Dispatchers.Default) { parecidas(de, datos, limite, porArtista, fuera) }
}

// Las que no se pueden abrir o decodificar
fun cancionesRotas(t: TablasBiblioteca): Set<Long> =
    t.danados().filter { (_, r) -> r.motivo == MotivoDano.NO_ABRE || r.motivo == MotivoDano.NO_SE_DECODIFICA }.mapTo(HashSet()) { it.first.id }
