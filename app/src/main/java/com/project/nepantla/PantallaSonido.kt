package com.project.nepantla

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

// ---------- Pestaña Sonido (rediseño, 28 dic 2026) ----------
//
// Junta lo que estaba en tres páginas de Ajustes (Audio y salida, Ecualizador, Motor y mezcla). Arriba, cómo suena de verdad la
// canción de ahora y los tres modos; debajo, una fila por tema que dice lo que está puesto y abre su página.

internal enum class PaginaSonido(val titulo: String) {
    ESTILO("Estilo"), ECUALIZADOR("Ecualizador"), MIS_AUDIFONOS("Ecualizador"), VOLUMEN("Volumen parejo"), CAMBIO("Cambio de canción"),
    AUDIFONOS("Audífonos"), DISPOSITIVOS("Mis dispositivos"), TECNICO("Detalles técnicos");

    // De dónde se abrió: «atrás» regresa ahí. null: el inicio de Sonido
    val padre: PaginaSonido? get() = if (this == MIS_AUDIFONOS) AUDIFONOS else null
    val nivel: Int get() = if (padre == null) 1 else 2
}

@Composable
fun PantallaSonido() {
    var abierta by rememberSaveable { mutableStateOf<PaginaSonido?>(null) }
    val scrollInicio = rememberScrollState()
    LaunchedEffect(EstadoUI.paginaDeSonidoPedida) {
        EstadoUI.paginaDeSonidoPedida?.let { pedida -> abierta = PaginaSonido.entries.firstOrNull { it.name == pedida }; EstadoUI.paginaDeSonidoPedida = null }
    }
    AtrasEnPestana(enabled = abierta != null) { abierta = abierta?.padre }
    AlReseleccionar { if (abierta != null) abierta = null else scrollInicio.animateScrollTo(0) }
    // Como en Ajustes: la página nueva entra desde la derecha; al volver, al revés
    AnimatedContent(
        targetState = abierta,
        transitionSpec = {
            val avanza = (targetState?.nivel ?: 0) > (initialState?.nivel ?: 0)
            val muelle = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow, visibilityThreshold = IntOffset(1, 1))
            (slideInHorizontally(muelle) { if (avanza) it else -it / 3 } + fadeIn(tween(220))) togetherWith
                (slideOutHorizontally(muelle) { if (avanza) -it / 3 else it } + fadeOut(tween(160)))
        },
        label = "paginaSonido"
    ) { pagina ->
        val atras = { abierta = pagina?.padre }
        when (pagina) {
            // El ecualizador lleva su interruptor en el encabezado
            PaginaSonido.ECUALIZADOR, PaginaSonido.MIS_AUDIFONOS ->
                PantallaEcualizador(null, onAtras = atras, espacioFinal = EspacioFinal, conMisAudifonos = pagina == PaginaSonido.MIS_AUDIFONOS)
            else -> PaginaConTitulo(pagina?.titulo ?: nombreDePestana(TemasUsuario.elegido, PiezaNavegacion.SONIDO), atras.takeIf { pagina != null }, if (pagina == null) scrollInicio else rememberScrollState()) {
                if (!MotorNepantla.disponible) {
                    TarjetaFuncion("Motor no disponible") {
                        Text("Nepantla Core no se pudo cargar en este teléfono, así que no puede reproducir música." + (MotorNepantla.errorCarga?.let { "\n\nDetalle: $it" } ?: ""))
                    }
                    return@PaginaConTitulo
                }
                when (pagina) {
                    null -> InicioDeSonido { abierta = it }
                    PaginaSonido.ESTILO -> PaginaEstilo()
                    PaginaSonido.VOLUMEN -> PaginaVolumenParejo()
                    PaginaSonido.CAMBIO -> PaginaCambioDeCancion()
                    PaginaSonido.AUDIFONOS -> PaginaAudifonos { abierta = PaginaSonido.MIS_AUDIFONOS }
                    PaginaSonido.DISPOSITIVOS -> { MisDispositivos(); AjustesSalidas() }
                    PaginaSonido.TECNICO -> PaginaTecnica()
                    PaginaSonido.ECUALIZADOR, PaginaSonido.MIS_AUDIFONOS -> {}
                }
            }
        }
    }
}

// Una página con su título, con o sin «atrás», que termina antes del mini reproductor. La usan Sonido y Juntos
@Composable
internal fun PaginaConTitulo(titulo: String, onAtras: (() -> Unit)?, scroll: ScrollState = rememberScrollState(), contenido: @Composable ColumnScope.() -> Unit) = PaginaFija({
    if (onAtras != null) EncabezadoDePagina(titulo, onAtras, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    else Text(titulo, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
}, scroll = scroll, contenido = contenido)

@Composable
private fun InicioDeSonido(onAbrir: (PaginaSonido) -> Unit) {
    val modo = modoDeSalida(UsbDac.exclusivo, AjustesAudio.bitPerfect)
    AsiSuenaAhora(modo) { onAbrir(PaginaSonido.TECNICO) }
    TituloSeccion("Modo")
    SelectorDeModo(modo)

    // Con BitPerfect descansan, pero se pueden dejar listos para después
    Column(Modifier.alpha(if (modo == ModoDeSalida.BITPERFECT) 0.5f else 1f)) {
        SeccionDeFilas("A tu gusto") {
            fila("estilo") { FilaQueAbre("Estilo", EstiloSonido.de(AjustesAudio.remuestreo)?.titulo ?: "El que elegiste en Detalles técnicos", R.drawable.ic_nota) { onAbrir(PaginaSonido.ESTILO) } }
            fila("eq") { FilaQueAbre("Ecualizador y efectos", rememberResumenEq(), R.drawable.ic_equalizer) { onAbrir(PaginaSonido.ECUALIZADOR) } }
            fila("volumen") { FilaQueAbre("Volumen parejo", AjustesAudio.modoRg.nombre, R.drawable.ic_volume_up) { onAbrir(PaginaSonido.VOLUMEN) } }
        }
    }
    SeccionDeFilas("Entre canciones") {
        fila("cambio") {
            FilaQueAbre("Cambio de canción", resumenDeCambio(AjustesAudio.crossfadeS, AjustesAudio.efectos.fundidoPausa), R.drawable.ic_playlist_play) { onAbrir(PaginaSonido.CAMBIO) }
        }
    }
    SeccionDeFilas("Para tus oídos") {
        fila("audifonos") { FilaQueAbre("Audífonos", "Balance, mono y crossfeed", R.drawable.ic_headphones) { onAbrir(PaginaSonido.AUDIFONOS) } }
        fila("dispositivos") { FilaQueAbre("Mis dispositivos", RutaSalidaActual.dispositivo?.let { "Ahora: $it" } ?: "Por dónde suena, y lo que recuerda de cada salida", R.drawable.ic_speaker) { onAbrir(PaginaSonido.DISPOSITIVOS) } }
    }
    SeccionDeFilas("Para quien quiere más") {
        // Escondido tras «Opciones avanzadas», parecía que ya no existía (Andrew, 28 dic 2026)
        fila("bits") { FilaQueAbre("Bits y frecuencia", resumenDeBitsYFrecuencia(AjustesAudio.bitsSalida, AjustesAudio.frecuenciaSalida), R.drawable.ic_waveform) { onAbrir(PaginaSonido.TECNICO) } }
        fila("tecnico") { FilaQueAbre("Detalles técnicos", "Remuestreador, salida y cadena real", R.drawable.ic_tune) { onAbrir(PaginaSonido.TECNICO) } }
    }
}

@Composable
internal fun FilaQueAbre(titulo: String, detalle: String, @DrawableRes icono: Int, onClick: () -> Unit) = FilaAjuste(titulo, detalle, onClick, icono) {
    Icon(painterResource(R.drawable.ic_chevron_right), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

// «Encendido · compresor suave». El perfil global se guarda como texto: se lee solo cuando cambia
@Composable
private fun rememberResumenEq(): String {
    val texto = AjustesAudio.perfilEcualizador
    val encendido = remember(texto) { texto.isNotEmpty() && PerfilEq.desdeJson(texto).valor?.activo == true }
    return resumenDelEq(encendido, AjustesAudio.efectos)
}

internal fun resumenDelEq(encendido: Boolean, e: EfectosSonido): String = buildList {
    add(if (encendido) "Encendido" else "Apagado")
    if (e.compresor != NivelCompresor.APAGADO) add("compresor ${e.compresor.titulo.lowercase()}")
    if (e.ancho > 0) add("sonido más abierto")
    if (e.sala != TipoSala.APAGADA) add("reverberación")
}.joinToString(" · ")

internal fun resumenDeCambio(mezclaS: Int, fundido: FundidoPausa): String =
    (if (mezclaS == 0) "Sin pausas" else "Mezcla de $mezclaS s") + " · " +
        (if (fundido == FundidoPausa.APAGADO) "sin fundido al pausar" else "fundido ${fundido.titulo.lowercase()} al pausar")

// ---------- Así suena ahora ----------

// Los tres pasos: qué trae el archivo, qué le hace Nepantla y por dónde sale. null: no se sabe, y se dice
data class PasosDeSonido(val archivo: List<String>, val nepantla: List<String>, val salida: List<String>)

internal fun pasosDeSonido(info: InfoAudio?, cadena: CadenaCore?, dispositivo: String?): PasosDeSonido {
    // «ANDROID» no es algo que haga Nepantla
    val cambios = cadena?.cambios?.filter { it != "ANDROID" }
    val hz = (cadena?.mezcladorHz?.takeIf { cadena?.backend != BACKEND_USB } ?: cadena?.frecuenciaEntregada)?.takeIf { it > 0 }
    return PasosDeSonido(
        listOfNotNull(info?.formato, info?.detalle?.takeIf { it.isNotEmpty() }).ifEmpty { listOf(SIN_SABER) },
        when {
            cambios == null -> listOf(SIN_SABER)
            cambios.isEmpty() -> listOf("Sin tocar nada")
            // Caben dos renglones; lo demás está en Detalles técnicos
            cambios.size <= 2 -> cambios.map(::nombreDeCambio)
            else -> listOf(nombreDeCambio(cambios[0]), "y ${cambios.size - 1} más")
        }.map { t -> t.replaceFirstChar { it.uppercase() } },
        listOfNotNull(dispositivo, hz?.let(::textoKhz)).ifEmpty { listOf(SIN_SABER) }
    )
}

private const val SIN_SABER = "Sin datos"

internal fun textoCalidadCorto(c: CategoriaCalidad?): String? = when (c) {
    null -> null
    CategoriaCalidad.HR -> "Alta resolución"
    CategoriaCalidad.SQ -> "Calidad CD"
    CategoriaCalidad.DSD -> "DSD"
    CategoriaCalidad.LOSSY -> "Comprimida"
    CategoriaCalidad.WV -> c.insignia
}

@Composable
private fun AsiSuenaAhora(modo: ModoDeSalida, onClick: () -> Unit) {
    val contexto = LocalContext.current
    val estado = LocalEstadoReproductor.current
    val id = estado?.idActual
    if (id == null) return TarjetaAjolote(AJOLOTE_DORMIDO, "Zzz… pon una canción", "Aquí verás cómo suena de verdad.", enFila = true, anchoDibujo = 84.dp)
    val info by produceState<InfoAudio?>(null, id) { value = null; value = infoDeAudio(contexto, id) }
    val p = pasosDeSonido(info, RutaSalidaActual.cadena, RutaSalidaActual.dispositivo)
    val forma = RoundedCornerShape(esquina(24))
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = MARGEN_DE_BLOQUE).fillMaxWidth().presionable(onClick = onClick, escalaPresion = 0.98f, forma = forma)
            .background(colorTarjeta(), forma).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Así suena ahora", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            (if (modo == ModoDeSalida.AUTOMATICA) textoCalidadCorto(info?.categoria) else modo.titulo)?.let {
                Text(
                    it, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = modo.tinta(),
                    modifier = Modifier.fondoDeModo(modo, CircleShape).padding(horizontal = 12.dp, vertical = 5.dp)
                )
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Paso("Archivo", p.archivo, R.drawable.ic_nota, modo, Modifier.weight(1f))
            Union(modo)
            // Con BitPerfect, Nepantla no toca nada: su paso se ve apagado
            Paso("Nepantla", p.nepantla, R.drawable.ic_tune, modo, Modifier.weight(1f), apagado = modo == ModoDeSalida.BITPERFECT)
            Union(modo)
            Paso("Salida", p.salida, if (modo == ModoDeSalida.AUTOMATICA) R.drawable.ic_speaker else R.drawable.ic_usb, modo, Modifier.weight(1f))
        }
    }
}

private val LADO_DE_PASO = 48.dp

@Composable
private fun Paso(titulo: String, detalles: List<String>, @DrawableRes icono: Int, modo: ModoDeSalida, modifier: Modifier, apagado: Boolean = false) {
    val c = MaterialTheme.colorScheme
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        val forma = RoundedCornerShape(16.dp)
        Box(
            Modifier.size(LADO_DE_PASO).then(if (apagado) Modifier.background(colorSobreTarjeta(), forma) else Modifier.fondoDeModo(modo, forma)), contentAlignment = Alignment.Center
        ) { Icon(painterResource(icono), null, Modifier.size(24.dp), tint = if (apagado) c.onSurfaceVariant else modo.tinta()) }
        Spacer(Modifier.height(8.dp))
        Text(titulo, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1)
        detalles.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    }
}

@Composable
private fun Union(modo: ModoDeSalida) = Box(Modifier.height(LADO_DE_PASO).width(24.dp), contentAlignment = Alignment.Center) {
    Box(Modifier.fillMaxWidth().height(3.dp).then(if (modo == ModoDeSalida.AUTOMATICA) Modifier.background(MaterialTheme.colorScheme.primary, CircleShape) else Modifier.fondoDeModo(modo, CircleShape)))
}

// ---------- Los tres modos ----------
//
// Decisión de Andrew, 28 de diciembre de 2026: BitperfectXMixed y BitPerfect arriba, juntos, y Automática en grande abajo.
// BitperfectXMixed, en RGB que se mueve (personalizado); BitPerfect, en dorado.

enum class ModoDeSalida(val titulo: String, val ayuda: String) {
    XMIXED("BitperfectXMixed", QUE_HACE_XMIXED),
    BITPERFECT("BitPerfect", QUE_HACE_BIT_PERFECT),
    AUTOMATICA("Automática", "Nepantla se ajusta sola a tu salida. Puedes usar todo: ecualizador, efectos y mezcla.")
}

fun modoDeSalida(dac: String?, bitPerfect: Boolean): ModoDeSalida = when {
    bitPerfect -> ModoDeSalida.BITPERFECT
    dac != null -> ModoDeSalida.XMIXED
    else -> ModoDeSalida.AUTOMATICA
}

private val RGB = listOf(Color(0xFF7CF5B0), Color(0xFF45E0FF), Color(0xFFA99BFF), Color(0xFFFF8AD0))
private val TINTA_SOBRE_RGB = Color(0xFF14121F)
private val TINTA_SOBRE_DORADO = Color(0xFF2B1D00)

@Composable
internal fun ModoDeSalida.tinta(): Color = when (this) {
    ModoDeSalida.XMIXED -> TINTA_SOBRE_RGB
    ModoDeSalida.BITPERFECT -> TINTA_SOBRE_DORADO
    ModoDeSalida.AUTOMATICA -> MaterialTheme.colorScheme.onSecondaryContainer
}

// El RGB corre con el reloj de las ondas: en pausa o sin animaciones se queda quieto, y no gasta. Se lee al dibujar
@Composable
internal fun Modifier.fondoDeModo(modo: ModoDeSalida, forma: Shape): Modifier = when (modo) {
    ModoDeSalida.XMIXED -> {
        val reloj = LocalRelojAnimacion.current
        clip(forma).drawBehind {
            // Un espejo se repite cada dos anchos: ahí vuelve a empezar sin salto
            val largo = 160.dp.toPx()
            val corrido = (reloj.value * 36.dp.toPx()) % (largo * 2)
            drawRect(Brush.linearGradient(RGB, Offset(-corrido, 0f), Offset(largo - corrido, 0f), TileMode.Mirror))
        }
    }
    ModoDeSalida.BITPERFECT -> background(AMBAR_NEPANTLA, forma)
    ModoDeSalida.AUTOMATICA -> background(MaterialTheme.colorScheme.secondaryContainer, forma)
}

@Composable
private fun SelectorDeModo(modo: ModoDeSalida) {
    val contexto = LocalContext.current
    val alcance = rememberCoroutineScope()
    val c = MaterialTheme.colorScheme
    LaunchedEffect(Unit) { if (UsbDac.quedaMudo) AvisoDac.vigilar() }
    fun elegir(m: ModoDeSalida) {
        if (m == modo || UsbDac.ocupado) return
        when (m) {
            ModoDeSalida.XMIXED -> alcance.launch { UsbDac.encenderXMixed(contexto) }
            ModoDeSalida.BITPERFECT -> alcance.launch { UsbDac.encenderBitPerfect(contexto) }
            ModoDeSalida.AUTOMATICA -> if (modo == ModoDeSalida.BITPERFECT) UsbDac.apagarBitPerfect() else UsbDac.apagarDirecto()
        }
    }
    Column(Modifier.padding(horizontal = 16.dp).alpha(if (UsbDac.ocupado) 0.6f else 1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            BotonDeModo(ModoDeSalida.XMIXED, modo, 48.dp, izquierda = true, Modifier.weight(1f), ::elegir)
            BotonDeModo(ModoDeSalida.BITPERFECT, modo, 48.dp, izquierda = false, Modifier.weight(1f), ::elegir)
        }
        BotonDeModo(ModoDeSalida.AUTOMATICA, modo, 60.dp, izquierda = null, Modifier.fillMaxWidth(), ::elegir)
    }
    UsbDac.pideMaximo?.let { nombre ->
        AlertDialog(
            onDismissRequest = { UsbDac.responderMaximo(false) },
            title = { Text("BitPerfect saldrá al máximo") }, text = { Text(avisoAlMaximo(nombre)) },
            confirmButton = { TextButton({ UsbDac.responderMaximo(true) }) { Text("Usar al máximo", fontWeight = FontWeight.Bold) } },
            dismissButton = { TextButton({ UsbDac.responderMaximo(false) }) { Text("Cancelar") } }
        )
    }
    // Encendido: lo que dice Core de la canción de ahora. Si no, para qué sirve
    val dac = UsbDac.exclusivo
    val (titular, detalle) = when {
        UsbDac.ocupado -> "Un momento…" to null
        dac != null && modo == ModoDeSalida.BITPERFECT -> estadoBitPerfect(RutaSalidaActual.cadena, dac).let { it.titular to it.detalle }
        dac != null && modo == ModoDeSalida.XMIXED -> estadoXMixed(RutaSalidaActual.cadena, dac).let { it.titular to it.detalle }
        else -> null to modo.ayuda
    }
    Column(Modifier.padding(horizontal = 32.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        titular?.let { Text(it, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold) }
        detalle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) }
        // Por qué no se pudo encender, o qué falta para que Android use el DAC
        if (dac == null) UsbDac.aviso?.let { Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold) }
        // En MediaTek, sin Shizuku solo sirve el cable, y con él el DAC vuelve a lo suyo
        if (dac == null && UsbDac.porDevolver && (UsbDac.devolverSinCable || AvisoDac.estado == EstadoShizuku.LISTO)) {
            Button({ alcance.launch { UsbDac.devolver(contexto) } }, enabled = !UsbDac.ocupado) { Text("Devolver el DAC") }
        }
    }
}

// `izquierda`: qué lado de la fila de arriba le toca; null: el grande de abajo. El elegido se vuelve píldora, como en los demás grupos
@Composable
private fun BotonDeModo(m: ModoDeSalida, puesto: ModoDeSalida, alto: Dp, izquierda: Boolean?, modifier: Modifier, onElegir: (ModoDeSalida) -> Unit) {
    val c = MaterialTheme.colorScheme
    val elegido = m == puesto
    val resorte = spring<Dp>(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow)
    val redonda = esquina(24)
    val chica = esquina(7)
    val arribaIzq by animateDpAsState(if (elegido || izquierda == true) redonda else chica, resorte, label = "arribaIzq")
    val arribaDer by animateDpAsState(if (elegido || izquierda == false) redonda else chica, resorte, label = "arribaDer")
    val abajo by animateDpAsState(if (elegido || izquierda == null) redonda else chica, resorte, label = "abajo")
    // El rebote pasa de 0 con un tema sin esquinas
    val forma = RoundedCornerShape(arribaIzq.coerceAtLeast(0.dp), arribaDer.coerceAtLeast(0.dp), abajo.coerceAtLeast(0.dp), abajo.coerceAtLeast(0.dp))
    val fondo by animateColorAsState(if (elegido) c.primary else sobreFondo(c), label = "fondoModo")
    Box(
        modifier.height(alto).presionable(onClick = { onElegir(m) }, escalaPresion = 0.96f, forma = forma)
            .then(if (elegido && m != ModoDeSalida.AUTOMATICA) Modifier.fondoDeModo(m, forma) else Modifier.background(fondo, forma))
            .semantics { selected = elegido; role = Role.RadioButton },
        contentAlignment = Alignment.Center
    ) {
        Text(
            m.titulo, maxLines = 1, fontWeight = FontWeight.Bold, style = if (izquierda == null) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
            color = when { !elegido -> c.onSurface; m == ModoDeSalida.AUTOMATICA -> c.onPrimary; else -> m.tinta() }
        )
    }
}
