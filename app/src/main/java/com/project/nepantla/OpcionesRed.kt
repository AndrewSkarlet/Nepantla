package com.project.nepantla

import androidx.annotation.DrawableRes
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import com.project.nepantla.red.Envio
import com.project.nepantla.red.EstadoEnvio
import com.project.nepantla.red.textoDelFinal
import java.util.Locale

// ---------- Nepantla Red en los menús de canciones, álbumes y selección (Interfaz 1.3.0) ----------
//
// Qué se puede hacer con unas canciones entre los dos teléfonos: enviarlas, guardarlas aquí o conservar las prestadas. Las
// reglas van sin Compose (las prueba OpcionesRedTest); sin otro teléfono conectado no hay ninguna opción y los menús no cambian.

enum class AccionRed(@param:DrawableRes val icono: Int) {
    ENVIAR(R.drawable.ic_file_upload), GUARDAR(R.drawable.ic_file_download), CONSERVAR(R.drawable.ic_check), GUARDAR_MEJOR(R.drawable.ic_sparkle)
}

data class OpcionRed(val accion: AccionRed, val texto: String, val detalle: String?, val canciones: List<Cancion>, val telefono: Telefono? = null)

fun opcionesDeRed(canciones: List<Cancion>, estado: EstadoTelefonos): List<OpcionRed> {
    if (canciones.isEmpty()) return emptyList()
    val prestadas = canciones.filter { it.id in estado.temporales || it.id in estado.prestadas }
    val ajenas = canciones.filter { it.id in estado.origenes && it.id !in estado.temporales }
    val propias = canciones.filter { it.id !in estado.origenes && it.id !in estado.temporales }
    fun cuantas(l: List<Cancion>) = if (l.size == canciones.size) null else textoPistas(l.size)
    return buildList {
        if (prestadas.isNotEmpty()) add(OpcionRed(AccionRed.CONSERVAR, "Conservar", cuantas(prestadas) ?: "Si no, se borra cuando deje de sonar", prestadas))
        canciones.singleOrNull()?.let { c -> estado.disponibles[c.id] }?.let { d ->
            add(OpcionRed(AccionRed.GUARDAR_MEJOR, textoDisponible(d), "En ${d.telefono}. Toca para guardarla aquí", listOf(d.cancion)))
        }
        if (ajenas.isNotEmpty()) add(OpcionRed(AccionRed.GUARDAR, "Guardar en este teléfono", cuantas(ajenas), ajenas))
        // Las prestadas de este teléfono ya van con «Conservar»
        val enviables = propias.filter { it.id !in estado.prestadas }
        if (enviables.isNotEmpty()) estado.emparejados.filter { it.id in estado.conectados }.forEach { t ->
            add(OpcionRed(AccionRed.ENVIAR, "Enviar a ${t.nombre}", cuantas(enviables), enviables, t))
        }
    }
}

fun ConexionTelefonos.hacer(o: OpcionRed, albumCompleto: Boolean) = when (o.accion) {
    AccionRed.ENVIAR -> o.telefono?.let { enviar(it, o.canciones, albumCompleto) } ?: Unit
    AccionRed.GUARDAR -> guardarAqui(o.canciones, albumCompleto)
    AccionRed.GUARDAR_MEJOR -> guardarAqui(o.canciones)
    AccionRed.CONSERVAR -> conservar(o.canciones)
}

// Las mismas opciones, como tarjetas de un menú
@Composable
fun tarjetasDeRed(canciones: List<Cancion>, albumCompleto: Boolean = false, alElegir: () -> Unit): List<TarjetaOpcion> {
    val conexion = Telefonos.conexion
    val estado by conexion.estado.collectAsState()
    return opcionesDeRed(canciones, estado).map { o ->
        TarjetaOpcion(o.texto, o.accion.icono, o.detalle, iconoFinal = null) { conexion.hacer(o, albumCompleto); alElegir() }
    }
}

// Para un álbum o una selección: la hoja con las opciones
@Composable
fun HojaOtroTelefono(canciones: List<Cancion>, titulo: String, albumCompleto: Boolean, onCerrar: () -> Unit) {
    val tarjetas = tarjetasDeRed(canciones, albumCompleto, onCerrar)
    HojaConTitulo("Otro teléfono", titulo, onCerrar = onCerrar, completa = true) {
        // Se desconectó con la hoja abierta
        if (tarjetas.isEmpty()) Text("No hay otro teléfono conectado.") else GrupoTarjetas(tarjetas, rellenoVertical = 14.dp)
    }
}

// ----- Bajo cada canción -----

// Lo que se dice además de «De <teléfono>». Aparte de EstadoTelefonos: ese cambia con cada avance de un envío, y las listas no
// tienen que volver a dibujarse por eso
data class MarcasRed(val temporales: Set<Long> = emptySet(), val disponibles: Map<Long, Disponible> = emptyMap())

val LocalMarcasRed = compositionLocalOf { MarcasRed() }

// «De Sala · Temporal», «Disponible en FLAC 24/96»; null = nada que decir
fun textoDeRed(ids: List<Long>, origenes: Map<Long, String>, marcas: MarcasRed): String? = listOfNotNull(
    origenComun(ids, origenes)?.let { textoOrigen(it) },
    "Temporal".takeIf { ids.isNotEmpty() && marcas.temporales.isNotEmpty() && ids.all { it in marcas.temporales } },
    ids.singleOrNull()?.let { marcas.disponibles[it] }?.let { textoDisponible(it) }
).joinToString(" · ").ifEmpty { null }

// ----- Envíos y caché -----

fun textoEnvio(e: Envio): String = when (e.estado) {
    EstadoEnvio.EN_FILA -> "En fila"
    EstadoEnvio.PASANDO -> listOfNotNull(
        "${if (e.recibo) "Llega de" else "Sale a"} ${e.telefono}", "${e.hechos} de ${e.total} archivos".takeIf { e.total > 0 }, "${(e.avance * 100).toInt()}\u00A0%"
    ).joinToString(" · ")
    EstadoEnvio.ESPERANDO -> "Esperando a ${e.telefono}: sigue solo cuando vuelva"
    EstadoEnvio.CANCELADO -> "Cancelado"
    EstadoEnvio.LISTO, EstadoEnvio.FALLO -> textoDelFinal(e).orEmpty()
}

private const val GB = 1L shl 30
// Los topes que se ofrecen; 0 = solo lo que suena
val TOPES_CACHE: List<Long> = listOf(0, 1, 2, 5, 10, 20).map { it * GB }

fun textoTope(bytes: Long): String = if (bytes == 0L) "Nada" else "${bytes / GB} GB"

fun textoEspacio(bytes: Long): String = when {
    bytes >= GB -> String.format(Locale.US, "%.1f GB", bytes.toDouble() / GB)
    bytes >= 1L shl 20 -> "${bytes shr 20} MB"
    bytes > 0 -> "menos de 1 MB"
    else -> "nada"
}

// El volumen del teléfono que se controla (la sesión de Media3 lo da como dispositivo remoto)
data class VolumenRemoto(val actual: Int, val maximo: Int, val fijar: (Int) -> Unit) {
    val fraccion: Float get() = if (maximo <= 0) 0f else (actual.toFloat() / maximo).coerceIn(0f, 1f)
    fun fijarFraccion(f: Float) = fijar(Math.round(f.coerceIn(0f, 1f) * maximo))
    // `fijar` es siempre el mismo camino: que no cuente como un cambio
    override fun equals(other: Any?) = other is VolumenRemoto && actual == other.actual && maximo == other.maximo
    override fun hashCode() = actual * 31 + maximo
}
