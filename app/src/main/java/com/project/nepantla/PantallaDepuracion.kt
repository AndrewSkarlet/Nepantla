package com.project.nepantla

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------- Ajustes › Nepantla Depuración (Interfaz 1.2.0 #8) ----------
//
// Lo que mide Core, en vivo: una lectura por segundo y solo mientras la pantalla se ve.

private const val CADA_MS = 1_000L
// Entre qué fotos se calcula la carga
private const val VENTANA_CARGA = 10

// Lo que se ve en un momento
private class VistaMotor(val foto: JSONObject?, val carga: Double?, val velocidad: List<Double?>, val bufer: List<Double?>, val lineas: List<LineaConsola>, val temperatura: String?, val dac: String?)

@Composable
fun AjustesDepuracion(onOculta: () -> Unit) {
    val context = LocalContext.current
    val alcance = rememberCoroutineScope()
    val portapapeles = LocalClipboard.current
    val ciclo = LocalLifecycleOwner.current.lifecycle
    var vista by remember { mutableStateOf<VistaMotor?>(null) }
    var filtro by rememberSaveable { mutableStateOf(FiltroConsola.TODO) }
    var verHistorial by remember { mutableStateOf(false) }
    var exportando by remember { mutableStateOf(false) }
    // «Limpiar» solo esconde lo anterior: el registro del motor no se toca
    var limpiada by remember { mutableStateOf(ConsolaDepuracion.limpiadaMs) }

    LaunchedEffect(ciclo) {
        val fotos = ArrayDeque<JSONObject>()
        val velocidad = SerieMotor(); val bufer = SerieMotor()
        val motor = ArrayList<LineaConsola>()
        var ultimo = 0L
        sondearMientrasVisible(ciclo, CADA_MS) {
            vista = withContext(Dispatchers.IO) {
                val foto = MotorNepantla.estado()
                val nuevos = MotorNepantla.eventos(ultimo)
                if (nuevos.length() > 0) {
                    ultimo = nuevos.getJSONObject(nuevos.length() - 1).optLong("id")
                    motor += lineasDelMotor(nuevos, MotorNepantla.cargadoMs)
                    if (motor.size > 1_500) motor.subList(0, motor.size - 1_500).clear()
                }
                // Otra sesión empieza de cero sus cuentas
                if (fotos.lastOrNull()?.optLong("sesion") != foto?.optLong("sesion")) { fotos.clear(); velocidad.vaciar(); bufer.vaciar() }
                val momento = momentoDelMotor(foto)
                // La carga se mide entre fotos: con las de antes de pausar o reanudar tardaría 10 s en ser la de ahora
                if (momentoDelMotor(fotos.lastOrNull()) != momento) fotos.clear()
                if (momento == MomentoMotor.NADA) { velocidad.vaciar(); bufer.vaciar() }
                if (foto != null) { if (fotos.size > VENTANA_CARGA) fotos.removeFirst(); fotos.addLast(foto) }
                velocidad.agregar(velocidadDecodificacion(foto)); bufer.agregar(ocupacionBufer(foto))
                VistaMotor(
                    foto, cargaDelMotor(fotos.firstOrNull(), foto), velocidad.lista(), bufer.lista(),
                    (motor + ConsolaDepuracion.deLaApp()).sortedBy { it.ms }, temperaturaBateria(context), UsbDac.ahora()
                )
            }
        }
    }

    val v = vista
    val foto = v?.foto
    val lineas = v?.lineas.orEmpty()
    val colores = MaterialTheme.colorScheme

    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val aviso = if (foto?.has("sesion") != true) "Pon una canción para ver trabajar al motor." else momentoDelMotor(foto).aviso
        if (aviso != null) Text(
            aviso, style = MaterialTheme.typography.bodyMedium, color = colores.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp)
        )
        TarjetaMotor("Etapas del audio") {
            tuberia(foto).forEach { (etapa, dato) ->
                Row(
                    Modifier.fillMaxWidth().background(colorSobreTarjeta(), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(etapa, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(0.1f))
                    Text(dato, style = MaterialTheme.typography.bodyMedium, color = colores.onSurfaceVariant, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
                }
            }
        }
        val fallos = subdesbordamientos(foto)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Dato("Frames leídos", foto?.optJSONObject("metricas")?.optJSONObject("salida")?.largoONulo("frames_consumidos")?.let { "%,d".format(Locale.forLanguageTag("es-MX"), it) }, Modifier.weight(1f))
                Dato("Subdesbordamientos", fallos?.toString(), Modifier.weight(1f), if ((fallos ?: 0) > 0) colores.error else null)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Dato("Carga del motor", v?.carga?.let { "${"%.1f".format(Locale.US, it)} %" }, Modifier.weight(1f))
                Dato("Latencia (estimada)", latenciaDelMotor(foto)?.let { "${Math.round(it)} ms" }, Modifier.weight(1f))
            }
        }
        GraficaMotor("Velocidad de decodificación", v?.velocidad.orEmpty(), colores.primary) { "${Math.round(it)}x" }
        GraficaMotor("Búfer", v?.bufer.orEmpty(), colores.tertiary, techo = 100.0) { "${Math.round(it)} %" }

        val pedido = pedidoYObtenido(foto)
        if (pedido.isNotEmpty()) TarjetaMotor("Pedido y obtenido") {
            FilaPedido("", "Pedido", "Obtenido", colores.onSurfaceVariant)
            pedido.forEach { FilaPedido(it.nombre, it.pedido, it.obtenido, if (it.distinto) colores.error else colores.onSurfaceVariant) }
        }
        contadores(foto).forEach { g ->
            TarjetaMotor(g.titulo) {
                g.filas.forEach { (nombre, valor) ->
                    Row {
                        Text(nombre, style = MaterialTheme.typography.bodyMedium, color = colores.onSurfaceVariant, modifier = Modifier.weight(0.5f))
                        Text(valor, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), textAlign = TextAlign.End, modifier = Modifier.weight(0.5f))
                    }
                }
            }
        }
        TarjetaMotor("Subdesbordamientos y salida") {
            val importantes = remember(lineas) {
                lineas.filter { l -> listOf("SUBDESB", "SALIDA", "DISPOSITIVO", "RECONEXION").any { it in l.codigo } }.takeLast(5)
            }
            Text(
                importantes.joinToString("\n") { "${hora(it.ms)} · ${it.texto}" }.ifEmpty { "Nada hasta ahora" },
                style = MaterialTheme.typography.bodySmall, color = colores.onSurfaceVariant
            )
            Text(
                listOfNotNull("${Build.MANUFACTURER} ${Build.MODEL}", "Android ${Build.VERSION.RELEASE}", v?.temperatura).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = colores.onSurfaceVariant
            )
        }
        Button(onClick = { exportando = true }, modifier = Modifier.fillMaxWidth().height(52.dp), shape = CircleShape) {
            Text("Exportar reporte", fontWeight = FontWeight.Bold)
        }

        TarjetaMotor("Consola") {
            GrupoConectado(
                fondoSinElegir = colorSobreTarjeta(), opciones = FiltroConsola.entries.map { it.titulo }, seleccion = filtro.ordinal,
                onSeleccion = { filtro = FiltroConsola.entries[it] }
            )
            val vistas = remember(lineas, filtro, limpiada) { lineas.filter { it.ms > limpiada && filtro.deja(it) }.takeLast(200) }
            val estado = rememberLazyListState()
            // Sigue a lo último, salvo que se esté leyendo más arriba
            var seguir by remember(filtro) { mutableStateOf(true) }
            LaunchedEffect(estado.isScrollInProgress) { if (estado.isScrollInProgress) seguir = false else if (!estado.canScrollForward) seguir = true }
            LaunchedEffect(vistas.lastOrNull(), filtro) { if (vistas.isNotEmpty() && seguir) estado.scrollToItem(vistas.lastIndex) }
            Box(Modifier.fillMaxWidth().height(260.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF0B0906)).padding(10.dp)) {
                if (vistas.isEmpty()) TextoConsola("Sin eventos", false)
                else LazyColumn(state = estado, modifier = Modifier.fillMaxSize()) {
                    items(vistas) { l -> TextoConsola("${hora(l.ms)} ${l.fuente.titulo.lowercase()}  ${l.conCancion}", l.aviso) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { System.currentTimeMillis().let { ConsolaDepuracion.limpiadaMs = it; limpiada = it } }, modifier = Modifier.weight(1f)) { Text("Limpiar") }
                FilledTonalButton(
                    onClick = {
                        val texto = sinRutas(PrivacidadDispositivos.texto(vistas.joinToString("\n") { "${hora(it.ms)} ${it.fuente.titulo} ${it.codigo} ${it.conCancion}" }))
                        alcance.launch { portapapeles.setClipEntry(ClipEntry(ClipData.newPlainText("Consola de Nepantla", texto))) }
                        Toast.makeText(context, "Copiado", Toast.LENGTH_SHORT).show()
                    },
                    enabled = vistas.isNotEmpty(), modifier = Modifier.weight(1f)
                ) { Text("Copiar") }
            }
        }
    }

    if (exportando) DialogoExportar("Exportar reporte", onCerrar = { exportando = false }) { incluirNombres, incluirDispositivos ->
        val cancion = DiagnosticoReproduccion.cancionDe(DiagnosticoReproduccion.reproductor?.currentMediaItem)
        // Lo que se veía al pedirlo
        val informe = withContext(Dispatchers.IO) { InformeDiagnostico.crear(context, cancion, v?.carga, lineas, seccionesUsb()) }
        InformeDiagnostico.compartir(context, informe, incluirNombres, incluirDispositivos)
    }

    SeccionDeFilas("Experimentos") {
        fila("consola") {
            FilaAjuste("PlaylistDJ", "Consola con dos platos, scratch y efectos. Pausa lo que esté sonando", onClick = { context.startActivity(android.content.Intent(context, ActividadConsola::class.java)) }, icono = R.drawable.ic_vinyl)
        }
    }

    SeccionDeFilas("Grabación") {
        fila("grabacion") {
            FilaInterruptor(
                "Grabación de sesión",
                if (Depuracion.grabacion) "La etiqueta de formato del reproductor también permite grabar" else "Apagada: el reproductor no muestra nada de grabar",
                Depuracion.grabacion, icono = R.drawable.ic_waveform
            ) { Depuracion.fijarGrabacion(context, it) }
        }
        fila("historial") {
            FilaAjuste("Historial de diagnósticos", "Las sesiones grabadas, para compartirlas o borrarlas", onClick = { verHistorial = true }, icono = R.drawable.ic_playlist)
        }
    }
    if (Depuracion.grabacion) Box(Modifier.padding(horizontal = 16.dp, vertical = 9.dp)) { TarjetaGrabacion(onHistorial = null) }
    if (verHistorial) HistorialDiagnostico(onCerrar = { verHistorial = false })

    LaunchedEffect(Unit) { if (UsbDac.quedaMudo) AvisoDac.vigilar() }
    var reporteUsb by remember { mutableStateOf<String?>(null) }
    val guardarReporteUsb = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) alcance.launch {
            reporteUsb = "Guardando…"
            reporteUsb = withContext(Dispatchers.IO) {
                runCatching {
                    val datos = AvisoDac.leerDatos(context.applicationContext)
                    context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(reporteDelTelefono(datosDelTelefono(), UsbDac.informe, datos).toByteArray()) }
                    if (datos == null) "Guardado, pero sin los datos de Android: hacen falta Shizuku y su permiso" else "Guardado"
                }.getOrElse { "No se pudo guardar" }
            }
        }
    }
    SeccionDeFilas("DAC USB") {
        fila("leer-dac") {
            FilaAjuste(
                "Leer el DAC", UsbDac.aviso ?: "Qué formatos acepta y si sirve para el modo exclusivo. No corta la música", habilitada = !UsbDac.ocupado,
                onClick = { alcance.launch { UsbDac.leer(context) } }, icono = R.drawable.ic_usb
            )
        }
        if (UsbDac.informe.isNotEmpty()) fila("dac") { FilaAjuste(UsbDac.informe.first(), UsbDac.informe.drop(1).joinToString("\n")) }
        // Se enciende en un solo sitio: Sonido
        fila("exclusivo") {
            FilaAjuste(
                "Directo al DAC", UsbDac.exclusivo?.let { "$it, a ${UsbDac.resumenFormato() ?: "su formato"}" } ?: "Apagado. Se enciende en Sonido, con BitPerfect o BitperfectXMixed",
                icono = R.drawable.ic_waveform
            )
        }
        // Solo donde el DAC se queda mudo al devolverlo
        if (UsbDac.quedaMudo) fila("shizuku") {
            val listo = AvisoDac.estado == EstadoShizuku.LISTO
            FilaAjuste(
                "Devolver el DAC sin reconectarlo (prueba)", AvisoDac.estado.texto + if (listo) ". Toca para repetir el aviso si no funcionó" else "", habilitada = !UsbDac.ocupado,
                onClick = { if (listo) alcance.launch { UsbDac.avisarOtraVez(context) } else AvisoDac.pedirPermiso() }, icono = R.drawable.ic_usb
            )
        }
        if (UsbDac.quedaMudo) fila("provocar-fallo") {
            FilaInterruptor(
                "Provocar el fallo al salir (prueba)", "Mira si el DAC está mudo antes de avisar, y hace un primer intento casi sin espera. Lo que pase queda en la consola",
                UsbDac.provocarFallo, icono = R.drawable.ic_usb
            ) { UsbDac.provocarFallo = it }
        }
        if (UsbDac.quedaMudo) fila("reporte-usb") {
            FilaAjuste(
                "Guardar el reporte para el fabricante", reporteUsb ?: "Un archivo de texto con el error del audio USB, tu modelo de teléfono y tu DAC. No se envía a nadie", habilitada = !UsbDac.ocupado,
                onClick = { guardarReporteUsb.launch("audio-usb-${Build.MODEL.replace(' ', '-')}.txt") }, icono = R.drawable.ic_info
            )
        }
        fila("reiniciar-dac") {
            FilaInterruptor(
                "Reiniciar el DAC al salir (prueba)", "Si al apagar el modo exclusivo se oye raro en otras apps, enciéndelo y compara",
                UsbDac.reiniciarAlSalir, icono = R.drawable.ic_usb
            ) { UsbDac.reiniciarAlSalir = it }
        }
        if (UsbDac.exclusivo != null) v?.dac?.let { fila("ahora-dac") { FilaAjuste("Ahora", it) } }
        if (UsbDac.exclusivo != null) fila("volumen-dac") {
            FilaAjuste("Volumen: ${textoVolumen(UsbDac.volumen)}", "También con las teclas y la barra del reproductor", icono = R.drawable.ic_volume_up) {
                OutlinedButton(onClick = { ReproductorEnUso.fijarVolumenRemoto(UsbDac.volumen - 1) }) { Text("−") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { ReproductorEnUso.fijarVolumenRemoto(UsbDac.volumen + 1) }) { Text("+") }
            }
        }
    }

    SeccionDeFilas("Consumo") {
        fila("medir") {
            FilaAjuste(
                if (Consumo.estado == MedidorConsumo.Estado.APAGADO) "Medir una hora" else "Detener la medición",
                Consumo.aviso ?: when (Consumo.estado) {
                    MedidorConsumo.Estado.APAGADO -> "CPU y batería con la música sonando, para comparar dos versiones"
                    MedidorConsumo.Estado.MIDIENDO -> "Midiendo"
                    else -> "Lista: pon música, desconecta el cargador y apaga la pantalla. Empieza sola un minuto después"
                },
                onClick = { if (Consumo.estado == MedidorConsumo.Estado.APAGADO) Consumo.preparar() else Consumo.detener() }, icono = R.drawable.ic_timer
            )
        }
        Consumo.mediciones.forEach { m ->
            fila("medicion-${m.cuandoMs}") { FilaAjuste(textoMedicion(m), detalleMedicion(m)) }
        }
        if (Consumo.mediciones.isNotEmpty()) fila("borrar-mediciones") {
            FilaAjuste("Borrar las mediciones", "Van en «Exportar reporte»", onClick = { Consumo.borrar() }, icono = R.drawable.ic_close)
        }
    }

    SeccionDeFilas("Esta sección") {
        fila("ocultar") {
            FilaAjuste(
                "Ocultar Nepantla Depuración", "Vuelve con 7 toques en «Versión de la app»", icono = R.drawable.ic_close,
                onClick = {
                    Depuracion.ocultar(context)
                    Toast.makeText(context, "Nepantla Depuración oculta", Toast.LENGTH_SHORT).show()
                    onOculta()
                }
            )
        }
    }
}

@Composable
private fun TarjetaMotor(titulo: String, contenido: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(colorTarjeta()).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(titulo, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        contenido()
    }
}

@Composable
private fun Dato(nombre: String, valor: String?, modifier: Modifier, color: Color? = null) {
    Column(modifier.clip(RoundedCornerShape(20.dp)).background(colorTarjeta()).padding(horizontal = 14.dp, vertical = 12.dp)) {
        Text(nombre, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text(
            valor ?: SIN_MEDIDA, style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.Bold,
            color = color ?: MaterialTheme.colorScheme.onSurface, maxLines = 1
        )
    }
}

@Composable
private fun GraficaMotor(titulo: String, valores: List<Double?>, color: Color, techo: Double? = null, texto: (Double) -> String) {
    TarjetaMotor(titulo) {
        val medidos = valores.filterNotNull()
        val promedio = if (medidos.isEmpty()) null else medidos.average()
        Row(verticalAlignment = Alignment.Bottom) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom,
                modifier = Modifier.weight(1f).height(56.dp).clearAndSetSemantics { contentDescription = "$titulo: promedio ${promedio?.let(texto) ?: SIN_MEDIDA}" }
            ) {
                val maximo = techo ?: medidos.maxOrNull()?.takeIf { it > 0 } ?: 1.0
                repeat(24 - valores.size) { Spacer(Modifier.weight(1f)) }
                valores.forEachIndexed { i, x ->
                    if (x == null) Spacer(Modifier.weight(1f)) else Box(
                        Modifier.weight(1f).fillMaxHeight((x / maximo).toFloat().coerceIn(0.06f, 1f))
                            .background(color.copy(alpha = if (i == valores.lastIndex) 1f else 0.55f), RoundedCornerShape(4.dp))
                    )
                }
            }
            Text(
                valores.lastOrNull()?.let(texto) ?: SIN_MEDIDA, style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 14.dp)
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for ((nombre, x) in listOf("Mín" to medidos.minOrNull(), "Máx" to medidos.maxOrNull(), "Prom" to promedio)) Text(
                "$nombre ${x?.let(texto) ?: SIN_MEDIDA}", style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun FilaPedido(nombre: String, pedido: String, obtenido: String, color: Color) {
    Row {
        Text(nombre, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1.1f))
        Text(pedido, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(obtenido, style = MaterialTheme.typography.bodySmall, color = color, modifier = Modifier.weight(1f))
    }
}

// Siempre sobre fondo oscuro, como una consola
@Composable
private fun TextoConsola(texto: String, aviso: Boolean) = Text(
    texto, color = if (aviso) Color(0xFFFFB951) else Color(0xFFD5C4B0), fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 17.sp
)

private fun hora(ms: Long): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(ms))

private fun temperaturaBateria(c: Context): String? =
    c.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        ?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)?.takeIf { it > 0 }?.let { "${it / 10} °C" }

// Lo del DAC USB que no está en la foto del motor. Entrar, salir y cómo quedó el reloj ya salen en la consola, con su hora
private fun seccionesUsb(): List<SeccionReporte> = listOf(
    SeccionReporte("DAC USB", UsbDac.informe + listOfNotNull(
        UsbDac.aviso, if (UsbDac.quedaMudo) "Shizuku: ${AvisoDac.estado.name}" else null, if (UsbDac.reiniciarAlSalir) "Reiniciar el DAC al salir: encendido" else null
    )),
    SeccionReporte("USB exclusivo", UsbDac.exclusivo?.let { listOfNotNull(it, UsbDac.resumenFormato(), "Volumen: ${textoVolumen(UsbDac.volumen)}", UsbDac.ahora()) }.orEmpty())
).filter { it.lineas.isNotEmpty() }
