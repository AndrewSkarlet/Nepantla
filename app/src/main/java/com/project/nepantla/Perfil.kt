package com.project.nepantla

import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.shape.RoundedCornerShape
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.star
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

// ---------- Perfil del usuario ----------
//
// Nombre y foto guardados en el teléfono (la foto se copia a la carpeta privada
// de la app, reducida a 512 px, así no depende de que el archivo original exista).
object PerfilUsuario {
    var nombre by mutableStateOf("AndrewDev")
        private set
    // Cambia cada vez que se guarda una foto nueva (para volver a cargarla)
    var versionFoto by mutableIntStateOf(0)
        private set

    private const val ARCHIVO_FOTO = "perfil.jpg"

    fun iniciar(context: Context) {
        nombre = context.getSharedPreferences("nepantla_ajustes", Context.MODE_PRIVATE)
            .getString("perfilNombre", "AndrewDev") ?: "AndrewDev"
    }

    fun cambiarNombre(context: Context, nuevo: String) {
        val limpio = nuevo.trim().ifEmpty { "AndrewDev" }
        nombre = limpio
        context.getSharedPreferences("nepantla_ajustes", Context.MODE_PRIVATE)
            .edit().putString("perfilNombre", limpio).apply()
    }

    fun archivoFoto(context: Context) = File(context.filesDir, ARCHIVO_FOTO)

    suspend fun guardarFoto(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            val bmp = leerImagenOrientada(context, uri, 512) ?: return@withContext false
            archivoFoto(context).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            withContext(Dispatchers.Main) { versionFoto++ }
            true
        } catch (e: Exception) {
            false
        }
    }

    fun quitarFoto(context: Context) {
        archivoFoto(context).delete()
        versionFoto++
    }
}

// Galleta de 6 lados (Material 3 Expressive) para la foto de perfil
internal val FormaGalleta6: Shape by lazy {
    FormaPoligono(
        RoundedPolygon.star(
            numVerticesPerRadius = 6,
            innerRadius = 0.8f,
            rounding = CornerRounding(0.5f),
            innerRounding = CornerRounding(0.5f)
        ).normalized()
    )
}

// Foto de perfil con la forma de los artistas (Andrew, 28 dic 2026); sin foto, la inicial del nombre
@Composable
fun AvatarPerfil(tamano: Dp, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val context = LocalContext.current
    val foto by produceState<ImageBitmap?>(initialValue = null, PerfilUsuario.versionFoto) {
        value = withContext(Dispatchers.IO) {
            val archivo = PerfilUsuario.archivoFoto(context)
            if (archivo.exists()) BitmapFactory.decodeFile(archivo.path)?.asImageBitmap() else null
        }
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(tamano)
            .clip(FormaArtista)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    ) {
        val img = foto
        if (img != null) {
            Image(img, contentDescription = "Foto de perfil", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Text(
                PerfilUsuario.nombre.take(1).uppercase(),
                fontSize = (tamano.value * 0.42f).sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}

// Desde Ajustes y desde el saludo de Inicio (Interfaz 1.2.0 #17)
@Composable
fun PantallaPerfil(
    canciones: List<Cancion>,
    colecciones: Colecciones,
    onAtras: () -> Unit
) {
    AtrasEnPestana(onBack = onAtras)
    var editando by rememberSaveable { mutableStateOf(false) }
    var compartiendo by rememberSaveable { mutableStateOf(false) }
    var periodo by rememberSaveable { mutableIntStateOf(0) }
    val albumes = remember(canciones) { canciones.map { it.identidadAlbum }.distinct().size }
    val deLaBiblioteca = "${contar(canciones.size, "canción", "canciones")} · ${contar(albumes, "álbum", "álbumes")}"

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(top = 24.dp, bottom = EspacioFinal),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            BotonBurbuja(R.drawable.ic_back, "Atrás", onClick = onAtras)
            Spacer(Modifier.weight(1f))
            BotonBurbuja(R.drawable.ic_share, "Compartir perfil") { compartiendo = true }
            BotonBurbuja(R.drawable.ic_edit, "Editar perfil") { editando = true }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            FotoConMusica(260.dp, onClick = { editando = true })
            Text(PerfilUsuario.nombre, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(deLaBiblioteca, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ResumenDeEscucha(canciones, periodo) { periodo = it }
        MisDispositivos()
        LoMasEscuchado(canciones, periodo)
        TuBiblioteca(canciones, albumes, colecciones)
    }
    if (editando) HojaEditarPerfil { editando = false }
    if (compartiendo) {
        val escuchas = rememberEscuchas(periodo)
        val p = remember(canciones, escuchas, periodo, PerfilUsuario.nombre) {
            PerfilParaImagen(
                PerfilUsuario.nombre, textoDePeriodo(periodo), if (escuchas.isEmpty()) null else cifrasDe(escuchas, canciones.mapTo(HashSet()) { it.id }),
                loMasEscuchado(canciones, escuchas, 0), loMasEscuchado(canciones, escuchas, 1), loMasEscuchado(canciones, escuchas, 2), deLaBiblioteca
            )
        }
        PantallaCompartirPerfil(p) { compartiendo = false }
    }
}

// Nombre y foto
@Composable
private fun HojaEditarPerfil(onCerrar: () -> Unit) {
    val context = LocalContext.current
    var nombre by rememberSaveable { mutableStateOf(PerfilUsuario.nombre) }
    var guardandoFoto by remember { mutableStateOf<Uri?>(null) }
    val elegirFoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> guardandoFoto = uri }
    fun abrirFotos() = elegirFoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    LaunchedEffect(guardandoFoto) {
        guardandoFoto?.let {
            if (!PerfilUsuario.guardarFoto(context, it)) Toast.makeText(context, "No se pudo usar esa imagen", Toast.LENGTH_SHORT).show()
            guardandoFoto = null
        }
    }
    fun guardar() { PerfilUsuario.cambiarNombre(context, nombre); onCerrar() }
    Solapa(onCerrar, completa = true) {
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth()) { TituloHoja("Editar perfil") }
            AvatarPerfil(140.dp, onClick = ::abrirFotos)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(onClick = ::abrirFotos) {
                    Icon(painterResource(R.drawable.ic_edit), null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Cambiar foto")
                }
                val hayFoto = remember(PerfilUsuario.versionFoto) { PerfilUsuario.archivoFoto(context).exists() }
                if (hayFoto) FilledTonalButton(onClick = { PerfilUsuario.quitarFoto(context) }) {
                    Icon(painterResource(R.drawable.ic_close), null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Quitar")
                }
            }
            Spacer(Modifier.height(20.dp))
            OutlinedTextField(
                value = nombre, onValueChange = { nombre = it.take(30) }, label = { Text("Nombre") }, singleLine = true, shape = CircleShape,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { guardar() }), modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(16.dp))
            BotonGrande("Guardar") { guardar() }
        }
    }
}

// «Diciembre de 2026». Va en la imagen: «Este mes» no diría cuál
fun textoDePeriodo(periodo: Int, mes: String = Historial.mes(periodo)): String {
    if (periodo > 1) return "Desde que uso Nepantla"
    val (anio, n) = mes.split('-').map { it.toInt() }
    return "${MESES[n - 1]} de $anio"
}

private val MESES = listOf("Enero", "Febrero", "Marzo", "Abril", "Mayo", "Junio", "Julio", "Agosto", "Septiembre", "Octubre", "Noviembre", "Diciembre")

// ---------- Resumen de escucha (como el «rewind» de fin de mes) ----------

@Composable
private fun rememberEscuchas(periodo: Int): Map<Long, Escucha> {
    val context = LocalContext.current
    return remember(periodo) {
        when (periodo) {
            0 -> Historial.delMes(context, Historial.mes())
            1 -> Historial.delMes(context, Historial.mes(1))
            else -> Historial.total(context)
        }
    }
}

@Composable
private fun Tarjeta(contenido: @Composable ColumnScope.() -> Unit) = Column(
    verticalArrangement = Arrangement.spacedBy(12.dp),
    modifier = Modifier.padding(horizontal = 16.dp, vertical = MARGEN_DE_BLOQUE).fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(colorTarjeta()).padding(16.dp), content = contenido
)

@Composable
private fun ResumenDeEscucha(canciones: List<Cancion>, periodo: Int, onPeriodo: (Int) -> Unit) {
    val datos = rememberEscuchas(periodo)
    val context = LocalContext.current
    val ids = remember(canciones) { canciones.mapTo(HashSet()) { it.id } }
    val cifras = remember(datos, ids) { cifrasDe(datos, ids) }
    // Todos los meses que hay, para saber cuál fue el mejor
    val meses = remember(ids) { Historial.porMeses(context).values.map { cifrasDe(it, ids) } }
    Tarjeta {
        GrupoConectado(listOf("Este mes", "Mes pasado", "Todo"), periodo, onPeriodo, fondoSinElegir = colorSobreTarjeta())
        if (datos.isEmpty()) Text(
            "Aún no hay escuchas en este periodo.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 6.dp)
        ) else CifrasDelPerfil(cifras, meses, periodo)
    }
}

// También en Sonido › Mis dispositivos
@Composable
internal fun MisDispositivos() {
    val context = LocalContext.current
    var ayuda by remember { mutableStateOf(false) }
    var abierto by remember { mutableStateOf<String?>(null) }
    var ecualizando by remember { mutableStateOf<DispositivoAudio?>(null) }
    val dispositivos = rememberMisDispositivos()
    val cambios = rememberCambiosEq(AlmacenEq::generacion)
    val ecualizadores by produceState(emptyMap<ObjetivoEq, String>(), cambios) {
        value = AlmacenEq.enHilo { AlmacenEq.edicion(context).resumen() }.let { r -> r.usos.mapNotNull { (o, id) -> r.perfiles.firstOrNull { it.id == id }?.let { o to it.nombre } }.toMap() }
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 32.dp, end = 16.dp, top = 8.dp)) {
        Text("Mis dispositivos", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        TextButton({ ayuda = !ayuda }) { Text(if (ayuda) "Cerrar" else "+ Agregar", fontWeight = FontWeight.Bold) }
    }
    AnimatedVisibility(ayuda || dispositivos.isEmpty()) {
        Tarjeta { Text("Conecta tus audífonos, bocina o DAC, pon una canción y aparecerá aquí.", style = MaterialTheme.typography.bodyMedium) }
    }
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        dispositivos.forEachIndexed { i, d ->
            Column(
                Modifier.fillMaxWidth().clip(formaEnGrupo(i, dispositivos.size, interior = 8.dp)).background(colorTarjeta())
                    .clickable { abierto = if (abierto == d.clave) null else d.clave }.padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconoEnContenedor(iconoDeSalida(d.clave), redondo = true)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(d.nombre, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(ecualizadores[ObjetivoEq.dispositivo(d.clave)]?.let { "EQ: «$it»" } ?: "EQ: el general", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (d.enUso) Text(
                        "En uso", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                        modifier = Modifier.background(MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
                AnimatedVisibility(abierto == d.clave) {
                    Column(Modifier.padding(start = 56.dp, top = 8.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        d.formato?.let { Text("Trabaja a $it.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        BotonTonal("Ecualizador de este dispositivo") { ecualizando = d }
                        SonAudifonos(d.clave, "Audífonos")
                    }
                }
            }
        }
    }
    ecualizando?.let { d -> PantallaEqCompleta(DestinoEq.dispositivo(d)) { ecualizando = null } }
}

fun contar(n: Int, uno: String, varios: String): String = "$n ${if (n == 1) uno else varios}"

// Una fila de «Lo más escuchado». `id`: de qué canción sale la portada
data class MasEscuchado(val nombre: String, val veces: Int, val id: Long, val artista: String? = null)

// Cinco, como mucho. 0 = canciones, 1 = artistas, 2 = álbumes
fun loMasEscuchado(canciones: List<Cancion>, escuchas: Map<Long, Escucha>, clase: Int): List<MasEscuchado> {
    val oidas = canciones.mapNotNull { c -> escuchas[c.id]?.let { c to it } }
        .sortedWith(compareByDescending<Pair<Cancion, Escucha>> { it.second.veces }.thenByDescending { it.second.segundos })
    fun agrupadas(clave: (Cancion) -> String, nombre: (Cancion) -> String) = oidas.groupBy { clave(it.first) }.values
        .map { l -> MasEscuchado(nombre(l.first().first), l.sumOf { it.second.veces }, l.first().first.id) }.sortedByDescending { it.veces }
    return when (clase) {
        0 -> oidas.map { (c, e) -> MasEscuchado(c.titulo, e.veces, c.id, c.artista) }
        1 -> agrupadas({ it.artista }, { it.artista })
        else -> agrupadas({ it.identidadAlbum }, { it.album })
    }.take(5)
}

@Composable
private fun LoMasEscuchado(canciones: List<Cancion>, periodo: Int) {
    val escuchas = rememberEscuchas(periodo)
    if (escuchas.isEmpty()) return
    var clase by rememberSaveable { mutableIntStateOf(0) }
    var cinco by rememberSaveable { mutableStateOf(false) }
    val lista = remember(canciones, escuchas, clase) { loMasEscuchado(canciones, escuchas, clase) }
    TituloSeccion("Lo más escuchado")
    Tarjeta {
        GrupoConectado(listOf("Canciones", "Artistas", "Álbumes"), clase, { clase = it }, fondoSinElegir = colorSobreTarjeta())
        lista.take(if (cinco) 5 else 3).forEachIndexed { i, m ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
                Text("${i + 1}", Modifier.width(22.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Caratula(m.nombre, tamano = 44.dp, esquinas = 12.dp, forma = if (clase == 1) FormaArtista else null, id = m.id, resolucionMax = 144)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(m.nombre, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                    m.artista?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                Spacer(Modifier.width(10.dp))
                Text(if (m.veces == 1) "1 vez" else "${m.veces} veces", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (lista.size > 3) BotonTonal(if (cinco) "Ver solo 3" else "Ver top 5") { cinco = !cinco }
    }
}

@Composable
private fun TuBiblioteca(canciones: List<Cancion>, albumes: Int, colecciones: Colecciones) {
    val context = LocalContext.current
    // Artistas con la misma agrupación que la biblioteca (una variante de mayúsculas no cuenta doble)
    val almacen = remember { EnriquecimientoArtistas.almacen(context) }
    val version by almacen.version.collectAsState()
    val firma = remember(version) { EnriquecimientoArtistas.firma(context) }
    val artistas = remember(canciones, firma) { EnriquecimientoArtistas.agrupar(context, canciones, agruparAlbumes(canciones)).artistas.size }
    val favoritas = remember(canciones, colecciones.favoritos) { canciones.count { colecciones.esFavorito(it.id) } }
    SeccionDeFilas("Tu biblioteca") {
        listOf(
            Triple("Canciones", canciones.size, R.drawable.ic_nota), Triple("Álbumes", albumes, R.drawable.ic_album), Triple("Artistas", artistas, R.drawable.ic_artist),
            Triple("Favoritas", favoritas, R.drawable.ic_favorite), Triple("Listas", colecciones.listas.size, R.drawable.ic_playlist)
        ).forEach { (nombre, cuantas, icono) ->
            fila(nombre) {
                FilaAjuste(nombre, icono = icono) {
                    Text("$cuantas", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
