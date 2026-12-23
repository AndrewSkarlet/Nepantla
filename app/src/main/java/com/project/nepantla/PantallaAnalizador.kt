package com.project.nepantla

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------- Ajustes › Biblioteca › Analizar mi música (Interfaz 1.2.0 #17) ----------
//
// Revisa los archivos y mide su ritmo y su tono (AnalizadorBiblioteca). Se puede pausar y seguir, o dejarlo para cuando
// cargue. El BPM y la tonalidad detectados se muestran como dudosos: la librería falla seguido, sobre todo en la tonalidad.

enum class MomentoAnalisis { SIN_EMPEZAR, PAUSADO, ESPERANDO_CARGADOR, REVISANDO, TERMINADO }

fun momentoDelAnalisis(a: AvanceAnalisis?, activo: Boolean, soloCargando: Boolean): MomentoAnalisis = when {
    a == null -> MomentoAnalisis.SIN_EMPEZAR
    a.corriendo -> MomentoAnalisis.REVISANDO
    a.total > 0 && a.faltan == 0 -> MomentoAnalisis.TERMINADO
    activo && soloCargando -> MomentoAnalisis.ESPERANDO_CARGADOR
    activo -> MomentoAnalisis.REVISANDO // Android está por arrancarlo
    a.hechas > 0 -> MomentoAnalisis.PAUSADO
    else -> MomentoAnalisis.SIN_EMPEZAR
}

private val NOTAS = mapOf('C' to "Do", 'D' to "Re", 'E' to "Mi", 'F' to "Fa", 'G' to "Sol", 'A' to "La", 'B' to "Si")

// «La menor», «Fa sostenido mayor»
fun tonalidadEnPalabras(t: Tonalidad): String {
    val n = t.nombre.removeSuffix("m")
    val altera = when (n.drop(1)) { "#" -> " sostenido"; "b" -> " bemol"; else -> "" }
    return NOTAS.getValue(n[0]) + altera + if (t.menor) " menor" else " mayor"
}

// De dónde sale un dato: lo detectado siempre se dice que es dudoso
fun origenEnPalabras(origen: OrigenDato): String = when (origen) {
    OrigenDato.MANO -> "corregido por ti"
    OrigenDato.ETIQUETA -> "de la etiqueta del archivo"
    OrigenDato.DETECTADO -> "detectado, puede fallar"
}

@Composable
fun AjustesAnalizador() {
    val context = LocalContext.current
    val avance = AnalizadorBiblioteca.avance
    // También se pausa desde la notificación: se vuelve a mirar cuando para
    var activo by remember(avance?.corriendo) { mutableStateOf(AnalizadorBiblioteca.activo(context)) }
    var solo by remember { mutableStateOf(AnalizadorBiblioteca.soloCargando(context)) }
    val momento = momentoDelAnalisis(avance, activo, solo)
    // La notificación es solo para ver el avance: con permiso o sin él, se empieza
    val permiso = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { AnalizadorBiblioteca.iniciar(context) }
    fun empezar() {
        activo = true
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            permiso.launch(Manifest.permission.POST_NOTIFICATIONS)
        else AnalizadorBiblioteca.iniciar(context)
    }
    val alcance = rememberCoroutineScope()
    var preguntando by remember { mutableStateOf(false) }

    val (titulo, detalle) = when (momento) {
        MomentoAnalisis.SIN_EMPEZAR -> "Reviso que tus canciones estén sanas" to "También calculo su ritmo y tono."
        MomentoAnalisis.PAUSADO -> "En pausa" to avance?.let(::textoAvance)
        MomentoAnalisis.ESPERANDO_CARGADOR -> "Sigo cuando conectes el cargador" to avance?.let { "${textoAvance(it)}. Puede tardar unos minutos en empezar" }
        MomentoAnalisis.REVISANDO -> "Revisando tus canciones…" to avance?.let(::textoAvance)
        MomentoAnalisis.TERMINADO -> "¡Tu música está revisada!" to "Revisamos ${avance?.total ?: 0} canciones. Lo nuevo se revisa cuando llegue."
    }
    TarjetaAjolote(AJOLOTE_DETECTIVE, titulo, detalle, anchoDibujo = 232.dp) {
        if (avance != null && avance.total > 0 && momento != MomentoAnalisis.SIN_EMPEZAR && momento != MomentoAnalisis.TERMINADO)
            LinearProgressIndicator(progress = { avance.hechas.toFloat() / avance.total }, modifier = Modifier.fillMaxWidth())
        when (momento) {
            MomentoAnalisis.SIN_EMPEZAR -> BotonGrande("Revisar mi música") { empezar() }
            MomentoAnalisis.PAUSADO -> BotonGrande("Seguir") { empezar() }
            MomentoAnalisis.REVISANDO, MomentoAnalisis.ESPERANDO_CARGADOR -> BotonTonal("Pausar") { activo = false; AnalizadorBiblioteca.pausar(context) }
            MomentoAnalisis.TERMINADO -> BotonGrande("Volver a analizar") { preguntando = true }
        }
    }
    if (preguntando) DialogoPregunta(
        "¿Volver a analizar tu música?",
        "Se revisan otra vez los archivos, el ritmo y el tono de ${avance?.total ?: 0} canciones; puede tardar horas. Lo que corregiste a mano se queda como está.",
        "Volver a analizar", "Cancelar", onRechazar = { preguntando = false }
    ) {
        preguntando = false
        alcance.launch { AnalizadorBiblioteca.olvidarLoHecho(context); empezar() }
    }
    GrupoDeFilas {
        fila("solo_cargando") {
            FilaInterruptor(
                "Solo mientras carga",
                if (solo) "Empieza y se detiene con el cargador, también con la app cerrada" else "También con batería, con una notificación",
                solo, icono = R.drawable.ic_battery_charging
            ) { solo = it; AnalizadorBiblioteca.fijarSoloCargando(context, it) }
        }
    }
    if ((avance?.hechas ?: 0) > 0) EstadoDeLosArchivos(avance!!)
    if ((avance?.total ?: 0) > 0) { RitmoYTono(); PlaylistsPorRitmo(momento) }
    InformeDeRitmo(avance)
    Row(Modifier.padding(horizontal = 32.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(painterResource(R.drawable.ic_battery_charging), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Text(
            "Este análisis puede consumir bastante batería. Te recomendamos conectar el teléfono al cargador.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun EstadoDeLosArchivos(avance: AvanceAnalisis) {
    val context = LocalContext.current
    var abiertos by remember { mutableStateOf(false) }
    // Los que Core no sabe leer, o se dejaron, no cuentan ni como buenos ni como malos
    val buenos by produceState<Int?>(null, avance.hechas) {
        value = withContext(Dispatchers.IO) { BibliotecaCompartida.fuente(context).tablas.cuantasEnEstado(EstadoArchivo.BIEN) }
    }
    val malos by produceState(emptyList<Pair<FilaArchivo, RevisionArchivo>>(), abiertos, avance.danadas) {
        if (abiertos) value = withContext(Dispatchers.IO) { BibliotecaCompartida.fuente(context).tablas.danados() }
    }
    TarjetaFuncion("Tus archivos") {
        buenos?.let { Text("$it en buen estado", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.tertiary) }
        if (avance.danadas == 0) Text("Ninguno dañado hasta ahora.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        else {
            Text(
                if (avance.danadas == 1) "1 necesita atención" else "${avance.danadas} necesitan atención",
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error
            )
            BotonTonal(if (abiertos) "Ocultar detalles" else "Ver detalles") { abiertos = !abiertos }
            AnimatedVisibility(abiertos) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HorizontalDivider()
                    malos.forEach { (f, r) ->
                        Column(Modifier.padding(horizontal = 4.dp)) {
                            Text(f.nombre, style = MaterialTheme.typography.titleSmall)
                            Text(
                                listOfNotNull(r.motivo?.texto, r.detalles.firstOrNull()).joinToString(". "),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

// Lo que se sabe de una canción (al entrar, la última que sonó) y dónde corregirlo
@Composable
private fun RitmoYTono() {
    val context = LocalContext.current
    var cancion by remember { mutableStateOf(Historial.recientes(context).firstOrNull()?.let { BibliotecaCompartida.de(context).estado.value.datos.porId[it] }) }
    var corrigiendo by remember { mutableStateOf(false) }
    var eligiendo by remember { mutableStateOf(false) }
    var cambios by remember { mutableIntStateOf(0) }
    // La que se está analizando otra vez
    var repitiendo by remember { mutableStateOf<Long?>(null) }
    val alcance = rememberCoroutineScope()
    val perfil by produceState<PerfilMusical?>(null, cancion?.id, cambios) {
        value = cancion?.let { c -> withContext(Dispatchers.IO) { perfilMusicalDe(context, c.id) } }
    }
    TarjetaFuncion("Ritmo y tono", "Sirven para encontrar canciones parecidas. Lo detectado puede fallar, sobre todo el tono: si sabes el correcto, corrígelo. Tus archivos no se tocan.") {
        cancion?.let { c ->
            Text("${c.titulo} — ${c.artista}", style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            DatoMusical("Ritmo", perfil?.bpm?.let { "${textoBpm(it.valor)} BPM" }, perfil?.bpm?.origen)
            DatoMusical("Tono", perfil?.tonalidad?.let { "${tonalidadEnPalabras(it.valor)} (${it.valor.nombre})" }, perfil?.tonalidad?.origen)
            // Con la letra grande, uno debajo del otro
            FilasQueLlenan(8.dp) {
                BotonTonal("Corregir") { corrigiendo = true }
                BotonTonal(if (repitiendo == null) "Volver a analizar" else "Analizando…", habilitado = repitiendo == null) {
                    repitiendo = c.id
                    alcance.launch {
                        try {
                            val bien = AnalizadorBiblioteca.repetirUna(context, c.id)
                            Toast.makeText(context, if (bien) "«${c.titulo}» analizada otra vez" else "No se pudo analizar «${c.titulo}»", Toast.LENGTH_SHORT).show()
                        } finally { repitiendo = null; cambios++ }
                    }
                }
            }
        }
        if (cancion == null) BotonTonal("Elegir una canción") { eligiendo = true }
        else TextButton({ eligiendo = true }, Modifier.fillMaxWidth()) { Text("Elegir otra canción", fontWeight = FontWeight.Bold) }
    }
    if (corrigiendo) cancion?.let { DialogoCorregir(it) { corrigiendo = false; cambios++ } }
    if (eligiendo) HojaElegirCancion({ eligiendo = false }) { cancion = it; eligiendo = false }
}

// Para qué servirá lo medido. Hacer las playlists aún no existe
@Composable
private fun PlaylistsPorRitmo(momento: MomentoAnalisis) {
    val context = LocalContext.current
    GrupoDeFilas {
        fila("playlists") {
            FilaAjuste("Playlists por ritmo", "${avisoDePlaylists(momento)} · $PROXIMAMENTE", icono = R.drawable.ic_playlist, onClick = { avisarProximamente(context) })
        }
    }
}

fun avisoDePlaylists(momento: MomentoAnalisis): String =
    if (momento == MomentoAnalisis.TERMINADO) "Tu música está lista para juntar canciones con ritmos y tonos parecidos"
    else "Al terminar el análisis se podrán juntar canciones con ritmos y tonos parecidos"

@Composable
private fun DatoMusical(nombre: String, valor: String?, origen: OrigenDato?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(nombre, Modifier.width(64.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            // El signo de duda, a la vista: no solo en la letra chica
            Text((valor ?: "Aún no se sabe") + if (origen == OrigenDato.DETECTADO) " (?)" else "", style = MaterialTheme.typography.titleMedium)
            origen?.let {
                Text(
                    origenEnPalabras(it), style = MaterialTheme.typography.bodySmall,
                    color = if (it == OrigenDato.DETECTADO) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun InformeDeRitmo(avance: AvanceAnalisis?) {
    val context = LocalContext.current
    val informe = AnalizadorBiblioteca.informe
    SeccionDeFilas("Diagnóstico técnico") {
        fila("informe") {
            FilaAjuste(
                if (informe is EstadoInforme.Listo) "Compartir el informe de BPM y tonalidad" else "Informe de BPM y tonalidad",
                when (informe) {
                    null -> "De $CANCIONES_DEL_INFORME canciones tuyas, con espacio para escribir los reales y comparar"
                    is EstadoInforme.Haciendo -> "Analizando: faltan ${informe.faltan} de ${informe.ids.size}"
                    EstadoInforme.Listo -> "Listo: una hoja de cálculo (CSV) y un resumen"
                },
                icono = if (informe is EstadoInforme.Listo) R.drawable.ic_share else R.drawable.ic_stats,
                onClick = when (informe) {
                    null -> ({ AnalizadorBiblioteca.pedirInforme(context) })
                    // Si Android detuvo el servicio, se vuelve a pedir
                    is EstadoInforme.Haciendo -> if (avance?.corriendo == true) null else ({ AnalizadorBiblioteca.pedirInforme(context) })
                    EstadoInforme.Listo -> ({ AnalizadorBiblioteca.compartirInforme(context) })
                }
            )
        }
    }
}

@Composable
private fun HojaElegirCancion(onCerrar: () -> Unit, onElegir: (Cancion) -> Unit) {
    val context = LocalContext.current
    val todas = remember { BibliotecaCompartida.de(context).estado.value.datos.unicas }
    var consulta by remember { mutableStateOf("") }
    val visibles = remember(consulta) {
        if (consulta.isBlank()) todas else todas.filter { c -> listOf(c.titulo, c.artista, c.album).any { it.contains(consulta.trim(), ignoreCase = true) } }
    }
    Solapa(onCerrar, completa = true, desplazable = false) {
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding()) {
            TituloHoja("Elegir una canción")
            OutlinedTextField(
                consulta, { consulta = it }, placeholder = { Text("Buscar canción, artista o álbum") }, singleLine = true, shape = CircleShape,
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
            )
            LazyColumn(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                items(visibles, key = { it.id }) { c ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colorTarjeta()).clickable { onElegir(c) }.padding(10.dp)
                    ) {
                        Caratula(c.titulo, tamano = 44.dp, esquinas = 12.dp, id = c.id, resolucionMax = 144)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(c.titulo, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                            Text(c.artista, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DialogoCorregir(cancion: Cancion, cerrar: () -> Unit) {
    val context = LocalContext.current
    val perfil by produceState<PerfilMusical?>(null) { value = withContext(Dispatchers.IO) { perfilMusicalDe(context, cancion.id) } }
    val p = perfil ?: return
    // Vacío = sin corregir: vale la etiqueta o lo detectado
    var bpm by remember { mutableStateOf(p.bpm?.takeIf { it.origen == OrigenDato.MANO }?.let { textoBpm(it.valor) }.orEmpty()) }
    var tono by remember { mutableStateOf(p.tonalidad?.takeIf { it.origen == OrigenDato.MANO }?.valor?.nombre.orEmpty()) }
    val bpmMal = bpm.isNotBlank() && leerBpmEscrito(bpm) == null
    val tonoMal = tono.isNotBlank() && Tonalidad.deTexto(tono) == null
    fun de(d: Dato<*>?, texto: String?) = when (d?.origen) {
        null -> "Aún no se sabe"
        OrigenDato.MANO -> "Corregido a mano: $texto"
        OrigenDato.ETIQUETA -> "De la etiqueta: $texto"
        OrigenDato.DETECTADO -> "Detectado: $texto · confianza ${Math.round(d.confianza * 100)} %"
    }
    AlertDialog(
        onDismissRequest = cerrar,
        title = { BarrasDeHoja(ajustarBordes = false); Text("Corregir BPM y tonalidad") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("${cancion.titulo} — ${cancion.artista}", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    bpm, { bpm = it }, label = { Text("BPM") }, isError = bpmMal, singleLine = true,
                    supportingText = { Text(if (bpmMal) "Un número de 20 a 400" else de(p.bpm, p.bpm?.let { textoBpm(it.valor) })) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                OutlinedTextField(
                    tono, { tono = it }, label = { Text("Tonalidad") }, isError = tonoMal, singleLine = true,
                    supportingText = {
                        Text(if (tonoMal) "Por ejemplo: Am, F#, Bb o 8A" else de(p.tonalidad, p.tonalidad?.valor?.let { "${it.nombre} (${it.camelot})" }))
                    }
                )
                Text("Deja un campo vacío para quitar tu corrección. El archivo no se toca.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = !bpmMal && !tonoMal, onClick = {
                CorreccionesMusicales.fijarBpm(context, cancion.id, leerBpmEscrito(bpm))
                CorreccionesMusicales.fijarTonalidad(context, cancion.id, Tonalidad.deTexto(tono))
                cerrar()
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = cerrar) { Text("Cancelar") } }
    )
}
