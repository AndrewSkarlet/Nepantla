package com.project.nepantla

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.NumberFormat
import java.util.Locale

// ---------- Lo de arriba de Biblioteca (rediseño, interfaz 0.35.0) ----------

// Un icono solo, sin burbuja, como los del encabezado de Inicio. El punto avisa que hay algo distinto a lo de siempre
@Composable
internal fun IconoDeEncabezado(@DrawableRes icono: Int, descripcion: String, conPunto: Boolean = false, onClick: () -> Unit) = Box {
    IconButton(onClick = onClick) { Icon(painterResource(icono), descripcion, Modifier.size(26.dp), tint = MaterialTheme.colorScheme.onSurface) }
    if (conPunto) Box(Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 8.dp).size(10.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
}

// Las secciones, en una sola barra. Cada una mide según su nombre: con cuatro a partes iguales, «Canciones» no cabía
@Composable
internal fun BarraDeSecciones(opciones: List<String>, seleccion: Int, modifier: Modifier = Modifier, onSeleccion: (Int) -> Unit) {
    val c = MaterialTheme.colorScheme
    val delTema = TemasUsuario.elegido?.biblioteca?.secciones ?: SeccionesTema.BARRA
    if (delTema != SeccionesTema.BARRA) return SeccionesSueltas(opciones, seleccion, conFicha = delTema == SeccionesTema.FICHAS, modifier, onSeleccion)
    Row(
        modifier.fillMaxWidth().height(46.dp).shadow(3.dp, CircleShape).background(c.surfaceContainerHigh, CircleShape).selectableGroup()
    ) {
        opciones.forEachIndexed { i, texto ->
            val elegida = i == seleccion
            val fondo by animateColorAsState(if (elegida) c.primary else c.primary.copy(alpha = 0f), label = "seccion$i")
            Box(
                Modifier.weight(texto.length + 4f).fillMaxHeight().clip(CircleShape).background(fondo)
                    .selectable(selected = elegida, role = Role.Tab, onClick = { onSeleccion(i) }),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    texto, color = if (elegida) c.onPrimary else c.onSurface, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = LocalTextStyle.current.fontSize.takeIf { it.isSp } ?: 16.sp),
                    modifier = Modifier.padding(horizontal = 6.dp)
                )
            }
        }
    }
}

// Cada una en su ficha, o solo su nombre con una raya debajo de la elegida. Mide lo mismo que la barra: la lista ya le deja ese sitio.
// El fondo va detrás del texto, porque el contenido pasa por debajo
@Composable
private fun SeccionesSueltas(opciones: List<String>, seleccion: Int, conFicha: Boolean, modifier: Modifier, onSeleccion: (Int) -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().height(46.dp).then(if (conFicha) Modifier else Modifier.background((LocalFondoBase.current ?: c.background).copy(alpha = 0.94f), CircleShape)).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(if (conFicha) 8.dp else 0.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        opciones.forEachIndexed { i, texto ->
            val elegida = i == seleccion
            val fondo by animateColorAsState(if (!conFicha) Color.Transparent else if (elegida) c.primary else c.surfaceContainerHigh, label = "ficha$i")
            Box(
                Modifier.weight(texto.length + 4f).height(if (conFicha) 36.dp else 46.dp).clip(CircleShape).background(fondo)
                    .selectable(selected = elegida, role = Role.Tab, onClick = { onSeleccion(i) }),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    texto, color = when { conFicha && elegida -> c.onPrimary; conFicha || elegida -> c.onSurface; else -> c.onSurfaceVariant },
                    style = MaterialTheme.typography.labelLarge, fontWeight = if (elegida) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                if (elegida && !conFicha) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp).size(24.dp, 3.dp).background(c.primary, CircleShape))
            }
        }
    }
}

// «1,284 · A–Z»: cuántas se ven y en qué orden
internal fun textoDeCantidad(cuantas: Int, orden: OrdenBiblioteca): String {
    val n = NumberFormat.getIntegerInstance(Locale.forLanguageTag("es-MX")).format(cuantas)
    val plural = pluralDe(SeccionBiblioteca.CANCIONES)
    // Por título, el sentido lo dice todo; con lo demás, el nombre del orden
    return "$n · " + if (orden.criterio == CriterioBiblioteca.TITULO) orden.criterio.detalle(orden.ascendente, plural) else orden.criterio.titulo(plural)
}

// Lo primero de Canciones: cuántas son, ver por carpetas y mezclar lo que se ve. Se va con la lista
@Composable
internal fun CabeceraDeCanciones(texto: String, onCarpetas: () -> Unit, onMezclar: () -> Unit, modifier: Modifier = Modifier) = Row(
    modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
) {
    Text(texto, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
    FilledTonalButton(onClick = onCarpetas, shape = CircleShape, modifier = Modifier.height(44.dp)) {
        Icon(painterResource(R.drawable.ic_folder), null, Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text("Carpetas", fontWeight = FontWeight.SemiBold)
    }
    BotonBurbuja(R.drawable.ic_shuffle, "Reproducción mixta", onClick = onMezclar)
}

// El «+» de Listas
@Composable
internal fun HojaListaNueva(onNueva: () -> Unit, onImportar: () -> Unit, onCerrar: () -> Unit) = HojaDeOpciones(
    "Agregar una lista", null,
    listOf(
        listOf(
            TarjetaOpcion("Nueva lista", R.drawable.ic_add) { onCerrar(); onNueva() },
            TarjetaOpcion("Importar un archivo", R.drawable.ic_file_download, subtitulo = "Una lista .m3u8 o .m3u, de esta u otra app") { onCerrar(); onImportar() }
        )
    ), onCerrar
)
