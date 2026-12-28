package com.project.nepantla

import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

// ---------- El ecualizador (Interfaz 1.2.0 #19) ----------
//
// La misma pantalla y las mismas herramientas para todo, y arriba dice qué se ajusta. El de Sonido es el global; el de una lista, una canción,
// un álbum o un dispositivo sale de sus propias opciones (Andrew, 28 dic 2026). Lo que se mueve suena al instante y queda como borrador
// (EqBorradores.kt). Aquí no se procesa audio: solo se arma el perfil v1 que ya lee Core.

// Lo que tiene, o va a tener, su propio EQ, y su nombre
data class DestinoEq(val objetivo: ObjetivoEq, val titulo: String, val detalle: String = "", val album: String? = null) {
    // A una lista o a un dispositivo se le ajusta; a una canción o a un álbum se le asigna
    val seAsigna: Boolean get() = objetivo.nivel == FuenteEq.CANCION || objetivo.nivel == FuenteEq.ALBUM
    val cosa: String get() = when (objetivo.nivel) { FuenteEq.PLAYLIST -> "lista"; FuenteEq.DISPOSITIVO -> "dispositivo"; FuenteEq.ALBUM -> "álbum"; else -> "pista" }
    private val masculino: Boolean get() = objetivo.nivel == FuenteEq.DISPOSITIVO || objetivo.nivel == FuenteEq.ALBUM
    val estaCosa: String get() = if (masculino) "este $cosa" else "esta $cosa"
    // «Ajustando para la lista», «Asignando EQ al álbum»
    val aviso: String get() = if (seAsigna) "Asignando EQ ${if (masculino) "al" else "a la"} $cosa" else "Ajustando para ${if (masculino) "el" else "la"} $cosa"

    companion object {
        fun lista(nombre: String) = DestinoEq(ObjetivoEq.playlist(nombre), nombre, "lista")
        fun cancion(c: Cancion) = DestinoEq(ObjetivoEq.cancion(c.id), c.titulo, c.artista, c.claveAlbumEq)
        fun album(c: Cancion) = DestinoEq(ObjetivoEq.album(c.claveAlbumEq), c.album, "álbum")
        fun dispositivo(d: DispositivoAudio) = DestinoEq(ObjetivoEq.dispositivo(d.clave), d.nombre, "dispositivo")
    }
}

// Abre el EQ de una canción, un álbum o una lista desde cualquier menú (lo provee NepantlaApp)
val LocalEcualizar = staticCompositionLocalOf<(DestinoEq) -> Unit> { {} }

// Lo que hay en la base para lo que se está ajustando
private class DatosEq(
    val objetivo: ObjetivoEq,
    val asignado: PerfilGuardado?,
    // Lo que suena ahí si no tiene el suyo: de donde se parte al mover algo
    val heredado: EqDePista,
    val resumen: ResumenEq
)

private val PLANO = PerfilEq(modo = ModoEq.GRAFICO)

@Composable
fun PantallaEqCompleta(destino: DestinoEq?, onCerrar: () -> Unit) = PantallaCompleta(onCerrar) { cerrar ->
    PantallaEcualizador(destino, cerrar, WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 24.dp)
}

@Composable
// `conMisAudifonos`: entra con esa hoja ya abierta (Sonido › Audífonos)
fun PantallaEcualizador(destino: DestinoEq?, onAtras: () -> Unit, espacioFinal: Dp, conMisAudifonos: Boolean = false) {
    val context = LocalContext.current
    val alcance = rememberCoroutineScope()
    val pista = rememberPistaEq()
    val objetivo = destino?.objetivo ?: ObjetivoEq.GLOBAL

    // Cada cambio, también el de un control: el borrador está en memoria y se ve en el mismo cuadro
    rememberCambiosEq(AlmacenEq::generacion)
    val guardados = rememberCambiosEq(AlmacenEq::guardados)
    // Se lee después del oyente: al cambiar de salida se recompone, y con ella lo que se hereda
    val salida = AlmacenEq.salidaActual
    val datos by produceState<DatosEq?>(null, objetivo, guardados, salida) {
        value = AlmacenEq.enHilo {
            val e = AlmacenEq.edicion(context)
            // Sin lo suyo mandan los niveles de abajo
            val deAbajo = when (objetivo.nivel) {
                FuenteEq.CANCION -> ContextoEq(null, destino?.album)
                else -> ContextoEq(null)
            }
            val heredado = when (objetivo.nivel) {
                FuenteEq.GLOBAL -> EqDePista.NINGUNO
                FuenteEq.DISPOSITIVO -> AlmacenEq.eqSinPrueba(context, deAbajo, salida = null)
                else -> AlmacenEq.eqSinPrueba(context, deAbajo)
            }
            DatosEq(objetivo, e.asignado(objetivo), heredado, e.resumen())
        }
    }
    val d = datos?.takeIf { it.objetivo == objetivo }
    val borrador = AlmacenEq.borrador(objetivo)
    val heredado = remember(d) { d?.heredado?.texto?.let { PerfilEq.desdeJson(it).valor } }
    val perfil = borrador?.perfil ?: d?.asignado?.perfil ?: heredado ?: PLANO

    var respuestaGlobal by remember { mutableStateOf<JSONObject?>(null) }
    var error by remember(objetivo) { mutableStateOf<String?>(null) }
    var hoja by remember { mutableStateOf(HojaEq.AUDIFONOS.takeIf { conMisAudifonos }) }
    var restableciendoTodo by remember { mutableStateOf(false) }
    var porReemplazar by remember { mutableStateOf<(() -> Unit)?>(null) }

    // Mientras se ve: Core baja su búfer (el aviso vale 30 s) y se oye lo que se mueve
    val ciclo = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(ciclo) {
        respuestaGlobal = AjustesAudio.fijarEcualizadorGlobal(AjustesAudio.perfilEcualizador)
        sondearMientrasVisible(ciclo, 10_000, alDejarDeVerse = { MotorNepantla.pantallaEcualizador(false); AlmacenEq.escuchar(null) }) { MotorNepantla.pantallaEcualizador(true) }
    }
    DisposableEffect(objetivo) { onDispose { AlmacenEq.escuchar(null) } }

    fun sonarGlobal(p: PerfilEq?) { if (objetivo.nivel == FuenteEq.GLOBAL) respuestaGlobal = AjustesAudio.fijarEcualizadorGlobal(p?.aJson() ?: "") }

    // Suena ya; el perfil guardado no cambia
    fun mover(nuevo: PerfilEq, nombre: String? = borrador?.nombre ?: d?.asignado?.nombre, baseId: Long? = if (borrador != null) borrador.baseId else d?.asignado?.id) {
        if (d == null) return
        validarPerfilEq(nuevo).firstOrNull()?.let { error = it.mensaje; return }
        error = null
        val igualQueGuardado = d.asignado != null && baseId == d.asignado.id && nuevo == d.asignado.perfil
        AlmacenEq.ponerBorrador(context, objetivo, if (igualQueGuardado) null else BorradorEq(nuevo, nombre, baseId, suena = destino == null || borrador?.suena == true))
        AlmacenEq.escuchar(objetivo)
        sonarGlobal(nuevo)
    }

    fun descartar() {
        AlmacenEq.ponerBorrador(context, objetivo, null)
        AlmacenEq.escuchar(null)
        sonarGlobal(d?.asignado?.perfil)
    }

    // null: se queda sin el suyo. Lo guardado no se borra
    fun asignar(p: PerfilGuardado?) {
        alcance.launch {
            AlmacenEq.enHilo { AlmacenEq.edicion(context).asignar(objetivo, p?.id) }
            AlmacenEq.ponerBorrador(context, objetivo, null)
            AlmacenEq.escuchar(null)
            respuestaGlobal = sincronizarGlobalEq(context)
        }
    }

    // Elegir otro perfil, o ninguno, tira lo que no se ha guardado: se pregunta
    fun reemplazar(accion: () -> Unit) { if (borrador == null) accion() else porReemplazar = accion }

    // `guardar` devuelve el perfil o por qué no se pudo. Lo que se mueva mientras tanto no se pierde
    fun guardarCon(guardar: EdicionEq.() -> ResultadoEq<PerfilGuardado>, alTerminar: (String?) -> Unit) {
        val deEntonces = borrador
        alcance.launch {
            val r = AlmacenEq.enHilo { runCatching { AlmacenEq.edicion(context).guardar() }.getOrElse { ResultadoEq.error(ErrorEq("ERROR_INTERNO", "No se pudo guardar")) } }
            if (r.ok && AlmacenEq.borrador(objetivo) === deEntonces) AlmacenEq.ponerBorrador(context, objetivo, null)
            // El mismo perfil puede ser también el global
            if (r.ok) respuestaGlobal = sincronizarGlobalEq(context)
            alTerminar(r.errores.firstOrNull()?.mensaje)
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = espacioFinal),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            BotonBurbuja(icono = R.drawable.ic_back, descripcion = "Volver", onClick = onAtras)
            Text(if (destino?.seAsigna == true) "Asignar EQ" else "Ecualizador", Modifier.weight(1f).padding(horizontal = 14.dp), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, maxLines = 1)
            Interruptor(perfil.activo, { mover(perfil.copy(activo = it)) }, Modifier.semantics { contentDescription = "Activar ecualizador" }, enabled = d != null)
        }
        AvisoAjustando(destino, tieneSuyo = borrador != null || d?.asignado != null) { reemplazar { asignar(null) } }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(horizontal = 16.dp)) {
            val manda by produceState<EqDePista?>(null, pista, guardados, salida) { value = pista?.let { p -> AlmacenEq.enHilo { AlmacenEq.eqSinPrueba(context, p) } } }
            notaDeNivel(destino, manda)?.let { Nota(it) }
            if (AjustesAudio.bitPerfect) Nota("Con bit perfect encendido el ecualizador no suena. Lo que cambies se guarda para cuando lo apagues.", color = MaterialTheme.colorScheme.error)
            if (!perfil.activo) Nota("Está apagado: enciéndelo arriba para ajustarlo.")
            error?.let { Nota(it, color = MaterialTheme.colorScheme.error) }
        }

        val (curva, falla) = rememberCurva(perfil)
        val delMotor = respuestaGlobal.takeIf { objetivo.nivel == FuenteEq.GLOBAL }
        TarjetaCurva(
            perfil, curva, falla, nombreDelEq(borrador, d?.asignado, d?.heredado), sinGuardar = borrador != null,
            respuestaGlobal = delMotor,
            onPerfiles = { hoja = HojaEq.PERFILES }, onImportar = { hoja = HojaEq.IMPORTAR }, onAudifonos = { hoja = HojaEq.AUDIFONOS }, onDescartar = ::descartar, onCambio = { mover(it) }
        )
        if (perfil.modo == ModoEq.GRAFICO) SoloEncendido(perfil.activo, tenue = true) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AJUSTES_RAPIDOS_EQ.forEach { (nombre, db) -> Pildora(nombre, perfil.graficoDb == db) { mover(perfil.copy(graficoDb = db)) } }
            }
        }
        TarjetaEq(perfil.activo) {
            // Cambiar de modo no borra nada: el perfil lleva los dos
            SoloEncendido(perfil.activo) {
                GrupoConectado(listOf("Gráfico", "Paramétrico"), perfil.modo.ordinal, { mover(perfil.copy(modo = ModoEq.entries[it])) }, fondoSinElegir = colorSobreTarjeta())
                if (perfil.modo == ModoEq.GRAFICO) {
                    BandasGraficas(perfil.graficoDb, curva) { i, db -> EditorEq.cambiarGrafico(perfil, i, db).valor?.let { mover(it) } }
                    EstadoDelEq(perfil, curva, falla, delMotor)
                }
                else Parametrico(perfil) { mover(it) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton({ mover(aplanar(perfil)) }, Modifier.height(52.dp), enabled = d != null && perfil.activo) { Text("Restablecer", fontWeight = FontWeight.Bold) }
            if (destino == null) Button({ hoja = HojaEq.GUARDAR }, Modifier.weight(1f).height(52.dp), enabled = d != null) {
                Text(if (d?.asignado != null && borrador == null) "Perfil guardado" else "Guardar perfil", fontWeight = FontWeight.Bold, maxLines = 1)
            } else {
                val listo = d?.asignado != null && borrador == null
                Button({
                    guardarCon({ establecer(objetivo, perfil, destino.titulo, destino.detalle.ifEmpty { destino.cosa }, if (borrador != null) borrador.baseId else d?.asignado?.id) }) {
                        error = it
                        if (it == null) Toast.makeText(context, "EQ ${if (destino.seAsigna) "asignado a" else "establecido en"} «${destino.titulo}»", Toast.LENGTH_SHORT).show()
                    }
                }, Modifier.weight(1f).height(52.dp), enabled = d != null && !listo, contentPadding = ButtonDefaults.TextButtonContentPadding) {
                    Text(if (destino.seAsigna) { if (listo) "✓ Asignado" else "Asignar a ${destino.estaCosa}" } else if (listo) "✓ Establecido" else "Establecer a ${destino.estaCosa}", fontWeight = FontWeight.Bold, maxLines = 1, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(10.sp, MaterialTheme.typography.labelLarge.fontSize))
                }
            }
        }
        if (destino == null) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                Text("Efectos", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Nota("Para toda tu música, aunque el ecualizador esté apagado.")
            }
            EfectosDelEcualizador()
        } else Nota("Los efectos, como el compresor y la reverberación, son para toda tu música: están en Sonido.", Modifier.padding(horizontal = 16.dp))
        d?.let { TusEcualizadores(it.resumen, onVer = { hoja = HojaEq.TODOS }, onRestablecer = { restableciendoTodo = true }) }
    }

    when (hoja) {
        HojaEq.PERFILES -> HojaPerfilesEq(
            d?.resumen ?: ResumenEq(emptyList(), emptyMap()), if (borrador != null) null else d?.asignado?.id, objetivo.nivel,
            // En una lista, una canción o un dispositivo falta «Establecer»: aquí solo se elige
            onElegir = { p -> hoja = null; reemplazar { if (destino != null && p != null) mover(p.perfil, p.nombre, p.id) else asignar(p) } }
        ) { hoja = null }
        HojaEq.IMPORTAR -> HojaImportarEq({ i, nombre -> mover(conImportado(perfil, i.perfil), nombre, null); hoja = null }) { hoja = null }
        // Se carga como un ajuste sin guardar: los perfiles guardados no cambian
        HojaEq.AUDIFONOS -> HojaMisAudifonos({ p, nombre -> hoja = null; reemplazar { mover(conImportado(perfil, p), nombre, null) } }) { hoja = null }
        HojaEq.GUARDAR -> {
            // Otros que usan el mismo perfil cambian con él
            val actual = d?.resumen?.perfiles?.firstOrNull { it.id == (if (borrador != null) borrador.baseId else d.asignado?.id) }
            HojaGuardarEq(
                nombreInicial = (borrador?.nombre ?: actual?.nombre).orEmpty(),
                actual = actual, usos = actual?.let { d?.resumen?.usosDe(it.id) }, conSalidas = destino == null,
                onGuardar = { nombre, dispositivo, alTerminar ->
                    // Para un dispositivo: el global se queda con el perfil que tenía
                    val para = dispositivo?.let { ObjetivoEq.dispositivo(it.clave) } ?: objetivo
                    guardarCon({ guardar(para, perfil, nombre, actual?.id) }) {
                        if (it == null && dispositivo != null) {
                            AlmacenEq.ponerBorrador(context, para, null)
                            AlmacenEq.escuchar(null)
                            Toast.makeText(context, "EQ establecido en «${dispositivo.nombre}»", Toast.LENGTH_SHORT).show()
                        }
                        alTerminar(it)
                        if (it == null) hoja = null
                    }
                }
            ) { hoja = null }
        }
        HojaEq.TODOS -> HojaTodosLosEq({ o ->
            alcance.launch {
                AlmacenEq.enHilo { AlmacenEq.edicion(context).asignar(o, null) }
                AlmacenEq.ponerBorrador(context, o, null)
                respuestaGlobal = sincronizarGlobalEq(context)
            }
        }) { hoja = null }
        null -> {}
    }
    porReemplazar?.let { accion ->
        DialogoPregunta(
            "¿Descartar lo que no has guardado?", "Moviste este ecualizador y aún no guardas el perfil. Si sigues, esos cambios se pierden.",
            "Descartar y seguir", "Cancelar", peligro = true, onRechazar = { porReemplazar = null }
        ) { porReemplazar = null; accion() }
    }
    if (restableciendoTodo) DialogoPregunta(
        "¿Restablecer todos los EQ?",
        "Se quitan el global, los de tus canciones, álbumes, listas y dispositivos, y lo que tengas sin guardar: todo vuelve a sonar sin ecualizador. Tus perfiles guardados se quedan.",
        "Restablecer todos", "Cancelar", peligro = true, onRechazar = { restableciendoTodo = false }
    ) {
        restableciendoTodo = false
        alcance.launch {
            AlmacenEq.escuchar(null)
            AlmacenEq.restablecerTodo(context)
            respuestaGlobal = sincronizarGlobalEq(context)
            Toast.makeText(context, "Todo suena sin ecualizador", Toast.LENGTH_SHORT).show()
        }
    }
}

// Core usa el global en lo que no trae su propio EQ: después de guardar, asignar o borrar, que tenga el que quedó
internal suspend fun sincronizarGlobalEq(context: android.content.Context): JSONObject? {
    val texto = AlmacenEq.enHilo { AlmacenEq.borrador(ObjetivoEq.GLOBAL)?.perfil ?: AlmacenEq.edicion(context).asignado(ObjetivoEq.GLOBAL)?.perfil }?.aJson() ?: ""
    return AjustesAudio.fijarEcualizadorGlobal(texto)
}

private enum class HojaEq { PERFILES, IMPORTAR, AUDIFONOS, GUARDAR, TODOS }

// Lo que está sonando, para decir si otro EQ le gana al que se ajusta
@Composable
private fun rememberPistaEq(): ContextoEq? {
    val estado = LocalEstadoReproductor.current
    // Con la playlist de la que viene: la lleva el elemento de la cola
    return remember(estado?.idActual, estado?.titulo) {
        ReproductorNepantla.activo?.get()?.eqDeLaActual()?.first?.let { item ->
            val m = item.mediaMetadata
            contextoEqDe(item.mediaId, m.albumTitle?.toString(), m.albumArtist?.toString(), m.artist?.toString(), item.playlistOrigen)
        }
    }
}

fun nombreDelEq(borrador: BorradorEq?, asignado: PerfilGuardado?, heredado: EqDePista?): String =
    if (borrador != null) borrador.nombre ?: "Personalizado" else asignado?.nombre ?: heredado?.nombre ?: "Sin ecualizador"

private fun FuenteEq.mandaSobre(otro: FuenteEq) = ordinal < otro.ordinal

// Una línea bajo el aviso: cuándo se oirá lo que se ajusta. `manda`: el EQ que le toca a lo que suena. null: no hay nada que advertir
fun notaDeNivel(destino: DestinoEq?, manda: EqDePista?): String? = when (destino?.objetivo?.nivel) {
    FuenteEq.PLAYLIST -> "Lo oyes al mover algo. Suena cuando pongas música desde esta lista."
    FuenteEq.CANCION -> "Lo oyes al mover algo. Si la pones desde una lista con su propio EQ, manda el de la lista."
    FuenteEq.ALBUM -> "Lo oyes al mover algo. Si una pista o una lista tiene su propio EQ, manda ese."
    FuenteEq.DISPOSITIVO -> "Lo oyes al mover algo. En este dispositivo se usa en lugar del global; el de una lista, pista o álbum manda más."
    else -> manda?.takeIf { it.fuente != FuenteEq.NINGUNO && it.fuente.mandaSobre(FuenteEq.GLOBAL) }
        ?.let { "Lo que suena ahora usa ${it.descripcion()}, que manda más: al salir vuelve a ese." }
}

@Composable
private fun Nota(texto: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) = Text(texto, modifier, style = MaterialTheme.typography.bodySmall, color = color)

// Qué se está ajustando, siempre a la vista. Los colores de la etiqueta «Personalizada». null: el global
@Composable
private fun AvisoAjustando(destino: DestinoEq?, tieneSuyo: Boolean, onGlobal: () -> Unit) {
    val tinta = Color(0xFF14300A)
    Row(
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(esquina(24))).background(Color(0xFFB7D8A0)).heightIn(min = 60.dp).padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(destino?.aviso ?: "Ajustando EQ global", color = tinta, style = MaterialTheme.typography.bodyMedium, fontWeight = if (destino == null) FontWeight.Bold else null)
            Text(
                destino?.let { "«${it.titulo}»" } ?: "Para toda tu música", color = tinta, style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (destino != null) FontWeight.Bold else null, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
        }
        if (destino != null) Button(
            onGlobal, Modifier.height(44.dp), enabled = tieneSuyo, contentPadding = ButtonDefaults.TextButtonContentPadding,
            colors = ButtonDefaults.buttonColors(tinta, Color(0xFFE4F6D8), tinta.copy(alpha = 0.35f), Color(0xFFE4F6D8))
        ) { Text("Usar el global", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium) }
    }
}

@Composable
private fun TarjetaEq(activo: Boolean, contenido: @Composable ColumnScope.() -> Unit) = Column(
    verticalArrangement = Arrangement.spacedBy(12.dp),
    modifier = Modifier.fillMaxWidth().alpha(if (activo) 1f else 0.5f).clip(RoundedCornerShape(28.dp)).background(colorTarjeta()).padding(16.dp), content = contenido
)

// Con el ecualizador apagado no se mueve nada: una capa encima recoge los toques (la página se sigue desplazando) y TalkBack no lo
// ofrece. `tenue`: fuera de una TarjetaEq, que ya lo atenúa
@Composable
private fun SoloEncendido(activo: Boolean, tenue: Boolean = false, contenido: @Composable ColumnScope.() -> Unit) = Box {
    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().alpha(if (activo || !tenue) 1f else 0.5f).then(if (activo) Modifier else Modifier.clearAndSetSemantics {}), content = contenido
    )
    if (!activo) Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures {} })
}

@Composable
private fun Pildora(texto: String, elegida: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val forma = RoundedCornerShape(if (elegida) 14.dp else 22.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.height(44.dp).presionable(onClick = onClick, forma = forma).background(if (elegida) c.secondaryContainer else colorTarjeta(), forma)
            .semantics { selected = elegida; role = Role.RadioButton }.padding(horizontal = 16.dp)
    ) { Text(texto, color = if (elegida) c.onSecondaryContainer else c.onSurface, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold) }
}

// Lo que dice Core del perfil: apagado, plano (lo salta) o cuánto baja el preamp
fun textoEstadoEq(perfil: PerfilEq, curva: CurvaEq?, adaptativoDb: Double? = null): String = when {
    !perfil.activo -> "Apagado"
    curva == null -> "Calculando…"
    !curva.suena -> "Plano: Core lo salta y no toca las muestras"
    else -> listOfNotNull(
        "Preamp ${textoDbEq(curva.preampDb)}", "pico ${textoDbEq(curva.picoDb)}", adaptativoDb?.takeIf { it < 0 }?.let { "adaptativo ${textoDbEq(it)}" }
    ).joinToString(" · ")
}

// La curva que calcula Core y, si no pudo, por qué. Apagado también se calcula: así se ve lo que hay
@Composable
private fun rememberCurva(perfil: PerfilEq): Pair<CurvaEq?, String?> {
    val hz = RutaSalidaActual.cadena?.frecuenciaEntregada?.takeIf { it > 0 } ?: 48_000
    var falla by remember { mutableStateOf<String?>(null) }
    val curva by produceState<CurvaEq?>(null, perfil, hz) {
        val r = withContext(Dispatchers.Default) { MotorNepantla.respuestaEcualizador(perfil.aJson(), hz) }
        falla = r.errores.firstOrNull()?.mensaje
        r.valor?.let { value = it }
    }
    return curva to falla
}

// Bajo la curva: cuánto baja el preamp y hasta dónde llega el pico
@Composable
private fun EstadoDelEq(perfil: PerfilEq, curva: CurvaEq?, falla: String?, respuestaGlobal: JSONObject?) = Text(
    falla ?: respuestaGlobal?.optJSONObject("error")?.optString("mensaje")
        ?: textoEstadoEq(perfil, curva, respuestaGlobal?.optJSONObject("ecualizador")?.decimalONulo("preamp_adaptativo_db")),
    style = MaterialTheme.typography.bodySmall, color = if (falla != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
)

@Composable
private fun TarjetaCurva(
    perfil: PerfilEq, curva: CurvaEq?, falla: String?, nombre: String, sinGuardar: Boolean, respuestaGlobal: JSONObject?,
    onPerfiles: () -> Unit, onImportar: () -> Unit, onAudifonos: () -> Unit, onDescartar: () -> Unit, onCambio: (PerfilEq) -> Unit
) {
    TarjetaEq(perfil.activo) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(16.dp)).clickable(enabled = perfil.activo, onClickLabel = "Mis perfiles", onClick = onPerfiles)
            ) {
                Text(nombre, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.size(20.dp))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onAudifonos, Modifier.weight(1f).height(44.dp), enabled = perfil.activo) { Text("Mis audífonos", fontWeight = FontWeight.Bold, maxLines = 1) }
            FilledTonalButton(onImportar, Modifier.weight(1f).height(44.dp), enabled = perfil.activo) { Text("Importar", fontWeight = FontWeight.Bold, maxLines = 1) }
        }
        if (sinGuardar) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Cambios sin guardar", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
            TextButton(onDescartar, Modifier.height(44.dp), contentPadding = ButtonDefaults.TextButtonContentPadding) { Text("Descartar", fontWeight = FontWeight.Bold) }
        }
        // En el gráfico, la curva va sobre las barras (BandasGraficas)
        if (perfil.modo == ModoEq.PARAMETRICO) {
            DibujoDeCurva(curva, puntosDe(perfil, elegido = null))
            EstadoDelEq(perfil, curva, falla, respuestaGlobal)
        }
        val cambiarMargen: (Boolean) -> Unit = { auto ->
            // Al pasar a manual se empieza en lo que ponía Core
            onCambio(if (auto) perfil.copy(preampAutomatico = true) else perfil.copy(preampAutomatico = false, preampDb = decimas(curva?.preampDb ?: 0.0)))
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.alternable(perfil.preampAutomatico, habilitado = perfil.activo, onCambio = cambiarMargen)) {
            Column(Modifier.weight(1f)) {
                Text("Margen automático", style = MaterialTheme.typography.bodyLarge)
                Text(
                    if (perfil.preampAutomatico) "Core baja lo justo para no saturar" else "Preamp manual: ${textoDbEq(perfil.preampDb)}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Interruptor(perfil.preampAutomatico, null, Modifier.semantics { contentDescription = "Margen automático" })
        }
        if (!perfil.preampAutomatico) Slider(
            perfil.preampDb.toFloat(), { onCambio(perfil.copy(preampDb = decimas(it.toDouble()))) }, valueRange = PREAMP_MIN_EQ_DB.toFloat()..PREAMP_MAX_EQ_DB.toFloat(), enabled = perfil.activo,
            modifier = Modifier.semantics { contentDescription = "Preamp manual" }
        )
    }
}

private fun decimas(db: Double) = (Math.round(db * 10) / 10.0).coerceIn(PREAMP_MIN_EQ_DB, PREAMP_MAX_EQ_DB)

fun puntosDe(p: PerfilEq, elegido: Int?): List<PuntoEq> =
    p.bandas.mapIndexed { i, b -> PuntoEq(b.frecuenciaHz, i + 1, i == elegido, apagado = !b.activa) }

// ---------- Paramétrico ----------

// Nombre corto, para qué sirve y su dibujo (30 × 18)
private fun fichaDe(t: TipoFiltroEq): Triple<String, String, String> = when (t) {
    TipoFiltroEq.PICO -> Triple("Campana", "Sube o baja solo alrededor de una frecuencia", "M2 13h7c3 0 3-9 6-9s3 9 6 9h7")
    TipoFiltroEq.SHELF_BAJO -> Triple("Graves", "Low shelf: todo lo que está por debajo", "M2 4h8c5 0 5 9 10 9h8")
    TipoFiltroEq.SHELF_ALTO -> Triple("Agudos", "High shelf: todo lo que está por encima", "M2 13h8c5 0 5-9 10-9h8")
    TipoFiltroEq.PASO_BAJO -> Triple("P. bajo", "Paso bajo: corta los agudos", "M2 6h14c6 0 8 4 11 10")
    TipoFiltroEq.PASO_ALTO -> Triple("P. alto", "Paso alto: corta los graves", "M3 16C6 10 8 6 14 6h14")
    TipoFiltroEq.PASO_BANDA -> Triple("P. banda", "Paso banda: deja solo lo que está alrededor", "M3 16C9 16 9 4 15 4s6 12 12 12")
    TipoFiltroEq.NOTCH -> Triple("Notch", "Quita una frecuencia muy angosta, como un zumbido", "M2 5h9c3 0 3 11 4 11s1-11 4-11h9")
    TipoFiltroEq.PASO_TODO -> Triple("P. todo", "Paso todo: no cambia el volumen, solo la fase", "M2 9h26M11 5l8 8")
}

@Composable
private fun Parametrico(perfil: PerfilEq, onCambio: (PerfilEq) -> Unit) {
    var abierto by rememberSaveable { mutableIntStateOf(0) }
    val i = abierto.coerceAtMost(perfil.bandas.lastIndex)
    val banda = perfil.bandas.getOrNull(i)
    val c = MaterialTheme.colorScheme
    fun cambiar(b: BandaEq) { EditorEq.cambiarBanda(perfil, i, b).valor?.let(onCambio) }

    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        perfil.bandas.forEachIndexed { n, b ->
            val elegido = n == i
            val forma = RoundedCornerShape(if (elegido) 22.dp else 12.dp)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(44.dp).presionable(onClick = { abierto = n }, forma = forma).background(if (elegido) c.primary else colorSobreTarjeta(), forma)
                    .semantics { selected = elegido; role = Role.Tab; contentDescription = "Filtro ${n + 1}" }.alpha(if (b.activa) 1f else 0.5f)
            ) { Text("${n + 1}", color = if (elegido) c.onPrimary else c.onSurface, fontWeight = FontWeight.Bold) }
        }
        if (perfil.bandas.size < MAX_BANDAS_EQ) FilledTonalButton(
            { EditorEq.agregarBanda(perfil).valor?.let { abierto = it.bandas.lastIndex; onCambio(it) } }, Modifier.height(44.dp),
            contentPadding = ButtonDefaults.TextButtonContentPadding
        ) { Text(if (perfil.bandas.isEmpty()) "+ Agregar un filtro" else "+", fontWeight = FontWeight.Bold) }
    }
    if (banda == null) {
        Nota("Sin filtros. Agrega hasta $MAX_BANDAS_EQ, o importa los de tus audífonos.")
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Filtro ${i + 1} de ${perfil.bandas.size}", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        TextButton({ EditorEq.quitarBanda(perfil, i).valor?.let { abierto = maxOf(0, i - 1); onCambio(it) } }) { Text("Quitar", color = c.error, fontWeight = FontWeight.Bold) }
        Interruptor(banda.activa, { cambiar(banda.copy(activa = it)) }, Modifier.semantics { contentDescription = "Filtro ${i + 1} encendido" })
    }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        TipoFiltroEq.entries.chunked(4).forEach { fila ->
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                fila.forEach { t -> BotonTipo(t, t == banda.tipo, Modifier.weight(1f)) { EditorEq.cambiarTipo(perfil, i, t).valor?.let(onCambio) } }
            }
        }
    }
    Text(fichaDe(banda.tipo).second, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, textAlign = TextAlign.Center)
    Deslizador("Frecuencia", if (banda.frecuenciaHz < 1000) "${textoHzCorto(banda.frecuenciaHz)} Hz" else "${textoHzCorto(banda.frecuenciaHz).dropLast(1)} kHz", lugarDeHz(banda.frecuenciaHz), 0f..1f) {
        cambiar(banda.copy(frecuenciaHz = hzDeLugar(it)))
    }
    val tope = GANANCIA_PARAMETRICO_MAX_DB.toFloat()
    Deslizador("Ganancia", if (banda.tipo.usaGanancia) textoDbCorto(banda.gananciaDb) + " dB" else "No aplica", banda.gananciaDb.toFloat(), -tope..tope, habilitado = banda.tipo.usaGanancia) {
        cambiar(banda.copy(gananciaDb = Math.round(it * 2) / 2.0))
    }
    // Un shelf importado puede venir con pendiente en vez de Q: al mover el ancho pasa a Q
    Deslizador("Q (ancho)", banda.pendiente?.let { "pendiente ${textoQ(it)}" } ?: textoQ(banda.q), lugarDeQ(banda.q, banda.tipo.qMax), 0f..1f) {
        cambiar(banda.copy(q = qDeLugar(it, banda.tipo.qMax), pendiente = null))
    }
}

private fun textoQ(q: Double) = String.format(java.util.Locale.US, "%.2f", q)

@Composable
private fun BotonTipo(t: TipoFiltroEq, elegido: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val (nombre, _, dibujo) = fichaDe(t)
    val color = if (elegido) c.onPrimary else c.onSurface
    val forma = RoundedCornerShape(if (elegido) 20.dp else 10.dp)
    val trazo = remember(t) { PathParser().parsePathString(dibujo).toPath() }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        modifier = modifier.height(58.dp).presionable(onClick = onClick, forma = forma).background(if (elegido) c.primary else colorSobreTarjeta(), forma)
            .semantics(mergeDescendants = true) { selected = elegido; role = Role.RadioButton }
    ) {
        Canvas(Modifier.size(30.dp, 18.dp)) {
            scale(density, density, androidx.compose.ui.geometry.Offset.Zero) { drawPath(trazo, color, style = Stroke(2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
        }
        Text(nombre, color = color, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun Deslizador(titulo: String, valor: String, posicion: Float, rango: ClosedFloatingPointRange<Float>, habilitado: Boolean = true, onCambio: (Float) -> Unit) {
    Column(Modifier.alpha(if (habilitado) 1f else 0.4f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(titulo, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            ValorEnPastilla(valor)
        }
        Slider(posicion.coerceIn(rango), onCambio, Modifier.semantics { contentDescription = "$titulo: $valor" }, enabled = habilitado, valueRange = rango)
    }
}

// ---------- Al final: cuántos hay ----------

@Composable
private fun TusEcualizadores(r: ResumenEq, onVer: () -> Unit, onRestablecer: () -> Unit) {
    TarjetaEq(activo = true) {
        Text("Tus ecualizadores", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Row {
            listOf(
                Triple(r.perfiles.size, "perfil", "perfiles"), Triple(r.cuantos(FuenteEq.CANCION), "canción", "canciones"),
                Triple(r.cuantos(FuenteEq.ALBUM), "álbum", "álbumes"), Triple(r.cuantos(FuenteEq.PLAYLIST), "lista", "listas")
            ).forEach { (n, uno, varios) ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("$n", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text(if (n == 1) uno else varios, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
        }
        Nota("Los perfiles que tienes guardados, y cuántas canciones, álbumes y listas tienen su propio EQ.")
        r.cuantos(FuenteEq.DISPOSITIVO).takeIf { it > 0 }?.let { Nota("También ${contar(it, "dispositivo", "dispositivos")}, desde Sonido › Mis dispositivos.") }
        BotonTonal("Ver todos", onClick = onVer)
        BotonReiniciar("Restablecer todos los EQ", Modifier, onClick = onRestablecer)
    }
}
