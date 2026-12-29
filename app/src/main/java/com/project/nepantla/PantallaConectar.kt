package com.project.nepantla

import androidx.activity.compose.BackHandler
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.project.nepantla.red.CuadrosQr
import com.project.nepantla.red.EstadoEnvio
import com.project.nepantla.red.Permiso

// ---------- Juntos (antes, «Conectar teléfonos»): la pantalla (Interfaz 1.2.0 #12) ----------
//
// Página de Ajustes. Todo pasa por Telefonos.conexion (ConectarTelefonos.kt); mientras no esté disponible, los controles se
// pueden probar pero solo avisan «Próximamente», y nada se inventa: ni teléfonos, ni códigos, ni cifras.

const val PROXIMAMENTE = "Próximamente"

fun avisarProximamente(context: Context) = Toast.makeText(context, PROXIMAMENTE, Toast.LENGTH_SHORT).show()

// Lo que hay dentro de Juntos. Se abre desde Inicio y desde Ajustes, y cada quien dibuja el encabezado con su título
internal enum class PaginaJuntos(val titulo: String) { INICIO("Juntos"), COMPARTIR("Compartir mi música"), CONTROL("Control remoto"), FIESTA("Modo fiesta") }

@Composable
internal fun AjustesConectar(pagina: PaginaJuntos, onPagina: (PaginaJuntos) -> Unit) {
    val conexion = Telefonos.conexion
    val estado by conexion.estado.collectAsState()
    // Los teléfonos se buscan solo mientras se ve esta pantalla (o si algo está encendido)
    LifecycleStartEffect(conexion) {
        conexion.mirar(true)
        onStopOrDispose { conexion.mirar(false) }
    }
    BackHandler(enabled = pagina != PaginaJuntos.INICIO) { onPagina(PaginaJuntos.INICIO) }

    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (pagina) {
            PaginaJuntos.INICIO -> InicioDeJuntos(conexion, estado, onPagina)
            PaginaJuntos.COMPARTIR -> {
                Portadilla("Tu música, en tus dos teléfonos", AYUDA_CONECTAR) { if (PreferenciasVisuales.ajolote) Dibujo(AJOLOTES_COMPARTEN, Modifier.width(240.dp)) }
                AvisoDeConexion(estado)
                BibliotecaCompartidaConTelefonos(conexion, estado)
            }
            PaginaJuntos.CONTROL -> {
                Portadilla("Un teléfono toca, el otro manda", AYUDA_CONECTAR) { if (PreferenciasVisuales.ajolote) Dibujo(AJOLOTE_CONTROLA, Modifier.width(240.dp)) }
                AvisoDeConexion(estado)
                ControlRemoto(conexion, estado)
            }
            PaginaJuntos.FIESTA -> { AvisoDeConexion(estado); Fiesta(conexion, estado) }
        }
    }
}

@Composable
private fun InicioDeJuntos(conexion: ConexionTelefonos, estado: EstadoTelefonos, onPagina: (PaginaJuntos) -> Unit) {
    val fiesta by conexion.fiesta.estado.collectAsState()
    val enFiesta = fiesta.propia != null || fiesta.ajena != null
    var agregando by remember { mutableStateOf(false) }
    var leyendoQr by remember { mutableStateOf(false) }
    Tarjeta {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (PreferenciasVisuales.ajolote) AjoloteDeFiesta(Modifier.size(104.dp, 76.dp))
            Column(Modifier.weight(1f)) {
                Titulo("Modo fiesta")
                Text(
                    if (fiesta.propia != null) "Tu fiesta está abierta" else fiesta.ajena?.let { "Estás en la de ${it.anfitrion.nombre}" } ?: "Todos ponen canciones en tu fila.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        BotonGrande(if (enFiesta) "Volver a la fiesta" else "Empezar o unirme") { if (enFiesta) FiestaUI.abierta = true else onPagina(PaginaJuntos.FIESTA) }
    }
    AvisoDeConexion(estado)
    GrupoDeFilas(arriba = 0.dp, lados = 0.dp) {
        fila("compartir") {
            FilaQueAbre(
                "Compartir mi música", estado.biblioteca?.let { "Escuchas la de ${it.nombre}" } ?: if (estado.codigoParaCompartir != null) "Encendido: otro teléfono puede escucharla" else "Otro teléfono escucha tu biblioteca",
                R.drawable.ic_share
            ) { onPagina(PaginaJuntos.COMPARTIR) }
        }
        fila("control") {
            FilaQueAbre(
                "Control remoto", estado.controlando?.let { "Controlas ${it.nombre}" } ?: if (estado.codigoParaControlar != null) "Encendido: otro teléfono puede manejar este" else "Un teléfono toca, el otro manda",
                R.drawable.ic_conectar
            ) { onPagina(PaginaJuntos.CONTROL) }
        }
    }
    if (estado.disponible) {
        MisTelefonos(conexion, estado, onPagina) { agregando = true }
        Envios(conexion, estado)
        GrupoDeFilas(lados = 0.dp) {
            fila("conexion") {
                FilaInterruptor(
                    "Conexión con otros teléfonos",
                    if (estado.encendida) "Encendida. Al apagarla, cada teléfono recuerda lo que hacía" else "Apagada: no se comparte ni se controla nada",
                    estado.encendida, icono = R.drawable.ic_conectar, onCambio = conexion::encender
                )
            }
        }
    }
    Text(AYUDA_CONECTAR, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

    if (agregando) HojaConTitulo("Agregar un teléfono", "Abre Juntos en los dos. El que comparte enseña un código QR.", onCerrar = { agregando = false }) {
        BotonGrande("Leer el QR del otro") { agregando = false; leyendoQr = true }
        GrupoDeFilas(lados = 0.dp) {
            fila("escuchar") { FilaQueAbre("Escuchar su música, o que escuche la mía", "Con un código, un QR o su dirección", R.drawable.ic_album) { agregando = false; onPagina(PaginaJuntos.COMPARTIR) } }
            fila("controlar") { FilaQueAbre("Controlarlo, o que controle este", "Con un código, un QR o su dirección", R.drawable.ic_smartphone) { agregando = false; onPagina(PaginaJuntos.CONTROL) } }
        }
    }
    if (leyendoQr) HojaLectorQr { leyendoQr = false }
}

// El dibujo de cada página y qué hace
@Composable
private fun Portadilla(titulo: String, detalle: String, dibujo: @Composable () -> Unit) = Column(
    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(esquina(24))).background(colorTarjeta()).padding(16.dp)
) {
    dibujo()
    Text(titulo, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    Text(detalle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
}

// Lo que impide conectarse ahora, si hay algo
@Composable
private fun AvisoDeConexion(estado: EstadoTelefonos) = Aviso(
    if (!estado.disponible) "$PROXIMAMENTE: puedes ver cómo será, pero todavía no conecta."
    else if (estado.emparejando) "Conectando con el otro teléfono…" else textoEspera(estado.esperaSegundos)
)

// Tras varios códigos malos, este teléfono no acepta otro durante un rato; null = ya se puede
fun textoEspera(segundos: Int): String? = when {
    segundos <= 0 -> null
    segundos < 60 -> "Hubo varios códigos malos. Se podrá probar otro en $segundos s."
    else -> "Hubo varios códigos malos. Se podrá probar otro en ${(segundos + 59) / 60} min."
}

@Composable
private fun BibliotecaCompartidaConTelefonos(conexion: ConexionTelefonos, estado: EstadoTelefonos) {
    Tarjeta {
        InterruptorConCodigo(
            "Compartir mi música", "Otro teléfono podrá escuchar tu biblioteca.", estado, estado.codigoParaCompartir, estado.qrParaCompartir, conexion::compartir
        )
        estado.invitados.forEach { invitado ->
            FilaTelefono(invitado.nombre, "Escuchando tu música ahora", "Quitar") { conexion.quitarInvitado(invitado) }
        }
        if (estado.disponible) FilaConInterruptor(
            "Solo compartir", "El otro ve tu música y tú no ves la suya.", estado.soloCompartir, conexion::fijarSoloCompartir
        )
    }
    Tarjeta {
        Titulo("Escuchar de otro teléfono")
        val de = estado.biblioteca
        if (de == null) ParaConectar(estado, estado.puedoEscuchar, "Escuchar de otro teléfono", Permiso.BIBLIOTECA, conexion::volverAEscuchar, conexion::escucharDe, conexion::escucharEn)
        else if (estado.bibliotecaPorControl) Text(
            "La música de ${de.nombre} aparece en Biblioteca mientras lo controlas.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        else FilaTelefono(de.nombre, "Conectado. Su música aparece en Biblioteca.", "Desconectar") { conexion.dejarDeEscuchar() }
        EstadoDeSuMusica(estado)
    }
    if (estado.disponible) {
        Tarjeta {
            FilaConInterruptor(
                "Preferir siempre la mejor disponible", "Si una canción está en los dos, suena la de más calidad. Apagado, suena la de este teléfono.",
                estado.preferirMejor, conexion::fijarPreferirMejor
            )
        }
        EspacioDeCanciones(conexion, estado)
    }
    if (!estado.disponible) Tarjeta {
        Titulo("Así se verá en Biblioteca")
        Text(
            "Su música se mezclará con la tuya, con esta etiqueta. En los filtros podrás ver solo la de este teléfono o solo la compartida.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TextoOrigen(textoOrigen("tu otro teléfono"))
    }
}

// Las canciones que ya se escucharon por la red se guardan un tiempo, para no pedirlas otra vez
@Composable
private fun EspacioDeCanciones(conexion: ConexionTelefonos, estado: EstadoTelefonos) = Tarjeta {
    Titulo("Canciones guardadas para escuchar")
    Text(
        "Ocupan ${textoEspacio(estado.cacheUsada)}. Hasta cuánto guardar:",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    GrupoOpciones(TOPES_CACHE.map { Opcion(textoTope(it)) }, TOPES_CACHE.indexOf(estado.cacheMaxima)) { conexion.fijarCache(TOPES_CACHE[it]) }
    BotonTonal("Vaciar", habilitado = estado.cacheUsada > 0) { conexion.vaciarCache() }
}

@Composable
private fun ControlRemoto(conexion: ConexionTelefonos, estado: EstadoTelefonos) {
    val context = LocalContext.current
    Tarjeta {
        InterruptorConCodigo(
            "Dejar que me controlen", "Este teléfono toca, y el otro lo maneja y ve tu música.", estado, estado.codigoParaControlar, estado.qrParaControlar, conexion::permitirControl
        )
    }
    Tarjeta {
        Titulo("Usar este como control")
        val otro = estado.controlando
        if (otro == null) ParaConectar(estado, estado.puedoControlar, "Controlar otro teléfono", Permiso.CONTROL, conexion::volverAControlar, conexion::controlar, conexion::controlarEn)
        else {
            Text("Volumen de ${otro.nombre}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LocalEstadoReproductor.current?.volumenRemoto?.let { v -> VolumenDelOtro(v) }
            EstadoDeSuMusica(estado)
            BotonAncho("Enviar a este teléfono") { conexion.enviarAqui() }
            Text(
                "Lo que suena en el otro teléfono seguirá en este.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            BotonAncho("Dejar de controlar") { conexion.dejarDeControlar() }
        }
    }
    if (!estado.disponible) Tarjeta {
        Titulo("Así se verá")
        AvisoControlando("otro teléfono") { avisarProximamente(context) }
    }
}

@Composable
private fun Fiesta(conexion: ConexionTelefonos, estado: EstadoTelefonos) {
    val f by conexion.fiesta.estado.collectAsState()
    // Quien ya es invitado o anfitrión no necesita otra forma de entrar
    val adentro = f.propia != null || f.ajena != null
    var uniendome by rememberSaveable { mutableStateOf(false) }
    TarjetaDeFiesta(f, conexion.fiesta::empezar, onUnirme = { uniendome = true }.takeIf { !uniendome })
    if (!adentro && uniendome) Tarjeta {
        Titulo("Unirme a una fiesta")
        ParaConectar(estado, emptySet(), "Unirme a una fiesta", Permiso.FIESTA, {}, conexion.fiesta::unirme, conexion.fiesta::unirmeEn)
    }
}

// Lo que se envía y lo que llega, lo último primero
@Composable
private fun Envios(conexion: ConexionTelefonos, estado: EstadoTelefonos) {
    if (estado.envios.isEmpty()) return
    Tarjeta {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Titulo("Envíos") }
            if (estado.envios.any { it.estado.terminado }) TextButton(conexion::limpiarEnvios) { Text("Limpiar", fontWeight = FontWeight.Bold) }
        }
        if (PreferenciasVisuales.ajolote && estado.envios.any { it.estado == EstadoEnvio.PASANDO }) Dibujo(AJOLOTE_TRABAJA, Modifier.width(96.dp).align(Alignment.CenterHorizontally))
        estado.envios.forEach { e ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                IconoEnContenedor(if (e.recibo) R.drawable.ic_file_download else R.drawable.ic_file_upload)
                Spacer(Modifier.width(12.dp))
                ConAvance(e.titulo, textoEnvio(e), e.avance.takeUnless { e.estado.terminado }, Modifier.weight(1f))
                if (!e.estado.terminado) TextButton({ conexion.cancelarEnvio(e) }) { Text("Cancelar", fontWeight = FontWeight.Bold) }
            }
        }
    }
}

// Los emparejados: quién está ahora, y qué se puede hacer con cada uno
@Composable
private fun MisTelefonos(conexion: ConexionTelefonos, estado: EstadoTelefonos, onPagina: (PaginaJuntos) -> Unit, onAgregar: () -> Unit) {
    var abierto by remember { mutableStateOf<Telefono?>(null) }
    var olvidando by remember { mutableStateOf<Telefono?>(null) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 16.dp)) {
            Text("Mis teléfonos", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            TextButton(onAgregar) { Text("Agregar", fontWeight = FontWeight.Bold) }
        }
        GrupoDeFilas(arriba = 0.dp, lados = 0.dp) {
            if (estado.emparejados.isEmpty()) fila("ninguno") { FilaAjuste("Todavía ninguno", "Los que conectes quedan aquí", icono = R.drawable.ic_smartphone) }
            estado.emparejados.forEach { t -> fila(t.id) { FilaQueAbre(t.nombre, if (t.id in estado.conectados) "Conectado" else "No está ahora", R.drawable.ic_smartphone) { abierto = t } } }
        }
    }
    abierto?.let { t ->
        HojaConTitulo(t.nombre, if (t.id in estado.conectados) "Conectado" else "No está ahora: se conecta cuando aparezca", onCerrar = { abierto = null }) {
            GrupoDeFilas(lados = 0.dp) {
                fila("musica") {
                    val sinCodigo = t.id in estado.puedoEscuchar
                    FilaQueAbre("Ver su música", if (estado.biblioteca?.id == t.id) "Ya aparece en Biblioteca" else if (sinCodigo) "Aparece en Biblioteca" else "Hace falta su código", R.drawable.ic_album) {
                        abierto = null
                        if (sinCodigo && estado.biblioteca?.id != t.id) conexion.volverAEscuchar(t)
                        onPagina(PaginaJuntos.COMPARTIR)
                    }
                }
                fila("control") {
                    val sinCodigo = t.id in estado.puedoControlar
                    FilaQueAbre("Controlarlo", if (estado.controlando?.id == t.id) "Ya lo controlas" else if (sinCodigo) "Este teléfono manda y el otro toca" else "Hace falta su código", R.drawable.ic_conectar) {
                        abierto = null
                        if (sinCodigo && estado.controlando?.id != t.id) conexion.volverAControlar(t)
                        onPagina(PaginaJuntos.CONTROL)
                    }
                }
                fila("olvidar") { FilaAjuste("Olvidar este teléfono", icono = R.drawable.ic_delete, peligro = true, onClick = { abierto = null; olvidando = t }) }
            }
        }
    }
    olvidando?.let { t ->
        DialogoPregunta(
            "¿Olvidar ${t.nombre}?", "Dejan de compartir y de controlarse. Para volver a conectarlos hará falta el código.",
            "Olvidar", "Cancelar", peligro = true, onRechazar = { olvidando = null }
        ) { olvidando = null; conexion.olvidar(t) }
    }
}

// ----- Piezas -----

// El volumen del teléfono que se controla, con el deslizador de Ajustes. Al soltarlo se queda donde se dejó hasta que el otro lo
// confirma; si en 3 s no lo hace, vuelve a lo que diga
@Composable
internal fun VolumenDelOtro(v: VolumenRemoto) {
    val actual by rememberUpdatedState(v)
    var elegido by remember { mutableStateOf<Float?>(null) }
    var suelto by remember { mutableStateOf(true) }
    val nivel = elegido?.let { Math.round(it) }
    LaunchedEffect(nivel, suelto, v.actual) {
        if (nivel == null || !suelto) return@LaunchedEffect
        if (v.actual != nivel) kotlinx.coroutines.delay(3_000)
        elegido = null
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        Slider(
            value = elegido ?: v.actual.toFloat(), valueRange = 0f..v.maximo.coerceAtLeast(1).toFloat(),
            onValueChange = {
                val antes = Math.round(elegido ?: actual.actual.toFloat())
                suelto = false
                elegido = it
                // Una orden por paso, no por cada movimiento del dedo
                if (Math.round(it) != antes) actual.fijar(Math.round(it))
            },
            onValueChangeFinished = { suelto = true },
            modifier = Modifier.weight(1f).semantics { contentDescription = "Volumen del otro teléfono" }
        )
        ValorEnPastilla("${nivel ?: v.actual} de ${v.maximo}")
    }
}

@Composable
private fun Tarjeta(contenido: @Composable ColumnScope.() -> Unit) = Column(
    verticalArrangement = Arrangement.spacedBy(10.dp),
    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(esquina(24))).background(colorTarjeta()).padding(16.dp), content = contenido
)

@Composable
private fun Titulo(texto: String) = Text(texto, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

@Composable
private fun BotonAncho(texto: String, onClick: () -> Unit) =
    FilledTonalButton(onClick, Modifier.fillMaxWidth().height(48.dp)) { Text(texto, fontWeight = FontWeight.Bold) }

@Composable
private fun Aviso(texto: String?) = texto?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary) } ?: Unit

// Si su música ya está aquí, si viene en camino, o por qué no llega
@Composable
private fun EstadoDeSuMusica(estado: EstadoTelefonos) {
    val s = estado.sincronizacion
    val falta = estado.sinBiblioteca
    if (s?.paso == Sincronizacion.Paso.COPIANDO) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (PreferenciasVisuales.ajolote) Dibujo(AJOLOTE_TRABAJA, Modifier.width(72.dp))
        ConAvance(textoSincronizacion(s), "Solo tarda la primera vez", s.avance, Modifier.weight(1f))
    } else Aviso(s?.let(::textoSincronizacion) ?: falta?.let { textoSinBiblioteca(it, estado.controlando?.nombre ?: "el otro teléfono") })
}

// Un título, lo que pasa y, si sigue, su avance (de 0 a 1)
@Composable
private fun ConAvance(titulo: String, detalle: String, avance: Float?, modifier: Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(titulo, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(detalle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    avance?.let { a -> LinearProgressIndicator(progress = { a }, modifier = Modifier.fillMaxWidth()) }
}

@Composable
private fun FilaConInterruptor(titulo: String, detalle: String, activo: Boolean, onCambio: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Column(Modifier.weight(1f)) {
            Titulo(titulo)
            Text(detalle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Interruptor(activo, onCambio, Modifier.semantics { contentDescription = titulo })
    }
}

// El QR, siempre oscuro sobre blanco: al revés, muchas cámaras no lo leen
@Composable
private fun DibujoQr(texto: String) {
    val cuadros = remember(texto) { runCatching { CuadrosQr.de(texto) }.getOrNull() } ?: return
    Canvas(Modifier.size(208.dp).clip(RoundedCornerShape(16.dp)).background(Color.White).semantics { contentDescription = "Código QR para el otro teléfono" }) {
        val lado = size.width / cuadros.lado
        // Un poco más grandes, para que no queden rayas entre ellos
        for (y in 0 until cuadros.lado) for (x in 0 until cuadros.lado) if (cuadros[x, y]) drawRect(Color.Black, Offset(x * lado, y * lado), Size(lado + 0.5f, lado + 0.5f))
    }
}

// Interruptor y, encendido, el QR y el código que se escribe en el otro teléfono. Sin la función, los seis lugares vacíos
@Composable
private fun InterruptorConCodigo(titulo: String, detalle: String, estado: EstadoTelefonos, codigo: String?, qr: String?, onCambio: (Boolean) -> Unit) {
    val context = LocalContext.current
    val disponible = estado.disponible
    var prueba by remember { mutableStateOf(false) }
    val activo = if (disponible) codigo != null else prueba
    FilaConInterruptor(titulo, detalle, activo) {
        prueba = it
        onCambio(it)
        if (it && !disponible) avisarProximamente(context)
    }
    AnimatedVisibility(visible = activo) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colorSobreTarjeta()).padding(12.dp)
        ) {
            qr?.let { DibujoQr(it) }
            Text(
                if (qr != null) "Lee el QR con el otro teléfono, o escribe en él este código" else if (disponible) "Escribe este código en el otro teléfono" else "Aquí saldrá un código de $DIGITOS_CODIGO dígitos para el otro teléfono",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
            )
            Text(
                textoCodigo(codigo), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary, letterSpacing = androidx.compose.ui.unit.TextUnit(5f, androidx.compose.ui.unit.TextUnitType.Sp), maxLines = 1
            )
            estado.direccion?.let {
                Text("Si no aparece, su dirección es $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }
        }
    }
}

private enum class Entrada { CODIGO, DIRECCION, QR }

// Los que ya se conocen (sin código), los que se ven y, siempre, las otras formas: el código, un QR o la dirección
@Composable
private fun ParaConectar(
    estado: EstadoTelefonos, sinCodigo: Set<String>, tituloHoja: String, permiso: Permiso,
    onVolver: (Telefono) -> Unit, onConectar: (Telefono?, String) -> Unit, onConectarEn: (String, String) -> Boolean
) {
    val context = LocalContext.current
    var entrada by remember { mutableStateOf<Entrada?>(null) }
    var telefono by remember { mutableStateOf<Telefono?>(null) }
    val conocidos = estado.emparejados.filter { it.id in sinCodigo }
    conocidos.forEach { t -> FilaTelefono(t.nombre, if (t.id in estado.conectados) "Conectado. No hace falta el código" else "Sin código, cuando aparezca", "Volver") { onVolver(t) } }
    // Conectado para otra cosa: ya no sale entre los cercanos, y parecía que no se podía vincular
    estado.emparejados.filter { it.id in estado.conectados && it.id !in sinCodigo }.forEach { t ->
        FilaTelefono(t.nombre, "Conectado. Falta el código para esto", "Conectar") { telefono = t; entrada = Entrada.CODIGO }
    }
    cercanosNuevos(estado.cercanos, conocidos).forEach { t -> FilaTelefono(t.nombre, "Disponible", "Conectar") { telefono = t; entrada = Entrada.CODIGO } }
    FilaTelefono(
        "Con un código", if (estado.disponible) "El que muestra el otro teléfono" else "Aquí aparecerán también los teléfonos cercanos", "Escribir"
    ) { telefono = null; entrada = Entrada.CODIGO }
    if (estado.disponible) {
        FilaTelefono("Con su QR", "Se lee con la cámara", "Leer") { entrada = Entrada.QR }
        FilaTelefono("Con su dirección", "Si no aparece en la lista", "Escribir") { telefono = null; entrada = Entrada.DIRECCION }
    }
    when (entrada) {
        null -> {}
        Entrada.QR -> HojaLectorQr { entrada = null }
        else -> HojaCodigo(tituloHoja, telefono?.nombre, textoAlConectar(permiso, estado.soloCompartir), conDireccion = entrada == Entrada.DIRECCION, onCerrar = { entrada = null }) { codigo, direccion ->
            val bien = if (direccion != null) onConectarEn(direccion, codigo) else { onConectar(telefono, codigo); true }
            if (bien) entrada = null
            if (!estado.disponible) avisarProximamente(context)
            bien
        }
    }
}

// Un emparejado que está cerca sale en las dos listas con ids distintos: se queda en la suya, que no pide código
fun cercanosNuevos(cercanos: List<Telefono>, conocidos: List<Telefono>): List<Telefono> =
    conocidos.mapTo(HashSet()) { it.nombre }.let { nombres -> cercanos.filter { it.nombre !in nombres } }

@Composable
private fun FilaTelefono(nombre: String, detalle: String, accion: String, onAccion: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        IconoEnContenedor(R.drawable.ic_smartphone)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(nombre, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detalle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Button(onAccion, Modifier.height(48.dp)) { Text(accion, fontWeight = FontWeight.Bold) }
    }
}

// Los seis dígitos que muestra el otro teléfono y, si se pide, su dirección. `onListo` da false si la dirección está mal escrita
@Composable
private fun HojaCodigo(titulo: String, telefono: String?, aviso: String, conDireccion: Boolean, onCerrar: () -> Unit, onListo: (String, String?) -> Boolean) {
    var direccion by rememberSaveable { mutableStateOf("") }
    var malEscrita by remember { mutableStateOf(false) }
    var codigo by rememberSaveable { mutableStateOf("") }
    val foco = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { foco.requestFocus() } }
    Solapa(onCerrar, completa = true, arriba = { Column(Modifier.padding(horizontal = 16.dp)) { TituloHoja(titulo, telefono) } }) {
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 20.dp)) {
            Text(
                "Escribe el código de $DIGITOS_CODIGO dígitos que muestra el otro teléfono. $aviso",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, bottom = 14.dp)
            )
            if (conDireccion) OutlinedTextField(
                value = direccion, onValueChange = { direccion = it.trim(); malEscrita = false }, singleLine = true, isError = malEscrita,
                label = { Text("Dirección, como 192.168.1.20") }, shape = RoundedCornerShape(16.dp),
                supportingText = if (malEscrita) ({ Text("Esa dirección no está bien escrita") }) else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp)
            )
            BasicTextField(
                value = codigo, onValueChange = { codigo = limpiarCodigo(it) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth().focusRequester(foco).semantics { contentDescription = "Código de $DIGITOS_CODIGO dígitos" },
                decorationBox = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        repeat(DIGITOS_CODIGO) { i ->
                            val siguiente = i == codigo.length
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f).height(60.dp).clip(RoundedCornerShape(16.dp)).background(colorTarjeta())
                                    .then(if (siguiente) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(16.dp)) else Modifier)
                            ) { Text(codigo.getOrNull(i)?.toString() ?: "", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold) }
                        }
                    }
                }
            )
            Button(
                onClick = { malEscrita = !onListo(codigo, direccion.takeIf { conDireccion }) }, enabled = codigoCompleto(codigo) && (!conDireccion || direccion.isNotEmpty()), modifier = Modifier.fillMaxWidth().padding(top = 16.dp).height(52.dp)
            ) { Text("Conectar", fontWeight = FontWeight.Bold) }
        }
    }
}

// ----- Fuera de esta pantalla -----

// Id de canción → teléfono del que viene (vacío: todo es de aquí). Lo pone NepantlaApp
val LocalOrigenes = staticCompositionLocalOf<Map<Long, String>> { emptyMap() }

// «⇄ De <teléfono>» bajo una canción o un álbum compartidos, y si es temporal o está mejor en el otro; si no, nada
@Composable
fun EtiquetaOrigen(canciones: List<Cancion>) = EtiquetaDeRed(canciones.map { it.id })

// Por id: en la fila puede haber canciones prestadas, que no están en la biblioteca
@Composable
fun EtiquetaDeRed(ids: List<Long>) {
    val origenes = LocalOrigenes.current
    val marcas = LocalMarcasRed.current
    if (origenes.isEmpty() && marcas.temporales.isEmpty() && marcas.disponibles.isEmpty()) return
    textoDeRed(ids, origenes, marcas)?.let { TextoOrigen(it) }
}

@Composable
private fun TextoOrigen(texto: String) = Text(
    "⇄ $texto", maxLines = 1, overflow = TextOverflow.Ellipsis,
    style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
    color = if (MaterialTheme.colorScheme.onSurface.luminance() > 0.5f) Color(0xFFA9D4FF) else Color(0xFF0B5A94)
)

// Mientras llega la biblioteca de otro teléfono, en cualquier pantalla. Lo que dura un instante no se enseña, y al terminar se dice un momento
@Composable
fun AvisoSincronizando(s: Sincronizacion?, modifier: Modifier = Modifier) {
    var visto by remember { mutableStateOf<Sincronizacion?>(null) }
    val actual by rememberUpdatedState(s)
    LaunchedEffect(s?.telefono, s?.paso) {
        if (s == null) { visto = null; return@LaunchedEffect }
        if (s.paso == Sincronizacion.Paso.COPIANDO) kotlinx.coroutines.delay(500) else if (visto == null) return@LaunchedEffect
        visto = s
        if (s.paso == Sincronizacion.Paso.AL_DIA) { kotlinx.coroutines.delay(4_000); visto = null }
    }
    // El avance cambia sin volver a empezar la espera
    val v = visto?.let { if (actual?.paso == it.paso) actual else it } ?: return
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(esquina(24))).background(MaterialTheme.colorScheme.secondaryContainer).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val color = MaterialTheme.colorScheme.onSecondaryContainer
        Text(textoSincronizacion(v), color = color, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (v.paso == Sincronizacion.Paso.COPIANDO) {
            // Antes de la primera respuesta no hay un avance que decir
            if (v.avance > 0f) LinearProgressIndicator(progress = { v.avance }, modifier = Modifier.fillMaxWidth(), color = color) else LinearProgressIndicator(Modifier.fillMaxWidth(), color = color)
        }
    }
}

// Mientras se maneja otro teléfono, sobre el mini reproductor
@Composable
fun AvisoControlando(telefono: String, modifier: Modifier = Modifier, onSalir: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth().clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer).padding(start = 16.dp, end = 4.dp)
    ) {
        val color = MaterialTheme.colorScheme.onPrimaryContainer
        Icon(painterResource(R.drawable.ic_conectar), null, tint = color, modifier = Modifier.size(20.dp))
        Text(
            textoControlando(telefono), color = color, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp)
        )
        TextButton(onSalir) { Text("Salir", color = color, fontWeight = FontWeight.Bold) }
    }
}
