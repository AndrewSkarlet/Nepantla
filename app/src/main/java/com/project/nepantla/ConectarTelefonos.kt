package com.project.nepantla

import android.content.Context
import com.project.nepantla.red.ConexionRed
import com.project.nepantla.red.EnlaceQr
import com.project.nepantla.red.Envio
import com.project.nepantla.red.Permiso
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// ---------- Conectar teléfonos: el contrato (Interfaz 1.2.0 #12) ----------
//
// La interfaz solo habla con ConexionTelefonos. La de verdad es ConexionRed (Nepantla Red, docs/ESTADO-red.md): solo por la
// red local, emparejando con seis dígitos o con un QR. SinConexion no hace nada: es la de antes de iniciar.

// `id`: el que use la conexión. `nombre`: el que se muestra
data class Telefono(val id: String, val nombre: String)

const val AYUDA_CONECTAR = "Los dos teléfonos deben estar en el mismo Wi-Fi."

// La copia de la biblioteca de otro teléfono. `avance`: de 0 a 1. `canciones`: las que ya se tienen
data class Sincronizacion(val telefono: String, val paso: Paso, val avance: Float = 0f, val canciones: Int = 0) {
    enum class Paso { COPIANDO, AL_DIA, REINTENTANDO }
}

// Lo que va a pasar al conectar, con un QR o con el código. Con la biblioteca, «Compartir mi música» se enciende (Nodo.guardarPar)
fun textoAlConectar(p: Permiso, soloCompartir: Boolean): String = when {
    p == Permiso.FIESTA -> "Entrarás a la fiesta: podrás poner canciones y ver la fila. Al terminar se borra lo que mandes y los teléfonos se olvidan."
    p == Permiso.CONTROL -> if (soloCompartir) "Podrás controlar lo que suena en ese teléfono." else "Podrás ver su música y controlar lo que suena en ese teléfono."
    soloCompartir -> "Ese teléfono verá y podrá bajar tu música. Tú no verás la suya, porque «Solo compartir» está encendido. Hazlo solo si lo conoces."
    else -> "Verás su música, y ese teléfono verá y podrá bajar la tuya. Hazlo solo si lo conoces."
}

enum class SinBiblioteca { SOLO_COMPARTIR, OTRA_VERSION }

fun textoSincronizacion(s: Sincronizacion): String = when (s.paso) {
    Sincronizacion.Paso.COPIANDO -> "Sincronizando la música de ${s.telefono}" + if (s.avance > 0f) " · ${(s.avance * 100).toInt()}\u00A0%" else ""
    Sincronizacion.Paso.AL_DIA -> "Música de ${s.telefono} al día · ${textoPistas(s.canciones)}"
    Sincronizacion.Paso.REINTENTANDO -> "Se cortó la copia de la música de ${s.telefono}. Se intenta otra vez"
}

fun textoSinBiblioteca(m: SinBiblioteca, telefono: String): String = when (m) {
    SinBiblioteca.SOLO_COMPARTIR -> "No ves la música de $telefono porque «Solo compartir» está encendido, en Biblioteca compartida."
    SinBiblioteca.OTRA_VERSION -> "La música de $telefono no llega: instala allá la misma versión de Nepantla que aquí."
}

data class EstadoTelefonos(
    // false: la función aún no existe y todo avisa «Próximamente»
    val disponible: Boolean = false,
    // Los que se pueden conectar ahora mismo
    val cercanos: List<Telefono> = emptyList(),

    // --- Biblioteca compartida ---
    val codigoParaCompartir: String? = null,       // mientras se comparte; 6 dígitos
    val invitados: List<Telefono> = emptyList(),   // quienes escuchan esta biblioteca
    val biblioteca: Telefono? = null,              // de quién se escucha
    val bibliotecaPorControl: Boolean = false,     // se ve solo porque se le controla: se va al dejar el control
    val sincronizacion: Sincronizacion? = null,    // cómo va la copia de su biblioteca; null = de nadie
    val sinBiblioteca: SinBiblioteca? = null,      // se le controla, pero su música no llega, y por qué
    // Id de canción → teléfono del que viene. Las suyas se mezclan con las locales; si el teléfono se desconecta, la
    // conexión las saca de aquí Y de la biblioteca: nunca se quedan como disponibles
    val origenes: Map<Long, String> = emptyMap(),

    // --- Control remoto ---
    val codigoParaControlar: String? = null,       // mientras se deja controlar; 6 dígitos
    val controlando: Telefono? = null,             // el que se maneja desde aquí

    // --- Listo para la interfaz, sin conectar todavía (docs/ESTADO-red.md) ---
    val encendida: Boolean = true,                 // el interruptor de todo
    val emparejados: List<Telefono> = emptyList(), // para «Olvidar»; su `id` no es el de `cercanos`
    val conectados: Set<String> = emptySet(),      // ids de los emparejados que están ahora
    // De los emparejados, a cuáles se puede volver sin código (volverAEscuchar, volverAControlar)
    val puedoEscuchar: Set<String> = emptySet(),
    val puedoControlar: Set<String> = emptySet(),
    val soloCompartir: Boolean = false,            // paso mis canciones y no veo las del otro
    val direccion: String? = null,                 // la de este teléfono, para escribirla en el otro si no aparece
    val qrParaCompartir: String? = null,           // el texto del QR (se dibuja con CuadrosQr.de)
    val qrParaControlar: String? = null,
    val emparejando: Boolean = false,              // esperando respuesta del otro
    val esperaSegundos: Int = 0,                   // tras muchos códigos malos: lo que falta para aceptar otro
    // Lo que ocupan las canciones escuchadas de otros teléfonos, y su tope (bytes). Se mide al ver la pantalla
    val cacheUsada: Long = 0,
    val cacheMaxima: Long = 0,
    // «Preferir siempre la mejor disponible»: si el otro teléfono la tiene mejor, suena esa. Apagado, siempre la de aquí
    val preferirMejor: Boolean = false,
    // Id de una canción de aquí → la copia mejor que hay en otro teléfono, para decir «Disponible en FLAC 24/96» (textoDisponible)
    val disponibles: Map<Long, Disponible> = emptyMap(),
    // Mientras se controla: ids de las canciones que suenan prestadas y se borrarán al terminar. `temporales`: aquí, las del
    // teléfono que controla. `prestadas`: las de este, en el que se controla. Las dos llevan «Conservar» (conservar)
    val temporales: Set<Long> = emptySet(),
    val prestadas: Set<Long> = emptySet(),
    // Lo que se envía y lo que llega, lo último primero. Aquí va la mascota
    val envios: List<Envio> = emptyList(),
    val enlacePendiente: EnlaceQr? = null          // se abrió un QR: hay que preguntar antes de aceptarlo
)

// `cancion`: esa copia, por si se quiere guardar aquí (guardarAqui) o tocar
data class Disponible(val calidad: String, val telefono: String, val cancion: Cancion)

fun textoDisponible(d: Disponible) = "Disponible en ${d.calidad}"

interface ConexionTelefonos {
    val estado: StateFlow<EstadoTelefonos>
    // Un teléfono toca y los invitados ponen canciones (ModoFiesta.kt)
    val fiesta: ControlFiesta get() = SinFiesta

    fun compartir(si: Boolean)
    fun quitarInvitado(telefono: Telefono)
    // `telefono` null: solo se sabe el código. El código ya viene completo (codigoCompleto)
    fun escucharDe(telefono: Telefono?, codigo: String)
    fun dejarDeEscuchar()

    fun permitirControl(si: Boolean)
    fun controlar(telefono: Telefono?, codigo: String)
    fun dejarDeControlar()
    // «Enviar a este teléfono»: lo que suena en el controlado sigue aquí, en la misma posición
    fun enviarAqui()

    // La pantalla de conectar se ve: mientras, se buscan teléfonos
    fun mirar(si: Boolean) = Unit

    // --- Listo para la interfaz, sin conectar todavía ---
    fun encender(si: Boolean) = Unit
    fun fijarSoloCompartir(si: Boolean) = Unit
    // `direccion`: lo que se escribe, «192.168.1.20» o «192.168.1.20:47816». false = está mal escrita
    fun escucharEn(direccion: String, codigo: String): Boolean = false
    fun controlarEn(direccion: String, codigo: String): Boolean = false
    fun olvidar(telefono: Telefono) = Unit
    // Enviar canciones de aquí a un teléfono conectado, con su letra, su portada y su video si los hay. `albumCompleto`: además,
    // todas las imágenes y el .cue de la carpeta. Una por álbum: varias canciones pueden ser varios envíos
    fun enviar(telefono: Telefono, canciones: List<Cancion>, albumCompleto: Boolean = false) = Unit
    // Al revés: guardar aquí canciones del otro teléfono (las de `origenes`)
    fun guardarAqui(canciones: List<Cancion>, albumCompleto: Boolean = false) = Unit
    // Que una temporal se quede en el teléfono que la suena, con su letra y su portada. Vale desde los dos
    fun conservar(canciones: List<Cancion>) = Unit
    fun cancelarEnvio(envio: Envio) = Unit
    // Quita de la lista los que ya terminaron
    fun limpiarEnvios() = Unit
    fun fijarPreferirMejor(si: Boolean) = Unit
    // El tope de la caché, en bytes (0 = no guardar más que lo que suena), y vaciarla
    fun fijarCache(bytes: Long) = Unit
    fun vaciarCache() = Unit
    // `telefono`: uno de `emparejados`
    fun volverAEscuchar(telefono: Telefono) = Unit
    fun volverAControlar(telefono: Telefono) = Unit
    // Lo que se leyó de un QR; queda en enlacePendiente hasta que se acepte. false = no es de Nepantla
    fun recibirEnlace(texto: String): Boolean = false
    fun responderEnlace(aceptar: Boolean) = Unit
}

object SinConexion : ConexionTelefonos {
    override val estado: StateFlow<EstadoTelefonos> = MutableStateFlow(EstadoTelefonos())
    override fun compartir(si: Boolean) = Unit
    override fun quitarInvitado(telefono: Telefono) = Unit
    override fun escucharDe(telefono: Telefono?, codigo: String) = Unit
    override fun dejarDeEscuchar() = Unit
    override fun permitirControl(si: Boolean) = Unit
    override fun controlar(telefono: Telefono?, codigo: String) = Unit
    override fun dejarDeControlar() = Unit
    override fun enviarAqui() = Unit
}

object Telefonos {
    var conexion: ConexionTelefonos = SinConexion
        private set
    internal val red: ConexionRed? get() = conexion as? ConexionRed

    // Antes de dibujar nada. No abre ninguna conexión: eso, al abrir la app y solo si estaba encendida (alAbrir)
    fun iniciar(context: Context) { if (conexion === SinConexion) conexion = ConexionRed(context.applicationContext) }
}

// ----- El código de emparejar -----

const val DIGITOS_CODIGO = 6

// Lo que se va escribiendo o se pega: solo dígitos y no más de seis
fun limpiarCodigo(texto: String): String = texto.filter { it in '0'..'9' }.take(DIGITOS_CODIGO)

fun codigoCompleto(codigo: String): Boolean = codigo.length == DIGITOS_CODIGO && codigo == limpiarCodigo(codigo)

// «482 193»; sin código, los seis lugares vacíos
fun textoCodigo(codigo: String?): String = (codigo ?: "").padEnd(DIGITOS_CODIGO, '–').chunked(DIGITOS_CODIGO / 2).joinToString(" ")

// ----- De qué teléfono viene -----

enum class FiltroOrigen(val titulo: String) { ESTE("Solo este teléfono"), COMPARTIDAS("Solo compartidas") }

fun coincideOrigen(filtro: FiltroOrigen?, compartida: Boolean): Boolean = when (filtro) {
    null -> true
    FiltroOrigen.ESTE -> !compartida
    FiltroOrigen.COMPARTIDAS -> compartida
}

fun textoOrigen(telefono: String) = "De $telefono"

// El de un grupo de canciones (un álbum): solo si TODAS vienen del mismo teléfono
fun origenComun(ids: Collection<Long>, origenes: Map<Long, String>): String? =
    if (origenes.isEmpty() || ids.isEmpty()) null else ids.map { origenes[it] }.distinct().singleOrNull()

fun textoControlando(telefono: String) = "Controlando $telefono"
