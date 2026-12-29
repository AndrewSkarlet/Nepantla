package com.project.nepantla

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.project.nepantla.busqueda.Normalizacion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.random.Random

// ---------- Playlists automáticas (0.30.0 #3) ----------
//
// Salen del historial (Historial), del análisis (PerfilMusical) o de los dos. Una sin canciones suficientes no sale:
// sin analizar no hay «Con energía», y sin escuchas no hay «En repetición».
//
// Las del análisis cambian cada día (la semilla es la fecha), y van en un orden en que cada canción se lleva bien con
// la anterior por ritmo y tonalidad. Energía alta o baja es comparada con tu biblioteca, no con un número fijo.

// `clave`: no cambiarla, el EQ de la playlist se guarda con ella
enum class PlaylistAutomatica(val clave: String, val titulo: String, val detalle: String) {
    TU_MEZCLA("auto:mezcla", "Tu mezcla", "Se parecen a lo que más escuchas"),
    EN_REPETICION("auto:repeticion", "En repetición", "Lo que más has escuchado últimamente"),
    REDESCUBRE("auto:redescubre", "Redescubre", "Las escuchabas mucho y las dejaste"),
    SIN_ESCUCHAR("auto:sin_escuchar", "Sin escuchar", "Aún no las has puesto, las más nuevas primero"),
    CON_ENERGIA("auto:energia", "Con energía", "Las más intensas de tu música"),
    TRANQUILAS("auto:tranquilas", "Tranquilas", "Las más suaves de tu música"),
    PARA_CORRER("auto:correr", "Para correr", "De 150 a 185 pasos por minuto");

    companion object {
        fun deClave(clave: String): PlaylistAutomatica? = entries.firstOrNull { it.clave == clave }
    }
}

const val MINIMO_AUTOMATICA = 8
const val MAXIMO_AUTOMATICA = 50
private const val POR_ARTISTA = 5
private const val VECES_PARA_REDESCUBRIR = 3
private const val CONFIANZA_MINIMA = 0.3
private val PASOS_AL_CORRER = 150.0..185.0

// `recientes`: cuántas veces sonó cada una este mes y el anterior
fun armarPlaylists(datos: List<DatosParecido>, recientes: Map<Long, Int>, dia: Long): Map<PlaylistAutomatica, List<Cancion>> {
    val listas = PlaylistAutomatica.entries.associateWith { p ->
        when (p) {
            PlaylistAutomatica.TU_MEZCLA -> tuMezcla(datos, recientes, dia)
            PlaylistAutomatica.EN_REPETICION -> datos.filter { (recientes[it.cancion.id] ?: 0) >= 2 }.sortedByDescending { recientes[it.cancion.id] }
            PlaylistAutomatica.REDESCUBRE ->
                datos.filter { it.veces >= VECES_PARA_REDESCUBRIR && it.cancion.id !in recientes }.sortedByDescending { it.veces }
            PlaylistAutomatica.SIN_ESCUCHAR -> datos.filter { it.veces == 0 }.sortedByDescending { it.cancion.fechaAgregada }
            PlaylistAutomatica.CON_ENERGIA -> delDia(tercio(datos, intenso = true), dia)
            PlaylistAutomatica.TRANQUILAS -> delDia(tercio(datos, intenso = false), dia)
            PlaylistAutomatica.PARA_CORRER -> delDia(datos.filter(::sirveParaCorrer).sortedByDescending { it.musica.energia ?: 0.0 }, dia)
        }.let(::variadas).take(MAXIMO_AUTOMATICA).map { it.cancion }
    }
    return listas.filterValues { it.size >= MINIMO_AUTOMATICA }
}

// Un tercio de las analizadas: el más intenso o el más tranquilo, empezando por la que más lo es
private fun tercio(datos: List<DatosParecido>, intenso: Boolean): List<DatosParecido> {
    val todas = datos.filter { it.musica.energia != null }.sortedBy { it.musica.energia }
    return (if (intenso) todas.asReversed() else todas).take(todas.size / 3)
}

// Un paso por golpe, o dos en las lentas
private fun sirveParaCorrer(d: DatosParecido): Boolean {
    val bpm = d.musica.bpm?.takeIf { it.confianza >= CONFIANZA_MINIMA }?.valor ?: return false
    return bpm in PASOS_AL_CORRER || bpm * 2 in PASOS_AL_CORRER
}

// Lo parecido a las cinco que más has escuchado, sin ellas ni lo que ya suena seguido
private fun tuMezcla(datos: List<DatosParecido>, recientes: Map<Long, Int>, dia: Long): List<DatosParecido> {
    val gustos = datos.filter { it.cancion.id in recientes }.sortedByDescending { recientes[it.cancion.id] }.take(5)
    if (gustos.isEmpty()) return emptyList()
    val seguido = recientes.filterValues { it >= 3 }.keys + gustos.map { it.cancion.id }
    val puntos = HashMap<Long, Double>()
    for (g in gustos) for (p in parecidas(g, datos, limite = MAXIMO_AUTOMATICA, fuera = seguido)) puntos.merge(p.cancion.id, p.puntos, ::maxOf)
    return delDia(datos.filter { it.cancion.id in puntos }.sortedByDescending { puntos[it.cancion.id] }, dia)
}

// De las mejores, unas cada día, encadenadas
private fun delDia(mejores: List<DatosParecido>, dia: Long): List<DatosParecido> =
    encadenar(variadas(mejores).take(MAXIMO_AUTOMATICA * 2).shuffled(Random(dia)).take(MAXIMO_AUTOMATICA))

// Ni la misma canción en otro disco ni un artista que lo llena todo
private fun variadas(datos: List<DatosParecido>): List<DatosParecido> {
    val vistas = HashSet<Pair<String, String>>()
    val artistas = HashMap<String, Int>()
    return datos.filter { d ->
        val artista = Normalizacion.normalizar(d.cancion.artista)
        vistas.add(Normalizacion.normalizar(d.cancion.titulo) to artista) && artistas.merge(artista, 1, Int::plus)!! <= POR_ARTISTA
    }
}

// Detrás de cada una, la que mejor sigue por ritmo y tonalidad. Sin esos datos, queda como venía
fun encadenar(datos: List<DatosParecido>): List<DatosParecido> {
    val faltan = datos.toMutableList()
    val r = ArrayList<DatosParecido>(datos.size)
    while (faltan.isNotEmpty()) {
        val a = r.lastOrNull()?.musica
        val i = if (a == null) 0 else faltan.indices.maxBy { i ->
            val b = faltan[i].musica
            val ritmo = a.bpm?.let { x -> b.bpm?.let { y -> parecidoBpm(x.valor, y.valor) } } ?: 0.0
            val tono = a.tonalidad?.let { x -> b.tonalidad?.valor?.compatibleCon(x.valor) } ?: 0.0
            ritmo + tono
        }
        r += faltan.removeAt(i)
    }
    return r
}

// Lo que usa la interfaz
object PlaylistsAutomaticas {
    // Solo las que tienen canciones suficientes. Vacío hasta la primera llamada a `actualizar`
    var listas by mutableStateOf<Map<PlaylistAutomatica, List<Cancion>>>(emptyMap())
        private set

    // La «Mezcla de hoy»: la arma Inicio, que es donde está
    var deHoy by mutableStateOf<List<Cancion>>(emptyList())

    fun canciones(clave: String): List<Cancion>? = if (clave == LISTA_DE_HOY) deHoy else PlaylistAutomatica.deClave(clave)?.let { listas[it].orEmpty() }

    // Lee la base y el historial y las vuelve a armar (fuera del hilo principal)
    suspend fun actualizar(context: Context) {
        val nuevas = withContext(Dispatchers.IO) {
            bibliotecaCargada(context)
            val datos = datosParaComparar(context)
            val recientes = Historial.sumar(listOf(0, 1).map { Historial.delMes(context, Historial.mes(it)) }).mapValues { it.value.veces }.filterValues { it > 0 }
            withContext(Dispatchers.Default) { armarPlaylists(datos, recientes, LocalDate.now().toEpochDay()) }
        }
        listas = nuevas
    }
}
