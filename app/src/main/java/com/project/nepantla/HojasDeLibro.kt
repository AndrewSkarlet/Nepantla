package com.project.nepantla

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// ---------- Un audiolibro: su fila, sus opciones y sus marcas ----------

// Donde se quedó, o desde el principio si es nuevo o ya se terminó. El que se terminó olvida sus partes: si no, la siguiente que se
// escogiera a mano empezaría a la mitad
fun seguirLibro(libro: GrupoAlbum, acciones: AccionesReproductor) {
    val a = avanceDe(libro.pistas, LibrosEnCurso.puntos)
    if (a?.terminado == true) LibrosEnCurso.olvidar(libro.pistas)
    acciones.reproducir(libro.pistas, a?.indice ?: 0, a?.ms ?: 0L)
}

@Composable
internal fun BarraDeAvance(fraccion: Float, modifier: Modifier = Modifier) = LinearProgressIndicator(
    progress = { fraccion }, modifier.fillMaxWidth().height(4.dp).clip(CircleShape), trackColor = MaterialTheme.colorScheme.surfaceContainerHighest, drawStopIndicator = {}
)

// Tocarla sigue donde se quedó; ⋮ o mantenerla abre lo demás
@Composable
internal fun FilaDeLibro(libro: GrupoAlbum, posicion: Int, total: Int, acciones: AccionesReproductor, onOpciones: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val avance = avanceDe(libro.pistas, LibrosEnCurso.puntos)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(formaEnGrupo(posicion, total)).background(colorTarjeta())
            .combinedClickable(onClickLabel = if (avance == null) "Escuchar" else "Seguir", onLongClick = onOpciones) { seguirLibro(libro, acciones) }
            .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp)
    ) {
        Caratula(nombreDeLibro(libro), tamano = 60.dp, esquinas = 14.dp, id = libro.pistas.first().id, resolucionMax = 160)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(nombreDeLibro(libro), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detalleDeLibro(libro), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (avance != null) {
                Text(textoDeAvance(avance, libro.pistas.size), style = MaterialTheme.typography.bodySmall, color = c.primary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!avance.terminado) BarraDeAvance(avance.fraccion, Modifier.padding(top = 6.dp))
            }
        }
        IconButton(onOpciones) { Icon(painterResource(R.drawable.ic_more_vert), "Opciones de ${nombreDeLibro(libro)}", tint = c.onSurfaceVariant) }
    }
}

@Composable
internal fun OpcionesDeLibro(libro: GrupoAlbum, acciones: AccionesReproductor, onVerPartes: () -> Unit, onCerrar: () -> Unit) {
    val context = LocalContext.current
    var enMarcas by remember { mutableStateOf(false) }
    val avance = avanceDe(libro.pistas, LibrosEnCurso.puntos)
    val cuantas = libro.pistas.sumOf { LibrosEnCurso.marcas[it.id].orEmpty().size }
    if (enMarcas) return HojaMarcasDeLibro(libro, null, acciones, onCerrar)
    HojaConTitulo(nombreDeLibro(libro), avance?.let { textoDeAvance(it, libro.pistas.size) } ?: detalleDeLibro(libro), onCerrar = onCerrar) {
        GrupoTarjetas(buildList {
            add(TarjetaOpcion(if (avance == null || avance.terminado) "Escuchar" else "Seguir donde te quedaste", R.drawable.ic_play, iconoFinal = null) { seguirLibro(libro, acciones); onCerrar() })
            if (avance != null && !avance.terminado) add(TarjetaOpcion("Empezar desde el principio", R.drawable.ic_restablecer, iconoFinal = null) {
                LibrosEnCurso.olvidar(libro.pistas)
                acciones.reproducir(libro.pistas, 0, 0L)
                onCerrar()
            })
            if (libro.pistas.size > 1) add(TarjetaOpcion("Ver sus ${libro.pistas.size} partes", R.drawable.ic_view_list) { onCerrar(); onVerPartes() })
            add(TarjetaOpcion("Marcas", R.drawable.ic_flag, valor = if (cuantas == 0) "Ninguna" else "$cuantas") { enMarcas = true })
            add(TarjetaOpcion("Quitar de audiolibros", R.drawable.ic_audiobook, subtitulo = "Vuelve a tu música", iconoFinal = null) { MarcasAudiolibro.marcar(context, libro.pistas, false); onCerrar() })
        })
    }
}

// Lo que suena, para poner una marca justo ahí
internal class PuntoSonando(val id: Long, val ms: Long)

private class MarcaEnParte(val parte: Int, val id: Long, val marca: MarcaDeLibro)

// `sonando` null: se abrió desde la lista, y no hay dónde ponerla
@Composable
internal fun HojaMarcasDeLibro(libro: GrupoAlbum, sonando: PuntoSonando?, acciones: AccionesReproductor, onCerrar: () -> Unit) {
    val varias = libro.pistas.size > 1
    val todas = libro.pistas.flatMapIndexed { i, p -> LibrosEnCurso.marcas[p.id].orEmpty().map { MarcaEnParte(i, p.id, it) } }
    var nombrando by remember { mutableStateOf<MarcaEnParte?>(null) }
    // Donde estaba al abrir la hoja: mientras se piensa, el libro sigue
    val aqui = remember { sonando }
    fun titulo(m: MarcaEnParte) = m.marca.nombre.ifEmpty { "Marca ${todas.indexOf(m) + 1}" }
    HojaConTitulo("Marcas", nombreDeLibro(libro), onCerrar = onCerrar, completa = true) {
        if (aqui != null) BotonGrande("Poner marca en ${textoDeTiempo(aqui.ms)}", Modifier.padding(bottom = 12.dp)) { LibrosEnCurso.marcar(aqui.id, aqui.ms) }
        if (todas.isEmpty()) Text(
            if (aqui != null) "Pon una marca en lo que quieras volver a oír. Después puedes ponerle nombre." else "Aún no tiene marcas. Se ponen mientras suena, en las opciones del reproductor.",
            Modifier.padding(horizontal = 8.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        else GrupoDeFilas(arriba = 0.dp, lados = 0.dp) {
            todas.forEach { m ->
                fila("${m.id}:${m.marca.ms}") {
                    FilaAjuste(
                        titulo(m), (if (varias) "Parte ${m.parte + 1} · " else "") + textoDeTiempo(m.marca.ms), icono = R.drawable.ic_flag,
                        onClick = { acciones.reproducir(libro.pistas, m.parte, m.marca.ms); onCerrar() }
                    ) {
                        IconButton({ nombrando = m }) { Icon(painterResource(R.drawable.ic_edit), "Cambiar el nombre de ${titulo(m)}") }
                        IconButton({ LibrosEnCurso.quitarMarca(m.id, m.marca) }) { Icon(painterResource(R.drawable.ic_close), "Quitar ${titulo(m)}") }
                    }
                }
            }
        }
    }
    nombrando?.let { m -> DialogoNombreDeMarca(m.marca.nombre, { nombrando = null }) { LibrosEnCurso.nombrar(m.id, m.marca, it); nombrando = null } }
}

@Composable
private fun DialogoNombreDeMarca(actual: String, onCerrar: () -> Unit, onGuardar: (String) -> Unit) {
    var nombre by rememberSaveable { mutableStateOf(actual) }
    AlertDialog(
        onDismissRequest = onCerrar,
        title = { BarrasDeHoja(ajustarBordes = false); Text("Nombre de la marca") },
        text = { OutlinedTextField(nombre, { nombre = it }, label = { Text("Por ejemplo: la carta") }, singleLine = true) },
        confirmButton = { TextButton({ onGuardar(nombre) }) { Text("Guardar", fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onCerrar) { Text("Cancelar") } }
    )
}
