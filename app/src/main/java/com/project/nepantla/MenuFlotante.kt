package com.project.nepantla

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp

// ---------- El menú «⋯» de la app ----------
//
// Flotante, junto al botón que lo abre, como el del Álbum (el primero que se hizo así). Los que salen desde
// abajo (HojaDeOpciones) quedan para el reproductor y lo que se abre desde él. Va dentro de un Box con el botón.

@Composable
fun MenuFlotante(abierto: Boolean, onCerrar: () -> Unit, contenido: @Composable ColumnScope.() -> Unit) {
    DropdownMenu(
        expanded = abierto,
        onDismissRequest = onCerrar,
        shape = RoundedCornerShape(esquina(24)),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        offset = DpOffset(0.dp, 8.dp),
        content = contenido
    )
}

// Una opción: icono en el color principal (o un hueco del mismo ancho para que los textos queden alineados).
// `peligro`: borra algo; va en rojo, icono y texto
@Composable
fun ItemMenuFlotante(texto: String, @DrawableRes icono: Int?, peligro: Boolean = false, onClick: () -> Unit) {
    val color = if (peligro) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    DropdownMenuItem(
        text = { Text(texto, style = MaterialTheme.typography.titleMedium, color = if (peligro) color else MaterialTheme.colorScheme.onSurface) },
        leadingIcon = {
            if (icono != null) {
                Icon(painterResource(icono), contentDescription = null, tint = color)
            } else {
                Spacer(Modifier.size(24.dp))
            }
        },
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp)
    )
}

// Entre grupos de opciones
@Composable
fun SeparadorMenu() = HorizontalDivider(Modifier.padding(horizontal = 8.dp))
