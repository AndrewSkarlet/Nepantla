package com.project.nepantla

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

// Cómo llevar a un álbum desde el menú de una canción (lo provee la app; Biblioteca lo
// sustituye para que «Atrás» regrese a donde estabas)
val LocalIrAlAlbum = compositionLocalOf<(String) -> Unit> { {} }

// ---------- El menú contextual de una canción ----------
//
// Es uno solo en toda la app: lo abren los tres puntos del reproductor y la pulsación larga
// en Biblioteca, búsqueda, listas, página del artista e Inicio. Cambian las opciones que
// no tienen sentido en cada lugar: el reproductor ofrece temporizador, ecualizador,
// velocidad y volumen; el resto, «Reproducir siguiente» y «Agregar a la fila».

const val ESTABLECER_EQ = "Establecer EQ para esta canción"

enum class OpcionPista {
    REPRODUCIR_SIGUIENTE, AGREGAR_A_FILA, FAVORITA, ANADIR_A_LISTA, QUITAR_DE_LISTA,
    IR_AL_ALBUM, DETALLES, COMPARTIR, COMPARTIR_LETRA,
    TEMPORIZADOR, ECUALIZADOR, VELOCIDAD, VISUALIZADOR, VOLUMEN,
    EQ_DE_CANCION
}

@Composable
fun HojaOpcionesPista(
    titulo: String,
    artista: String,
    favorita: Boolean,
    onCerrar: () -> Unit,
    onOpcion: (OpcionPista) -> Unit,
    enReproductor: Boolean = false,
    // Lista abierta de la que se puede quitar la canción
    quitarDe: String? = null,
    // Lo de Nepantla Red (tarjetasDeRed): vacío sin otro teléfono conectado
    deRed: List<TarjetaOpcion> = emptyList(),
    // El archivo está en otro teléfono: no hay nada que compartir desde aquí
    deOtroTelefono: Boolean = false,
    // Con «Me gusta» o estrellas (Puntuar.kt), en lugar de la tarjeta de favoritos
    puntuacion: (@Composable () -> Unit)? = null
) {
    fun tarjeta(texto: String, icono: Int, opcion: OpcionPista, subtitulo: String? = null) =
        TarjetaOpcion(texto, icono, subtitulo = subtitulo) { onOpcion(opcion) }

    val acciones = buildList {
        if (!enReproductor) {
            add(tarjeta("Reproducir siguiente", R.drawable.ic_play_next, OpcionPista.REPRODUCIR_SIGUIENTE))
            add(tarjeta("Agregar a la fila", R.drawable.ic_queue_add, OpcionPista.AGREGAR_A_FILA))
        }
        if (puntuacion == null) add(
            tarjeta(
                if (favorita) "Quitar de favoritos" else "Agregar a favoritos",
                if (favorita) R.drawable.ic_favorite else R.drawable.ic_favorite_border,
                OpcionPista.FAVORITA
            )
        )
        add(tarjeta("Agregar a la lista", R.drawable.ic_playlist_add, OpcionPista.ANADIR_A_LISTA))
        if (quitarDe != null) add(tarjeta("Quitar de \"$quitarDe\"", R.drawable.ic_playlist, OpcionPista.QUITAR_DE_LISTA))
    }

    val sobreLaPista = buildList {
        add(tarjeta("Ir al álbum", R.drawable.ic_album, OpcionPista.IR_AL_ALBUM))
        add(tarjeta("Detalles", R.drawable.ic_info, OpcionPista.DETALLES))
        // En el reproductor está «Ecualizador», que ya tiene «Esta pista»
        if (!enReproductor) add(tarjeta("Establecer EQ", R.drawable.ic_equalizer, OpcionPista.EQ_DE_CANCION, "Para esta canción"))
        if (!deOtroTelefono) add(tarjeta("Compartir", R.drawable.ic_share, OpcionPista.COMPARTIR))
        add(tarjeta("Compartir letra", R.drawable.ic_lyrics, OpcionPista.COMPARTIR_LETRA))
        if (enReproductor) {
            add(tarjeta("Temporizador de apagado", R.drawable.ic_timer, OpcionPista.TEMPORIZADOR, Temporizador.descripcion()))
            add(tarjeta("Ecualizador", R.drawable.ic_equalizer, OpcionPista.ECUALIZADOR))
            // Con algo puesto dice qué (lo que rige: con BitPerfect, nada)
            add(tarjeta("Velocidad y tono", R.drawable.ic_speed, OpcionPista.VELOCIDAD, textoResumenTempo(AjustesAudio.tempo)))
            // Solo con alguno encendido en Ajustes › Extensiones
            if (Extensiones.visualizadores.isNotEmpty()) add(tarjeta("Visualizador", R.drawable.ic_waveform, OpcionPista.VISUALIZADOR))
            add(
                tarjeta(
                    if (AjustesAudio.volumenVisible) "Ocultar volumen" else "Mostrar volumen",
                    if (AjustesAudio.volumenVisible) R.drawable.ic_volume_off else R.drawable.ic_volume_up,
                    OpcionPista.VOLUMEN
                )
            )
        }
    }

    HojaDeOpciones(titulo, artista, listOf(acciones, deRed, sobreLaPista), onCerrar, puntuacion)
}

// La forma del menú contextual: título y grupos de tarjetas
@Composable
fun HojaDeOpciones(
    titulo: String,
    subtitulo: String?,
    grupos: List<List<TarjetaOpcion>>,
    onCerrar: () -> Unit,
    arriba: (@Composable () -> Unit)? = null
) {
    HojaConTitulo(titulo, subtitulo, onCerrar = onCerrar, completa = true) {
        arriba?.let { it(); Spacer(Modifier.height(6.dp)) }
        grupos.filter { it.isNotEmpty() }.forEachIndexed { i, grupo ->
            if (i > 0) Spacer(Modifier.height(10.dp))
            GrupoTarjetas(grupo, separacion = 2.dp, rellenoVertical = 14.dp)
        }
    }
}

private enum class PasoMenu { OPCIONES, DETALLES, LISTAS }

// El menú de una canción cualquiera de la biblioteca (pulsación larga)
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
    val ecualizar = LocalEcualizarCancion.current
    var paso by remember(cancion.id) { mutableStateOf(PasoMenu.OPCIONES) }
    val alcance = rememberCoroutineScope()

    fun aviso(texto: String) = Toast.makeText(context, texto, Toast.LENGTH_SHORT).show()

    when (paso) {
        PasoMenu.OPCIONES -> HojaOpcionesPista(
            titulo = cancion.titulo,
            artista = cancion.artista,
            favorita = colecciones.esFavorito(cancion.id),
            quitarDe = listaActual,
            deRed = tarjetasDeRed(listOf(cancion), alElegir = onCerrar),
            deOtroTelefono = com.project.nepantla.red.esUriRemota(cancion.uri),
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
                        listaActual?.let { colecciones.quitarDeLista(it, cancion.id) }
                        onCerrar()
                    }
                    OpcionPista.IR_AL_ALBUM -> {
                        onCerrar()
                        irAlAlbum(cancion.identidadAlbum)
                    }
                    OpcionPista.EQ_DE_CANCION -> {
                        onCerrar()
                        ecualizar(cancion)
                    }
                    OpcionPista.DETALLES -> paso = PasoMenu.DETALLES
                    OpcionPista.COMPARTIR -> {
                        compartirArchivo(context, cancion)
                        onCerrar()
                    }
                    OpcionPista.COMPARTIR_LETRA -> alcance.launch { compartirLetra(context, cancion); onCerrar() }
                    // Solo están en el reproductor
                    OpcionPista.TEMPORIZADOR, OpcionPista.ECUALIZADOR,
                    OpcionPista.VELOCIDAD, OpcionPista.VISUALIZADOR, OpcionPista.VOLUMEN -> Unit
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
