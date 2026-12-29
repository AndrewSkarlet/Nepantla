package com.project.nepantla

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

// Cómo llevar a un álbum desde el menú de una canción (lo provee la app; Biblioteca lo
// sustituye para que «Atrás» regrese a donde estabas)
val LocalIrAlAlbum = compositionLocalOf<(String) -> Unit> { {} }

// ---------- El menú contextual de una canción ----------
//
// Es uno solo en toda la app: lo abren los tres puntos del reproductor y los de cada canción. El reproductor agrega
// «Mientras suena». El ecualizador de toda la música ya no va aquí: es una pestaña, Sonido.

const val ASIGNAR_EQ = "Asignar EQ a esta canción"

enum class OpcionPista {
    REPRODUCIR_SIGUIENTE, AGREGAR_A_FILA, FAVORITA, ANADIR_A_LISTA, QUITAR_DE_LISTA,
    IR_AL_ALBUM, DETALLES, COMPARTIR, COMPARTIR_LETRA, AUDIOLIBRO, BORRAR,
    TEMPORIZADOR, VELOCIDAD, VISUALIZADOR, VOLUMEN, MARCAS_DE_LIBRO,
    EQ_DE_CANCION
}

// El EQ que tiene asignado la canción, para decirlo en su menú. null: ninguno, suena con el de siempre
@Composable
private fun rememberEqDeCancion(id: Long?): String? {
    val context = LocalContext.current
    val guardados = rememberCambiosEq(AlmacenEq::guardados)
    val nombre by produceState<String?>(null, id, guardados) {
        value = if (id == null) null else withContext(Dispatchers.IO) { runCatching { AlmacenEq.edicion(context).asignado(ObjetivoEq.cancion(id))?.nombre }.getOrNull() }
    }
    return nombre
}

@Composable
fun HojaOpcionesPista(
    titulo: String,
    artista: String,
    // null: lo que suena no está en la biblioteca
    cancion: Cancion?,
    favorita: Boolean,
    onCerrar: () -> Unit,
    onOpcion: (OpcionPista) -> Unit,
    enReproductor: Boolean = false,
    // Lista abierta de la que se puede quitar la canción
    quitarDe: String? = null,
    // Lo de Nepantla Red (tarjetasDeRed): vacío sin otro teléfono conectado
    deRed: List<TarjetaOpcion> = emptyList(),
    // Con «Me gusta» o estrellas (Puntuar.kt), en lugar del botón de favorita
    puntuacion: (@Composable () -> Unit)? = null
) {
    // El archivo está en otro teléfono: aquí no hay nada que compartir ni que borrar
    val deOtroTelefono = cancion != null && com.project.nepantla.red.esUriRemota(cancion.uri)
    fun tarjeta(texto: String, icono: Int, opcion: OpcionPista, subtitulo: String? = null, valor: String? = null) =
        TarjetaOpcion(texto, icono, subtitulo = subtitulo, valor = valor) { onOpcion(opcion) }

    val botones = buildList {
        if (puntuacion == null) add(BotonDeMenu(if (favorita) "Quitar" else "Favorita", if (favorita) R.drawable.ic_favorite else R.drawable.ic_favorite_border, favorita, if (favorita) "Quitar de favoritas" else "Agregar a favoritas") { onOpcion(OpcionPista.FAVORITA) })
        add(BotonDeMenu("A una lista", R.drawable.ic_playlist_add, descripcion = "Agregar a una lista") { onOpcion(OpcionPista.ANADIR_A_LISTA) })
        add(BotonDeMenu("Sigue esta", R.drawable.ic_play_next, descripcion = "Reproducir siguiente") { onOpcion(OpcionPista.REPRODUCIR_SIGUIENTE) })
        add(BotonDeMenu("A la fila", R.drawable.ic_queue_add, descripcion = "Agregar a la fila") { onOpcion(OpcionPista.AGREGAR_A_FILA) })
    }
    val eq = rememberEqDeCancion(cancion?.id)
    val suEq = tarjeta("Asignar EQ", R.drawable.ic_equalizer, OpcionPista.EQ_DE_CANCION, valor = eq ?: "El global")
    val grupos = buildList {
        if (enReproductor) add(GrupoDeMenu("Mientras suena", buildList {
            if (cancion != null && cancion.id in MarcasAudiolibro.ids)
                add(tarjeta("Marcas del audiolibro", R.drawable.ic_flag, OpcionPista.MARCAS_DE_LIBRO, valor = LibrosEnCurso.marcas[cancion.id]?.size?.toString()))
            if (cancion != null) add(suEq)
            // Lo que rige: con BitPerfect, nada
            add(tarjeta("Velocidad y tono", R.drawable.ic_speed, OpcionPista.VELOCIDAD, valor = textoResumenTempo(AjustesAudio.tempo) ?: "1x"))
            add(tarjeta("Temporizador", R.drawable.ic_timer, OpcionPista.TEMPORIZADOR, valor = Temporizador.descripcion() ?: "Apagado"))
            // Solo con alguno encendido en Ajustes › Extensiones
            if (Extensiones.visualizadores.isNotEmpty()) add(tarjeta("Visualizador", R.drawable.ic_waveform, OpcionPista.VISUALIZADOR))
            add(TarjetaOpcion("Volumen en el reproductor", R.drawable.ic_volume_up, puesta = AjustesAudio.volumenVisible) { onOpcion(OpcionPista.VOLUMEN) })
        }))
        if (cancion != null) {
            add(GrupoDeMenu("Compartir", buildList {
                if (!deOtroTelefono) add(tarjeta("Compartir la canción", R.drawable.ic_share, OpcionPista.COMPARTIR))
                add(tarjeta("Compartir la letra", R.drawable.ic_lyrics, OpcionPista.COMPARTIR_LETRA))
                addAll(deRed)
            }))
            add(GrupoDeMenu("La canción", buildList {
                if (!enReproductor) add(suEq)
                add(tarjeta("Ir al álbum", R.drawable.ic_album, OpcionPista.IR_AL_ALBUM))
                add(tarjeta("Detalles", R.drawable.ic_info, OpcionPista.DETALLES))
                add(TarjetaOpcion(if (cancion.id in MarcasAudiolibro.ids) "Quitar de audiolibros" else "Marcar como audiolibro", R.drawable.ic_audiobook, iconoFinal = null) { onOpcion(OpcionPista.AUDIOLIBRO) })
                if (quitarDe != null) add(TarjetaOpcion("Quitar de «$quitarDe»", R.drawable.ic_playlist, iconoFinal = null) { onOpcion(OpcionPista.QUITAR_DE_LISTA) })
                if (!deOtroTelefono) add(TarjetaOpcion("Borrar del teléfono", R.drawable.ic_delete, iconoFinal = null) { onOpcion(OpcionPista.BORRAR) })
            }))
        }
    }
    HojaConTitulo(titulo, artista, onCerrar = onCerrar, completa = true) {
        if (cancion != null) {
            puntuacion?.let { it(); Spacer(Modifier.height(6.dp)) }
            BotonesDeMenu(botones)
        }
        grupos.filter { it.opciones.isNotEmpty() }.forEach { g ->
            TituloDeHoja(g.titulo)
            GrupoTarjetas(g.opciones, separacion = 2.dp, rellenoVertical = 14.dp)
        }
    }
}

private class GrupoDeMenu(val titulo: String, val opciones: List<TarjetaOpcion>)

internal class BotonDeMenu(val texto: String, val icono: Int, val puesto: Boolean = false, val descripcion: String = texto, val onClick: () -> Unit)

// Lo que más se usa, en botones altos del mismo ancho: el icono y, debajo, su nombre
@Composable
internal fun BotonesDeMenu(botones: List<BotonDeMenu>) = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    val c = MaterialTheme.colorScheme
    botones.forEach { b ->
        val tinta = if (b.puesto) c.onPrimary else c.onSecondaryContainer
        Column(
            Modifier.weight(1f).clip(RoundedCornerShape(esquina(22))).background(if (b.puesto) c.primary else c.secondaryContainer)
                .clickable(onClickLabel = b.descripcion, role = Role.Button, onClick = b.onClick).padding(horizontal = 4.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(painterResource(b.icono), null, Modifier.size(24.dp), tint = tinta)
            Text(b.texto, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = tinta, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// La forma de un menú corto: título y grupos de tarjetas
@Composable
fun HojaDeOpciones(titulo: String, subtitulo: String?, grupos: List<List<TarjetaOpcion>>, onCerrar: () -> Unit) {
    HojaConTitulo(titulo, subtitulo, onCerrar = onCerrar, completa = true) {
        grupos.filter { it.isNotEmpty() }.forEachIndexed { i, grupo ->
            if (i > 0) Spacer(Modifier.height(10.dp))
            GrupoTarjetas(grupo, separacion = 2.dp, rellenoVertical = 14.dp)
        }
    }
}

private enum class PasoMenu { OPCIONES, DETALLES, LISTAS }

// El menú de una canción cualquiera de la biblioteca (sus tres puntos)
@Composable
fun MenuCancion(
    cancion: Cancion,
    colecciones: Colecciones,
    listaActual: String?,
    acciones: AccionesReproductor,
    onCerrar: () -> Unit
) {
    val context = LocalContext.current
    val irAlAlbum = LocalIrAlAlbum.current
    val ecualizar = LocalEcualizar.current
    val abrirLetra = LocalCompartirLetra.current
    val eliminar = rememberEliminador(onCerrar)
    var paso by remember(cancion.id) { mutableStateOf(PasoMenu.OPCIONES) }

    fun aviso(texto: String) = Toast.makeText(context, texto, Toast.LENGTH_SHORT).show()

    when (paso) {
        PasoMenu.OPCIONES -> HojaOpcionesPista(
            titulo = cancion.titulo,
            artista = cancion.artista,
            cancion = cancion,
            favorita = colecciones.esFavorito(cancion.id),
            quitarDe = listaActual,
            deRed = tarjetasDeRed(listOf(cancion), alElegir = onCerrar),
            puntuacion = if (colecciones.formaDePuntuar == FormaDePuntuar.FAVORITAS) null else ({ TarjetaDePuntuacion(cancion.id, colecciones) }),
            onCerrar = onCerrar,
            onOpcion = { opcion ->
                when (opcion) {
                    OpcionPista.REPRODUCIR_SIGUIENTE -> {
                        acciones.reproducirSiguiente(listOf(cancion))
                        aviso(acciones.avisoDeSiguiente(varias = false))
                        onCerrar()
                    }
                    OpcionPista.AGREGAR_A_FILA -> {
                        acciones.agregarAFila(listOf(cancion))
                        aviso("Agregada a la fila")
                        onCerrar()
                    }
                    OpcionPista.FAVORITA -> {
                        colecciones.alternarFavorito(cancion.id)
                        onCerrar()
                    }
                    OpcionPista.ANADIR_A_LISTA -> paso = PasoMenu.LISTAS
                    OpcionPista.QUITAR_DE_LISTA -> {
                        listaActual?.let { quitarConAviso(colecciones, it, listOf(cancion.id)) }
                        onCerrar()
                    }
                    OpcionPista.IR_AL_ALBUM -> {
                        onCerrar()
                        irAlAlbum(cancion.identidadAlbum)
                    }
                    OpcionPista.EQ_DE_CANCION -> {
                        onCerrar()
                        ecualizar(DestinoEq.cancion(cancion))
                    }
                    OpcionPista.DETALLES -> paso = PasoMenu.DETALLES
                    OpcionPista.COMPARTIR -> {
                        compartirArchivo(context, cancion)
                        onCerrar()
                    }
                    OpcionPista.COMPARTIR_LETRA -> { onCerrar(); abrirLetra(cancion) }
                    OpcionPista.AUDIOLIBRO -> marcarAudiolibro(context, cancion, onCerrar)
                    // El menú se queda hasta que Android conteste: sin él se perdería su respuesta
                    OpcionPista.BORRAR -> eliminar(listOf(cancion))
                    // Solo están en el reproductor
                    OpcionPista.TEMPORIZADOR, OpcionPista.VELOCIDAD, OpcionPista.VISUALIZADOR, OpcionPista.VOLUMEN, OpcionPista.MARCAS_DE_LIBRO -> Unit
                }
            }
        )

        PasoMenu.DETALLES -> HojaDetalles(cancion, info = null, duracionMs = cancion.duracionMs, onCerrar = onCerrar)

        PasoMenu.LISTAS -> AnadirALista(listOf(cancion), colecciones, excluir = listaActual, onTerminar = onCerrar)
    }
}

// ---------- Añadir a una lista ----------

// La misma solapa para una canción, un álbum, una selección o la fila: eliges la lista (o
// creas una nueva, que recibe las canciones)
@Composable
fun AnadirALista(
    canciones: List<Cancion>,
    colecciones: Colecciones,
    excluir: String? = null,
    onTerminar: () -> Unit
) {
    val context = LocalContext.current
    var creando by remember { mutableStateOf(false) }

    fun aviso(texto: String) = Toast.makeText(context, texto, Toast.LENGTH_SHORT).show()

    if (creando) {
        DialogoNuevaLista(
            onCerrar = onTerminar,
            onCrear = { nombre ->
                if (colecciones.crearLista(nombre)) {
                    colecciones.agregarALista(nombre.trim(), canciones.map { it.id })
                    aviso("Agregado a \"${nombre.trim()}\"")
                } else {
                    aviso("Ya existe una lista con ese nombre")
                }
                onTerminar()
            }
        )
        return
    }

    val listas = colecciones.listas.keys.filter { it != excluir }.sortedBy { it.lowercase() }
    HojaConTitulo("Agregar a la lista", canciones.singleOrNull()?.titulo ?: textoCanciones(canciones.size), onCerrar = onTerminar, completa = true) {
        GrupoTarjetas(
            listas.map { nombre ->
                val cuantas = colecciones.listas[nombre]?.size ?: 0
                TarjetaOpcion(
                    nombre, R.drawable.ic_playlist,
                    subtitulo = textoCanciones(cuantas),
                    iconoFinal = null
                ) {
                    colecciones.agregarALista(nombre, canciones.map { it.id })
                    aviso("Agregado a \"$nombre\"")
                    onTerminar()
                }
            } + TarjetaOpcion("Nueva lista…", R.drawable.ic_add, iconoFinal = null) { creando = true },
            separacion = 2.dp,
            rellenoVertical = 14.dp
        )
    }
}
