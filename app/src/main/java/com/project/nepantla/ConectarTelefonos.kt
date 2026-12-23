package com.project.nepantla

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// ---------- Conectar teléfonos: el contrato (Interfaz 1.2.0 #12) ----------
//
// La interfaz ya está hecha y solo habla con ConexionTelefonos. La función todavía no existe: SinConexion no hace
// nada (ni red, ni Bluetooth, ni permisos) y la pantalla avisa «Próximamente». Para conectarla basta con escribir otra
// ConexionTelefonos y ponerla en Telefonos.conexion.

// `id`: el que use la conexión. `nombre`: el que se muestra
data class Telefono(val id: String, val nombre: String)

enum class MedioConexion(val titulo: String, val ayuda: String) {
    WIFI("Wi-Fi", "Los dos teléfonos deben estar en el mismo Wi-Fi."),
    BLUETOOTH("Bluetooth", "Para cuando no hay Wi-Fi: los dos teléfonos deben estar cerca.")
}

data class EstadoTelefonos(
    // false: la función aún no existe y todo avisa «Próximamente»
    val disponible: Boolean = false,
    val medio: MedioConexion = MedioConexion.WIFI,
    // Los que se pueden conectar ahora mismo
    val cercanos: List<Telefono> = emptyList(),

    // --- Biblioteca compartida ---
    val codigoParaCompartir: String? = null,       // mientras se comparte; 6 dígitos
    val invitados: List<Telefono> = emptyList(),   // quienes escuchan esta biblioteca
    val biblioteca: Telefono? = null,              // de quién se escucha
    // Id de canción → teléfono del que viene. Las suyas se mezclan con las locales; si el teléfono se desconecta, la
    // conexión las saca de aquí Y de la biblioteca: nunca se quedan como disponibles
    val origenes: Map<Long, String> = emptyMap(),

    // --- Control remoto ---
    val codigoParaControlar: String? = null,       // mientras se deja controlar; 6 dígitos
    val controlando: Telefono? = null              // el que se maneja desde aquí
)

interface ConexionTelefonos {
    val estado: StateFlow<EstadoTelefonos>

    fun elegirMedio(medio: MedioConexion)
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
}

object SinConexion : ConexionTelefonos {
    override val estado: StateFlow<EstadoTelefonos> = MutableStateFlow(EstadoTelefonos())
    override fun elegirMedio(medio: MedioConexion) = Unit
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
    val conexion: ConexionTelefonos = SinConexion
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
