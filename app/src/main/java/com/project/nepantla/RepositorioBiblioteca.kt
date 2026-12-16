package com.project.nepantla

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.project.nepantla.artistas.BibliotecaArtistas
import com.project.nepantla.artistas.agruparArtistas
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------- Repositorio de la biblioteca ----------
//
// Una sola fuente de datos de la biblioteca para toda la app, que vive lo mismo que el
// proceso (no la Activity): si Android recrea la pantalla (girar, cambiar de tema
// claro/oscuro, idioma…), los datos siguen aquí y NO se vuelve a leer MediaStore.
//
//  · La lectura de MediaStore corre en IO; agrupar álbumes, artistas e índices, en
//    Default. El hilo principal nunca espera la lectura.
//  · Nunca hay dos lecturas a la vez. Si se pide actualizar mientras ya se lee, se
//    hace UNA vuelta más al terminar (p. ej. tras eliminar archivos: lo que se estaba
//    leyendo podía ser de antes del cambio).
//  · Si una lectura falla, se conservan los últimos datos buenos (la biblioteca no
//    se vacía por un error) y se informa el problema.
//  · La interfaz lo lee con collectAsState(): el StateFlow ya trae el valor actual,
//    así que una Activity nueva pinta la biblioteca desde su primer cuadro.

// Todo lo que las pantallas necesitan de la biblioteca, calculado una vez por lectura
class DatosBiblioteca private constructor(
    val canciones: List<Cancion>,                     // Tal como las entrega MediaStore (por título)
    val unicas: List<Cancion>,                        // Sin ids repetidos (es la misma lista si no hay repetidos)
    val albumes: List<GrupoAlbum>,                    // Por identidad (ALBUM_ID), ordenados por nombre y artista
    val artistas: BibliotecaArtistas,                 // Una entrada por artista (identidad normalizada), A–Z
    // Lo mismo como (nombre, canciones) para el motor de búsqueda, que no conoce el modelo de artistas
    val artistasParaBusqueda: List<Pair<String, List<Cancion>>>,
    val porId: Map<Long, Cancion>,
    val audiolibros: List<Cancion>
) {
    companion object {
        val VACIOS = DatosBiblioteca(emptyList(), emptyList(), emptyList(), BibliotecaArtistas.VACIA, emptyList(), emptyMap(), emptyList())

        // Mismos cálculos que hacía PantallaBiblioteca en cada composición
        fun desde(canciones: List<Cancion>, audiolibros: List<Cancion>): DatosBiblioteca {
            val distintas = canciones.distinctBy { it.id }
            val unicas = if (distintas.size == canciones.size) canciones else distintas
            val albumes = agruparAlbumes(unicas)
            val artistas = agruparArtistas(unicas, albumes)
            return DatosBiblioteca(
                canciones = canciones,
                unicas = unicas,
                albumes = albumes,
                artistas = artistas,
                artistasParaBusqueda = artistasParaBusqueda(artistas),
                // Con los audiolibros: se reproducen y pueden estar en tus listas
                porId = (unicas + audiolibros).associateBy { it.id },
                audiolibros = audiolibros
            )
        }
    }
}

// Lo mismo, para el motor de búsqueda, que no conoce el modelo de artistas: (nombre, canciones)
fun artistasParaBusqueda(b: BibliotecaArtistas): List<Pair<String, List<Cancion>>> =
    b.artistas.filter { it.canciones.isNotEmpty() }.map { it.nombre to it.canciones }

// Qué impidió la última lectura (los datos anteriores se conservan)
enum class ProblemaBiblioteca { SIN_PERMISO, ERROR_LECTURA }

data class EstadoBiblioteca(
    val datos: DatosBiblioteca = DatosBiblioteca.VACIOS,
    val cargada: Boolean = false,    // Al menos una lectura correcta
    val cargando: Boolean = false,   // Hay una lectura en curso
    val problema: ProblemaBiblioteca? = null, // De la última lectura terminada (null = salió bien)
    val version: Int = 0             // Sube con cada lectura correcta publicada
)

// Resultado de leer el teléfono
sealed interface LecturaBiblioteca {
    class Correcta(val canciones: List<Cancion>, val audiolibros: List<Cancion>) : LecturaBiblioteca
    data object SinPermiso : LecturaBiblioteca
    data object Fallida : LecturaBiblioteca
}

// De dónde salen las canciones (MediaStore en la app; una fuente falsa en las pruebas).
// Es bloqueante: el repositorio la llama en el despachador de E/S.
fun interface FuenteBiblioteca {
    fun leer(): LecturaBiblioteca
}

class RepositorioBiblioteca(
    private val alcance: CoroutineScope,
    private val fuente: FuenteBiblioteca,
    private val despachadorLectura: CoroutineDispatcher = Dispatchers.IO,
    private val despachadorCalculo: CoroutineDispatcher = Dispatchers.Default
) {
    private val _estado = MutableStateFlow(EstadoBiblioteca())
    val estado: StateFlow<EstadoBiblioteca> = _estado.asStateFlow()

    private val candado = Any()
    private var trabajo: Job? = null   // Lectura en curso (null = ninguna)
    private var otraVuelta = false     // Se pidió actualizar durante la lectura en curso

    // Primera carga: no hace nada si ya hay datos. Si ya se está leyendo, se une a esa
    // lectura (no lanza otra). Devuelve el trabajo que trae los datos, o null.
    fun cargarSiHaceFalta(): Job? {
        val nuevo = synchronized(candado) {
            trabajo?.let { return it }
            if (_estado.value.cargada) return null
            crearTrabajo()
        }
        nuevo.start()
        return nuevo
    }

    // Vuelve a leer (gesto de actualizar, tras eliminar). Con una lectura en curso, se
    // agenda una vuelta más al terminar y se devuelve ese mismo trabajo.
    fun actualizar(): Job {
        val nuevo = synchronized(candado) {
            trabajo?.let {
                otraVuelta = true
                return it
            }
            crearTrabajo()
        }
        nuevo.start()
        return nuevo
    }

    // Se crea sin arrancar y se registra antes de que corra: así ningún pedido que llegue
    // en medio puede perderse ni lanzar una segunda lectura
    private fun crearTrabajo(): Job {
        val nuevo = alcance.launch(start = CoroutineStart.LAZY) {
            try {
                while (true) {
                    leerYPublicar()
                    val seguir = synchronized(candado) {
                        if (otraVuelta) {
                            otraVuelta = false
                            true
                        } else {
                            trabajo = null
                            false
                        }
                    }
                    if (!seguir) break
                }
            } finally {
                // Cancelado o falla inesperada: que el próximo pedido pueda leer otra vez
                synchronized(candado) {
                    if (trabajo === coroutineContext[Job]) {
                        trabajo = null
                        otraVuelta = false
                    }
                }
                _estado.update { if (it.cargando) it.copy(cargando = false) else it }
            }
        }
        trabajo = nuevo
        return nuevo
    }

    // Lecturas hechas en este proceso (para comprobar con logcat que no se repiten)
    private var lecturas = 0

    private suspend fun leerYPublicar() {
        _estado.update { it.copy(cargando = true) }
        val numero = ++lecturas
        val t0 = System.nanoTime()
        val lectura = try {
            withContext(despachadorLectura) { fuente.leer() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LecturaBiblioteca.Fallida
        }
        val t1 = System.nanoTime()
        when (lectura) {
            is LecturaBiblioteca.Correcta -> {
                val datos = withContext(despachadorCalculo) { DatosBiblioteca.desde(lectura.canciones, lectura.audiolibros) }
                _estado.update { EstadoBiblioteca(datos, cargada = true, cargando = false, problema = null, version = it.version + 1) }
                registrar("Lectura #$numero: ${datos.canciones.size} canciones, ${datos.albumes.size} álbumes, " +
                    "${datos.artistas.artistas.size} artistas, ${datos.audiolibros.size} audiolibros · " +
                    "MediaStore ${(t1 - t0) / 1_000_000} ms · cálculo ${(System.nanoTime() - t1) / 1_000_000} ms")
            }
            LecturaBiblioteca.SinPermiso -> {
                _estado.update { it.copy(cargando = false, problema = ProblemaBiblioteca.SIN_PERMISO) }
                registrar("Lectura #$numero: sin permiso para leer la música")
            }
            LecturaBiblioteca.Fallida -> {
                _estado.update { it.copy(cargando = false, problema = ProblemaBiblioteca.ERROR_LECTURA) }
                registrar("Lectura #$numero: falló (se conservan los datos anteriores)")
            }
        }
    }

    // Una línea por lectura en logcat (etiqueta NepantlaBiblioteca). En las pruebas de
    // la PC, android.util.Log no existe de verdad: se ignora.
    private fun registrar(texto: String) {
        runCatching { android.util.Log.i("NepantlaBiblioteca", texto) }
    }
}

// Texto del aviso tras una actualización pedida con el gesto
fun textoResultadoActualizacion(antes: Set<Long>, estado: EstadoBiblioteca): String = when (estado.problema) {
    ProblemaBiblioteca.SIN_PERMISO -> "Falta el permiso para leer la música"
    ProblemaBiblioteca.ERROR_LECTURA -> "No se pudo leer la biblioteca"
    null -> textoResultadoActualizacion(antes, estado.datos.canciones.mapTo(HashSet()) { it.id })
}

// ---------- Instancia de la app ----------

// Permiso para leer la música según la versión de Android
fun permisoMusica(): String =
    if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
    else Manifest.permission.READ_EXTERNAL_STORAGE

// MediaStore: canciones (solo música) y audiolibros
class FuenteMediaStore(context: Context) : FuenteBiblioteca {
    private val app = context.applicationContext

    override fun leer(): LecturaBiblioteca {
        if (ContextCompat.checkSelfPermission(app, permisoMusica()) != PackageManager.PERMISSION_GRANTED) {
            return LecturaBiblioteca.SinPermiso
        }
        val todaLaMusica = leerMusica(app) ?: return LecturaBiblioteca.Fallida
        // «Solo estas carpetas»: lo de MediaStore también tiene que estar dentro de ellas
        val arboles = CarpetasMusica.idsDeArboles(app)
        val permitidos = if (CarpetasMusica.soloEstas(app) && arboles.isNotEmpty()) idsMediaStoreEnCarpetas(app, arboles) else null
        val musica = if (permitidos == null) todaLaMusica else todaLaMusica.filter { it.id in permitidos }
        // Más lo que MediaStore no indexa (APE, WavPack, DSD…) en las carpetas de música (bloque 5b)
        val canciones = unirConPropias(musica, runCatching { EscaneoPropio.escanear(app, clavesMediaStore(app)) }.getOrDefault(emptyList()))
        // Los audiolibros salen de la música (ReglasAudiolibro.kt y lo marcado a mano)
        val deAndroid = escanearAudiolibros(app)
        val (soloMusica, libros) = separarAudiolibros(
            canciones, deAndroid, datosDeArchivos(app, canciones + deAndroid),
            MarcasAudiolibro.marcados(app), MarcasAudiolibro.quitados(app)
        )
        MarcasAudiolibro.ids = libros.mapTo(HashSet()) { it.id }
        return LecturaBiblioteca.Correcta(soloMusica, libros)
    }
}

// Un solo repositorio por proceso (sobrevive a las recreaciones de MainActivity)
object BibliotecaCompartida {
    @Volatile private var repositorio: RepositorioBiblioteca? = null

    fun de(context: Context): RepositorioBiblioteca =
        repositorio ?: synchronized(this) {
            repositorio ?: RepositorioBiblioteca(
                alcance = CoroutineScope(SupervisorJob() + Dispatchers.Default),
                fuente = FuenteMediaStore(context)
            ).also { repositorio = it }
        }
}
