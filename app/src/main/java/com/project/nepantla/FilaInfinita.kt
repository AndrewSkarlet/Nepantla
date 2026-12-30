package com.project.nepantla

import android.content.Context
import com.project.nepantla.busqueda.Normalizacion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.random.Random

// ---------- ∞: al acabarse la fila, seguir con canciones parecidas (0.30.0 #2) ----------
//
// Al sonar la última de la fila se agregan CANCIONES_SIN_FIN parecidas a ella; entre esas se piden otras al quedar
// menos de 8 por venir (VentanaFila). Las agrega ReproductorNepantla, como a las de Continua: entran sin cortes y se ven en
// «A continuación».
//
// Es aparte del modo de repetición, y solo actúa si la fila se acaba: con «Hasta el final», y con «Continua» cuando ya
// no queda biblioteca con qué seguir (o la fila es una playlist).

const val CANCIONES_SIN_FIN = 10

fun sigueSinFin(infinita: Boolean, modo: ModoRepeticion): Boolean =
    infinita && (modo == ModoRepeticion.HASTA_EL_FINAL || modo == ModoRepeticion.CONTINUA)

// Las de la fila que no se repiten: todas, salvo que ya haya sonado media biblioteca (una muy chica se acabaría)
fun sinRepetir(fila: List<Long>, enLaBiblioteca: Int): Set<Long> = fila.takeLast(enLaBiblioteca / 2).toSet()

// `parecidas`, de más a menos. Si no alcanzan (la última no está analizada), sigue el mismo artista y después lo que
// haya, al azar: ∞ no se detiene por no saber
fun conQueSeguir(
    ultima: Cancion, parecidas: List<Cancion>, biblioteca: List<Cancion>, fuera: Set<Long>, cuantas: Int = CANCIONES_SIN_FIN, azar: Random = Random.Default
): List<Cancion> {
    fun clave(c: Cancion) = Normalizacion.normalizar(c.titulo) to Normalizacion.normalizar(c.artista)
    val vistas = biblioteca.filter { it.id in fuera }.mapTo(HashSet(), ::clave).apply { add(clave(ultima)) }
    val artista = Normalizacion.normalizar(ultima.artista)
    val (suyas, demas) = biblioteca.shuffled(azar).partition { Normalizacion.normalizar(it.artista) == artista }
    // Entre las mejores, no siempre las mismas
    val mejores = parecidas.take(cuantas * 2).shuffled(azar).take(cuantas).mapTo(HashSet()) { it.id }
    return (parecidas.asSequence().filter { it.id in mejores } + suyas + demas)
        .filter { it.id != ultima.id && it.id !in fuera && vistas.add(clave(it)) }.take(cuantas).toList()
}

// Lo que sigue a la canción `id`. Vacía: es un audiolibro, o no está en la biblioteca
suspend fun cancionesParaSeguir(context: Context, id: Long, fila: List<Long>): List<Cancion> = withContext(Dispatchers.IO) {
    val datos = bibliotecaCargada(context)
    val ultima = datos.porId[id]?.takeIf { c -> datos.audiolibros.none { it.id == c.id } } ?: return@withContext emptyList()
    val fuera = sinRepetir(fila, datos.unicas.size)
    val rotas = cancionesRotas(BibliotecaCompartida.fuente(context).tablas)
    val parecidas = cancionesParecidas(context, id, limite = CANCIONES_SIN_FIN * 2, porArtista = 2, fuera = fuera).map { it.cancion }
    conQueSeguir(ultima, parecidas, datos.unicas.filter { UrisCanciones.archivoDe(it.id) !in rotas }, fuera)
}

fun avisoDeInfinita(encendida: Boolean, modo: ModoRepeticion): String = when {
    !encendida -> "∞ apagado"
    sigueSinFin(true, modo) -> "Al acabarse la fila, siguen canciones parecidas"
    else -> "∞ no actúa mientras esté «${modo.titulo}»"
}
