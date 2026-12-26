package com.project.nepantla

import android.Manifest
import android.content.Context
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import com.project.nepantla.artistas.BibliotecaArtistas
import com.project.nepantla.artistas.agruparArtistas
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// ---------- Repositorio de la biblioteca ----------
//
// Una sola fuente de datos de la biblioteca para toda la app, que vive lo mismo que el
// proceso (no la Activity): si Android recrea la pantalla (girar, cambiar de tema
// claro/oscuro, idioma…), los datos siguen aquí y NO se vuelve a leer MediaStore.
//
//  · Lo primero que se publica es lo guardado en la base (0.27.0); después se busca qué cambió, y solo si
//    algo cambió se vuelve a publicar.
//  · La lectura corre en IO; agrupar álbumes, artistas e índices, en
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
    val audiolibros: List<Cancion>,
    val cue: List<DiscoDeCue>,                        // Los discos en un solo archivo: con su hoja .cue, o una ISO de SACD
    val porIdPropias: Map<Long, Cancion> = porId,     // `porId` sin las de la fila de otro teléfono
    val remotas: Set<Long> = emptySet()               // Las de la biblioteca de otro teléfono: están en las listas, no aquí
) {
    // Con las que suenan en el teléfono que se controla y no están en este: se ven en la fila, no en las listas
    fun conAjenas(ajenas: Map<Long, Cancion>): DatosBiblioteca =
        if (porId.size == porIdPropias.size && ajenas.isEmpty()) this
        else DatosBiblioteca(canciones, unicas, albumes, artistas, artistasParaBusqueda, porIdPropias + ajenas, audiolibros, cue, porIdPropias, remotas)

    companion object {
        val VACIOS = DatosBiblioteca(emptyList(), emptyList(), emptyList(), BibliotecaArtistas.VACIA, emptyList(), emptyMap(), emptyList(), emptyList())

        // Mismos cálculos que hacía PantallaBiblioteca en cada composición
        fun desde(propias: List<Cancion>, audiolibros: List<Cancion>, cue: List<DiscoDeCue> = emptyList(), remotas: List<Cancion> = emptyList()): DatosBiblioteca {
            // Los discos en un solo archivo, separados en sus pistas: cada una va donde le toca por su título
            val separadas = conPistasDeCue(propias, cue)
            val canciones = if (remotas.isEmpty() && separadas === propias) propias else (separadas + remotas).sortedBy { it.titulo }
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
                // Con los audiolibros y los discos enteros, que no salen en la lista pero pueden estar en tus playlists o en la fila
                porId = (cue.map { it.archivo } + unicas + audiolibros + cue.flatMap { it.pistas }).associateBy { it.id },
                audiolibros = audiolibros,
                cue = cue,
                remotas = remotas.mapTo(HashSet()) { it.id }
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
    class Correcta(val canciones: List<Cancion>, val audiolibros: List<Cancion>, val cue: List<DiscoDeCue> = emptyList()) : LecturaBiblioteca
    // Se comprobó y todo sigue igual que en la última lectura: no hay nada que calcular ni publicar
    data object SinCambios : LecturaBiblioteca
    data object SinPermiso : LecturaBiblioteca
    data object Fallida : LecturaBiblioteca
}

// De dónde salen las canciones (MediaStore en la app; una fuente falsa en las pruebas).
// Es bloqueante: el repositorio la llama en el despachador de E/S.
fun interface FuenteBiblioteca {
    fun leer(): LecturaBiblioteca

    // Lo de la última vez, sin leer el teléfono (null = no hay nada guardado)
    fun guardada(): LecturaBiblioteca? = null

    fun leer(alcance: AlcanceLectura): LecturaBiblioteca = leer()
}

// Cuánto se busca, de menos a más: BASE = solo volver a armar con lo guardado; ANDROID = lo que cambió en
// MediaStore; COMPLETO = además, recorrer las carpetas
enum class AlcanceLectura { BASE, ANDROID, COMPLETO }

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
    private var otraVuelta: AlcanceLectura? = null // Se pidió actualizar durante la lectura en curso
    @Volatile private var ajenas: Map<Long, Cancion> = emptyMap()

    // Lo último que se leyó de este teléfono, sin nada de otros: lo que se puede compartir
    private val _propia = MutableStateFlow<LecturaBiblioteca.Correcta?>(null)
    val propia: StateFlow<LecturaBiblioteca.Correcta?> = _propia.asStateFlow()

    // Las bibliotecas de los otros teléfonos que están ahora (Nepantla Red). Se mezclan con la de aquí
    @Volatile private var remotas: List<Cancion> = emptyList()
    private val armando = kotlinx.coroutines.sync.Mutex()

    // `alias`: las que no salen porque ya hay otra igual, y cuál es. Una lista que las tenga encuentra la otra
    @Volatile private var alias: Map<Long, Cancion> = emptyMap()

    suspend fun fijarRemotas(nuevas: List<Cancion>, alias: Map<Long, Cancion> = emptyMap()) {
        if (nuevas == remotas && alias == this.alias) return
        remotas = nuevas
        this.alias = alias
        // Sin la primera lectura todavía, se mezclan cuando llegue
        if (_propia.value != null) armar { EstadoBiblioteca(it, _estado.value.cargada, _estado.value.cargando, _estado.value.problema, _estado.value.version + 1) }
    }

    // Una vez cada una: si no, la que termina al último podría ser la que empezó con lo viejo
    private suspend fun armar(estado: (DatosBiblioteca) -> EstadoBiblioteca): DatosBiblioteca = armando.withLock {
        val l = _propia.value ?: return@withLock DatosBiblioteca.VACIOS
        val datos = withContext(despachadorCalculo) { DatosBiblioteca.desde(l.canciones, l.audiolibros, l.cue, remotas) }
        _estado.update { estado(datos.conAjenas(alias + ajenas)) }
        datos
    }

    // `de`: quién las pone (el control remoto, las temporales): cada uno quita solo las suyas
    private val ajenasDe = HashMap<String, Map<Long, Cancion>>()
    @Synchronized fun fijarAjenas(de: String, nuevas: Map<Long, Cancion>) {
        ajenasDe[de] = nuevas
        val todas = ajenasDe.values.fold(emptyMap<Long, Cancion>()) { a, b -> a + b }
        if (todas == ajenas) return
        ajenas = todas
        _estado.update { it.copy(datos = it.datos.conAjenas(alias + ajenas)) }
    }

    // Primera carga: no hace nada si ya hay datos. Si ya se está leyendo, se une a esa
    // lectura (no lanza otra). Devuelve el trabajo que trae los datos, o null.
    fun cargarSiHaceFalta(): Job? {
        val nuevo = synchronized(candado) {
            trabajo?.let { return it }
            if (_estado.value.cargada) return null
            crearTrabajo(AlcanceLectura.COMPLETO)
        }
        nuevo.start()
        return nuevo
    }

    // Vuelve a leer (gesto de actualizar, tras eliminar). Con una lectura en curso, se
    // agenda una vuelta más al terminar y se devuelve ese mismo trabajo.
    fun actualizar(alcance: AlcanceLectura = AlcanceLectura.COMPLETO): Job {
        val nuevo = synchronized(candado) {
            trabajo?.let {
                otraVuelta = maxOf(otraVuelta ?: alcance, alcance)
                return it
            }
            crearTrabajo(alcance)
        }
        nuevo.start()
        return nuevo
    }

    // Se crea sin arrancar y se registra antes de que corra: así ningún pedido que llegue
    // en medio puede perderse ni lanzar una segunda lectura
    private fun crearTrabajo(primero: AlcanceLectura): Job {
        val nuevo = alcance.launch(start = CoroutineStart.LAZY) {
            try {
                var alcance: AlcanceLectura? = primero
                while (alcance != null) {
                    leerYPublicar(alcance)
                    alcance = synchronized(candado) {
                        otraVuelta.also {
                            otraVuelta = null
                            if (it == null) trabajo = null
                        }
                    }
                }
            } finally {
                // Cancelado o falla inesperada: que el próximo pedido pueda leer otra vez
                synchronized(candado) {
                    if (trabajo === coroutineContext[Job]) {
                        trabajo = null
                        otraVuelta = null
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

    private suspend fun leerYPublicar(alcance: AlcanceLectura) {
        _estado.update { it.copy(cargando = true) }
        if (!_estado.value.cargada) publicarGuardada()
        val numero = ++lecturas
        val t0 = System.nanoTime()
        val lectura = try {
            withContext(despachadorLectura) { fuente.leer(alcance) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LecturaBiblioteca.Fallida
        }
        val t1 = System.nanoTime()
        when (lectura) {
            is LecturaBiblioteca.Correcta -> {
                _propia.value = lectura
                val datos = armar { EstadoBiblioteca(it, cargada = true, cargando = false, problema = null, version = _estado.value.version + 1) }
                registrar("Lectura #$numero: ${datos.canciones.size} canciones, ${datos.albumes.size} álbumes, " +
                    "${datos.artistas.artistas.size} artistas, ${datos.audiolibros.size} audiolibros · " +
                    "$alcance ${(t1 - t0) / 1_000_000} ms · cálculo ${(System.nanoTime() - t1) / 1_000_000} ms")
            }
            LecturaBiblioteca.SinCambios -> {
                _estado.update { it.copy(cargando = false, problema = null) }
                registrar("Lectura #$numero: sin cambios · $alcance ${(t1 - t0) / 1_000_000} ms")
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

    // Lo de la última vez, para no empezar con la pantalla vacía. Si falla, se sigue como si no hubiera
    private suspend fun publicarGuardada() {
        val t0 = System.nanoTime()
        val g = try {
            withContext(despachadorLectura) { fuente.guardada() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } as? LecturaBiblioteca.Correcta ?: return
        val t1 = System.nanoTime()
        _propia.value = g
        val datos = armar { EstadoBiblioteca(it, cargada = true, cargando = true, problema = null, version = _estado.value.version + 1) }
        registrar("De la base: ${datos.canciones.size} canciones en ${(t1 - t0) / 1_000_000} ms · cálculo ${(System.nanoTime() - t1) / 1_000_000} ms")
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

// Un solo repositorio por proceso (sobrevive a las recreaciones de MainActivity)
object BibliotecaCompartida {
    @Volatile private var fuente: FuenteBaseDatos? = null
    @Volatile private var repositorio: RepositorioBiblioteca? = null
    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // La base, también sin la pantalla abierta (la cola guardada la usa desde el servicio)
    fun fuente(context: Context): FuenteBaseDatos =
        fuente ?: synchronized(this) { fuente ?: FuenteBaseDatos(context).also { fuente = it } }

    fun de(context: Context): RepositorioBiblioteca =
        repositorio ?: synchronized(this) {
            repositorio ?: fuente(context).let { f ->
                RepositorioBiblioteca(alcance, f).also { r ->
                    repositorio = r
                    f.alCompletar = { r.actualizar(AlcanceLectura.BASE) }
                    vigilar(context.applicationContext, r)
                }
            }
        }

    // Android avisa de cada archivo que indexa: se espera a que se calme y se lee solo lo que cambió
    private fun vigilar(app: Context, r: RepositorioBiblioteca) {
        var espera: Job? = null
        val observador = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                espera?.cancel()
                espera = alcance.launch {
                    delay(ESPERA_ANDROID_MS)
                    // Antes de la primera lectura no hay nada que actualizar
                    if (r.estado.value.cargada) r.actualizar(AlcanceLectura.ANDROID)
                }
            }
        }
        runCatching { app.contentResolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, observador) }
    }

    // Vuelve a leerlo todo. Playlists, favoritos, historial, EQ y perfiles no están en esta base
    suspend fun reconstruir(context: Context) {
        withContext(Dispatchers.IO) { fuente(context).olvidar() }
        de(context).actualizar().join()
    }

    private const val ESPERA_ANDROID_MS = 3_000L
}
