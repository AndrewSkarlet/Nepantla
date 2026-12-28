package com.project.nepantla

import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.produceState
import androidx.compose.material3.Switch
import androidx.compose.material3.Slider
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

// ---------- Ajustes › Audio y salida (Interfaz 1.2.0 #17) ----------
//
// Simple: tres estilos y lo básico. A tu gusto: el remuestreador y su nivel. Avanzado (se activa en el inicio de Ajustes):
// todo. Los textos salen de la cadena REAL que reporta el motor. Todo cambio se oye ya (reaplicarConfiguracion, agrupado).

// Lo detectado de la salida (del caché del detector; se vuelve a leer al cambiar de dispositivo)
private class SalidaDetectada(val mezcladorHz: Int?, val formato: FormatoHardware, val nombre: String?)

@Composable
private fun rememberSalidaDetectada(perfil: PerfilAudio?): SalidaDetectada {
    var salida by remember { mutableStateOf(SalidaDetectada(null, formatoDelHardware(null, null, perfil), null)) }
    LaunchedEffect(Unit) {
        while (true) {
            PropiedadesAudio.enCache<DetectorSalida.Deteccion>("deteccion")?.let { d ->
                salida = SalidaDetectada(
                    d.mezcladorHz, DetectorSalida.formatoDe(d),
                    d.takeIf { it.tipoDispositivo != null }?.let { nombreDeSalida(it.tipoDispositivo, DetectorSalida.nombreMostrado(it)) }
                )
            }
            delay(1_000)
        }
    }
    return salida
}

@Composable
fun AjustesAudioPestana() {
    val contexto = LocalContext.current
    val avanzado = AjustesAudio.modoAudio == ModoAudio.AVANZADO
    val perfil = remember { PerfilesAudio.delDispositivo(contexto) }
    val salida = rememberSalidaDetectada(perfil)
    // Al entrar: en Simple, salvo que lo puesto no sea ninguno de los estilos
    var aTuGusto by rememberSaveable { mutableStateOf(EstiloSonido.de(AjustesAudio.remuestreo) == null) }
    var reiniciando by remember { mutableStateOf(false) }
    val simple = !avanzado && !aTuGusto

    if (!avanzado) GrupoConectado(
        listOf("Simple", "A tu gusto"), if (aTuGusto) 1 else 0, { aTuGusto = it == 1 }, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
    )
    Ajolote(simple, avanzado, salida)
    if (!MotorNepantla.disponible) {
        TarjetaFuncion("Motor no disponible") { Text("Nepantla Core no se pudo cargar en este teléfono, así que no puede reproducir música.") }
        return
    }
    SalidasDirectas()
    if (simple) {
        Text(
            "Estás usando el motor nativo de Nepantla para escuchar tu música :)",
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSecondaryContainer, textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth()
                .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(28.dp)).padding(horizontal = 18.dp, vertical = 10.dp)
        )
        Estilos()
    } else {
        FormatoYFrecuencia(salida)
        Remuestreador(avanzado)
        if (avanzado) BitsYFrecuencia(perfil, salida.formato)
        SalidaDelMotor()
    }
    if (!avanzado) { CambioDeCancion(conDetalles = !simple); VolumenParejo(simple) }
    FundidoAlPausar()
    BalanceYMono()
    Crossfeed(salida.nombre)
    if (!simple) CadenaReal(salida)
    AjustesSalidas()
    if (!simple) BotonReiniciar(if (avanzado) "Restaurar todo a automático" else "Restablecer a automático") { AjustesAudio.reiniciarSalida() }
    if (!avanzado) BotonReiniciar("Reiniciar valores a predeterminados") { reiniciando = true }
    if (reiniciando) DialogoPregunta(
        "¿Reiniciar los valores de audio?",
        "Vuelven a los de fábrica el estilo, la salida, el cambio de canción, el volumen parejo, el fundido al pausar, el balance, el mono y lo que muestra el reproductor. El ecualizador y sus efectos no cambian.",
        "Reiniciar", "Cancelar", peligro = true, onRechazar = { reiniciando = false }
    ) { reiniciando = false; AjustesAudio.reiniciarAudio(); aTuGusto = false }
}

@Composable
private fun Ajolote(simple: Boolean, avanzado: Boolean, salida: SalidaDetectada) {
    val contexto = LocalContext.current
    val estado = LocalEstadoReproductor.current
    val info by produceState<InfoAudio?>(null, estado?.idActual) { value = estado?.idActual?.let { infoDeAudio(contexto, it) } }
    val nombre = salida.nombre ?: RutaSalidaActual.dispositivo
    val pedida = AjustesAudio.frecuenciaSalida
    val doble = avanzado && UsbDac.exclusivo == null && conversionDoble(pedida, RutaSalidaActual.cadena?.frecuenciaEntregada, salida.mezcladorHz)
    when {
        estado?.reproduciendo != true -> TarjetaAjolote(AJOLOTE_DORMIDO, "Zzz… pon una canción", "Así veo qué está sonando.", enFila = !simple, anchoDibujo = if (simple) 182.dp else 84.dp)
        doble -> TarjetaAjolote(
            AJOLOTE_SORPRENDIDO, "¡Ojo! Se va a convertir dos veces", "Pediste ${textoKhz(pedida)} y la salida usa ${textoKhz(salida.mezcladorHz ?: 0)}.",
            enFila = true, anchoDibujo = 84.dp
        )
        avanzado -> TarjetaAjolote(AJOLOTE_DE_VACACIONES, "¡Tienes el control completo! ¡Buena suerte!", listOfNotNull(nombre, "por ${if (UsbDac.exclusivo != null) "USB directo" else AjustesAudio.backendSalida.titulo}").joinToString(" · "), anchoDibujo = 228.dp)
        simple -> TarjetaAjolote(
            AJOLOTE_FELIZ, "Estoy optimizando el audio para aprovechar al máximo la salida",
            listOfNotNull(textoCalidadSimple(info), nombre).joinToString(" · ").ifEmpty { null }, anchoDibujo = 182.dp
        )
        else -> TarjetaAjolote(
            AJOLOTE, "Te ayudo con la salida, ¡tú puedes!", "Elige quién convierte la frecuencia y por dónde sale el audio.", enFila = true, anchoDibujo = 84.dp
        )
    }
}

@Composable
private fun Estilos() {
    val c = MaterialTheme.colorScheme
    val puesto = EstiloSonido.de(AjustesAudio.remuestreo)
    TituloSeccion("¿Cómo quieres que suene tu música?")
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        EstiloSonido.entries.forEachIndexed { i, e ->
            val elegido = e == puesto
            val forma = if (elegido) RoundedCornerShape(34.dp) else formaEnGrupo(i, EstiloSonido.entries.size, interior = 8.dp)
            val color = if (elegido) c.onPrimary else c.onSurface
            Column(
                verticalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier.fillMaxWidth().presionable(onClick = { AjustesAudio.elegirEstilo(e) }, escalaPresion = 0.97f, forma = forma)
                    .background(if (elegido) c.primary else colorTarjeta(), forma).semantics { selected = elegido; role = Role.RadioButton }
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                Text(e.titulo, color = color, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(e.ayuda, color = color, style = MaterialTheme.typography.bodyMedium)
                if (e == EstiloSonido.EXACTO) Text("Recomendado", color = color.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    Text(
        (if (puesto == null) "Ahora usas lo que elegiste en «A tu gusto». " else "") + "Si la canción ya viene a la frecuencia de la salida, los tres suenan igual.",
        style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, modifier = Modifier.padding(horizontal = 32.dp, vertical = 6.dp)
    )
}

// Lo que entrega Core, en grande, y lo que se detecta de la salida
@Composable
private fun FormatoYFrecuencia(salida: SalidaDetectada) {
    val cadena = RutaSalidaActual.cadena
    Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Cifra("Formato", textoFormatoCorto(cadena?.formatoEntregado), textoFormatoHardware(salida.formato.formato), RoundedCornerShape(28.dp, 12.dp, 12.dp, 28.dp), Modifier.weight(1f))
        Cifra(
            "Frecuencia", cadena?.frecuenciaEntregada?.takeIf { it > 0 }?.let(::textoKhz), salida.mezcladorHz?.takeIf { it > 0 }?.let(::textoKhz),
            RoundedCornerShape(12.dp, 28.dp, 28.dp, 12.dp), Modifier.weight(1f)
        )
    }
}

@Composable
private fun Cifra(titulo: String, valor: String?, detectado: String?, forma: RoundedCornerShape, modifier: Modifier) {
    Column(modifier.background(colorTarjeta(), forma).padding(horizontal = 16.dp, vertical = 14.dp)) {
        Text(titulo, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(valor ?: "—", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(if (detectado != null) "detectado: $detectado" else "sin detectar", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
    }
}

@Composable
private fun Remuestreador(avanzado: Boolean) {
    // En Automático se ve lo que usa; al cambiar algo se pasa a Manual (AjustesAudio.elegirRemuestreo)
    val r = if (AjustesAudio.modoAudio == ModoAudio.AUTOMATICO) AjustesAudio.remuestreo else AjustesAudio.remuestreoElegido
    val esSoxr = r.tipo == MotorNepantla.TipoRemuestreo.SOXR
    val esSinc = r.tipo == MotorNepantla.TipoRemuestreo.RUBATO_SINC
    val tipos = if (avanzado) REMUESTREADORES_AVANZADO else REMUESTREADORES_REPRODUCTOR
    TarjetaFuncion(
        "Remuestreador",
        if (r.tipo == MotorNepantla.TipoRemuestreo.NINGUNO) "Core no convierte: la salida sigue la frecuencia de cada canción y Android reconvierte si hace falta" else r.tipo.descripcion
    ) {
        GrupoOpciones(tipos.map { Opcion(if (it == MotorNepantla.TipoRemuestreo.NINGUNO) "Desactivado" else it.nombre) }, tipos.indexOf(r.tipo)) {
            AjustesAudio.elegirRemuestreo(r.copy(tipo = tipos[it]))
        }
    }
    if (avanzado && esSoxr) {
        // Las cinco calidades de SoXR, de menos a más
        val todas = MotorNepantla.CalidadSoxr.entries
        TarjetaFuncion(
            "Calidad",
            when (r.calidad) {
                MotorNepantla.CalidadSoxr.MUY_ALTA -> "Muy alta: 28 bits. La más exacta"
                MotorNepantla.CalidadSoxr.ALTA -> "Alta: 20 bits, con menos batería"
                MotorNepantla.CalidadSoxr.MEDIA -> "Media: 16 bits"
                MotorNepantla.CalidadSoxr.BAJA -> "Baja: 16 bits, con un filtro más corto"
                MotorNepantla.CalidadSoxr.RAPIDA -> "Rápida: la que menos trabaja y la de menos calidad"
            }
        ) { GrupoOpciones(todas.map { Opcion(it.nombre) }, todas.indexOf(r.calidad)) { AjustesAudio.elegirRemuestreo(r.copy(calidad = todas[it])) } }
    } else if (esSoxr || esSinc) {
        val calidades = listOf(MotorNepantla.CalidadSoxr.ALTA, MotorNepantla.CalidadSoxr.MUY_ALTA)
        TarjetaFuncion(
            "Calidad",
            when {
                esSinc -> "Alto: interpolación cuadrática. Muy alto: cúbica (${r.longitudSinc} puntos)"
                r.calidad == MotorNepantla.CalidadSoxr.ALTA -> "Alto: SoXR a 20 bits, con menos batería"
                else -> "Muy alto: SoXR a 28 bits, lo más exacto. Usa más batería"
            }
        ) {
            GrupoConectado(listOf("Alto", "Muy alto"), calidades.indexOf(r.calidad), { AjustesAudio.elegirRemuestreo(r.copy(calidad = calidades[it])) }, fondoSinElegir = colorSobreTarjeta())
        }
    } else if (r.tipo == MotorNepantla.TipoRemuestreo.RUBATO_FFT) TarjetaFuncion("Calidad") {
        Text("Rubato FFT tiene un solo nivel.", style = MaterialTheme.typography.bodyMedium)
    }
    if (avanzado && esSoxr) {
        val fases = MotorNepantla.FaseSoxr.entries
        TarjetaFuncion(
            "Fase",
            when (r.fase) {
                MotorNepantla.FaseSoxr.LINEAL -> "Sin distorsión de fase; un pequeño eco antes de los golpes (pre-ringing)"
                MotorNepantla.FaseSoxr.INTERMEDIA -> "Punto medio entre lineal y mínima"
                MotorNepantla.FaseSoxr.MINIMA -> "Sin eco previo a los golpes; desplaza la fase en agudos"
            }
        ) { GrupoConectado(fases.map { it.nombre }, fases.indexOf(r.fase), { AjustesAudio.elegirRemuestreo(r.copy(fase = fases[it])) }, fondoSinElegir = colorSobreTarjeta()) }
        GrupoDeFilas {
            fila("empinado") {
                FilaInterruptor("Filtro empinado", "Conserva más agudos cerca del límite; un poco más de CPU", r.empinado, icono = R.drawable.ic_waveform) {
                    AjustesAudio.elegirRemuestreo(r.copy(empinado = it))
                }
            }
        }
    }
    if (avanzado && esSinc) TarjetaFuncion(
        "Longitud del filtro",
        when {
            r.longitudSinc >= 512 -> "512 puntos: el filtro más empinado; casi el doble de CPU que 256"
            r.longitudSinc >= 256 -> "256 puntos (predeterminado): plano hasta 20 kHz"
            else -> "${r.longitudSinc} puntos: menos CPU, pero recorta agudos cerca de 20 kHz y deja pasar más alias"
        }
    ) {
        GrupoConectado(
            LONGITUDES_SINC_AVANZADO.map { "$it" }, LONGITUDES_SINC_AVANZADO.indexOf(r.longitudSinc),
            { AjustesAudio.elegirRemuestreo(r.copy(longitudSinc = LONGITUDES_SINC_AVANZADO[it])) }, fondoSinElegir = colorSobreTarjeta()
        )
    }
}

@Composable
private fun BitsYFrecuencia(perfil: PerfilAudio?, formato: FormatoHardware) {
    val bits = AjustesAudio.bitsSalida
    val hz = AjustesAudio.frecuenciaSalida
    val desactivado = AjustesAudio.remuestreoElegido.tipo == MotorNepantla.TipoRemuestreo.NINGUNO
    TarjetaFuncion("Bits del motor", detalleBits(bits, perfil, formato)) {
        GrupoOpciones(BitsSalida.entries.map { Opcion(it.titulo, it.disponible) }, bits.ordinal) { AjustesAudio.cambiarBitsSalida(BitsSalida.entries[it]) }
    }
    val opciones = listOf(FRECUENCIA_AUTOMATICA to "Automática", FRECUENCIA_PISTA to "Seguir pista") + FRECUENCIAS_AVANZADO.map { it to textoKhz(it) }
    TarjetaFuncion(
        "Frecuencia de muestreo",
        when {
            desactivado -> "Seguir pista: con el remuestreador desactivado, Core no puede convertir"
            hz == FRECUENCIA_AUTOMATICA -> "Automática: la del mezclador de Android (detectada)"
            hz == FRECUENCIA_PISTA -> "Seguir pista: sin remuestreo de Core; Android reconvierte si su mezclador va a otra. Si cambia entre canciones, la salida se reabre (sin gapless)"
            else -> "Core convierte a ${textoKhz(hz)}. Si el mezclador va a otra, Android vuelve a convertir; si Android no abre ${textoKhz(hz)}, se usa la del mezclador"
        }
    ) {
        GrupoOpciones(opciones.map { Opcion(it.second) }, opciones.indexOfFirst { it.first == if (desactivado) FRECUENCIA_PISTA else hz }, habilitado = !desactivado) {
            AjustesAudio.cambiarFrecuenciaSalida(opciones[it].first)
        }
    }
}

@Composable
private fun SalidaDelMotor() = TarjetaFuncion("Salida", AjustesAudio.backendSalida.detalle) {
    GrupoOpciones(BackendSalida.entries.map { Opcion(it.titulo, it.disponible) }, AjustesAudio.backendSalida.ordinal) {
        BackendSalida.entries.getOrNull(it)?.let(AjustesAudio::cambiarBackendSalida)
    }
}

@Composable
private fun CambioDeCancion(conDetalles: Boolean) {
    val segundos = AjustesAudio.crossfadeS
    TarjetaFuncion(
        "Cambio de canción",
        when {
            segundos == 0 -> "Pasa a la siguiente sin silencios."
            AjustesAudio.bitPerfect -> "No se mezclan mientras esté encendido bit perfect."
            else -> "El final de una canción se mezcla con el inicio de la otra."
        } + avisoDeLista(AjustesAudio.sonidoDeLista.crossfadeS != null)
    ) {
        GrupoConectado(listOf("Sin pausas", "Mezclar"), if (segundos == 0) 0 else 1, {
            if (it == 0) AjustesAudio.cambiarCrossfade(segundos = 0) else if (segundos == 0) AjustesAudio.cambiarCrossfade(segundos = MEZCLA_PREDETERMINADA_S)
        }, fondoSinElegir = colorSobreTarjeta())
        if (conDetalles && segundos > 0) {
            HorizontalDivider()
            DuracionDeMezcla("Duración de la mezcla", minimo = 1)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.alternable(AjustesAudio.crossfadeRespetaAlbumes) { AjustesAudio.cambiarCrossfade(respetaAlbumes = it) }) {
                Text("No mezclar dentro de un álbum", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Interruptor(AjustesAudio.crossfadeRespetaAlbumes, null)
            }
        }
    }
}

// También en Motor y mezcla. Se aplica al soltarlo: cada paso volvía a preparar la canción siguiente
@Composable
internal fun DuracionDeMezcla(
    titulo: String, detalle: String? = null, minimo: Int = 0, elegidos: Int = AjustesAudio.crossfadeS, onCambio: (Int) -> Unit = { AjustesAudio.cambiarCrossfade(segundos = it) }
) {
    var arrastre by remember { mutableStateOf<Float?>(null) }
    val valor = arrastre ?: elegidos.toFloat()
    val segundos = Math.round(valor)
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(titulo, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            ValorEnPastilla(if (segundos == 0) "Apagado" else "$segundos s")
        }
        detalle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Slider(
            value = valor, onValueChange = { arrastre = it },
            onValueChangeFinished = {
                val s = arrastre?.let { Math.round(it) }
                arrastre = null
                if (s != null && s != elegidos) onCambio(s)
            },
            valueRange = minimo.toFloat()..CROSSFADE_MAXIMO_S.toFloat(), steps = CROSSFADE_MAXIMO_S - minimo - 1
        )
    }
}

// Estos ajustes son los generales: si la lista que suena usa los suyos, moverlos no se oye
private fun avisoDeLista(tieneSuyo: Boolean): String =
    AjustesAudio.listaQueSuena?.takeIf { tieneSuyo && !AjustesAudio.bitPerfect }?.let { " Ahora suena la lista «${tituloDeLista(it)}», que usa el suyo." }.orEmpty()

private const val SIN_VOLUMEN_PAREJO = "No se usa mientras esté encendido bit perfect."

@Composable
private fun VolumenParejo(simple: Boolean) {
    val modo = AjustesAudio.modoRg
    if (simple) TarjetaFuncion("Volumen parejo", if (AjustesAudio.bitPerfect) SIN_VOLUMEN_PAREJO else "Para que unas canciones no suenen mucho más fuerte que otras." + avisoDeLista(AjustesAudio.sonidoDeLista.modoRg != null)) {
        // Encendido conserva «por álbum» o «por canción» si ya estaba así
        GrupoConectado(listOf("Encendido", "Apagado"), if (modo == ModoRg.APAGADO) 1 else 0, {
            if (it == 1) AjustesAudio.cambiarModoRg(ModoRg.APAGADO) else if (modo == ModoRg.APAGADO) AjustesAudio.cambiarModoRg(ModoRg.AUTOMATICO)
        }, fondoSinElegir = colorSobreTarjeta())
    } else TarjetaFuncion("Volumen parejo", "${if (AjustesAudio.bitPerfect) "$SIN_VOLUMEN_PAREJO " else ""}${ayudaModoRg(modo)}. ReplayGain no modifica tus archivos.${avisoDeLista(AjustesAudio.sonidoDeLista.modoRg != null)}") { OpcionesReplayGain() }
}

// También en Motor y mezcla (Avanzado)
@Composable
internal fun OpcionesReplayGain() {
    val modos = ModoRg.entries - ModoRg.APAGADO
    GrupoConDesactivado(modos.map { Opcion(it.nombre) }, modos.indexOf(AjustesAudio.modoRg)) {
        AjustesAudio.cambiarModoRg(modos.getOrElse(it) { ModoRg.APAGADO })
    }
}

internal fun ayudaModoRg(modo: ModoRg): String = when (modo) {
    ModoRg.AUTOMATICO -> "Por álbum cuando oyes un disco en su orden, y por canción cuando vas mezclando"
    ModoRg.ALBUM -> "La ganancia del álbum (si falta, la de la canción): respeta las diferencias entre canciones"
    ModoRg.PISTA -> "La ganancia de cada canción: todas suenan parejo"
    ModoRg.APAGADO -> "Cada canción suena con el volumen con que se grabó"
}

// Para audífonos: se elige aquí, y solo se aplica si la salida lo es
@Composable
private fun Crossfeed(salida: String?) {
    val nivel = AjustesAudio.crossfeed
    // `salida` cambia al conectar otra; `version`, al marcarla
    val (clave, nombre) = remember(salida, Audifonos.version) { Audifonos.salidaActual() } ?: (null to null)
    val marca = Audifonos.marca(clave)
    TarjetaFuncion(
        "Crossfeed para audífonos",
        listOfNotNull(nivel.ayuda, textoCrossfeed(nivel, nombre, clave, marca, AjustesAudio.bitPerfect)).joinToString("\n")
    ) {
        GrupoConectado(
            NivelCrossfeed.entries.map { it.titulo }, nivel.ordinal, { AjustesAudio.cambiarCrossfeed(NivelCrossfeed.entries[it]) }, fondoSinElegir = colorSobreTarjeta()
        )
        if (clave != null) SonAudifonos(clave, nombre ?: "Esta salida")
    }
}

// También en Perfil › Mis dispositivos
@Composable
internal fun SonAudifonos(clave: String, titulo: String) {
    val si = remember(clave, Audifonos.version) { esAudifonos(clave, Audifonos.marca(clave)) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(titulo, style = MaterialTheme.typography.bodyLarge)
            Text(if (si) "Son audífonos: el crossfeed se puede aplicar" else "No son audífonos: sin crossfeed", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Interruptor(si, { Audifonos.fijar(clave, it) }, Modifier.semantics { contentDescription = "$titulo: son audífonos" })
    }
}

// La cadena entera, el panel «Nepantla Core» → «Salida de audio» y el perfil de la salida
@Composable
private fun CadenaReal(salida: SalidaDetectada) {
    val cadena = RutaSalidaActual.cadena
    val leido = salida.formato.formato.takeIf { salida.formato.origen == OrigenFormato.FLUJO || salida.formato.origen == OrigenFormato.SONDEO }
    SeccionDeFilas("Ahora") {
        fila("resumen") {
            FilaAjuste("Cadena", textoResumenCadena(AjustesAudio.modoAudio, cadena) ?: "Reproduce una canción para ver la cadena real", icono = R.drawable.ic_waveform)
        }
        fila("panel") { PanelCoreSalida(panelSalida(cadena, salida.mezcladorHz, salida.formato.bits16, RutaSalidaActual.dispositivo, leido)) }
        fila("perfil_salida") {
            FilaAjuste(
                "Perfil de la salida",
                textoPerfilSalida(salida.nombre ?: "Salida actual", salida.formato) + (quienBajaLosBits(cadena?.formatoEntregado, salida.formato)?.let { "\nBaja los bits: $it" } ?: ""),
                icono = R.drawable.ic_speaker
            )
        }
    }
}

// Dos columnas: «Nepantla Core» → «Salida de audio», y los avisos si difieren
@Composable
private fun PanelCoreSalida(p: PanelSalida) {
    val colores = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Nepantla Core", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(24.dp))
            Text("Salida de audio", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        }
        p.filas.forEach { f ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                CeldaPanel(f.etiqueta, f.core, Modifier.weight(1f))
                Text("→", color = colores.onSurfaceVariant, modifier = Modifier.width(24.dp))
                CeldaPanel(f.etiqueta, f.salida, Modifier.weight(1f))
            }
        }
        p.avisos.forEach { Text("⚠ $it", style = MaterialTheme.typography.bodyMedium, color = colores.error) }
        Text(
            "«detectado»: lo dice Android o un perfil medido; sin Shizuku o root no se puede verificar en el hardware",
            style = MaterialTheme.typography.bodySmall, color = colores.onSurfaceVariant
        )
    }
}

@Composable
private fun CeldaPanel(etiqueta: String, valor: ValorPanel?, modifier: Modifier) {
    Column(modifier) {
        Text(etiqueta, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(valor?.texto ?: "—", style = MaterialTheme.typography.bodyLarge)
        if (valor?.detectado == true) {
            Text("detectado", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
        }
    }
}
