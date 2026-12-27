package com.project.nepantla

import kotlin.math.sin
import kotlin.math.PI
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Path
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ---------- Reproductor de radio en vivo (Interfaz 1.2.0 #13) ----------
//
// Como el principal, sin lo que no tiene sentido en vivo: ni barra de avance, ni aleatorio, ni repetir. Los colores salen
// del de la estación. Se cierra con la flecha o con «atrás».

@Composable
fun PantallaReproductorRadio(abierta: Estacion, pausarMusica: () -> Unit, onEstacion: (Estacion) -> Unit, onCerrar: () -> Unit) {
    val fuente = Radio.fuente
    // Como está guardada ahora: pudo editarse desde aquí
    val estacion = Radio.estaciones.find { it.id == abierta.id } ?: abierta
    val laQueSuena by fuente.ahora.collectAsState()
    val ahora = laQueSuena.de(estacion)
    var salidaAbierta by remember { mutableStateOf(false) }
    var temporizadorAbierto by remember { mutableStateOf(false) }
    var opcionesAbiertas by remember { mutableStateOf(false) }
    BackHandler(onBack = onCerrar)
    // Se cambió de estación desde la notificación o los audífonos. Solo al cambiar la que suena: al pasar de una a otra
    // aquí, la nueva tarda un momento en ser la que suena
    val idSonando = laQueSuena.estacion?.id
    LaunchedEffect(idSonando) { laQueSuena.estacion?.let { if (it.id != abierta.id && laQueSuena.estado.activa) onEstacion(it) } }

    fun escuchar(e: Estacion) { if (fuente.disponible) fuente.escuchar(e) else EstadoUI.avisoMotorNoDisponible = true }
    fun cambiar(paso: Int) {
        val otra = estacionVecina(Radio.estaciones, estacion, paso)
        // Primero la que suena: así no hay un momento con otra en pantalla
        if (ahora.estado.activa) fuente.escuchar(otra)
        onEstacion(otra)
    }

    val oscuro = MaterialTheme.colorScheme.onSurface.luminance() > 0.5f
    val esquema = esquemaDeEstacion(estacion)
    val arriba by animateColorAsState(estacion.color, label = "colorEstacion")
    val abajo = when {
        !oscuro -> lerp(Color.White, arriba, 0.13f)
        PreferenciasVisuales.amoled -> Color.Black
        else -> lerp(arriba, Color(0xFF110D0A), 0.90f)
    }
    MaterialTheme(colorScheme = esquema) {
        // La onda se mueve con lo que suena aquí, no con la música
        ProveerRelojAnimacion(activo = ahora.estado == EstadoRadio.EN_VIVO) {
            // Se minimiza deslizándola hacia abajo, como el reproductor principal: la radio sigue en el mini
            HojaDeslizable(abajo, onCerrar) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(0f to arriba, 0.62f to abajo, 1f to abajo))
                        // No deja pasar los toques a la pantalla de atrás
                        .pointerInput(Unit) { detectTapGestures { } }
                        .statusBarsPadding().navigationBarsPadding()
                        .padding(start = 20.dp, end = 20.dp, bottom = 12.dp)
                ) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 6.dp).height(48.dp)) {
                        IconButton(onCerrar, Modifier.align(Alignment.CenterStart)) {
                            Icon(painterResource(R.drawable.ic_expand_more), "Cerrar", tint = Color.White, modifier = Modifier.size(30.dp))
                        }
                        Text("Radio", Modifier.align(Alignment.Center), color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        IconButton({ opcionesAbiertas = true }, Modifier.align(Alignment.CenterEnd)) {
                            Icon(painterResource(R.drawable.ic_more_vert), "Más opciones", tint = Color.White)
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .widthIn(max = 260.dp).aspectRatio(1f)
                                .shadow(18.dp, RoundedCornerShape(40.dp)).background(arriba, RoundedCornerShape(40.dp))
                        ) { Text(estacion.letra, color = Color.White, fontSize = 100.sp, fontWeight = FontWeight.Bold) }
                    }

                    InsigniaEstado(ahora.estado)
                    Column(Modifier.padding(top = 10.dp)) {
                        Text(estacion.nombre, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(estacion.detalle, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    AnimatedVisibility(visible = ahora.sonando != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f), shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.fillMaxWidth().padding(top = 14.dp)
                        ) {
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                                Text("Está sonando", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(ahora.sonando ?: "", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    AnimatedVisibility(visible = ahora.estado == EstadoRadio.SIN_CONEXION) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                            Text(ahora.motivo ?: "Revisa tu conexión.", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            TextButton({ escuchar(estacion) }) { Text("Reintentar", fontWeight = FontWeight.Bold) }
                        }
                    }
                    // Adorno, no avance: ondea en vivo y se queda recta detenida
                    OndaEnVivo(ahora.estado == EstadoRadio.EN_VIVO, Modifier.fillMaxWidth().padding(top = 14.dp).height(30.dp))
                    ahora.formato?.let {
                        Text(it, Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().padding(top = 14.dp).height(92.dp)) {
                        BotonControl(R.drawable.ic_previous, "Estación anterior", primario = false, onClick = { cambiar(-1) }, modifier = Modifier.weight(1f))
                        BotonControl(
                            if (ahora.estado.activa) R.drawable.ic_stop else R.drawable.ic_play, if (ahora.estado.activa) "Detener" else "Escuchar",
                            primario = true, pildora = ahora.estado.activa, modifier = Modifier.weight(1.55f),
                            onClick = { if (ahora.estado.activa) fuente.pausar() else escuchar(estacion) }
                        )
                        BotonControl(R.drawable.ic_next, "Estación siguiente", primario = false, onClick = { cambiar(1) }, modifier = Modifier.weight(1f))
                    }
                    Box(Modifier.padding(vertical = 18.dp)) { ControlVolumen() }
                    Row(Modifier.fillMaxWidth()) {
                        BotonCuadro(R.drawable.ic_timer, "Temporizador de apagado", activo = Temporizador.finEnMs != null) { temporizadorAbierto = true }
                        Spacer(Modifier.weight(1f))
                        BotonCuadro(R.drawable.ic_speaker, "Salida de audio", activo = false) { salidaAbierta = true }
                    }
                }
            }
        }
        if (salidaAbierta) HojaSalidaAudio(onCerrar = { salidaAbierta = false })
        if (temporizadorAbierto) HojaTemporizador(null, pausarMusica) { temporizadorAbierto = false }
        if (opcionesAbiertas) OpcionesDeEstacion(estacion, onBorrada = onCerrar) { opcionesAbiertas = false }
    }
}

// Los colores de la estación, para su pantalla y para el mini
@Composable
internal fun esquemaDeEstacion(estacion: Estacion): ColorScheme {
    val oscuro = MaterialTheme.colorScheme.onSurface.luminance() > 0.5f
    return remember(estacion, oscuro, PreferenciasVisuales.color, PreferenciasVisuales.intensidad, PreferenciasVisuales.amoled, TemasUsuario.elegido) {
        esquemaDesdeSemilla(estacion.color, if (oscuro) darkColorScheme() else lightColorScheme(), oscuro)
    }
}

@Composable
private fun OndaEnVivo(viva: Boolean, modifier: Modifier) {
    val reloj = LocalRelojAnimacion.current
    val amplitud by animateFloatAsState(if (viva) 1f else 0f, tween(300), label = "ondaRadio")
    val color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (viva) 1f else 0.35f)
    Canvas(modifier) {
        val largo = 44.dp.toPx()
        val alto = 6.dp.toPx() * amplitud
        val fase = reloj.value * 2f * PI.toFloat()
        val trazo = Path()
        var x = 0f
        while (x <= size.width) {
            val y = size.height / 2f + alto * sin(x / largo * 2f * PI.toFloat() - fase)
            if (x == 0f) trazo.moveTo(x, y) else trazo.lineTo(x, y)
            x += 4f
        }
        drawPath(trazo, color, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
    }
}

// «● En vivo» resalta; los demás estados, discretos
@Composable
private fun InsigniaEstado(estado: EstadoRadio) {
    val viva = estado == EstadoRadio.EN_VIVO
    Text(
        estado.texto, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
        color = if (viva) Color(0xFF410002) else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .background(if (viva) Color(0xFFFFB4AB) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }
    )
}
