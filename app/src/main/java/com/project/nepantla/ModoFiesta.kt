package com.project.nepantla

import androidx.compose.ui.graphics.ImageBitmap
import com.project.nepantla.red.AjustesFiesta
import com.project.nepantla.red.EnFiesta
import com.project.nepantla.red.EstadoFiesta
import com.project.nepantla.red.Ficha
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// ---------- Modo fiesta: lo que ve la interfaz (Nepantla 0.15.0) ----------
//
// Un teléfono toca y los invitados ponen canciones en su fila. La de verdad es FiestaRed; las reglas, en red/Fiesta.kt.

// La de este teléfono. `codigo` y `qr` null = preparándose, o sin Wi-Fi
data class FiestaPropia(
    val codigo: String? = null, val qr: String? = null,
    // Quién invita: el nombre del perfil, o el del teléfono si no se ha puesto uno
    val nombre: String = "",
    val invitados: List<Telefono> = emptyList(), val conectados: Set<String> = emptySet(),
    val sonando: EnFiesta? = null, val suena: Boolean = false,
    val fila: List<EnFiesta> = emptyList(), val porAprobar: List<EnFiesta> = emptyList(),
    val ajustes: AjustesFiesta = AjustesFiesta(),
    // Alguna está donde la puso el anfitrión, y no donde le tocaba
    val acomodada: Boolean = false,
    // El modo de repetición no deja pasar a la siguiente: las de los invitados nunca sonarían
    val atorada: ModoRepeticion? = null
)

// La de otro, en la que se está. `estado` null = aún no lo cuenta
data class FiestaAjena(val anfitrion: Telefono, val conectado: Boolean = false, val estado: EstadoFiesta? = null)

data class EstadoModoFiesta(val propia: FiestaPropia? = null, val ajena: FiestaAjena? = null)

// Lo que encontró la búsqueda en la música del anfitrión. null en ControlFiesta.buscar = no contestó
class HalladasEnFiesta(val canciones: List<Ficha>, val total: Int)

interface ControlFiesta {
    val estado: StateFlow<EstadoModoFiesta>

    // --- Quien toca ---
    fun empezar() = Unit
    fun terminar() = Unit
    fun ajustar(a: AjustesFiesta) = Unit
    fun aprobar(uid: Int) = Unit
    // Vale también para decir que no a una por aprobar
    fun quitar(uid: Int) = Unit
    // Pone una de la fila delante de `antesDe`; null = al final. Un invitado no puede
    fun mover(uid: Int, antesDe: Int?) = Unit
    // Quita ese orden: otra vez por turnos, o como llegaron
    fun desacomodar() = Unit
    fun sacar(invitado: Telefono) = Unit
    // Quita el modo de repetición que la tiene atorada
    fun destrabar() = Unit

    // --- El invitado ---
    // `anfitrion` null: solo se sabe el código
    fun unirme(anfitrion: Telefono?, codigo: String) = Unit
    // `direccion`: como en ConexionTelefonos.escucharEn. false = está mal escrita
    fun unirmeEn(direccion: String, codigo: String): Boolean = false
    fun salir() = Unit
    suspend fun buscar(texto: String, desde: Int): HalladasEnFiesta? = null
    // Lo que pasó, para decirlo: «Ya está en la fila»
    suspend fun poner(ficha: Ficha): String = ""
    suspend fun ponerMia(cancion: Cancion): String = ""
    suspend fun quitarMia(uid: Int) = Unit
    // De una canción del anfitrión, por su id allá
    suspend fun portada(id: String): ImageBitmap? = null
}

object SinFiesta : ControlFiesta { override val estado: StateFlow<EstadoModoFiesta> = MutableStateFlow(EstadoModoFiesta()) }

const val PONIENDO_LISTA = "Lista: ya está en la fila"
const val PONIENDO_ESPERA = "Enviada: falta que la aprueben"

fun textoQuedan(quedan: Int?): String = when (quedan) {
    null -> "Pon las que quieras"
    0 -> "Ya pusiste las tuyas. Vuelves a pedir cuando suenen."
    1 -> "Te queda 1 canción"
    else -> "Te quedan $quedan canciones"
}

fun textoEnLaFiesta(n: Int): String = when (n) { 0 -> "Todavía no llega nadie"; 1 -> "En la fiesta · 1 invitado"; else -> "En la fiesta · $n invitados" }

// Para el círculo de cada quien
fun inicialDe(nombre: String): String = nombre.trim().let { if (it.isEmpty()) "?" else String(Character.toChars(it.codePointAt(0))) }.uppercase()
