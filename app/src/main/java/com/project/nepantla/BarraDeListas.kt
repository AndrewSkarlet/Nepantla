package com.project.nepantla

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

// Lo que se hace con las listas elegidas (pulsación larga en Listas): la misma barra que con las canciones
@Composable
fun BarraDeListas(
    cantidad: Int,
    onSalir: () -> Unit,
    onSeleccionarTodo: () -> Unit,
    onReproducir: () -> Unit,
    onReproducirSiguiente: () -> Unit,
    onAgregarAFila: () -> Unit,
    onEditar: (() -> Unit)?,       // null: no se puede (varias listas o una automática)
    onEcualizar: (() -> Unit)?,    // lo mismo
    borrables: Int,                // cuántas de las elegidas son tuyas
    onBorrar: () -> Unit,
    modifier: Modifier = Modifier
) = BarraDeSeleccion(
    titulo = textoDeElegidas(cantidad),
    acciones = buildList {
        add(AccionDeSeleccion(R.drawable.ic_play, "Reproducir", onReproducir))
        add(AccionDeSeleccion(R.drawable.ic_queue_add, "Agregar a la fila", onAgregarAFila))
        if (borrables > 0) add(AccionDeSeleccion(R.drawable.ic_delete, "Borrar $borrables ${if (borrables == 1) "lista" else "listas"}", onBorrar))
    },
    mas = listOf(
        listOf(
            TarjetaOpcion("Elegir todo", R.drawable.ic_select_all, iconoFinal = null, onClick = onSeleccionarTodo),
            TarjetaOpcion("Reproducir siguiente", R.drawable.ic_play_next, iconoFinal = null, onClick = onReproducirSiguiente)
        ),
        buildList {
            onEditar?.let { add(TarjetaOpcion("Editar lista", R.drawable.ic_edit, onClick = it)) }
            onEcualizar?.let { add(TarjetaOpcion("Ecualizador de la lista", R.drawable.ic_equalizer, onClick = it)) }
        }
    ),
    onSalir = onSalir, modifier = modifier
)
