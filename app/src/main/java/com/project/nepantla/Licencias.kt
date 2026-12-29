package com.project.nepantla

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
    .replace(Regex("(Apache|LGPL|MPL|OFL)-"), "$1 ").replace("BSD-3-Clause", "BSD de 3 cláusulas")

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
internal fun rememberAbrirEnlace(): (String) -> Unit {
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
// El texto lo escribió Andrew (25 dic 2026): no se cambia lo que dice sin preguntarle. Si algo nuevo sale del teléfono, se guarda o
// pide un permiso, se cambia aquí en el mismo commit. Lo que empieza con «- » se dibuja como viñeta
const val FECHA_PRIVACIDAD = "28 de diciembre de 2026"
const val LEMA_PRIVACIDAD = "Tu música, tu dispositivo, tu privacidad."

// El público de Nepantla: lo dio Andrew para esto
const val CORREO_PRIVACIDAD = "Nepantla.app@pm.me"

val PRIVACIDAD: List<Pair<String, List<String>>> = listOf(
    "En pocas palabras" to listOf(
        "Nepantla no requiere cuentas, no contiene publicidad y no incorpora sistemas de seguimiento publicitario.",
        "Tu biblioteca musical, tu historial y tus preferencias se almacenan localmente en tu dispositivo.",
        "Nepantla no necesita conocer tu identidad para funcionar.",
        "Algunas funciones pueden conectarse a internet para consultar información musical, buscar o reproducir estaciones de radio, y otras conectan tus dispositivos entre sí dentro de tu red local. Cuando utilizas estas funciones, se transmite únicamente la información necesaria para realizar la operación correspondiente.",
        "Tú decides cuándo y cómo utilizar estas funciones.",
        "En pocas palabras, eres responsable de su uso y no recopilo tus datos: todo se procesa de forma interna."
    ),
    "Lo que se guarda en tu teléfono" to listOf(
        "Nepantla almacena localmente información necesaria para ofrecerte una experiencia musical personalizada:",
        "- Los datos de tu biblioteca: títulos, artistas, álbumes y letras disponibles.",
        "- El historial de reproducción, favoritos, lo que puntúas y listas de reproducción.",
        "- Por dónde vas en cada audiolibro, y las marcas que les pones.",
        "- Tus ecualizadores, ajustes de audio y preferencias.",
        "- Las estaciones de radio y sus enlaces, y cuáles escuchaste hace poco.",
        "- Los temas que creas o abres, con el nombre de autor que les pongas y su fuente, si le agregas una. Solo salen de tu teléfono si los compartes.",
        "- El nombre y la fotografía de tu perfil, si los configuras.",
        "- Las imágenes de artistas, álbumes y otros elementos que eliges.",
        "- Los nombres de los dispositivos vinculados y sus preferencias de conexión.",
        "- Mientras usas un DAC USB en modo directo, cuál es y qué volumen y frecuencia tenía, para devolvérselos si la app se cierra de golpe. Se borra al salir de ese modo o al reconectar el DAC.",
        "- Información técnica necesaria para el funcionamiento de la aplicación.",
        "Los informes de diagnóstico y reproducción se generan únicamente cuando habilitas las funciones correspondientes.",
        "Nepantla guarda el último error y el último cierre inesperado en tu teléfono, con su modelo, su versión de Android y, si corresponde, la canción que falló. No se envía a nadie.",
        "También guarda la hora y el motivo de las últimas 40 veces que la música se detuvo, si la pantalla estaba apagada y, si lo pidió una app o un control, cuál. No guarda qué canción era. Solo sale de tu teléfono si exportas un reporte y lo compartes.",
        "Tu biblioteca musical y tus archivos de audio no se cargan automáticamente a servidores de Nepantla."
    ),
    "MusicBrainz" to listOf(
        "Desactivado de fábrica.",
        "Si habilitas esta función, Nepantla puede consultar MusicBrainz para obtener información sobre tus artistas.",
        "La consulta incluye el nombre del artista y, si varios se llaman igual, hasta tres títulos de sus álbumes.",
        "MusicBrainz puede recibir tu dirección IP y datos técnicos de conexión.",
        "Si aun así hay duda entre varios resultados, Nepantla no elige ninguno.",
        "MusicBrainz es un servicio externo y se rige por su propia política de privacidad.",
        "No se envían automáticamente tus canciones, archivos musicales, listas de reproducción ni historial completo."
    ),
    "Fotos y descripciones" to listOf(
        "Desactivado de fábrica.",
        "Si habilitas esta función, Nepantla busca en internet la fotografía y la descripción de tus artistas, la descripción de tus álbumes y la portada de los álbumes que no tienen una. Lo hace al abrir un artista o un álbum, o cuando pides descargar las que faltan.",
        "Para encontrarlas consulta estos servicios externos:",
        "- MusicBrainz: recibe el nombre del artista y el título del álbum, para identificarlos.",
        "- Wikidata y Wikipedia: reciben la solicitud del artículo de ese artista o álbum.",
        "- Wikimedia Commons: recibe la solicitud de la fotografía del artista.",
        "- Cover Art Archive, alojado en Internet Archive: recibe la solicitud de la portada, solo si el álbum no tiene una.",
        "Cada servicio puede recibir tu dirección IP y datos técnicos de conexión, y saber qué artistas y álbumes se consultan desde ella.",
        "Lo que se descarga se guarda en tu teléfono, no se incluye en las copias de seguridad de Android y puedes borrarlo desde los ajustes.",
        "Los textos y las fotografías pertenecen a sus autores y se muestran con su fuente y su licencia.",
        "No se envían tus archivos musicales, listas de reproducción ni historial."
    ),
    "Radio por internet" to listOf(
        "Cuando reproduces una estación, Nepantla establece una conexión con el servidor de transmisión correspondiente.",
        "El servicio de radio puede recibir:",
        "- Tu dirección IP.",
        "- Información técnica de la conexión.",
        "- El nombre de la aplicación (Nepantla) y otros datos de la solicitud.",
        "Algunas estaciones utilizan conexiones sin cifrar (HTTP). En esas circunstancias, otros dispositivos o intermediarios con acceso a la red podrían observar información sobre las solicitudes de reproducción.",
        "Algunas estaciones mandan el audio en pedazos (HLS): mientras suenan, Nepantla los va pidiendo a su servidor o a donde él diga.",
        "Nepantla no controla las políticas de privacidad ni las prácticas de almacenamiento de las estaciones de radio.",
        "Buscar entre tus estaciones se hace en tu teléfono. Solo si tocas «Buscar en internet», lo que escribiste se envía a Radio Browser (radio-browser.info), un directorio abierto de estaciones, que también puede recibir tu dirección IP y el nombre de la aplicación. La primera vez se te avisa y tú decides. No se le dice qué estación escoges.",
        "No se envía tu historial musical a las estaciones como parte de una función de seguimiento de Nepantla."
    ),
    "Conectar dispositivos" to listOf(
        "Desactivado de fábrica.",
        "Nepantla permite conectar diferentes dispositivos que tengan instalada la aplicación.",
        "Hoy la conexión funciona entre dispositivos de la misma red local. Una versión futura podrá conectarlos a través de internet, y esta política se actualizará cuando esa función esté disponible.",
        "Esta función no requiere crear una cuenta, registrar un correo electrónico ni establecer una contraseña de usuario.",
        "La vinculación se realiza mediante el mecanismo de identificación y autorización que proporciona Nepantla, como un código o un QR.",
        "Al conectar dispositivos, pueden intercambiar información necesaria para:",
        "- Identificar los dispositivos vinculados.",
        "- Consultar su disponibilidad y estado de conexión.",
        "- Compartir el control de reproducción.",
        "- Solicitar canciones, portadas y letras.",
        "- Sincronizar las acciones que autorices.",
        "- Permitir que un dispositivo controle la reproducción de otro.",
        "La información intercambiada depende de las funciones que utilices y de los permisos concedidos entre dispositivos.",
        "La conexión entre dispositivos no implica que tu biblioteca musical completa se copie automáticamente a internet ni que Nepantla cree una cuenta centralizada con tu información.",
        "Para establecer y mantener la comunicación pueden utilizarse datos técnicos como direcciones IP, identificadores de dispositivo y datos temporales de conexión.",
        "Los dispositivos vinculados pueden conservar información de identificación y autorización para facilitar futuras conexiones.",
        "Modo fiesta: mientras tu fiesta está abierta, los invitados pueden buscar en los títulos, artistas y álbumes de tu música, y ver sus portadas, tu nombre de perfil, lo que suena y la fila. No pueden descargar tus canciones ni controlar tu teléfono.",
        "Modo fiesta: si eres invitado, el teléfono de la fiesta y los demás invitados ven tu nombre de perfil y las canciones que pides. Las que mandas desde tu teléfono se copian al de la fiesta y se borran al terminar o cuando te vas. La invitación que compartes lleva tu nombre, el código y la dirección de tu teléfono en la red local.",
        "Al terminar la fiesta, los teléfonos que solo se conectaron para ella se olvidan.",
        "Puedes desconectar un dispositivo, revocar su autorización u olvidarlo desde los ajustes correspondientes."
    ),
    "Extensiones" to listOf(
        "Los visualizadores vienen con Nepantla y apagados de fábrica. Miden la música mientras suena, para dibujarla: no usan el micrófono, no guardan esas medidas y no envían nada.",
        "Las demás extensiones son aplicaciones aparte, aunque Nepantla las muestre y las abra. Cada una tiene su autor, sus permisos y su propia política de privacidad.",
        "Instalar y usar una extensión es responsabilidad de quien la instala. Nepantla no las revisa ni responde por lo que hagan, por lo que descarguen ni por los datos que recojan.",
        "Nepantla no les presta sus permisos ni les entrega tu biblioteca, tu historial o tus listas. Una extensión puede hacer lo que tú le permitas en Android, igual que cualquier otra aplicación.",
        "Están apagadas hasta que las activas. Antes, Nepantla te enseña quién firmó la extensión y qué permisos pide, y vuelve a preguntarte si cambia la firma. Solo las que llevan la misma firma que Nepantla dicen «De Nepantla»; las demás, «De terceros». Eso te ayuda a decidir, pero no detecta programas maliciosos. En tu teléfono se guarda cuáles activaste y la huella de su firma.",
        "Antes de instalar una, comprueba quién la hizo y qué permisos pide. Puedes quitarle permisos o desinstalarla desde los ajustes de Android."
    ),
    "Lo que compartes" to listOf(
        "Cuando compartes una canción, una lista o un informe, la información se entrega mediante la aplicación o el servicio que hayas elegido.",
        "El contenido compartido puede incluir:",
        "- Nombre de la canción y artista.",
        "- Portada o imágenes asociadas.",
        "- Información del álbum.",
        "- Si compartes tu perfil: tu nombre, tu foto, cuánto escuchas, lo que más escuchas y cuánta música tienes. Tú escoges qué partes lleva la imagen.",
        "- Datos del informe de reproducción.",
        "- Información técnica del dispositivo, cuando corresponda.",
        "La información que recibe la aplicación de destino depende de sus propias funciones y políticas de privacidad.",
        "Nepantla no controla el uso posterior que terceros hagan del contenido que decides compartir."
    ),
    "Copias de seguridad de Android" to listOf(
        "Android puede realizar copias de seguridad de los datos de Nepantla mediante los servicios de respaldo configurados en tu dispositivo.",
        "Estas copias pueden incluir tus ajustes, historial, favoritos, listas y otros datos de la aplicación. Los dispositivos vinculados no se incluyen.",
        "La información respaldada y su tratamiento dependen de la configuración y las políticas de Android y de tu cuenta de Google.",
        "Tus archivos de música no se incluyen automáticamente en estas copias de seguridad.",
        "Puedes administrar o desactivar los respaldos desde los ajustes de Android."
    ),
    "Respaldos .nep" to listOf(
        "Puedes guardar un archivo .nep con tus ajustes, ecualizadores, favoritos, puntuaciones, velocidades por canción, marcas y avance de tus audiolibros, listas, historial, estaciones de radio, perfil e imágenes elegidas.",
        "Se crea cuando tú lo pides o, si enciendes el respaldo automático, cada cierto tiempo, y siempre en el lugar que eliges. Nepantla no lo envía a nadie; si escoges una carpeta que otra app sube a internet, esa app sí puede hacerlo.",
        "El respaldo automático viene apagado. Conserva los últimos que indiques y borra los más antiguos de los que él mismo creó. Los que guardas tú no los toca.",
        "El archivo no va cifrado. Incluye los nombres y las carpetas de las canciones que aparecen en tus listas, favoritos e historial, y los nombres de los dispositivos de audio con ecualizador propio.",
        "No incluye tus archivos de música ni los dispositivos vinculados.",
        "Al restaurar, Nepantla conserva en tu teléfono una copia de lo que tenías, para que puedas deshacerlo."
    ),
    "Permisos" to listOf(
        "Nepantla solicita permisos únicamente cuando una función los necesita.",
        "- Música y audio: para encontrar y reproducir tu biblioteca musical.",
        "- Vídeos: para las portadas animadas y para mostrar el video de una canción mientras suena. Nepantla no graba ni envía tus videos.",
        "- Cámara: para escanear códigos QR al conectar dispositivos.",
        "- Dispositivos cercanos o red local: para detectar y conectar dispositivos compatibles.",
        "- Notificaciones: para informar sobre el estado de reproducción, conexión y análisis.",
        "- Internet: para MusicBrainz, fotos y descripciones, radio por internet y conexión entre dispositivos en tu red local.",
        "- Vibración: para vibrar con la música, si lo enciendes. Está apagado de fábrica, y Android no lo pregunta.",
        "- Shizuku: opcional, y solo si tú lo instalaste y lo autorizas. Nepantla lo usa para avisarle a Android que un DAC USB se desconectó y volvió, al dejar el modo exclusivo, y para leer en el registro de Android solo las líneas del audio USB y saber si el DAC volvió a funcionar. Pueden llevar el nombre y el número de serie del DAC. Se quedan en tu teléfono, salvo que guardes el reporte para el fabricante y lo compartas.",
        "Los permisos pueden variar según la versión de Android y las funciones disponibles.",
        "Nepantla no utiliza la cámara para tomar fotografías ni almacena imágenes capturadas durante el escaneo de códigos QR."
    ),
    "Informes y diagnósticos" to listOf(
        "Nepantla puede generar informes técnicos para facilitar la identificación de errores de reproducción y problemas de compatibilidad.",
        "Estos informes pueden contener información como:",
        "- Modelo del dispositivo.",
        "- Versión de Android.",
        "- Versión de Nepantla y su motor de reproducción.",
        "- Formato, frecuencia de muestreo y características técnicas del audio.",
        "- Información del dispositivo de salida.",
        "- Detalles del error detectado y por qué se cerró la app las últimas veces, según Android.",
        "- Tus ajustes de audio, y el estado de la batería, la memoria y el ahorro de energía.",
        "- Cuántos archivos hay de cada formato en tu biblioteca, sin sus nombres.",
        "- El registro reciente de lo que hizo la app y, si las tomaste, tus mediciones de consumo.",
        "- Información de la canción que se encontraba reproduciéndose, cuando sea necesaria para el diagnóstico.",
        "Los informes se generan o guardan cuando habilitas las funciones correspondientes. Aparte, el último error y el último cierre inesperado se guardan siempre en tu teléfono, sin enviarse a nadie.",
        "Su almacenamiento y transmisión dependen del mecanismo de diagnóstico que utilices. Antes de compartirlos, puedes quitar los títulos de las canciones y los nombres de tus dispositivos Bluetooth. Las rutas de tus archivos nunca se incluyen. Esos datos son opcionales, pero ayudan a encontrar el problema."
    ),
    "Almacenamiento y eliminación de datos" to listOf(
        "La información local de Nepantla puede eliminarse desde los ajustes de Android mediante la opción «Borrar almacenamiento» o su equivalente.",
        "Esta acción elimina los datos almacenados por la aplicación en el dispositivo, incluidos los ajustes y la información local de la biblioteca.",
        "No elimina tus archivos musicales originales ni los archivos que hayas guardado fuera del almacenamiento privado de Nepantla.",
        "La eliminación de la aplicación también puede retirar sus datos locales, dependiendo de la configuración de Android.",
        "La información que hayas compartido con terceros o que se encuentre en copias de seguridad externas deberá administrarse mediante los mecanismos del servicio correspondiente."
    ),
    "Servicios externos" to listOf(
        "Nepantla puede comunicarse con servicios de terceros cuando utilizas funciones que requieren información o conectividad externa.",
        "Entre ellos pueden encontrarse:",
        "- MusicBrainz, para consultar información musical.",
        "- Wikipedia, Wikidata, Wikimedia Commons y Cover Art Archive, para las fotos, las descripciones y las portadas.",
        "- Estaciones de radio, para recibir transmisiones de audio.",
        "- Radio Browser, para buscar estaciones cuando tú lo pides.",
        "- Servicios de respaldo proporcionados por Android.",
        "Cada servicio externo tiene sus propias condiciones y políticas de privacidad.",
        "Nepantla no controla las prácticas de tratamiento de datos de estos proveedores."
    ),
    "Tus derechos y contacto" to listOf(
        "Si tienes dudas sobre el tratamiento de tus datos personales o deseas ejercer tus derechos de acceso, rectificación, cancelación u oposición (ARCO), puedes comunicarte con el responsable de Nepantla.",
        "También puedes solicitar información sobre los datos personales que pudieran estar sujetos a tratamiento fuera de tu dispositivo.",
        "Responsable: Andrew Skarlet, desarrollador de Nepantla.",
        "Contacto: $CORREO_PRIVACIDAD",
        "Proyecto: https://github.com/AndrewSkarlet"
    ),
    "Cambios en esta política" to listOf(
        "Esta política puede actualizarse cuando se incorporen nuevas funciones, cambien los servicios externos o se modifiquen las prácticas de tratamiento de información.",
        "El desarrollador o representante de Nepantla puede modificar esta política sin previo aviso. Los cambios se darán a conocer en esta pantalla, con su nueva fecha de vigencia."
    )
)

@Composable
internal fun AjustesPrivacidad() {
    TarjetaFuncion("Nepantla") { Parrafo(LEMA_PRIVACIDAD) }
    PRIVACIDAD.forEach { (titulo, parrafos) ->
        TarjetaFuncion(titulo) {
            parrafos.forEach { p ->
                if (p.startsWith("- ")) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Text("•"); Parrafo(p.removePrefix("- ")) }
                else Parrafo(p)
            }
        }
    }
    TarjetaFuncion("Vigencia") { Parrafo("$FECHA_PRIVACIDAD.") }
}
