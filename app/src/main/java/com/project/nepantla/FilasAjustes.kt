package com.project.nepantla

import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.height
import androidx.compose.ui.text.font.FontWeight
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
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
    if (FilasDeSeccion().apply(contenido).filas.isEmpty()) return
    TituloSeccion(titulo)
    GrupoDeFilas(arriba = 0.dp, contenido = contenido)
}

@Composable
fun TituloSeccion(titulo: String) = Text(
    titulo,
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(start = 32.dp, top = 13.dp, bottom = 5.dp)
)

// Las filas, sin título: se separan de lo de arriba y lo de abajo igual que una tarjeta
@Composable
fun GrupoDeFilas(arriba: Dp = MARGEN_DE_BLOQUE, lados: Dp = 16.dp, contenido: FilasDeSeccion.() -> Unit) {
    val filas = FilasDeSeccion().apply(contenido).filas
    Column(Modifier.padding(start = lados, end = lados, top = arriba, bottom = MARGEN_DE_BLOQUE), verticalArrangement = Arrangement.spacedBy(3.dp)) {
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

// Icono, título, explicación y, a la derecha, lo que haga falta. Las acciones también son
// filas como esta: se tocan enteras.
@Composable
fun FilaAjuste(
    titulo: String,
    detalle: String? = null,
    onClick: (() -> Unit)? = null,
    @DrawableRes icono: Int? = null,
    // false: se ve atenuada y no responde
    habilitada: Boolean = true,
    // Lo que borra, en rojo
    peligro: Boolean = false,
    // Debajo del detalle
    insignia: (@Composable () -> Unit)? = null,
    final: (@Composable () -> Unit)? = null
) {
    // Fila propia y no ListItem: con textos de tres líneas, ListItem deja el icono y el
    // interruptor arriba; aquí van siempre centrados
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(enabled = habilitada, onClick = onClick) else Modifier)
            .alpha(if (habilitada) 1f else 0.38f)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        if (icono != null) {
            IconoEnContenedor(icono)
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(titulo, style = MaterialTheme.typography.bodyLarge, color = if (peligro) MaterialTheme.colorScheme.error else Color.Unspecified)
            detalle?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            insignia?.invoke()
        }
        final?.let {
            Spacer(Modifier.width(12.dp))
            it()
        }
    }
}

@Composable
fun FilaInterruptor(
    titulo: String,
    detalle: String?,
    activo: Boolean,
    @DrawableRes icono: Int? = null,
    insignia: (@Composable () -> Unit)? = null,
    habilitada: Boolean = true,
    onCambio: (Boolean) -> Unit
) {
    // Toda la fila prende y apaga (como en Filtros de Biblioteca); el interruptor solo lo muestra
    FilaAjuste(titulo, detalle, icono = icono, insignia = insignia, habilitada = habilitada, onClick = { onCambio(!activo) }) {
        Interruptor(activo, null)
    }
}

// Para una fila propia con un Interruptor (pasándole onCheckedChange = null): toda la fila lo prende y apaga
fun Modifier.alternable(activo: Boolean, habilitado: Boolean = true, onCambio: (Boolean) -> Unit): Modifier =
    toggleable(value = activo, enabled = habilitado, role = Role.Switch, onValueChange = onCambio)

// El interruptor de toda la app: encendido lleva la palomita (como en Android). Mismos parámetros que
// Switch para poder cambiarlo sin más
@Composable
fun Interruptor(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
        thumbContent = if (checked) {
            { Icon(painterResource(R.drawable.ic_check), null, Modifier.size(SwitchDefaults.IconSize)) }
        } else null
    )
}

// Un control que ocupa todo el ancho (selector, deslizador): título, control y explicación
@Composable
fun FilaControl(
    titulo: String, detalle: String? = null,
    // Lo elegido, a la derecha del título (un deslizador)
    valor: String? = null, control: @Composable ColumnScope.() -> Unit
) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(titulo, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            valor?.let { ValorEnPastilla(it) }
        }
        detalle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Spacer(Modifier.height(10.dp))
        control()
    }
}

// El valor de una barra que se arrastra, en una pastilla a la derecha del título (como en Velocidad y tono).
// Todas las barras de la app lo muestran así
@Composable
fun ValorEnPastilla(texto: String) {
    Box(
        Modifier
            .background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        Text(texto, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

// Lo que tiene puesto una fila que abre otra cosa
@Composable
internal fun ValorYFlecha(valor: String?) = Row(verticalAlignment = Alignment.CenterVertically) {
    valor?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 6.dp)) }
    Icon(painterResource(R.drawable.ic_chevron_right), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

// Una de varias, con palomita en la elegida: cuando cada opción necesita explicarse
@Composable
internal fun FilaElegible(titulo: String, detalle: String?, elegida: Boolean, @DrawableRes icono: Int? = null, onElegir: () -> Unit) = Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier.fillMaxWidth().selectable(selected = elegida, role = Role.RadioButton, onClick = onElegir).padding(horizontal = 16.dp, vertical = 14.dp)
) {
    val c = MaterialTheme.colorScheme
    if (icono != null) {
        IconoEnContenedor(icono)
        Spacer(Modifier.width(14.dp))
    }
    Column(Modifier.weight(1f)) {
        Text(titulo, style = MaterialTheme.typography.bodyLarge, color = if (elegida) c.primary else Color.Unspecified, fontWeight = if (elegida) androidx.compose.ui.text.font.FontWeight.SemiBold else null)
        detalle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) }
    }
    if (elegida) Icon(painterResource(R.drawable.ic_check), null, Modifier.padding(start = 12.dp).size(24.dp), tint = c.primary)
}

// Lo que explica un grupo, debajo de él
@Composable
internal fun NotaDeSeccion(texto: String) = Text(
    texto, Modifier.padding(start = 32.dp, end = 32.dp, top = 6.dp, bottom = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
)
