package com.project.nepantla

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------- Las hojas del ecualizador: perfiles, importar, guardar y todos los que hay (Interfaz 1.2.0 #19) ----------

@Composable
private fun Hoja(titulo: String, subtitulo: String? = null, onCerrar: () -> Unit, contenido: @Composable ColumnScope.() -> Unit) =
    HojaConTitulo(titulo, subtitulo, onCerrar = onCerrar, completa = true) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = contenido)
    }

@Composable
private fun Ayuda(texto: String, error: Boolean = false) = Text(
    texto, style = MaterialTheme.typography.bodyMedium, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = 4.dp)
)

// `elegido`: el que está puesto, sin cambios. onElegir(null) = sin el suyo
@Composable
fun HojaPerfilesEq(resumen: ResumenEq, elegido: Long?, nivel: FuenteEq, onElegir: (PerfilGuardado?) -> Unit, onCerrar: () -> Unit) {
    val context = LocalContext.current
    val alcance = rememberCoroutineScope()
    var renombrando by remember { mutableStateOf<PerfilGuardado?>(null) }
    var borrando by remember { mutableStateOf<PerfilGuardado?>(null) }
    Hoja("Mis perfiles", onCerrar = onCerrar) {
        val total = resumen.perfiles.size + 1
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Column(Modifier.fillMaxWidth().clip(formaEnGrupo(0, total)).background(colorTarjeta())) {
                if (nivel == FuenteEq.GLOBAL) FilaAjuste("Sin ecualizador", "Tu música suena como viene", onClick = { onElegir(null) })
                else FilaAjuste(USAR_EL_GENERAL, "Se quita el suyo; ningún perfil se borra", onClick = { onElegir(null) })
            }
            resumen.perfiles.forEachIndexed { i, p ->
                Column(Modifier.fillMaxWidth().clip(formaEnGrupo(i + 1, total)).background(colorTarjeta())) {
                    FilaAjuste(p.nombre, resumen.usosDe(p.id), onClick = { onElegir(p) }) {
                        if (p.id == elegido) Icon(painterResource(R.drawable.ic_check), "Elegido", Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
                        MenuDePerfil(
                            p, onRenombrar = { renombrando = p }, onBorrar = { borrando = p },
                            onDuplicar = { alcance.launch { AlmacenEq.enHilo { AlmacenEq.perfiles(context).duplicar(p.id) } } },
                            onExportar = { alcance.launch { exportarPerfilEq(context, p) } }
                        )
                    }
                }
            }
        }
        if (resumen.perfiles.isEmpty()) Ayuda("Aún no hay perfiles. Ajusta el EQ y toca «Guardar perfil».")
    }
    renombrando?.let { p -> DialogoRenombrarEq(p) { renombrando = null } }
    borrando?.let { p ->
        val usos = resumen.usosDe(p.id)
        DialogoPregunta(
            "¿Borrar «${p.nombre}»?", if (usos == "Sin usar") "No se puede deshacer." else "Lo usa: $usos. Pasarán al ecualizador que siga. No se puede deshacer.",
            "Borrar", "Cancelar", peligro = true, onRechazar = { borrando = null }
        ) {
            borrando = null
            alcance.launch {
                AlmacenEq.enHilo { AlmacenEq.perfiles(context).borrar(p.id) }
                sincronizarGlobalEq(context)
            }
        }
    }
}

@Composable
private fun MenuDePerfil(p: PerfilGuardado, onRenombrar: () -> Unit, onDuplicar: () -> Unit, onExportar: () -> Unit, onBorrar: () -> Unit) {
    var abierto by remember { mutableStateOf(false) }
    // Al lado de la palomita, sin separarse del borde
    Box {
        IconButton({ abierto = true }) { Icon(painterResource(R.drawable.ic_more_vert), "Opciones de ${p.nombre}") }
        // El mismo menú flotante del álbum
        MenuFlotante(abierto, { abierto = false }) {
            ItemMenuFlotante("Renombrar", R.drawable.ic_edit) { abierto = false; onRenombrar() }
            ItemMenuFlotante("Duplicar", R.drawable.ic_content_copy) { abierto = false; onDuplicar() }
            ItemMenuFlotante("Exportar .txt", R.drawable.ic_file_upload) { abierto = false; onExportar() }
            SeparadorMenu()
            ItemMenuFlotante("Borrar", R.drawable.ic_delete, peligro = true) { abierto = false; onBorrar() }
        }
    }
}

private suspend fun exportarPerfilEq(context: Context, p: PerfilGuardado) {
    val archivo = withContext(Dispatchers.IO) {
        ContextoInforme.copiaTemporal(context, p.nombre.replace(Regex("[^\\p{L}\\p{N} ._()-]"), "_") + ".txt", ApoEq.exportar(p.perfil, p.nombre))
    }
    ContextoInforme.compartirArchivos(context, listOf(archivo), p.nombre, "Exportar «${p.nombre}»")
}

@Composable
private fun DialogoRenombrarEq(p: PerfilGuardado, onCerrar: () -> Unit) {
    val context = LocalContext.current
    val alcance = rememberCoroutineScope()
    var nombre by remember { mutableStateOf(p.nombre) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onCerrar, title = { BarrasDeHoja(ajustarBordes = false); Text("Renombrar perfil") }, text = { CampoNombre(nombre, error) { nombre = it; error = null } },
        confirmButton = {
            TextButton({
                alcance.launch {
                    val r = AlmacenEq.enHilo { AlmacenEq.perfiles(context).renombrar(p.id, nombre) }
                    if (r.ok) onCerrar() else error = r.errores.firstOrNull()?.mensaje
                }
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onCerrar) { Text("Cancelar") } }
    )
}

@Composable
private fun CampoNombre(nombre: String, error: String?, onCambio: (String) -> Unit) = OutlinedTextField(
    nombre, { onCambio(it.take(NOMBRE_EQ_MAX)) }, label = { Text("Nombre") }, placeholder = { Text("Ej. Mis audífonos") }, singleLine = true, shape = CircleShape,
    isError = error != null, supportingText = error?.let { { Text(it) } }, modifier = Modifier.fillMaxWidth()
)

// `actual`: el perfil del que salió lo que se ve; con su mismo nombre se actualiza
@Composable
fun HojaGuardarEq(
    nombreInicial: String, actual: PerfilGuardado?, usos: String?, conSalidas: Boolean,
    onGuardar: (String, DispositivoAudio?, alTerminar: (String?) -> Unit) -> Unit, onCerrar: () -> Unit
) {
    var nombre by rememberSaveable { mutableStateOf(nombreInicial.take(NOMBRE_EQ_MAX)) }
    var error by remember { mutableStateOf<String?>(null) }
    // Las salidas por las que ya sonó música. null = para toda la música
    val dispositivos = if (conSalidas) rememberMisDispositivos() else emptyList()
    var clave by rememberSaveable { mutableStateOf<String?>(null) }
    val dispositivo = dispositivos.firstOrNull { it.clave == clave }
    Hoja("Guardar perfil", onCerrar = onCerrar) {
        CampoNombre(nombre, error) { nombre = it; error = null }
        if (actual != null) Ayuda(
            if (claveNombreEq(nombre) == claveNombreEq(actual.nombre)) "Se actualiza «${actual.nombre}»" + (usos?.takeIf { it != "Sin usar" }?.let { ". También cambia donde se usa: $it" } ?: "")
            else "Se crea un perfil nuevo; «${actual.nombre}» se queda como está."
        )
        if (conSalidas) {
            Ayuda("Usar en")
            GrupoOpciones((listOf("Toda tu música") + dispositivos.map { it.nombre }).map { Opcion(it) }, dispositivos.indexOf(dispositivo) + 1) {
                clave = dispositivos.getOrNull(it - 1)?.clave
            }
            dispositivo?.let { Ayuda("Solo sonará con «${it.nombre}». Tu ecualizador general se queda como estaba.") }
        }
        BotonGrande("Guardar") { onGuardar(nombre, dispositivo) { error = it } }
    }
}

private const val EJEMPLO_APO = "Preamp: -6.1 dB\nFilter 1: ON LSC Fc 105 Hz Gain 5.5 dB Q 0.70\nFilter 2: ON PK Fc 220 Hz Gain -2.5 dB Q 1.00\n" +
    "Filter 3: ON PK Fc 3200 Hz Gain 4.0 dB Q 2.00\nFilter 4: ON HSC Fc 10000 Hz Gain -3.0 dB Q 0.70"
private const val MAX_BYTES_EQ = 256 * 1024

// Nombre y texto del archivo; null si no se pudo leer o es demasiado grande para ser un ecualizador
private fun leerArchivoEq(context: Context, uri: Uri): Pair<String?, String>? = runCatching {
    val nombre = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    val bytes = context.contentResolver.openInputStream(uri)?.use { e -> ByteArray(MAX_BYTES_EQ + 1).let { b -> var n = 0; while (n < b.size) { val k = e.read(b, n, b.size - n); if (k < 0) break; n += k }; b.copyOf(n) } }
    bytes?.takeIf { it.size <= MAX_BYTES_EQ }?.let { nombre?.substringBeforeLast('.') to it.toString(Charsets.UTF_8) }
}.getOrNull()

@Composable
fun HojaImportarEq(onImportado: (ImportacionEq, nombre: String?) -> Unit, onCerrar: () -> Unit) {
    val context = LocalContext.current
    val alcance = rememberCoroutineScope()
    var errores by remember { mutableStateOf(emptyList<String>()) }
    fun leer(texto: String, archivo: String?) {
        val r = ApoEq.importar(texto)
        val i = r.valor
        if (i == null) { errores = r.errores.map { it.mensaje }; return }
        i.avisos.firstOrNull()?.let { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_LONG).show() }
        onImportado(i, i.nombre ?: archivo)
    }
    val elegir = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) alcance.launch {
            val leido = withContext(Dispatchers.IO) { leerArchivoEq(context, uri) }
            if (leido == null) errores = listOf("No se pudo leer ese archivo.") else leer(leido.second, leido.first)
        }
    }
    Hoja("Importar ecualización", onCerrar = onCerrar) {
        Ayuda("Un archivo .txt con filtros ya hechos (formato Equalizer APO, como los ParametricEQ.txt de AutoEq para cada modelo de audífonos). Tu ajuste del modo gráfico se conserva.")
        // Algunos exploradores no reconocen los .txt como texto
        BotonGrande("Elegir archivo") { errores = emptyList(); runCatching { elegir.launch(arrayOf("text/plain", "application/octet-stream")) }.onFailure { errores = listOf("Este teléfono no tiene explorador de archivos.") } }
        BotonTonal("Probar con un ejemplo") { leer(EJEMPLO_APO, "Ejemplo importado") }
        errores.take(5).forEach { Ayuda(it, error = true) }
        if (errores.size > 5) Ayuda("Y ${errores.size - 5} problemas más.", error = true)
    }
}

private const val AUDIFONOS_A_LA_VISTA = 40

// onElegido: el ajuste de esa medición y el nombre del modelo
@Composable
fun HojaMisAudifonos(onElegido: (PerfilEq, String) -> Unit, onCerrar: () -> Unit) {
    val context = LocalContext.current
    // null = leyendo
    val catalogo by produceState<Result<CatalogoAudifonos>?>(null) {
        value = withContext(Dispatchers.IO) { runCatching { context.assets.open(ARCHIVO_AUDIFONOS).bufferedReader().useLines(CatalogoAudifonos::leer) } }
    }
    var buscado by rememberSaveable { mutableStateOf("") }
    var abierto by remember { mutableStateOf<String?>(null) }
    val lista = catalogo?.getOrNull()
    val hallados by produceState(emptyList<ModeloAudifonos>(), lista, buscado) { value = withContext(Dispatchers.Default) { lista?.buscar(buscado).orEmpty() } }
    fun elegir(m: ModeloAudifonos, medicion: MedicionAudifonos) {
        val a = medicion.ajuste()
        if (a.recortado) android.widget.Toast.makeText(context, "Pedía más de 15 dB en algún filtro: se quedó en 15.", android.widget.Toast.LENGTH_LONG).show()
        onElegido(a.perfil, limpiarNombreEq(m.nombre).take(NOMBRE_EQ_MAX))
    }
    Hoja("Mis audífonos", onCerrar = onCerrar) {
        Ayuda("Busca tu modelo y tócalo: se carga un ajuste hecho para él. Lo oyes al momento y puedes moverlo; con «Guardar perfil» se queda.")
        OutlinedTextField(
            buscado, { buscado = it; abierto = null }, label = { Text("Marca o modelo") }, placeholder = { Text("Ej. Moondrop Starfield") }, singleLine = true, shape = CircleShape,
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) }, modifier = Modifier.fillMaxWidth()
        )
        when {
            catalogo?.isFailure == true -> Ayuda("No se pudo abrir la lista de audífonos.", error = true)
            lista == null -> Ayuda("Abriendo la lista…")
            buscado.isBlank() -> Ayuda("Hay ${lista.modelos.size} modelos.")
            hallados.isEmpty() -> Ayuda("No está en la lista. Prueba solo con el modelo, sin la marca, o usa «Importar» si tienes su archivo.")
        }
        val visibles = hallados.take(AUDIFONOS_A_LA_VISTA)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            visibles.forEachIndexed { i, m ->
                Column(Modifier.fillMaxWidth().clip(formaEnGrupo(i, visibles.size)).background(colorTarjeta())) {
                    val varias = m.mediciones.size > 1
                    FilaAjuste(m.nombre, m.mediciones[0].fuente.texto, onClick = { elegir(m, m.mediciones[0]) }) {
                        if (varias) IconButton({ abierto = if (abierto == m.nombre) null else m.nombre }) {
                            Icon(painterResource(R.drawable.ic_expand_more), "Otras mediciones de ${m.nombre}")
                        }
                    }
                    if (varias && abierto == m.nombre) {
                        Ayuda("Otras personas también lo midieron. Arriba está la recomendada.")
                        m.mediciones.drop(1).forEach { o -> FilaAjuste(o.fuente.quien, o.fuente.texto, onClick = { elegir(m, o) }) }
                    }
                }
            }
        }
        if (hallados.size > visibles.size) Ayuda("Y ${hallados.size - visibles.size} más: escribe un poco más.")
        Ayuda("Los ajustes son de AutoEq, de Jaakko Pasanen, con mediciones de otras personas. Buscan un sonido parejo; no es un ajuste de la marca.")
    }
}

// Quién usa qué, para verlo y quitarlo
@Composable
fun HojaTodosLosEq(onQuitar: (ObjetivoEq) -> Unit, onCerrar: () -> Unit) {
    val context = LocalContext.current
    val cambios = rememberCambiosEq(AlmacenEq::generacion)
    val resumen by produceState<ResumenEq?>(null, cambios) { value = AlmacenEq.enHilo { AlmacenEq.edicion(context).resumen() } }
    val datos = remember { BibliotecaCompartida.de(context).estado.value.datos }
    val albumes = remember { datos.unicas.associate { it.claveAlbumEq to it.album } }
    val dispositivos = rememberMisDispositivos()
    val r = resumen
    Hoja("Todos los ecualizadores", r?.let { contar(it.perfiles.size, "perfil guardado", "perfiles guardados") }, onCerrar) {
        if (r == null) return@Hoja
        val todos = (r.usos.keys + AlmacenEq.conBorrador()).sortedBy { listOf(FuenteEq.GLOBAL, FuenteEq.DISPOSITIVO, FuenteEq.PLAYLIST, FuenteEq.CANCION, FuenteEq.ALBUM).indexOf(it.nivel) }
        if (todos.isEmpty()) Ayuda("Nada tiene ecualizador: todo suena como viene.")
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            todos.forEachIndexed { i, o ->
                val perfil = r.usos[o]?.let { id -> r.perfiles.firstOrNull { it.id == id }?.nombre }
                Column(Modifier.fillMaxWidth().clip(formaEnGrupo(i, todos.size)).background(colorTarjeta())) {
                    FilaAjuste(
                        when (o.nivel) {
                            FuenteEq.CANCION -> datos.porId[o.clave.toLong()]?.titulo ?: "Una canción que ya no está"
                            FuenteEq.ALBUM -> albumes[o.clave] ?: "Un álbum que ya no está"
                            FuenteEq.PLAYLIST -> o.clave
                            FuenteEq.DISPOSITIVO -> dispositivos.firstOrNull { it.clave == o.clave }?.nombre ?: nombreDeClaveSalida(o.clave)
                            else -> "Global"
                        },
                        listOfNotNull(
                            when (o.nivel) { FuenteEq.CANCION -> "Canción"; FuenteEq.ALBUM -> "Álbum"; FuenteEq.PLAYLIST -> "Lista"; FuenteEq.DISPOSITIVO -> "Dispositivo"; else -> "Toda tu música" },
                            perfil?.let { "«$it»" }, "cambios sin guardar".takeIf { AlmacenEq.borrador(o) != null }
                        ).joinToString(" · ")
                    ) { IconButton({ onQuitar(o) }) { Icon(painterResource(R.drawable.ic_close), "Quitar su ecualizador") } }
                }
            }
        }
        if (todos.isNotEmpty()) Text("Quitar uno no borra el perfil.", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
    }
}
