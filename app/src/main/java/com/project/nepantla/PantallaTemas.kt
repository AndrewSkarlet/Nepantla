package com.project.nepantla

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

// ---------- Ajustes › Extensiones y temas ----------

private const val TEMA_NUEVO = "tema { version: 1; nombre: \"Mi tema\"; }\ncolor { acento: #FFB951; }\nnoche { fondo: #15110C; tarjetas: #2B241C; texto: #F0E0CF; }\n"

@Composable
internal fun AjustesTemas() {
    val context = LocalContext.current
    val alcance = rememberCoroutineScope()
    // Lo que se edita es su texto: así los controles y el código son lo mismo, y cerrar la hoja sin querer no lo pierde
    var borrador by rememberSaveable { mutableStateOf<String?>(null) }
    var claveAntes by rememberSaveable { mutableStateOf<String?>(null) }
    var editando by rememberSaveable { mutableStateOf(false) }
    var opciones by remember { mutableStateOf<TemaPropio?>(null) }
    var borrando by remember { mutableStateOf<TemaPropio?>(null) }
    var abierto by remember { mutableStateOf<LecturaTema.Bien?>(null) }
    var porExportar by remember { mutableStateOf<TemaPropio?>(null) }
    fun avisar(t: String) = Toast.makeText(context, t, Toast.LENGTH_LONG).show()
    fun poner(t: TemaPropio?) { if (t?.clave != TemasUsuario.elegido?.clave) CambioDeTema.con(context) { TemasUsuario.elegir(t) } }
    fun editar(texto: String, clave: String?) { borrador = texto; claveAntes = clave; editando = true }

    val abrir = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) alcance.launch {
            when (val l = TemasUsuario.abrir(context, uri)) {
                is LecturaTema.Bien -> abierto = l
                is LecturaTema.Mal -> avisar(l.porQue)
            }
        }
    }
    val exportar = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val t = porExportar
        porExportar = null
        if (uri != null && t != null) alcance.launch { avisar(if (TemasUsuario.exportar(context, t, uri)) "Tema guardado" else "No se pudo guardar el tema") }
    }

    TemasUsuario.elegido?.let { Column(Modifier.padding(horizontal = 16.dp, vertical = MARGEN_DE_BLOQUE)) { VistaPreviaTema(it) } }
    if (TemasUsuario.elegido?.modo == ModoDeTema.NOCHE) GrupoDeFilas { fila("claro") { InterruptorModoClaro() } }

    @Composable
    fun FilaTema(t: TemaPropio) = FilaAjuste(t.nombre, t.autor.ifEmpty { null }?.let { "De $it" }, onClick = { poner(t) }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (TemasUsuario.elegido?.clave == t.clave) Elegido()
            ColoresDeTema(t)
            IconButton({ opciones = t }) { Icon(painterResource(R.drawable.ic_more_vert), "Opciones de ${t.nombre}") }
        }
    }
    val propios = TemasUsuario.guardados
    GrupoDeFilas {
        fila("ninguno") { FilaAjuste(SIN_TEMA, "El aspecto de la app", onClick = { poner(null) }) { if (TemasUsuario.elegido == null) Elegido() } }
        TemasUsuario.sinTapar(listOf(TEMA_ZOE)).forEach { t -> fila(t.clave) { FilaTema(t) } }
    }
    SeccionDeFilas("Tus temas") { propios.forEach { t -> fila(t.clave) { FilaTema(t) } } }
    SeccionDeFilas("Variantes") { TemasUsuario.sinTapar(VARIANTES).forEach { t -> fila(t.clave) { FilaTema(t) } } }
    SeccionDeFilas("Sencillos") { TemasUsuario.sinTapar(TEMAS_DE_MUESTRA).forEach { t -> fila(t.clave) { FilaTema(t) } } }
    SeccionDeFilas("Más temas") {
        if (borrador != null) fila("seguir") { FilaAjuste("Seguir editando", "Un tema que no has guardado", icono = R.drawable.ic_edit, onClick = { editando = true }) }
        fila("crear") { FilaAjuste("Crear un tema", "Con controles o escribiéndolo, como CSS", icono = R.drawable.ic_add, onClick = { editar(TEMA_NUEVO, null) }) }
        // Ninguna app de archivos conoce el tipo de un .neptema
        fila("abrir") { FilaAjuste("Abrir un tema", "Un archivo $EXTENSION_TEMA de alguien más", icono = R.drawable.ic_folder, onClick = { abrir.launch(arrayOf("*/*")) }) }
    }
    TarjetaFuncion("Qué puede hacer un tema") {
        Parrafo("Cambia colores, fondo, letra, esquinas, la portada, el reproductor, los álbumes, el mini reproductor y la barra de abajo, y puede traer su propia fuente. No lleva programas ni enlaces: uno ajeno no puede leer tu música ni conectarse a internet.")
        Parrafo("Los tuyos se guardan también en tus respaldos .nep.")
    }

    opciones?.let { t ->
        val propio = t in propios
        HojaConTitulo(t.nombre, t.autor.ifEmpty { null }?.let { "De $it" }, onCerrar = { opciones = null }) {
            GrupoDeFilas(lados = 0.dp) {
                fila("editar") {
                    FilaAjuste(if (propio) "Editar" else "Hacer una copia y editarla", icono = R.drawable.ic_edit, onClick = {
                        opciones = null
                        if (propio) editar(t.aTexto(), t.clave) else editar(t.copy(nombre = "${t.nombre} 2", autor = "").aTexto(), null)
                    })
                }
                fila("compartir") {
                    FilaAjuste("Compartir", icono = R.drawable.ic_share, onClick = {
                        opciones = null
                        runCatching { TemasUsuario.compartir(context, t) }.onFailure { avisar("No se pudo compartir el tema") }
                    })
                }
                fila("exportar") { FilaAjuste("Guardar en un archivo", icono = R.drawable.ic_file_upload, onClick = { opciones = null; porExportar = t; exportar.launch(nombreDeArchivoTema(t)) }) }
                if (propio) fila("borrar") { FilaAjuste("Borrar", icono = R.drawable.ic_delete, onClick = { opciones = null; borrando = t }) }
            }
        }
    }
    borrando?.let { t ->
        DialogoPregunta("¿Borrar «${t.nombre}»?", "Se quita de este teléfono. Si es el que está puesto, vuelve $SIN_TEMA.", "Borrar", "Cancelar", peligro = true, onRechazar = { borrando = null }) {
            borrando = null
            if (TemasUsuario.elegido?.clave == t.clave) CambioDeTema.con(context) { TemasUsuario.borrar(t) } else TemasUsuario.borrar(t)
        }
    }
    abierto?.let { l ->
        val t = l.tema
        HojaConTitulo(t.nombre, t.autor.ifEmpty { null }?.let { "De $it" }, onCerrar = { abierto = null }, completa = true) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                VistaPreviaTema(t)
                if (propios.any { it.clave == t.clave }) Text("Ya tienes uno que se llama igual: lo reemplaza.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                LoSaltado(l.saltado)
                Button({
                    if (TemasUsuario.guardar(t)) { abierto = null; CambioDeTema.con(context) { TemasUsuario.elegir(t) } } else avisar("Ya tienes demasiados temas. Borra alguno")
                }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Agregar y usar", fontWeight = FontWeight.Bold) }
            }
        }
    }
    val texto = borrador
    if (editando && texto != null) EditorDeTema(texto, onTexto = { borrador = it }, onCerrar = { editando = false }) { t ->
        // Otro que ya se llamaba así no se pisa sin avisar
        if (t.clave != claveAntes && propios.any { it.clave == t.clave }) avisar("Ya tienes un tema que se llama «${t.nombre}». Ponle otro nombre")
        else if (TemasUsuario.guardar(t, propios.firstOrNull { it.clave == claveAntes })) { editando = false; borrador = null; CambioDeTema.con(context) { TemasUsuario.elegir(t) } }
        else avisar("Ya tienes demasiados temas. Borra alguno")
    }
}

// Solo con un tema que es siempre de noche (`modo: noche`)
@Composable
internal fun InterruptorModoClaro() {
    val context = LocalContext.current
    val tema = TemasUsuario.elegido ?: return
    FilaInterruptor(
        "Modo claro", if (TemasUsuario.claro) "«${tema.nombre}» se ve claro" else "«${tema.nombre}» es siempre oscuro. Enciéndelo para verlo claro",
        TemasUsuario.claro, icono = R.drawable.ic_image
    ) { si -> CambioDeTema.con(context) { TemasUsuario.cambiarClaro(si) } }
}

@Composable
private fun Elegido() = Icon(painterResource(R.drawable.ic_check), "Elegido", tint = MaterialTheme.colorScheme.primary)

@Composable
private fun LoSaltado(saltado: List<String>) {
    if (saltado.isEmpty()) return
    val resto = saltado.size - 5
    Text(
        "Esto no se entendió y se saltó: ${saltado.take(5).joinToString(", ")}${if (resto > 0) " y $resto más" else ""}.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun ColoresDeTema(t: TemaPropio) {
    // Como se vería al ponerlo
    val oscuro = modoConTema(PreferenciasVisuales.tema, t, TemasUsuario.claro).oscuro(androidx.compose.foundation.isSystemInDarkTheme())
    val p = t.paleta(oscuro)
    val colores = listOfNotNull(p.fondo.firstOrNull(), p.tarjetas, p.acento, p.secundario).take(3)
    Row(Modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
        colores.forEach { Box(Modifier.size(22.dp).background(Color(it), CircleShape).border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)) }
    }
}

// ---------- Vista previa ----------

// De noche y de día a la vez, con los mismos cálculos que la app
@Composable
private fun VistaPreviaTema(t: TemaPropio) = Row(
    Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "Vista previa de ${t.nombre}, de noche y de día" }, horizontalArrangement = Arrangement.spacedBy(8.dp)
) {
    CuadroDePrueba(t, true, Modifier.weight(1f))
    CuadroDePrueba(t, false, Modifier.weight(1f))
}

@Composable
private fun CuadroDePrueba(t: TemaPropio, oscuro: Boolean, modifier: Modifier) {
    // Sin acento propio lo pone la portada: aquí, el que haya ahora
    val semilla = t.paleta(oscuro).acento?.let(::Color) ?: MaterialTheme.colorScheme.primary
    val c = remember(t, oscuro, semilla, PreferenciasVisuales.color, PreferenciasVisuales.intensidad) {
        val base = if (oscuro) darkColorScheme() else lightColorScheme()
        conTema(esquemaDeColor(semilla, base, oscuro), oscuro, t, semilla) { esquemaDeColor(it, base, oscuro) }
    }
    val fondo = fondoCompletoDeTema(t, oscuro, c.onSurface, 1f)
    val letra = letraDeTema(t, letraDeLaApp())
    fun forma(normal: Int) = RoundedCornerShape((normal * (t.esquinas ?: 24) / 24f).dp)
    Column(
        modifier.clip(forma(24)).background(c.background).then(fondo?.let { Modifier.background(it.fondo) } ?: Modifier).border(1.dp, c.outlineVariant, forma(24)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(if (oscuro) "Noche" else "Día", style = letra.titleSmall, color = c.primary)
        Column(Modifier.fillMaxWidth().clip(forma(16)).background(if (oscuro) c.surfaceContainerHighest else c.surfaceContainerHigh).padding(10.dp)) {
            Text("Canción", style = letra.bodyLarge, color = c.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Artista", style = letra.bodyMedium, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val r = t.reproductor
        fun tinta(x: TintaTema?) = if (x == TintaTema.TEXTO) c.onSurface else c.primary
        BarraOndulada(
            0.45f, animar = false, colorActivo = tinta(r.colorBarra), colorFondo = c.onSurface.copy(alpha = 0.22f), modifier = Modifier.fillMaxWidth().height(18.dp),
            grosor = (r.grosor ?: 4).dp, amplitudMax = 0.dp, indicador = r.indicador ?: IndicadorTema.RAYA
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            val fuerte = if (r.controles == ControlesTema.SUELTOS) tinta(r.colorBoton) else c.primary
            if (r.controles == ControlesTema.SUELTOS && r.boton == BotonTema.SOLO) Icon(painterResource(R.drawable.ic_play), null, Modifier.size(34.dp), tint = fuerte)
            else Box(Modifier.size(34.dp).background(fuerte, CircleShape), contentAlignment = Alignment.Center) { Icon(painterResource(R.drawable.ic_play), null, Modifier.size(18.dp), tint = Color(textoSobre(fuerte.toArgb()))) }
            Box(Modifier.size(22.dp).background(c.secondary, CircleShape))
            Box(Modifier.size(22.dp).background(c.tertiary, CircleShape))
        }
    }
}

// ---------- Editor ----------

@Composable
private fun EditorDeTema(texto: String, onTexto: (String) -> Unit, onCerrar: () -> Unit, onGuardar: (TemaPropio) -> Unit) {
    var pestana by rememberSaveable { mutableIntStateOf(0) }
    val lectura = remember(texto) { leerTema(texto) }
    val tema = (lectura as? LecturaTema.Bien)?.tema
    HojaConTitulo("Tu tema", onCerrar = onCerrar, completa = true) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (tema != null) VistaPreviaTema(tema)
            GrupoConectado(listOf("Controles", "Código"), pestana, { pestana = it })
            if (lectura is LecturaTema.Mal) Text(lectura.porQue, color = MaterialTheme.colorScheme.error)
            if (lectura is LecturaTema.Bien) LoSaltado(lectura.saltado)
            if (pestana == 1) OutlinedTextField(
                texto, { if (it.length <= MAXIMO_TEMA) onTexto(it) }, Modifier.fillMaxWidth().heightIn(min = 240.dp),
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace), shape = RoundedCornerShape(16.dp)
            )
            else if (tema != null) ControlesDeTema(tema) { onTexto(it.aTexto()) }
            else Parrafo("Corrige el código para volver a usar los controles.")
            Button({ tema?.let(onGuardar) }, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = tema != null) { Text("Guardar y usar", fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
private fun ControlesDeTema(t: TemaPropio, onCambio: (TemaPropio) -> Unit) {
    // Aparte del tema, que les quita los espacios del final: no se podría escribir la siguiente palabra
    var nombre by remember { mutableStateOf(t.nombre) }
    var autor by remember { mutableStateOf(t.autor) }
    OutlinedTextField(nombre, { nombre = it; onCambio(t.copy(nombre = it)) }, Modifier.fillMaxWidth(), label = { Text("Nombre") }, singleLine = true)
    OutlinedTextField(autor, { autor = it; onCambio(t.copy(autor = it)) }, Modifier.fillMaxWidth(), label = { Text("Autor (opcional)") }, singleLine = true)

    @Composable
    fun acentos(p: PaletaTema, cambiar: (PaletaTema) -> Unit) {
        FilaColor("Acento", "Botones y títulos. Sin él, el color de la portada", p.acento) { cambiar(p.copy(acento = it)) }
        FilaColor("Secundario", null, p.secundario) { cambiar(p.copy(secundario = it)) }
        FilaColor("Terciario", null, p.terciario) { cambiar(p.copy(terciario = it)) }
    }
    @Composable
    fun superficies(p: PaletaTema, cambiar: (PaletaTema) -> Unit) {
        FilaColor("Fondo", if (p.fondo.size > 1) "Un degradado: cámbialo en Código" else null, p.fondo.firstOrNull()) { cambiar(p.copy(fondo = listOfNotNull(it))) }
        FilaColor("Tarjetas", null, p.tarjetas) { cambiar(p.copy(tarjetas = it)) }
        FilaColor("Texto", null, p.texto) { cambiar(p.copy(texto = it)) }
    }
    GrupoDeFilas(lados = 0.dp) { fila("modo") { Eleccion("Modo", t.modo) { onCambio(t.copy(modo = it)) } } }
    GrupoDeFilas(lados = 0.dp) { fila("color") { acentos(t.color) { onCambio(t.copy(color = it)) } } }
    Text("De noche", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    GrupoDeFilas(lados = 0.dp) { fila("noche") { superficies(t.noche) { onCambio(t.copy(noche = it)) } } }
    Text("De día", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    GrupoDeFilas(lados = 0.dp) { fila("dia") { superficies(t.dia) { onCambio(t.copy(dia = it)) } } }

    Text("Letra", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    // En dos: las cinco juntas no caben en un teléfono angosto. Sin escoger, la que tenga la app
    val letra = t.letra ?: if (PreferenciasVisuales.letra == LetraApp.SISTEMA) LetraTema.SISTEMA else LetraTema.GOOGLE_SANS
    for (l in listOf(LetraTema.entries.take(2), LetraTema.entries.drop(2))) GrupoConectado(l.map { it.titulo }, l.indexOf(letra), { onCambio(t.copy(letra = l[it])) })
    GrupoDeFilas(lados = 0.dp) {
        fila("fuente") { FuentePropia(t) { onCambio(t.copy(fuente = it)) } }
        fila("tamano") { BarraDeTema("Tamaño", "%", t.tamano ?: 100, TAMANOS_TEMA, 5) { onCambio(t.copy(tamano = it)) } }
    }
    Subtitulo("Formas y portada de fondo")
    GrupoDeFilas(lados = 0.dp) {
        fila("esquinas") { BarraDeTema("Esquinas", "", t.esquinas ?: 24, ESQUINAS_TEMA, 2) { onCambio(t.copy(esquinas = it)) } }
        fila("velo") { BarraDeTema("Velo", "%", t.velo ?: 55, VELOS_TEMA, 5) { onCambio(t.copy(velo = it)) } }
        fila("desenfoque") { BarraDeTema("Desenfoque", "", t.desenfoque ?: 60, DESENFOQUES_TEMA, 5) { onCambio(t.copy(desenfoque = it)) } }
    }

    val r = t.reproductor
    fun rep(n: ReproductorTema) = onCambio(t.copy(reproductor = n))
    val sueltos = r.controles == ControlesTema.SUELTOS
    Subtitulo("Barra de reproducción")
    GrupoDeFilas(lados = 0.dp) {
        fila("barra") { Eleccion("Barra", r.barra) { rep(r.copy(barra = it)) } }
        fila("indicador") { Eleccion("Indicador", r.indicador) { rep(r.copy(indicador = it)) } }
        fila("color-barra") { Eleccion("Color", r.colorBarra) { rep(r.copy(colorBarra = it)) } }
        fila("grosor") { BarraDeTema("Grosor", "", r.grosor ?: 4, GROSORES_TEMA, 1) { rep(r.copy(grosor = it)) } }
    }
    Subtitulo("Reproductor")
    GrupoDeFilas(lados = 0.dp) {
        fila("portada") { Eleccion("Portada", r.portada) { rep(r.copy(portada = it)) } }
        if (r.portada == PortadaTema.TARJETA) fila("pausa") { Eleccion("Portada en pausa", r.pausa) { rep(r.copy(pausa = it)) } }
        fila("fondo") { Eleccion("Fondo", r.fondo) { rep(r.copy(fondo = it)) } }
        fila("titulo") { Eleccion("Título", r.titulo) { rep(r.copy(titulo = it)) } }
        fila("insignia") { FilaInterruptor("Insignia de calidad", null, r.insignia != false) { rep(r.copy(insignia = it)) } }
        fila("controles") { Eleccion("Controles", r.controles) { rep(r.copy(controles = it)) } }
        if (sueltos) {
            fila("boton") { Eleccion("Botón de reproducir", r.boton) { rep(r.copy(boton = it)) } }
            fila("color-boton") { Eleccion("Color del botón", r.colorBoton) { rep(r.copy(colorBoton = it)) } }
            fila("aleatorio") { Eleccion("Aleatorio y repetir", r.aleatorio) { rep(r.copy(aleatorio = it)) } }
        }
    }
    val a = t.album
    fun alb(n: AlbumTema) = onCambio(t.copy(album = n))
    Subtitulo("Álbumes y listas")
    GrupoDeFilas(lados = 0.dp) {
        fila("portada") { BarraDeTema("Tamaño de la portada", "%", a.portada ?: 72, PORTADAS_ALBUM_TEMA, 2) { alb(a.copy(portada = it)) } }
        fila("esquinas") { BarraDeTema("Esquinas de la portada", "", a.esquinas ?: 36, ESQUINAS_PORTADA_ALBUM_TEMA, 2) { alb(a.copy(esquinas = it)) } }
        fila("fondo") { Eleccion("Fondo", a.fondo) { alb(a.copy(fondo = it)) } }
        fila("titulo") { Eleccion("Título", a.titulo) { alb(a.copy(titulo = it)) } }
        fila("botones") { Eleccion("Botones", a.botones) { alb(a.copy(botones = it)) } }
        fila("filas") { Eleccion("Canciones", a.filas) { alb(a.copy(filas = it)) } }
        fila("numeros") { FilaInterruptor("Números", null, a.numeros != false) { alb(a.copy(numeros = it)) } }
        fila("duracion") { FilaInterruptor("Duración", null, a.duracion != false) { alb(a.copy(duracion = it)) } }
    }
    val m = t.mini
    Subtitulo("Mini reproductor")
    GrupoDeFilas(lados = 0.dp) {
        fila("estilo") { Eleccion("Estilo", m.estilo) { onCambio(t.copy(mini = m.copy(estilo = it))) } }
        fila("barra") { Eleccion("Barra", m.barra) { onCambio(t.copy(mini = m.copy(barra = it))) } }
        fila("botones") { Eleccion("Botones", m.botones) { onCambio(t.copy(mini = m.copy(botones = it))) } }
        fila("esquinas") { BarraDeTema("Esquinas", "", m.esquinas ?: if (m.estilo == EstiloMiniTema.PEGADO) 0 else 28, ESQUINAS_TEMA, 2) { onCambio(t.copy(mini = m.copy(esquinas = it))) } }
    }
    val n = t.navegacion
    Subtitulo("Barra de abajo")
    GrupoDeFilas(lados = 0.dp) {
        fila("estilo") { Eleccion("Estilo", n.estilo) { onCambio(t.copy(navegacion = n.copy(estilo = it))) } }
        fila("color") { Eleccion("Color de la pestaña abierta", n.color) { onCambio(t.copy(navegacion = n.copy(color = it))) } }
        fila("etiquetas") { FilaInterruptor("Nombres", null, n.etiquetas != false) { onCambio(t.copy(navegacion = n.copy(etiquetas = it))) } }
        fila("indicador") { FilaInterruptor("Fondo de la pestaña abierta", null, n.indicador != false) { onCambio(t.copy(navegacion = n.copy(indicador = it))) } }
    }
}

@Composable
private fun Subtitulo(texto: String) = Text(texto, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

// `actual` null: como viene, que es la primera
@Composable
private inline fun <reified E> Eleccion(titulo: String, actual: E?, crossinline onCambio: (E) -> Unit) where E : Enum<E>, E : OpcionTema {
    val todas = remember { enumValues<E>().toList() }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp)) {
        Text(titulo, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        GrupoConectado(todas.map { it.titulo }, actual?.ordinal ?: 0, { onCambio(todas[it]) }, fondoSinElegir = colorSobreTarjeta())
    }
}

@Composable
private fun FuentePropia(t: TemaPropio, onCambio: (String?) -> Unit) {
    val context = LocalContext.current
    val alcance = rememberCoroutineScope()
    val cambiar by rememberUpdatedState(onCambio)
    val elegir = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) alcance.launch {
            val (huella, porQue) = FuentesTema.elegir(context, uri)
            if (huella != null) cambiar(huella) else Toast.makeText(context, porQue, Toast.LENGTH_LONG).show()
        }
    }
    val detalle = when {
        t.fuente == null -> "Un archivo .ttf u .otf, de hasta ${MAXIMO_FUENTE / 1_000_000} MB"
        FuentesTema.familia(t.fuente) == null -> "No está en este teléfono: vuelve a elegirla"
        else -> "Puesta. Va dentro del tema: compártelo solo si su licencia lo permite"
    }
    // Los nombres de tipo de las fuentes cambian de un teléfono a otro
    FilaAjuste("Fuente propia", detalle, onClick = { elegir.launch(arrayOf("*/*")) }) {
        if (t.fuente != null) IconButton({ onCambio(null) }) { Icon(painterResource(R.drawable.ic_delete), "Quitar la fuente") }
    }
}

@Composable
private fun BarraDeTema(titulo: String, unidad: String, valor: Int, rango: IntRange, paso: Int, onCambio: (Int) -> Unit) =
    // Como las de «Velocidad y tono»
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(titulo, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            ValorEnPastilla("$valor$unidad")
        }
        Spacer(Modifier.height(8.dp))
        Slider(
            valor.toFloat(), { v -> (rango.first + Math.round((v - rango.first) / paso) * paso).let { if (it != valor) onCambio(it) } },
            Modifier.semantics { contentDescription = "$titulo: $valor$unidad" }, valueRange = rango.first.toFloat()..rango.last.toFloat(),
            steps = (rango.last - rango.first) / paso - 1
        )
    }

@Composable
private fun FilaColor(titulo: String, detalle: String?, color: Int?, onCambio: (Int?) -> Unit) {
    var eligiendo by remember { mutableStateOf(false) }
    FilaAjuste(titulo, listOfNotNull(color?.let(::hexDe) ?: "El de Nepantla", detalle).joinToString(" · "), onClick = { eligiendo = true }) {
        Box(Modifier.size(32.dp).background(color?.let(::Color) ?: Color.Transparent, CircleShape).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape))
    }
    if (eligiendo) SelectorDeColor(titulo, color ?: MaterialTheme.colorScheme.primary.toArgb(), onCerrar = { eligiendo = false }) { onCambio(it); eligiendo = false }
}

@Composable
private fun SelectorDeColor(titulo: String, inicial: Int, onCerrar: () -> Unit, onListo: (Int?) -> Unit) {
    val hsv = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(inicial, it) } }
    // Los tres por separado: pasando por el color, en negro o en gris se perdería el tono
    var tono by remember { mutableFloatStateOf(hsv[0]) }
    var saturacion by remember { mutableFloatStateOf(hsv[1]) }
    var brillo by remember { mutableFloatStateOf(hsv[2]) }
    var hex by remember { mutableStateOf(hexDe(inicial)) }
    val elegido = colorDeHex(hex)
    fun mover() { hex = hexDe(android.graphics.Color.HSVToColor(floatArrayOf(tono, saturacion, brillo))) }
    AlertDialog(
        onDismissRequest = onCerrar,
        title = { BarrasDeHoja(ajustarBordes = false); Text(titulo) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(52.dp).background(elegido?.let(::Color) ?: Color.Transparent, CircleShape).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape))
                    Spacer(Modifier.width(12.dp))
                    OutlinedTextField(
                        hex, { t ->
                            hex = t.take(7)
                            colorDeHex(hex)?.let { c -> android.graphics.Color.colorToHSV(c, hsv); tono = hsv[0]; saturacion = hsv[1]; brillo = hsv[2] }
                        }, singleLine = true, isError = elegido == null, label = { Text("Código") }
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text("Tono"); Slider(tono, { tono = it; mover() }, Modifier.semantics { contentDescription = "Tono" }, valueRange = 0f..360f)
                Text("Saturación"); Slider(saturacion, { saturacion = it; mover() }, Modifier.semantics { contentDescription = "Saturación" })
                Text("Brillo"); Slider(brillo, { brillo = it; mover() }, Modifier.semantics { contentDescription = "Brillo" })
            }
        },
        confirmButton = { TextButton({ onListo(elegido) }, enabled = elegido != null) { Text("Usar") } },
        dismissButton = { TextButton({ onListo(null) }) { Text("El de Nepantla") } }
    )
}
