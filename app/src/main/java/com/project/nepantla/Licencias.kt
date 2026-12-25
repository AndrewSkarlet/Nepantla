package com.project.nepantla

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

// ---------- Acerca de › Ver licencias, Código fuente y Política de privacidad ----------
//
// Los textos van dentro de la app (assets/licencias): BSD, MIT, Apache y LGPL piden que la acompañen, y así se leen sin
// Internet. Los junta tools/licencias/generar.py; LicenciasTest falla si una dependencia cambió y no se volvió a correr.

const val CARPETA_LICENCIAS = "licencias"

enum class GrupoComponente(val clave: String, val titulo: String) {
    INTERFAZ("interfaz", "Interfaz"), MOTOR("motor", "Motor"), PIEZAS("piezas", "Piezas del motor")
}

// `modulos`: los grupos de Maven que cubre, para la prueba. `codigo` puede llevar {commit}: el de esta app
data class Componente(
    val grupo: GrupoComponente, val nombre: String, val version: String?, val licencia: String, val codigo: String,
    val texto: String, val paquete: String?, val modulos: List<String>
)

fun leerComponentes(json: String): List<Componente> {
    val a = JSONArray(json)
    return (0 until a.length()).map { i ->
        val o = a.getJSONObject(i)
        val m = o.optJSONArray("modulos")
        Componente(
            GrupoComponente.entries.first { it.clave == o.getString("grupo") }, o.getString("nombre"), o.optString("version").ifEmpty { null },
            o.getString("licencia"), o.getString("codigo"), o.getString("texto"), o.optString("paquete").ifEmpty { null },
            if (m == null) emptyList() else (0 until m.length()).map(m::getString)
        )
    }
}

// «MIT OR Apache-2.0» → «MIT o Apache 2.0»
fun nombreDeLicencia(spdx: String): String = spdx
    .replace(" WITH LLVM-exception", " con la excepción de LLVM").replace(" OR ", " o ").replace("-or-later", " o posterior")
    .replace(Regex("(Apache|LGPL|MPL)-"), "$1 ").replace("BSD-3-Clause", "BSD de 3 cláusulas")

// Vienen cortados a 80 columnas, y en un teléfono cada renglón se partiría en dos. Se unen los de un mismo párrafo; tras uno corto
// (un título, un copyright) o antes de una viñeta se respeta el salto. No cambia ninguna palabra
fun parrafosDeLicencia(texto: String): List<String> = texto.split(Regex("\n[ \t]*\n")).mapNotNull { p ->
    val s = StringBuilder()
    var anterior = ""
    p.lines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { r ->
        if (s.isNotEmpty()) s.append(if (anterior.length < 50 || VINETA.containsMatchIn(r)) "\n" else " ")
        s.append(r)
        anterior = r
    }
    s.toString().ifEmpty { null }
}

private val VINETA = Regex("""^([-*•]|\(?[0-9a-z]{1,2}[.)])\s|^Copyright""")

// Sin commit (una PC sin git), la rama principal
fun enlaceDeCodigo(c: Componente, commit: String): String = c.codigo.replace("{commit}", commit.ifEmpty { "main" })

private fun leerAsset(context: Context, ruta: String): String =
    context.assets.open("$CARPETA_LICENCIAS/$ruta").use { it.readBytes().toString(Charsets.UTF_8) }

@Composable
private fun rememberComponentes(): List<Componente> {
    val app = LocalContext.current.applicationContext
    val lista by produceState(emptyList<Componente>()) { value = withContext(Dispatchers.IO) { leerComponentes(leerAsset(app, "indice.json")) } }
    return lista
}

@Composable
private fun rememberAbrirEnlace(): (String) -> Unit {
    val enlaces = LocalUriHandler.current
    val context = LocalContext.current
    return { url -> runCatching { enlaces.openUri(url) }.onFailure { Toast.makeText(context, "No hay con qué abrir el enlace", Toast.LENGTH_SHORT).show() } }
}

@Composable
internal fun AjustesLicencias() {
    val componentes = rememberComponentes()
    var viendo by remember { mutableStateOf<Componente?>(null) }
    TarjetaFuncion("Gracias a quienes lo hicieron") {
        Parrafo("Nepantla usa el trabajo de estos proyectos. Toca uno para leer su licencia completa.")
    }
    GrupoComponente.entries.forEach { g ->
        SeccionDeFilas(g.titulo) {
            componentes.filter { it.grupo == g }.forEach { c ->
                fila("${c.nombre} ${c.version}") { FilaDato(c.nombre, nombreDeLicencia(c.licencia), c.version) { viendo = c } }
            }
        }
    }
    viendo?.let { HojaLicencia(it) { viendo = null } }
}

@Composable
private fun HojaLicencia(c: Componente, onCerrar: () -> Unit) {
    val app = LocalContext.current.applicationContext
    val abrir = rememberAbrirEnlace()
    val parrafos by produceState(emptyList<String>(), c) { value = withContext(Dispatchers.IO) { parrafosDeLicencia(leerAsset(app, "textos/${c.texto}")) } }
    HojaConTitulo(listOfNotNull(c.nombre, c.version).joinToString(" "), nombreDeLicencia(c.licencia), onCerrar = onCerrar, completa = true) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BotonGrande("Ver su código") { abrir(enlaceDeCodigo(c, BuildConfig.COMMIT_GIT)) }
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { parrafos.forEach { Text(it, style = MaterialTheme.typography.bodySmall) } }
            }
        }
    }
}

// ---------- Código fuente ----------

// La MPL y la LGPL piden decir dónde está el código exacto de lo que va en la app
val CON_CODIGO_OBLIGATORIO = listOf("Symphonia", "Nepantla Codecs", "libsoxr")

@Composable
internal fun AjustesCodigoFuente() {
    val componentes = rememberComponentes()
    val abrir = rememberAbrirEnlace()
    TarjetaFuncion("El código de estas librerías") {
        Parrafo("Sus licencias piden que puedas obtener el código exacto que lleva esta app. Está publicado en GitHub y se descarga gratis.")
    }
    SeccionDeFilas("Descargar") {
        CON_CODIGO_OBLIGATORIO.mapNotNull { n -> componentes.firstOrNull { it.nombre == n } }.forEach { c ->
            fila(c.nombre) {
                val enlace = enlaceDeCodigo(c, BuildConfig.COMMIT_GIT)
                FilaAjuste("${c.nombre} ${c.version.orEmpty()}".trim(), "${nombreDeLicencia(c.licencia)}\n${enlace.removePrefix("https://")}", icono = R.drawable.ic_code, onClick = { abrir(enlace) })
            }
        }
    }
    TarjetaFuncion("Sobre libsoxr") {
        Parrafo("Nepantla usa libsoxr, el remuestreador de SoX, con licencia LGPL 2.1 o posterior. Le hicimos cambios, y están descritos junto a su código.")
        Parrafo("Va dentro de libnepantla_motor.so. En el mismo repositorio está el código del motor y cómo compilarlo, para hacerlo con otra versión de libsoxr.")
    }
}

// ---------- Política de privacidad ----------
//
// Dice lo que la app hace hoy. Si algo nuevo sale del teléfono, se guarda o pide un permiso, se cambia aquí en el mismo commit
const val FECHA_PRIVACIDAD = "25 de diciembre de 2026"

val PRIVACIDAD = listOf(
    "En pocas palabras" to listOf(
        "Nepantla no tiene cuentas, anuncios ni rastreadores. Su desarrollador no recibe ningún dato tuyo.",
        "Tu música y lo que escuchas se quedan en tu teléfono. Solo sale algo si tú enciendes o usas una de las funciones de abajo, o lo compartes."
    ),
    "Lo que se guarda en tu teléfono" to listOf(
        "Los datos de tu biblioteca: títulos, artistas, letras y lo que se analiza de cada canción.",
        "Tu historial de escucha, favoritas, listas, la fila, tus ecualizadores y tus ajustes.",
        "Tus estaciones de radio y sus enlaces.",
        "El nombre y la foto de tu perfil, si los pones, y las imágenes que elijas.",
        "Los nombres de los audífonos y bocinas que usas, para recordar sus ajustes.",
        "El último error de la app, con el modelo de tu teléfono y su versión de Android. Los informes de reproducción solo se graban si los enciendes."
    ),
    "MusicBrainz (apagado de fábrica)" to listOf(
        "Si lo enciendes y lo inicias, se envía a musicbrainz.org el nombre de tus artistas. Si varios se llaman igual, también hasta 3 títulos de sus álbumes.",
        "Como cualquier sitio web, recibe tu dirección IP, y también la versión de Nepantla. Lo que hace con eso lo dice su propia política.",
        "No se envían canciones, archivos, listas ni tu historial."
    ),
    "Radio por internet" to listOf(
        "Al poner una estación, Nepantla se conecta al enlace de esa estación. Como cualquier sitio web, recibe tu dirección IP, y también que usas Nepantla. No se envían tus canciones ni tu historial.",
        "Algunas estaciones emiten sin cifrar (http): quien esté en tu misma red podría ver cuál escuchas."
    ),
    "Conectar teléfonos (apagado de fábrica)" to listOf(
        "Funciona solo en tu red local, sin pasar por ningún servidor. La conexión va cifrada y se empareja con un código o un QR.",
        "Mientras está encendido, los aparatos de esa red pueden ver el nombre de tu teléfono y un identificador de Nepantla.",
        "Un teléfono con el que compartes tu música ve tu biblioteca y puede pedir tus canciones, portadas y letras. Uno al que dejas controlarte ve además lo que suena, y si tú controlas otro, las canciones tuyas que le pongas se le envían.",
        "Puedes desconectarlo u olvidarlo cuando quieras."
    ),
    "Lo que tú compartes" to listOf(
        "Al compartir una canción o un informe, lo recibe la app que elijas. Los informes pueden llevar el modelo de tu teléfono y la canción que sonaba; los nombres de tus audífonos Bluetooth se quitan, salvo que pidas incluirlos."
    ),
    "Copia de seguridad de Android" to listOf(
        "Si la tienes encendida en tu teléfono, Android puede guardar en tu cuenta de Google los ajustes y datos de Nepantla, incluido el historial, y pasarlos a un teléfono nuevo. Tus canciones y tus teléfonos emparejados no se incluyen.",
        "Se apaga en los ajustes de Android."
    ),
    "Permisos" to listOf(
        "Música y audio: para encontrar y reproducir tus canciones.",
        "Videos: solo si quieres portadas animadas.",
        "Cámara: solo para leer el QR del otro teléfono. No se guarda ninguna imagen.",
        "Dispositivos cercanos o red local: para conectar teléfonos.",
        "Notificaciones: para ver el avance del análisis.",
        "Internet: para la radio, para MusicBrainz, y para hablar con el otro teléfono en tu red."
    ),
    "Borrar tus datos" to listOf(
        "En los ajustes de Android, en Nepantla, «Borrar almacenamiento» quita todo lo que guardó la app. Al desinstalarla también se borra. Tus archivos de música no se tocan."
    ),
    "Responsable y contacto" to listOf(
        "Andrew Skarlet, desarrollador de Nepantla: github.com/AndrewSkarlet",
        "Si esto cambia, la app lo dirá aquí con su nueva fecha."
    )
)

@Composable
internal fun AjustesPrivacidad() {
    PRIVACIDAD.forEach { (titulo, puntos) -> TarjetaFuncion(titulo) { puntos.forEach { Parrafo(it) } } }
    TarjetaFuncion("Vigente desde") { Parrafo(FECHA_PRIVACIDAD) }
}
