package com.project.nepantla

import android.content.Context
import android.util.Log
import androidx.annotation.DrawableRes
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlinx.coroutines.runBlocking
import java.util.concurrent.Executors

// ---------- Modos de repetición (Interfaz 1.2.0 #6) ----------
//
// Seis, en el orden en que los recorre el botón. Media3 solo conoce tres: se le dice el más parecido, y el de
// verdad lo lleva ReproductorNepantla. Lo puro lo prueba ModosRepeticionTest.

// `codigo`: el que se guarda con la cola. 0, 1 y 2 son los de Media3
enum class ModoRepeticion(val titulo: String, val detalle: String, @param:DrawableRes val icono: Int, val media3: Int, val codigo: Int) {
    HASTA_EL_FINAL("Hasta el final", "Al terminar la última de la fila, se detiene", R.drawable.ic_keyboard_tab, Player.REPEAT_MODE_OFF, 0),
    UNA_Y_PARAR("Una y parar", "Termina esta canción y deja lista la siguiente", R.drawable.ic_una_y_parar, Player.REPEAT_MODE_OFF, 3),
    REPETIR_LISTA("Repetir lista", "Al terminar la última, vuelve a la primera", R.drawable.ic_repeat, Player.REPEAT_MODE_ALL, 2),
    CONTINUA("Continua", "Sigue con el siguiente álbum de tu biblioteca, hasta el último", R.drawable.ic_playlist_play, Player.REPEAT_MODE_OFF, 4),
    REPETIR_CANCION("Repetir canción", "La misma, sin fin", R.drawable.ic_repeat_one, Player.REPEAT_MODE_ONE, 1),
    BUCLE("Bucle", "Toda tu biblioteca, y vuelve a empezar", R.drawable.ic_loop, Player.REPEAT_MODE_ALL, 5);

    fun siguiente(): ModoRepeticion = entries[(ordinal + 1) % entries.size]

    companion object {
        // Uno desconocido no rompe la cola: es el de fábrica
        fun deCodigo(codigo: Int): ModoRepeticion = entries.firstOrNull { it.codigo == codigo } ?: HASTA_EL_FINAL

        // El que pide un control que solo conoce los de Media3 (la notificación, un reloj). Si ya coincide con el que
        // hay, se queda el que hay
        fun deMedia3(pedido: Int, actual: ModoRepeticion): ModoRepeticion = when {
            pedido == actual.media3 -> actual
            pedido == Player.REPEAT_MODE_ALL -> REPETIR_LISTA
            pedido == Player.REPEAT_MODE_ONE -> REPETIR_CANCION
            else -> HASTA_EL_FINAL
        }
    }
}

// De dónde salió la fila: decide con qué siguen Continua y Bucle
enum class OrigenFila { PLAYLIST, CANCIONES, ALBUM }

// En el lugar de la playlist de origen: la fila salió de Biblioteca › Canciones. No se puede escribir como nombre de lista
const val ORIGEN_CANCIONES = "\u0001canciones"
const val EXTRA_DE_CANCIONES = "nepantla.de_canciones"

val MediaItem.origenFila: OrigenFila
    get() = when {
        playlistOrigen != null -> OrigenFila.PLAYLIST
        mediaMetadata.extras?.getBoolean(EXTRA_DE_CANCIONES) == true -> OrigenFila.CANCIONES
        else -> OrigenFila.ALBUM
    }

// Lo que se guarda con la cola: la playlist de origen, o la marca de Canciones
val MediaItem.origenGuardado: String? get() = playlistOrigen ?: ORIGEN_CANCIONES.takeIf { origenFila == OrigenFila.CANCIONES }

// Cómo se avanza por la fila (constante de Media3). Bucle no vuelve a la primera de la fila: sigue con la biblioteca,
// salvo en una playlist o si no hay con qué seguir (`agotada`)
fun repeticionDeLaFila(modo: ModoRepeticion, origen: OrigenFila, agotada: Boolean): Int =
    if (modo == ModoRepeticion.BUCLE && origen != OrigenFila.PLAYLIST && !agotada) Player.REPEAT_MODE_OFF else modo.media3

fun sigueConLaBiblioteca(modo: ModoRepeticion, origen: OrigenFila): Boolean =
    (modo == ModoRepeticion.CONTINUA || modo == ModoRepeticion.BUCLE) && origen != OrigenFila.PLAYLIST

// Los álbumes y las canciones en el orden elegido en Biblioteca. Se queda fijo mientras dura la fila: con «Escuchados
// recientemente» cambiaría con cada álbum, y se pasaría siempre de uno a otro y de vuelta
class OrdenDeBiblioteca(val albumes: List<GrupoAlbum>, val canciones: List<Cancion>)

// Con qué sigue la fila al llegar a la última. Vacío: se acabó (o lo que suena no está en la biblioteca).
// `album`: el de la última; `enLaFila`: las canciones de la fila que salieron de Canciones
fun continuacion(modo: ModoRepeticion, origen: OrigenFila, album: String?, enLaFila: Set<Long>, orden: OrdenDeBiblioteca): List<Cancion> {
    val vuelve = modo == ModoRepeticion.BUCLE
    if (!sigueConLaBiblioteca(modo, origen)) return emptyList()
    if (origen == OrigenFila.CANCIONES) {
        // La más avanzada, no la última: con el aleatorio pueden quedar en cualquier lugar
        val hasta = orden.canciones.indexOfLast { it.id in enLaFila }
        if (hasta < 0) return emptyList()
        return orden.canciones.drop(hasta + 1).ifEmpty { if (vuelve) orden.canciones else emptyList() }
    }
    val i = orden.albumes.indexOfFirst { it.clave == album }
    if (i < 0) return emptyList()
    val sigue = orden.albumes.getOrNull(i + 1) ?: if (vuelve) orden.albumes.first() else return emptyList()
    return pistasEnOrden(sigue.pistas, esVinilo(sigue.nombre, sigue.pistas))
}

// Lo mismo hacia atrás: qué va antes de la primera de la fila, para que «anterior» no se quede ahí. Vacío: es el principio
// de la biblioteca. En Canciones, Bucle no da la vuelta: con la primera sonando se agregarían todas otra vez
fun continuacionHaciaAtras(modo: ModoRepeticion, origen: OrigenFila, album: String?, enLaFila: Set<Long>, orden: OrdenDeBiblioteca): List<Cancion> {
    if (!sigueConLaBiblioteca(modo, origen)) return emptyList()
    if (origen == OrigenFila.CANCIONES) return orden.canciones.take(orden.canciones.indexOfFirst { it.id in enLaFila }.coerceAtLeast(0))
    val i = orden.albumes.indexOfFirst { it.clave == album }
    if (i < 0) return emptyList()
    val antes = orden.albumes.getOrNull(i - 1) ?: if (modo == ModoRepeticion.BUCLE) orden.albumes.last() else return emptyList()
    return pistasEnOrden(antes.pistas, esVinilo(antes.nombre, antes.pistas))
}

// Lee el orden de la biblioteca, también con la app cerrada (el servicio solo). En su propio hilo
object ContinuacionCola {
    private val hilo = Executors.newSingleThreadExecutor { r -> Thread(r, "nepantla-continua") }

    fun enSuHilo(tarea: () -> Unit) = hilo.execute {
        runCatching(tarea).onFailure { Log.w("NepantlaCola", "No se pudo continuar la fila", it) }
    }

    // Solo en su hilo
    fun leerOrden(context: Context): OrdenDeBiblioteca {
        val app = context.applicationContext
        PreferenciasBiblioteca.iniciar(app)
        val datos = runBlocking { bibliotecaCargada(app) }
        val porAlbum = PreferenciasBiblioteca.orden(SeccionBiblioteca.ALBUMES)
        val porCancion = PreferenciasBiblioteca.orden(SeccionBiblioteca.CANCIONES)
        val extras = if (porAlbum.criterio.necesitaExtras || porCancion.criterio.necesitaExtras) runBlocking { leerExtras(app, datos.unicas.map { it.id }) } else emptyMap()
        val veces = Historial.veces(app); val recientes = Historial.recientes(app)
        val estrellas: (Long) -> Int = if (porCancion.criterio == CriterioBiblioteca.ESTRELLAS) Colecciones.de(app).let { c -> { id -> c.estrellasDe(id) } } else { _ -> 0 }
        return OrdenDeBiblioteca(
            ordenarBiblioteca(datos.albumes, porAlbum) { metricasAlbum(it, extras, veces, recientes) },
            ordenarBiblioteca(datos.unicas, porCancion) { metricasCancion(it, extras, veces, recientes, estrellas) }
        )
    }
}

// La biblioteca, aunque la app esté cerrada y nadie la haya leído todavía
suspend fun bibliotecaCargada(context: Context): DatosBiblioteca {
    val repositorio = BibliotecaCompartida.de(context)
    if (!repositorio.estado.value.cargada) repositorio.cargarSiHaceFalta()?.join()
    return repositorio.estado.value.datos
}
