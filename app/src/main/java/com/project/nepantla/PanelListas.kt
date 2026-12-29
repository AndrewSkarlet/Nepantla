package com.project.nepantla

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// Panel inferior al seleccionar listas: el mismo aspecto que el de Biblioteca, con las
// opciones de las listas
@Composable
fun PanelListas(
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
) {
    Surface(
        shape = RoundedCornerShape(topStart = esquina(28), topEnd = esquina(28)),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 16.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(Modifier.navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 16.dp)) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(width = 36.dp, height = 4.dp)
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f), CircleShape)
            )
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilledTonalIconButton(onClick = onSalir, shape = CircleShape, modifier = Modifier.size(40.dp)) {
                    Icon(painterResource(R.drawable.ic_close), "Salir de la selección", Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "$cantidad ${if (cantidad == 1) "seleccionada" else "seleccionadas"}",
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Text("Toca para seleccionar", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                TextButton(onClick = onSeleccionarTodo, contentPadding = PaddingValues(horizontal = 10.dp)) {
                    Icon(painterResource(R.drawable.ic_select_all), null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Seleccionar todo", maxLines = 1, softWrap = false)
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PildoraAccion("Reproducir", R.drawable.ic_play, onReproducir, Modifier.weight(1f))
                PildoraAccion("Reproducir siguiente", R.drawable.ic_play_next, onReproducirSiguiente, Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PildoraAccion("Agregar a la fila", R.drawable.ic_queue_add, onAgregarAFila, Modifier.weight(1f))
                PildoraAccion("Editar lista", R.drawable.ic_edit, { onEditar?.invoke() }, Modifier.weight(1f), habilitada = onEditar != null)
            }
            Spacer(Modifier.height(10.dp))
            PildoraAccion("Ecualizador de la lista", R.drawable.ic_equalizer, { onEcualizar?.invoke() }, Modifier.fillMaxWidth(), habilitada = onEcualizar != null)
            if (borrables > 0) {
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = onBorrar,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                    modifier = Modifier.fillMaxWidth().height(52.dp)
                ) {
                    Icon(painterResource(R.drawable.ic_delete), null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Borrar $borrables ${if (borrables == 1) "lista" else "listas"}", maxLines = 1, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
