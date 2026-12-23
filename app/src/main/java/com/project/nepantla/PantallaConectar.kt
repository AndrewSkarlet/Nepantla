package com.project.nepantla

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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

// ---------- Conectar teléfonos: la pantalla (Interfaz 1.2.0 #12) ----------
//
// Página de Ajustes. Todo pasa por Telefonos.conexion (ConectarTelefonos.kt); mientras no esté disponible, los controles se
// pueden probar pero solo avisan «Próximamente», y nada se inventa: ni teléfonos, ni códigos, ni cifras.

const val PROXIMAMENTE = "Próximamente"

fun avisarProximamente(context: Context) = Toast.makeText(context, PROXIMAMENTE, Toast.LENGTH_SHORT).show()

@Composable
internal fun AjustesConectar() {
    val conexion = Telefonos.conexion
    val estado by conexion.estado.collectAsState()
    var pestana by rememberSaveable { mutableIntStateOf(0) }
    // Solo mientras no está disponible: lo que se movió para probar
    var medioPrueba by rememberSaveable { mutableStateOf(estado.medio) }
    val medio = if (estado.disponible) estado.medio else medioPrueba

    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GrupoConectado(
            opciones = listOf("Biblioteca compartida", "Control remoto"), seleccion = pestana, onSeleccion = { pestana = it },
            modifier = Modifier.padding(top = 8.dp)
        )
        Column(
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(colorTarjeta()).padding(16.dp)
        ) {
            if (PreferenciasVisuales.ajolote) Dibujo(if (pestana == 0) AJOLOTES_COMPARTEN else AJOLOTE_CONTROLA, Modifier.width(240.dp))
            Text(
                if (pestana == 0) "Tu música, en tus dos teléfonos" else "Un teléfono toca, el otro manda",
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center
            )
            Text(
                medio.ayuda, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
            )
            GrupoConectado(
                opciones = MedioConexion.entries.map { it.titulo }, seleccion = medio.ordinal, fondoSinElegir = colorSobreTarjeta(),
                onSeleccion = { medioPrueba = MedioConexion.entries[it]; conexion.elegirMedio(medioPrueba) }
            )
            if (!estado.disponible) Text(
                "$PROXIMAMENTE: puedes ver cómo será, pero todavía no conecta.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center
            )
        }
        if (pestana == 0) BibliotecaCompartidaConTelefonos(conexion, estado) else ControlRemoto(conexion, estado)
    }
}

@Composable
private fun BibliotecaCompartidaConTelefonos(conexion: ConexionTelefonos, estado: EstadoTelefonos) {
    Tarjeta {
        InterruptorConCodigo(
            "Compartir mi música", "Otro teléfono podrá escuchar tu biblioteca.", estado.disponible, estado.codigoParaCompartir, conexion::compartir
        )
        estado.invitados.forEach { invitado ->
            FilaTelefono(invitado.nombre, "Escuchando tu música ahora", "Quitar") { conexion.quitarInvitado(invitado) }
        }
    }
    Tarjeta {
        Titulo("Escuchar de otro teléfono")
        val de = estado.biblioteca
        if (de == null) ParaConectar(estado, "Escuchar de otro teléfono", conexion::escucharDe)
        else FilaTelefono(de.nombre, "Conectado. Su música aparece en Biblioteca.", "Desconectar") { conexion.dejarDeEscuchar() }
    }
    if (!estado.disponible) Tarjeta {
        Titulo("Así se verá en Biblioteca")
        Text(
            "Su música se mezclará con la tuya, con esta etiqueta. En los filtros podrás ver solo la de este teléfono o solo la compartida.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TextoOrigen("tu otro teléfono")
    }
}

@Composable
private fun ControlRemoto(conexion: ConexionTelefonos, estado: EstadoTelefonos) {
    val context = LocalContext.current
    Tarjeta {
        InterruptorConCodigo(
            "Dejar que me controlen", "Este teléfono toca y otro lo maneja.", estado.disponible, estado.codigoParaControlar, conexion::permitirControl
        )
    }
    Tarjeta {
        Titulo("Usar este como control")
        if (estado.controlando == null) ParaConectar(estado, "Controlar otro teléfono", conexion::controlar)
        else BotonAncho("Enviar a este teléfono") { conexion.enviarAqui() }
    }
    if (!estado.disponible) Tarjeta {
        Titulo("Así se verá")
        AvisoControlando("otro teléfono") { avisarProximamente(context) }
        // Los controles del otro teléfono: sin canción, porque no hay ninguna
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Anterior", "Tocar", "Siguiente").forEach { texto ->
                val forma = Modifier.weight(1f).height(48.dp)
                val relleno = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)
                if (texto == "Tocar") Button({ avisarProximamente(context) }, forma, contentPadding = relleno) { Text(texto, maxLines = 1) }
                else FilledTonalButton({ avisarProximamente(context) }, forma, contentPadding = relleno) { Text(texto, maxLines = 1) }
            }
        }
        Text("Volumen", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Slider(value = 0f, onValueChange = {}, onValueChangeFinished = { avisarProximamente(context) })
        BotonAncho("Enviar a este teléfono") { avisarProximamente(context) }
        Text(
            "Lo que suena en el otro teléfono seguirá en este.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// ----- Piezas -----

@Composable
private fun Tarjeta(contenido: @Composable ColumnScope.() -> Unit) = Column(
    verticalArrangement = Arrangement.spacedBy(10.dp),
    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(colorTarjeta()).padding(16.dp), content = contenido
)

@Composable
private fun Titulo(texto: String) = Text(texto, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

@Composable
private fun BotonAncho(texto: String, onClick: () -> Unit) =
    FilledTonalButton(onClick, Modifier.fillMaxWidth().height(48.dp)) { Text(texto, fontWeight = FontWeight.Bold) }

// Interruptor y, encendido, el código que se escribe en el otro teléfono. Sin la función, los seis lugares vacíos
@Composable
private fun InterruptorConCodigo(titulo: String, detalle: String, disponible: Boolean, codigo: String?, onCambio: (Boolean) -> Unit) {
    val context = LocalContext.current
    var prueba by remember { mutableStateOf(false) }
    val activo = if (disponible) codigo != null else prueba
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Column(Modifier.weight(1f)) {
            Titulo(titulo)
            Text(detalle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        androidx.compose.material3.Switch(checked = activo, onCheckedChange = {
            prueba = it
            onCambio(it)
            if (it && !disponible) avisarProximamente(context)
        }, modifier = Modifier.semantics { contentDescription = titulo })
    }
    AnimatedVisibility(visible = activo) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colorSobreTarjeta()).padding(12.dp)
        ) {
            Text(
                if (disponible) "Escribe este código en el otro teléfono" else "Aquí saldrá un código de $DIGITOS_CODIGO dígitos para el otro teléfono",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
            )
            Text(
                textoCodigo(codigo), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary, letterSpacing = androidx.compose.ui.unit.TextUnit(5f, androidx.compose.ui.unit.TextUnitType.Sp), maxLines = 1
            )
        }
    }
}

// Los teléfonos que se ven y, siempre, la opción de escribir el código
@Composable
private fun ParaConectar(estado: EstadoTelefonos, tituloHoja: String, onConectar: (Telefono?, String) -> Unit) {
    val context = LocalContext.current
    var eligiendo by remember { mutableStateOf(false) }
    var telefono by remember { mutableStateOf<Telefono?>(null) }
    estado.cercanos.forEach { t -> FilaTelefono(t.nombre, "Disponible", "Conectar") { telefono = t; eligiendo = true } }
    FilaTelefono(
        "Con un código", if (estado.disponible) "El que muestra el otro teléfono" else "Aquí aparecerán también los teléfonos cercanos", "Conectar"
    ) { telefono = null; eligiendo = true }
    if (eligiendo) HojaCodigo(tituloHoja, telefono?.nombre, onCerrar = { eligiendo = false }) { codigo ->
        eligiendo = false
        onConectar(telefono, codigo)
        if (!estado.disponible) avisarProximamente(context)
    }
}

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

// Los seis dígitos que muestra el otro teléfono
@Composable
private fun HojaCodigo(titulo: String, telefono: String?, onCerrar: () -> Unit, onListo: (String) -> Unit) {
    var codigo by rememberSaveable { mutableStateOf("") }
    val foco = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { foco.requestFocus() } }
    Solapa(onCerrar, completa = true) {
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 20.dp)) {
            TituloHoja(titulo, telefono)
            Text(
                "Escribe el código de $DIGITOS_CODIGO dígitos que muestra el otro teléfono.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, bottom = 14.dp)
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
                onClick = { onListo(codigo) }, enabled = codigoCompleto(codigo), modifier = Modifier.fillMaxWidth().padding(top = 16.dp).height(52.dp)
            ) { Text("Conectar", fontWeight = FontWeight.Bold) }
        }
    }
}

// ----- Fuera de esta pantalla -----

// Id de canción → teléfono del que viene (vacío: todo es de aquí). Lo pone NepantlaApp
val LocalOrigenes = staticCompositionLocalOf<Map<Long, String>> { emptyMap() }

// «⇄ De <teléfono>» bajo una canción o un álbum compartidos; nada si es de este teléfono
@Composable
fun EtiquetaOrigen(canciones: List<Cancion>) {
    val origenes = LocalOrigenes.current
    if (origenes.isNotEmpty()) origenComun(canciones.map { it.id }, origenes)?.let { TextoOrigen(it) }
}

@Composable
private fun TextoOrigen(telefono: String) = Text(
    "⇄ " + textoOrigen(telefono), maxLines = 1, overflow = TextOverflow.Ellipsis,
    style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
    color = if (MaterialTheme.colorScheme.onSurface.luminance() > 0.5f) Color(0xFFA9D4FF) else Color(0xFF0B5A94)
)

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
