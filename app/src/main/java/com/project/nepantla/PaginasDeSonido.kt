package com.project.nepantla

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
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

// ---------- Las páginas de Sonido ----------
//
// Lo que solo se ve en Avanzado se enciende en Ajustes › Opciones avanzadas. Los textos salen de la cadena REAL que reporta el motor. Todo cambio se oye ya (reaplicarConfiguracion, agrupado).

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

private val avanzado: Boolean get() = AjustesAudio.modoAudio == ModoAudio.AVANZADO

@Composable
internal fun PaginaEstilo() {
    val puesto = EstiloSonido.de(AjustesAudio.remuestreo)
    GrupoDeFilas {
        EstiloSonido.entries.forEach { e ->
            fila(e) {
                FilaElegible(e.titulo, e.ayuda + if (e == EstiloSonido.EXACTO) " Recomendado." else "", e == puesto, iconoDeEstilo(e)) { AjustesAudio.elegirEstilo(e) }
            }
        }
    }
    NotaDeSeccion((if (puesto == null) "Ahora usas lo que elegiste en Detalles técnicos. " else "") + "Si la canción ya viene a la frecuencia de la salida, los tres suenan igual.")
    NotaDeSeccion("Estás usando el motor nativo de Nepantla para escuchar tu música :)")
}

private fun iconoDeEstilo(e: EstiloSonido) = when (e) {
    EstiloSonido.EXACTO -> R.drawable.ic_waveform
    EstiloSonido.CALIDO -> R.drawable.ic_nota
    EstiloSonido.FLEXIBLE -> R.drawable.ic_speed
}

@Composable
internal fun PaginaVolumenParejo() {
    VolumenParejo()
    AjusteFinoDeVolumen(avanzado)
}

@Composable
internal fun PaginaCambioDeCancion() {
    CambioDeCancion()
    if (avanzado && AjustesAudio.crossfadeS > 0) CurvaDeMezcla()
    FundidoAlPausar()
}

@Composable
internal fun PaginaAudifonos(onMisAudifonos: () -> Unit) {
    val salida = rememberSalidaDetectada(rememberPerfilDeAudio())
    BalanceYMono()
    Crossfeed(salida.nombre)
    GrupoDeFilas { fila("mis_audifonos") { FilaQueAbre("Mis audífonos", "Un ajuste del ecualizador hecho para tu modelo", R.drawable.ic_headphones, onMisAudifonos) } }
}

@Composable
private fun rememberPerfilDeAudio(): PerfilAudio? {
    val contexto = LocalContext.current
    return remember { PerfilesAudio.delDispositivo(contexto) }
}

@Composable
internal fun PaginaTecnica() {
    val perfil = rememberPerfilDeAudio()
    val salida = rememberSalidaDetectada(perfil)
    var reiniciando by remember { mutableStateOf(false) }
    Ajolote(salida)
    FormatoYFrecuencia(salida)
    // Cada fila dice lo que está puesto; al tocarla se abren sus opciones
    var abierta by rememberSaveable { mutableStateOf<String?>(null) }
    val r = if (AjustesAudio.modoAudio == ModoAudio.AUTOMATICO) AjustesAudio.remuestreo else AjustesAudio.remuestreoElegido
    GrupoDeFilas {
        fila("bits") { FilaAjuste("Bits del motor", onClick = { abierta = "bits" }) { ValorYFlecha(AjustesAudio.bitsSalida.titulo) } }
        fila("frecuencia") { FilaAjuste("Frecuencia de muestreo", onClick = { abierta = "frecuencia" }) { ValorYFlecha(textoDeFrecuencia(if (sinRemuestrear()) FRECUENCIA_PISTA else AjustesAudio.frecuenciaSalida)) } }
        fila("remuestreador") { FilaAjuste("Remuestreador", onClick = { abierta = "remuestreador" }) { ValorYFlecha(resumenDeRemuestreo(r)) } }
        fila("salida") { FilaAjuste("Salida de Android", onClick = { abierta = "salida" }) { ValorYFlecha(AjustesAudio.backendSalida.titulo) } }
    }
    when (abierta) {
        "bits" -> HojaConTitulo("Bits del motor", onCerrar = { abierta = null }, completa = true) { BitsDelMotor(perfil, salida.formato); Listo { abierta = null } }
        "frecuencia" -> HojaConTitulo("Frecuencia de muestreo", onCerrar = { abierta = null }, completa = true) { FrecuenciaDelMotor(); Listo { abierta = null } }
        "remuestreador" -> HojaConTitulo("Remuestreador", "Ajusta la frecuencia a la de tu salida", onCerrar = { abierta = null }, completa = true) { Remuestreador(avanzado); Listo { abierta = null } }
        "xmixed" -> HojaConTitulo("Salida de BitperfectXMixed", onCerrar = { abierta = null }) { FrecuenciaDeXMixed(); Listo { abierta = null } }
        "salida" -> HojaConTitulo("Salida de Android", onCerrar = { abierta = null }) { SalidaDelMotor(); Listo { abierta = null } }
    }
    if (avanzado) { FilasDelMotor(); MargenAntesDeSaturar() }
    SeccionDeFilas("Directo al DAC USB") {
        fila("tope-volumen") {
            val conDac = UsbDac.exclusivo != null
            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                if (sinVolumenDeSobra(conDac, AjustesAudio.bitPerfect, UsbDac.maximoDb)) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Volumen máximo", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    ValorEnPastilla("100")
                } else ControlDeSonido("Volumen máximo", "${AjustesAudio.topeVolumen}", AjustesAudio.topeVolumen.toFloat(), TOPE_DE_FABRICA.toFloat()..TOPE_MAXIMO.toFloat(), pasos = (TOPE_MAXIMO - TOPE_DE_FABRICA) / PUNTOS_POR_PASO - 1) {
                    AjustesAudio.cambiarTopeVolumen(Math.round(it))
                }
                Text(ayudaDelTope(conDac, AjustesAudio.bitPerfect, UsbDac.maximoDb), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        fila("seguir-si-no-cabe") {
            FilaInterruptor(
                "Seguir si el DAC no acepta una canción", "En BitPerfect, si no tiene su frecuencia o sus bits, solo esa canción pasa a BitperfectXMixed y la app te avisa. Apagado, la música se detiene ahí",
                AjustesAudio.seguirSiNoCabe, icono = R.drawable.ic_usb
            ) { AjustesAudio.cambiarSeguirSiNoCabe(it) }
        }
        fila("soltar-al-pausar") {
            FilaInterruptor(
                "Soltar el DAC al pausar", "En pausa, otras apps suenan por él. Si acaban de sonar, al volver Nepantla espera unos segundos a que Android termine. Apagado, el DAC se queda con Nepantla, la música vuelve enseguida y los sonidos del teléfono no la cortan",
                AjustesAudio.soltarAlPausar, icono = R.drawable.ic_usb
            ) { AjustesAudio.cambiarSoltarAlPausar(it) }
        }
        fila("frecuencia-xmixed") {
            FilaAjuste("Salida de BitperfectXMixed", onClick = { abierta = "xmixed" }) { ValorYFlecha(AjustesAudio.frecuenciaXMixed?.let(::textoKhz) ?: "La de cada canción") }
        }
    }
    SeccionDeFilas("Al abrir Nepantla") {
        fila("recordar-directo") {
            FilaInterruptor(
                "Recordar el modo", "Al abrir con el DAC conectado, vuelve a BitPerfect o a BitperfectXMixed, el que hayas dejado. Empieza con el volumen bajo",
                AjustesAudio.recordarDirecto, icono = R.drawable.ic_usb
            ) { AjustesAudio.cambiarRecordarDirecto(it) }
        }
        // Para los teléfonos con un DAC interno dedicado. Se ve, y todavía no hace nada
        fila("nativo") { FilaAjuste("Nativo", "Próximamente. Para teléfonos con un DAC interno dedicado", icono = R.drawable.ic_waveform, habilitada = false) }
    }
    CadenaReal(salida)
    BotonTonal("Volver a lo recomendado", Modifier.padding(horizontal = 16.dp, vertical = MARGEN_DE_BLOQUE)) { AjustesAudio.reiniciarSalida() }
    BotonReiniciar("Reiniciar todo lo de Sonido") { reiniciando = true }
    if (reiniciando) DialogoPregunta(
        "¿Reiniciar los valores de sonido?",
        "Vuelven a los de fábrica el estilo, la salida, el cambio de canción, el volumen parejo, el fundido al pausar, el balance, el mono y lo que muestra el reproductor. El ecualizador y sus efectos no cambian.",
        "Reiniciar", "Cancelar", peligro = true, onRechazar = { reiniciando = false }
    ) { reiniciando = false; AjustesAudio.reiniciarAudio() }
}

@Composable
private fun Ajolote(salida: SalidaDetectada) {
    val nombre = salida.nombre ?: RutaSalidaActual.dispositivo
    val pedida = AjustesAudio.frecuenciaSalida
    val doble = UsbDac.exclusivo == null && conversionDoble(pedida, RutaSalidaActual.cadena?.frecuenciaEntregada, salida.mezcladorHz)
    when {
        LocalEstadoReproductor.current?.reproduciendo != true -> TarjetaAjolote(AJOLOTE_DORMIDO, "Zzz… pon una canción", "Así veo qué está sonando.", enFila = true, anchoDibujo = 84.dp)
        doble -> TarjetaAjolote(
            AJOLOTE_SORPRENDIDO, "¡Ojo! Se va a convertir dos veces", "Pediste ${textoKhz(pedida)} y la salida usa ${textoKhz(salida.mezcladorHz ?: 0)}.",
            enFila = true, anchoDibujo = 84.dp
        )
        avanzado -> TarjetaAjolote(AJOLOTE_DE_VACACIONES, "¡Tienes el control completo! ¡Buena suerte!", listOfNotNull(nombre, "por ${if (UsbDac.exclusivo != null) "USB directo" else AjustesAudio.backendSalida.titulo}").joinToString(" · "), anchoDibujo = 228.dp)
        else -> TarjetaAjolote(
            AJOLOTE, "Te ayudo con la salida, ¡tú puedes!", "Elige quién convierte la frecuencia y por dónde sale el audio.", enFila = true, anchoDibujo = 84.dp
        )
    }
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
    ParteDeHoja(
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
        ParteDeHoja(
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
        ParteDeHoja(
            "Calidad",
            when {
                esSinc -> "Alto: interpolación cuadrática. Muy alto: cúbica (${r.longitudSinc} puntos)"
                r.calidad == MotorNepantla.CalidadSoxr.ALTA -> "Alto: SoXR a 20 bits, con menos batería"
                else -> "Muy alto: SoXR a 28 bits, lo más exacto. Usa más batería"
            }
        ) {
            GrupoConectado(listOf("Alto", "Muy alto"), calidades.indexOf(r.calidad), { AjustesAudio.elegirRemuestreo(r.copy(calidad = calidades[it])) }, fondoSinElegir = colorTarjeta())
        }
    } else if (r.tipo == MotorNepantla.TipoRemuestreo.RUBATO_FFT) ParteDeHoja("Calidad") {
        Text("Rubato FFT tiene un solo nivel.", style = MaterialTheme.typography.bodyMedium)
    }
    if (avanzado && esSoxr) {
        val fases = MotorNepantla.FaseSoxr.entries
        ParteDeHoja(
            "Fase",
            when (r.fase) {
                MotorNepantla.FaseSoxr.LINEAL -> "Sin distorsión de fase; un pequeño eco antes de los golpes (pre-ringing)"
                MotorNepantla.FaseSoxr.INTERMEDIA -> "Punto medio entre lineal y mínima"
                MotorNepantla.FaseSoxr.MINIMA -> "Sin eco previo a los golpes; desplaza la fase en agudos"
            }
        ) { GrupoConectado(fases.map { it.nombre }, fases.indexOf(r.fase), { AjustesAudio.elegirRemuestreo(r.copy(fase = fases[it])) }, fondoSinElegir = colorTarjeta()) }
        GrupoDeFilas(lados = 0.dp) {
            fila("empinado") {
                FilaInterruptor("Filtro empinado", "Conserva más agudos cerca del límite; un poco más de CPU", r.empinado, icono = R.drawable.ic_waveform) {
                    AjustesAudio.elegirRemuestreo(r.copy(empinado = it))
                }
            }
        }
    }
    if (avanzado && esSinc) ParteDeHoja(
        "Longitud del filtro",
        when {
            r.longitudSinc >= 512 -> "512 puntos: el filtro más empinado; casi el doble de CPU que 256"
            r.longitudSinc >= 256 -> "256 puntos (predeterminado): plano hasta 20 kHz"
            else -> "${r.longitudSinc} puntos: menos CPU, pero recorta agudos cerca de 20 kHz y deja pasar más alias"
        }
    ) {
        GrupoConectado(
            LONGITUDES_SINC_AVANZADO.map { "$it" }, LONGITUDES_SINC_AVANZADO.indexOf(r.longitudSinc),
            { AjustesAudio.elegirRemuestreo(r.copy(longitudSinc = LONGITUDES_SINC_AVANZADO[it])) }, fondoSinElegir = colorTarjeta()
        )
    }
}

private fun sinRemuestrear() = AjustesAudio.remuestreoElegido.tipo == MotorNepantla.TipoRemuestreo.NINGUNO

internal fun textoDeFrecuencia(hz: Int): String = when (hz) {
    FRECUENCIA_AUTOMATICA -> "Automática"
    FRECUENCIA_PISTA -> "Seguir pista"
    else -> textoKhz(hz)
}

// «SoXr · Muy alta». Rubato FFT tiene un solo nivel
internal fun resumenDeRemuestreo(r: MotorNepantla.ConfigRemuestreo): String = when (r.tipo) {
    MotorNepantla.TipoRemuestreo.NINGUNO -> "Desactivado"
    MotorNepantla.TipoRemuestreo.RUBATO_FFT -> r.tipo.nombre
    else -> "${r.tipo.nombre} · ${r.calidad.nombre}"
}

// Dentro de una hoja: el título fuera, las opciones y, debajo, qué hace lo elegido
@Composable
private fun ParteDeHoja(titulo: String?, ayuda: String? = null, contenido: @Composable () -> Unit) = Column {
    titulo?.let { TituloDeHoja(it) }
    contenido()
    ayuda?.let { Text(it, Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

@Composable
private fun Listo(onCerrar: () -> Unit) = BotonGrande("Listo", Modifier.padding(top = 20.dp), onClick = onCerrar)

@Composable
private fun BitsDelMotor(perfil: PerfilAudio?, formato: FormatoHardware) {
    val bits = AjustesAudio.bitsSalida
    ParteDeHoja(null, detalleBits(bits, perfil, formato)) {
        GrupoOpciones(BitsSalida.entries.map { Opcion(it.titulo, it.disponible) }, bits.ordinal) { AjustesAudio.cambiarBitsSalida(BitsSalida.entries[it]) }
    }
}

@Composable
private fun FrecuenciaDelMotor() {
    val hz = AjustesAudio.frecuenciaSalida
    val desactivado = sinRemuestrear()
    val opciones = listOf(FRECUENCIA_AUTOMATICA, FRECUENCIA_PISTA) + FRECUENCIAS_AVANZADO
    ParteDeHoja(
        null,
        when {
            desactivado -> "Seguir pista: con el remuestreador desactivado, Core no puede convertir"
            hz == FRECUENCIA_AUTOMATICA -> "Automática: la del mezclador de Android (detectada)"
            hz == FRECUENCIA_PISTA -> "Seguir pista: sin remuestreo de Core; Android reconvierte si su mezclador va a otra. Si cambia entre canciones, la salida se reabre (sin gapless)"
            else -> "Core convierte a ${textoKhz(hz)}. Si el mezclador va a otra, Android vuelve a convertir; si Android no abre ${textoKhz(hz)}, se usa la del mezclador"
        }
    ) {
        GrupoOpciones(opciones.map { Opcion(textoDeFrecuencia(it)) }, opciones.indexOf(if (desactivado) FRECUENCIA_PISTA else hz), habilitado = !desactivado) {
            AjustesAudio.cambiarFrecuenciaSalida(opciones[it])
        }
    }
}

@Composable
private fun FrecuenciaDeXMixed() {
    val fija = AjustesAudio.frecuenciaXMixed
    val delDac = UsbDac.frecuencias()
    // Sin el DAC tomado no se sabe cuáles tiene: las de siempre. La elegida se queda aunque este DAC no la tenga
    val opciones = listOf<Int?>(null) + (delDac.ifEmpty { FRECUENCIAS_DAC_COMUNES } + listOfNotNull(fija)).distinct().sorted()
    ParteDeHoja(
        null,
        when {
            fija == null -> "Cada canción sale a la suya, si el DAC la tiene."
            delDac.isNotEmpty() && fija !in delDac -> "Tu DAC no tiene ${textoKhz(fija)}: cada canción sale a la suya."
            else -> "Nepantla convierte todas a ${textoKhz(fija)}. Así no hay cortes al cambiar de frecuencia."
        } + " Los bits son siempre los más que acepte el DAC" + (UsbDac.resumenFormato()?.let { ": el tuyo, ${it.substringBefore(",")}." } ?: ".")
    ) {
        GrupoOpciones(opciones.map { Opcion(it?.let(::textoKhz) ?: "La de cada canción") }, opciones.indexOf(fija)) { AjustesAudio.cambiarFrecuenciaXMixed(opciones[it]) }
    }
}
private val FRECUENCIAS_DAC_COMUNES = listOf(44_100, 48_000, 88_200, 96_000, 176_400, 192_000)

@Composable
private fun SalidaDelMotor() = ParteDeHoja(null, AjustesAudio.backendSalida.detalle) {
    GrupoOpciones(BackendSalida.entries.map { Opcion(it.titulo, it.disponible) }, AjustesAudio.backendSalida.ordinal) {
        BackendSalida.entries.getOrNull(it)?.let(AjustesAudio::cambiarBackendSalida)
    }
}

@Composable
private fun CambioDeCancion() {
    val segundos = AjustesAudio.crossfadeS
    TituloSeccion("De una a otra")
    GrupoConectado(listOf("Sin pausas", "Mezclar"), if (segundos == 0) 0 else 1, {
        if (it == 0) AjustesAudio.cambiarCrossfade(segundos = 0) else if (segundos == 0) AjustesAudio.cambiarCrossfade(segundos = MEZCLA_PREDETERMINADA_S)
    }, Modifier.padding(horizontal = 16.dp), fondoSinElegir = colorTarjeta())
    NotaDeSeccion(
        when {
            segundos == 0 -> "Pasa a la siguiente sin silencios."
            AjustesAudio.bitPerfect -> "No se mezclan mientras esté encendido BitPerfect."
            else -> "El final de una canción se mezcla con el inicio de la otra."
        } + avisoDeLista(AjustesAudio.sonidoDeLista.crossfadeS != null)
    )
    if (segundos > 0) GrupoDeFilas {
        fila("duracion") { Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) { DuracionDeMezcla("Duración", minimo = 1) } }
        fila("albumes") {
            FilaInterruptor("Respetar álbumes", "Los discos seguidos no se mezclan", AjustesAudio.crossfadeRespetaAlbumes) { AjustesAudio.cambiarCrossfade(respetaAlbumes = it) }
        }
    }
}

// Se aplica al soltarlo: cada paso volvía a preparar la canción siguiente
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

private const val SIN_VOLUMEN_PAREJO = "No se usa mientras esté encendido BitPerfect."

@Composable
private fun VolumenParejo() = TarjetaFuncion(
    "Para que unas canciones no suenen mucho más fuerte que otras",
    "${if (AjustesAudio.bitPerfect) "$SIN_VOLUMEN_PAREJO " else ""}${ayudaModoRg(AjustesAudio.modoRg)}. No modifica tus archivos: si no traen la medida, Nepantla la hace en segundo plano.${avisoDeLista(AjustesAudio.sonidoDeLista.modoRg != null)}"
) { OpcionesReplayGain() }

// También en los ajustes de una lista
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
    TituloSeccion("Como si fueran bocinas")
    GrupoConectado(
        NivelCrossfeed.entries.map { it.titulo }, nivel.ordinal, { AjustesAudio.cambiarCrossfeed(NivelCrossfeed.entries[it]) },
        Modifier.padding(horizontal = 16.dp), fondoSinElegir = colorTarjeta()
    )
    NotaDeSeccion("Crossfeed: un poco de cada lado llega al otro oído.\n" + listOfNotNull(nivel.ayuda, textoCrossfeed(nivel, nombre, clave, marca, AjustesAudio.bitPerfect)).joinToString("\n"))
    if (clave != null) GrupoDeFilas { fila("son") { Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) { SonAudifonos(clave, nombre ?: "Esta salida") } } }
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
