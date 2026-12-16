package com.project.nepantla

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

// ---------- Las páginas de Ajustes: secciones de filas agrupadas ----------
//
// Todas comparten los radios (24 dp por fuera, 4 dp entre filas) y la separación de 3 dp
// (formaEnGrupo, como el resto de la app).

class FilasDeSeccion {
    internal val filas = mutableListOf<Pair<Any, @Composable ColumnScope.() -> Unit>>()

    // La clave evita que una fila herede el estado de otra cuando aparecen o desaparecen filas
    fun fila(clave: Any, contenido: @Composable ColumnScope.() -> Unit) {
        filas += clave to contenido
    }
}

@Composable
fun SeccionDeFilas(titulo: String, contenido: FilasDeSeccion.() -> Unit) {
    val filas = FilasDeSeccion().apply(contenido).filas
    if (filas.isEmpty()) return
    Text(
        titulo,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 32.dp, top = 17.dp, bottom = 5.dp)
    )
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        filas.forEachIndexed { i, (clave, fila) ->
            key(clave) {
                Column(
                    Modifier.fillMaxWidth().clip(formaEnGrupo(i, filas.size)).background(colorTarjeta()),
                    content = fila
                )
            }
        }
    }
}

// Título, explicación y, a la derecha, lo que haga falta
@Composable
fun FilaAjuste(
    titulo: String,
    detalle: String? = null,
    onClick: (() -> Unit)? = null,
    final: (@Composable () -> Unit)? = null
) {
    ListItem(
        headlineContent = { Text(titulo) },
        supportingContent = detalle?.let { { Text(it) } },
        trailingContent = final,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    )
}

@Composable
fun FilaInterruptor(titulo: String, detalle: String?, activo: Boolean, onCambio: (Boolean) -> Unit) {
    FilaAjuste(titulo, detalle) { Switch(checked = activo, onCheckedChange = onCambio) }
}

// Un control que ocupa todo el ancho (selector, deslizador): título, control y explicación
@Composable
fun FilaControl(titulo: String, detalle: String? = null, control: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
        Text(titulo, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(bottom = 10.dp))
        control()
        detalle?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FilaDeBotones(modifier: Modifier = Modifier, botones: @Composable FlowRowScope.() -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        content = botones
    )
}

// Acción de Ajustes: píldora con icono (como «Continuar»)
@Composable
fun BotonAjuste(
    texto: String,
    @DrawableRes icono: Int,
    onClick: () -> Unit,
    habilitado: Boolean = true,
    // Borra algo: en el color de error
    peligro: Boolean = false
) {
    Button(
        onClick = onClick,
        enabled = habilitado,
        shape = CircleShape,
        colors = if (peligro) ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer
        ) else ButtonDefaults.buttonColors()
    ) {
        Icon(painterResource(icono), contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(texto)
    }
}
