package com.project.nepantla

import android.content.ClipData
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ---------- Ajustes › Acerca de (Interfaz 1.2.0 #17) ----------

private const val GITHUB_CREADOR = "https://github.com/AndrewSkarlet"

// La versión con la que se compila el motor: la de motor/Cargo.toml (lo comprueba AcercaTest)
const val VERSION_SYMPHONIA = "0.6.1"

// Lo que ya corrigió su rama principal y falta publicar: el commit que fija [patch.crates-io]. null = la publicada, tal cual
val COMMIT_SYMPHONIA: String? = "a0fded4"

// Nuestras librerías, con la versión que lleva el motor: la de motor/Cargo.lock (lo comprueba AcercaTest)
const val VERSION_CODECS = "0.2.0"
const val VERSION_CUICLATL = "0.5.0"

// Lo de otros que usan la app y el motor, con su licencia. Al añadir o subir una dependencia, va aquí, y se corre
// tools/licencias/generar.py para su texto. Sin `version`: la pone el sistema, o son varias piezas y cada una lleva la suya
data class Credito(val nombre: String, val version: String?, val licencia: String, val nota: String? = null)

val CREDITOS_INTERFAZ = listOf(
    Credito("Kotlin", "2.2.10", "Apache 2.0", "Lenguaje de la app"),
    Credito("Jetpack Compose", "2026.02.01", "Apache 2.0", "Las pantallas, con Material 3 Expressive"),
    Credito("AndroidX", null, "Apache 2.0", "Core, Lifecycle, Activity, Palette, Graphics Shapes, Profile Installer"),
    Credito("Media3 Session", "1.11.1", "Apache 2.0", "Sesión multimedia y notificación"),
    Credito("Material Components", "1.12.0", "Apache 2.0", "Esquemas de color HCT"),
    Credito("Iconos de Material Design", null, "Apache 2.0", "De Google"),
    Credito("Google Sans", null, "OFL 1.1", "La letra de la app, recortada a los alfabetos latino, griego y cirílico"),
    Credito("Haze, de Chris Banes", "1.7.2", "Apache 2.0", "Efecto de vidrio"),
    Credito("Bouncy Castle", "1.87", "MIT", "Emparejar teléfonos con un código"),
    Credito("ZXing", "3.6.0", "Apache 2.0", "Código QR para emparejar"),
    Credito("Shizuku API", "13.1.5", "MIT", "De RikkaW. Devolverle el DAC a Android sin reconectarlo"),
    Credito("AutoEq", null, "MIT", "De Jaakko Pasanen. Los ajustes de «Mis audífonos», hechos con mediciones de otras personas: cada una dice de quién es")
)

val CREDITOS_MOTOR = listOf(
    Credito("Rust", null, "MIT / Apache 2.0", "Lenguaje de Nepantla Core"),
    Credito("Symphonia", VERSION_SYMPHONIA, "MPL 2.0", listOfNotNull("FLAC, MP3, AAC, ALAC, Vorbis, PCM y sus archivos", COMMIT_SYMPHONIA?.let { "Commit $it" }).joinToString(". ")),
    Credito("libmpcdec", "r495", "BSD", "Musepack, pasado a Rust en Nepantla Codecs"),
    Credito("libspeex", "1.2.1", "BSD", "Speex, pasado a Rust en Nepantla Codecs"),
    Credito("opencore-amr", "0.1.6", "Apache 2.0", "AMR, pasado a Rust en Nepantla Codecs"),
    Credito("libopus", "1.6.1", "BSD", "Opus"),
    Credito("WavPack", "5.6.0", "BSD", "WavPack"),
    Credito("ape-decoder", "0.3.2", "MIT / Apache 2.0", "Monkey's Audio, basado en su SDK (BSD)"),
    Credito("libsoxr", "0.1.3", "LGPL 2.1", "Remuestreo. Su código y nuestros cambios, en Código fuente"),
    Credito("Rubato y audioadapter", "5.1.1", "MIT / Apache 2.0", "Remuestreo"),
    Credito("ebur128", "0.1.11", "MIT", "Sonoridad para ReplayGain"),
    Credito("Signalsmith Stretch", "1.4.0", "MIT", "Velocidad y tono"),
    Credito("rusty-chromaprint", "0.3.0", "MIT", "Huella de audio"),
    Credito("AAudio y AudioTrack", null, "Apache 2.0", "Salida de audio. Vienen con Android"),
    Credito("jni, serde y otras piezas", null, "MIT / Apache 2.0", "Sus versiones, en Ver licencias")
)

// Lo que cambió, de lo más nuevo a lo más viejo. Las tres partes llevan su propio número: docs/ESTADO-versiones.md
val NOVEDADES = listOf(
    "Nepantla 0.36.2 Beta" to listOf("Ajustes se vuelve a abrir con los temas que quitan pestañas de la barra, como NepantlaFy, NepantlaBuz y NepantlaMusic."),
    "Nepantla 0.36.1 Beta" to listOf("La app ya no se cierra a veces al abrirla con un tema que empieza en Biblioteca."),
    "Nepantla 0.36.0 Beta" to listOf(
        "Un tema ya decide qué lleva cada pantalla y en qué orden: el reproductor, el mini reproductor, Inicio, las pestañas y las listas de canciones. Lo que no escriba, no sale.",
        "También los botones de la notificación, como favorita, aleatorio o repetir, y un tinte en su portada. El resto lo dibuja Android.",
        "Lo que un tema quita de la barra queda en Ajustes, y Ajustes siempre se puede abrir."
    ),
    "Interfaz 0.39.0" to listOf(
        "NepantlaFy, NepantlaBuz y NepantlaMusic cambian toda la app, no solo el reproductor.",
        "Al editar un tema, «Piezas» sirve para agregar, mover y quitar lo que lleva cada pantalla, viendo cómo queda."
    ),
    "Nepantla 0.35.1 Beta" to listOf("Con Continua o Bucle, «anterior» en la primera canción de la fila pasa al álbum anterior. Antes se quedaba ahí.",
        "En mezclado e infinito, la fila lleva 8 canciones por venir y las 8 anteriores: ya no carga miles. Lo que agregas tú no se esconde."),
    "Interfaz 0.38.4" to listOf("Si la fila cambia mientras arrastras una canción, se suelta en lugar de mover otra."),
    "Nepantla 0.35.0 Beta" to listOf("Al pausar con unos audífonos USB que tardan en soltarse, como los EarPods, un aviso dice que esperes unos segundos antes de abrir otra app."),
    "Motor 0.46.2" to listOf(
        "Con una llamada o cuando otra app toma el audio, la música se calla enseguida: el fundido de «Largo» seguía sonando encima.",
        "Directo al DAC con BitperfectXMixed, si otra app empieza justo al pausar, al volver ya no suena un pedacito de lo que se apagaba.",
        "Pausar mientras se adelanta ya no da un salto de volumen.",
        "El compresor en Fuerte sube lo bajito 12 dB como mucho, y no 18: se oye menos siseo.",
        "Al adelantar, el eco de la reverberación ya no empieza vacío.",
        "Los visualizadores no se traban al empezar una canción.",
        "«Sonido más abierto» aguanta mejor los archivos dañados.",
        "Adelantar un DSD comprimido (DFF) con una parte de su índice dañada ya no recorre el archivo desde el principio."
    ),
    "Interfaz 0.38.3" to listOf("Nepantla Depuración › DAC USB queda solo con «USB Exclusive Directo». Lo que era para las pruebas del modo directo se quitó."),
    "Nepantla 0.34.1 Beta" to listOf("Bloquear y desbloquear el teléfono, o recibir avisos, ya no apaga BitPerfect ni BitperfectXMixed."),
    "Motor 0.46.1" to listOf(
        "Si Android interrumpe varias veces seguidas la música que va directo al DAC, se sigue tocando. Antes se daba el DAC por perdido a la cuarta.",
        "Con «Soltar el DAC al pausar» apagado, los sonidos del teléfono ya no deberían cortar la música."
    ),
    "Interfaz 0.38.2" to listOf("Se explica mejor qué pasa al apagar «Soltar el DAC al pausar»."),
    "Nepantla 0.34.0 Beta" to listOf("Puedes elegir si Nepantla suelta el DAC al pausar, en Sonido › Detalles técnicos."),
    "Motor 0.46.0" to listOf(
        "EarPods en teléfonos que los usan como USB Audio 3: se toma solo su salida, a 48 kHz, y se sueltan al pausar sin tener que reconectarlos.",
        "Al volver de otra app con BitPerfect o BitperfectXMixed, la música espera a que Android termine con el DAC. Retomarlo antes la interrumpía.",
        "Si Android la interrumpe de todos modos, ya no se pierden unos milisegundos.",
        "Depuración anota cuándo se suelta y se retoma el DAC, y si su volumen va al máximo."
    ),
    "Interfaz 0.38.1" to listOf("El interruptor para soltar el DAC al pausar."),
    "Nepantla 0.33.0 Beta" to listOf(
        "BitPerfect y BitperfectXMixed sueltan el DAC al pausar: otras apps ya pueden sonar por él, y al seguir la música Nepantla lo toma otra vez.",
        "Si tu DAC no deja mover su volumen, BitPerfect sale siempre al máximo. La primera vez te avisa y espera tu respuesta.",
        "Dos experimentos en Nepantla Depuración: «USB Exclusive Directo», que manda cada canción con sus propios bits, y seguir el ritmo de los DAC asíncronos."
    ),
    "Motor 0.45.0" to listOf(
        "Del DAC solo se toma la salida, si se deja. Así algunos teléfonos ya no se quedan mudos al terminar.",
        "Si Android interrumpe la música que va directo al DAC, se repite lo que faltó."
    ),
    "Interfaz 0.38.0" to listOf("El aviso de que BitPerfect saldrá al máximo, en Sonido."),
    "Nepantla 0.32.2 Beta" to listOf("BitPerfect manda siempre los mismos bits al DAC: una canción de 16 va dentro de 24, con las mismas muestras. Cambiar de unos a otros apagaba algunos DAC."),
    "Motor 0.44.2" to listOf(
        "Directo al DAC, la música se apaga más suave al saltar y al adelantar. En BitPerfect no se cambia: se corta en el momento más tranquilo.",
        "El DAC tiene más tiempo para cambiar de frecuencia, y si se apaga al hacerlo, el registro dice por qué."
    ),
    "Nepantla 0.32.1 Beta" to listOf("Depuración anota de cada canción si llega intacta al DAC y, si no, por qué; quién baja el volumen, y qué dijo el USB si el DAC se pierde."),
    "Motor 0.44.1" to listOf(
        "Directo al DAC, saltar de canción ya no la corta de golpe, y entre una y otra el DAC sigue recibiendo silencio.",
        "Al cambiar la frecuencia o los bits, el DAC recibe un momento de silencio antes de la música.",
        "Si el DAC no acepta un envío pero sigue conectado, se vuelve a preparar y la música sigue. Antes se tomaba por desconectado.",
        "Si el DAC no contesta su volumen a la primera, se le vuelve a preguntar."
    ),
    "Interfaz 0.37.1" to listOf("BitPerfect explica mejor cuándo el volumen lo baja Nepantla, y si el DAC se desconectó o solo dejó de aceptar música."),
    "Nepantla 0.32.0 Beta" to listOf(
        "BitPerfect: si tu DAC no acepta la frecuencia o los bits de una canción, solo esa va por BitperfectXMixed y la app te avisa. En Sonido › Detalles técnicos puedes hacer que la música se detenga ahí.",
        "BitperfectXMixed: puedes elegir una misma frecuencia de salida para todas las canciones.",
        "Directo al DAC, el volumen puede llegar hasta 120: elige el máximo en Sonido › Detalles técnicos. Sube primero tu DAC y, en BitperfectXMixed, después Nepantla con un limitador. En BitPerfect solo sube si tu DAC tiene de sobra."
    ),
    "Motor 0.44.0" to listOf(
        "BitPerfect manda cada canción con los bits y la frecuencia de su archivo, y ya no suaviza el sonido al empezar ni al buscar.",
        "Directo al DAC, subir y bajar el volumen ya no lo deja más bajo si el DAC tarda en contestar.",
        "Compara cada muestra que entrega por USB con la que leyó del archivo."
    ),
    "Interfaz 0.37.0" to listOf("La burbuja del reproductor dice solo BitPerfect o BitperfectXMixed, en su color.", "BitPerfect dice cuánta música se comprobó y si el USB perdió algo. BitperfectXMixed dice con qué bits y frecuencia sale."),
    "Interfaz 0.36.0" to listOf(
        "Inicio: al deslizar las tarjetas de arriba, una se encoge mientras la otra crece, y el botón se queda en su lugar.",
        "La fila del reproductor sube y baja con la misma portada, sin cambiar de color ni cargarla otra vez.",
        "Al elegir varias canciones o listas, sus opciones vuelven a salir desde abajo.",
        "En los menús, el título se queda arriba y solo se mueve lo de abajo. Al deslizar los temas, lo demás ya no cambia de lugar.",
        "En un álbum de varios discos, «Disco 1» va en una burbuja unida a sus canciones.",
        "Los ajustes rápidos del ecualizador son botones unidos, como las demás opciones.",
        "Al tocar el formato en el reproductor se abre «Cadena de audio»: por dónde pasa la canción, del archivo a la salida, con un dato por paso. Lo técnico sale al tocar cada uno.",
        "Compartir el perfil o la letra: cada opción dice qué cambia, y el fondo con la portada ya no se ve con cuadros."
    ),
    "Nepantla 0.31.0 Beta" to listOf(
        "Radio: suenan las estaciones que transmiten en HLS (los enlaces que terminan en .m3u8).",
        "Más estaciones para empezar, con música de México y de Japón.",
        "Busca estaciones por nombre, entre las tuyas o en Radio Browser, un directorio de internet. La app avisa antes de buscar ahí."
    ),
    "Motor 0.43.0" to listOf(
        "Mide hasta qué tono llega cada canción y si pasó antes por un formato que recorta el sonido, como el MP3."
    ),
    "Interfaz 0.35.0" to listOf(
        "En el modo oscuro ya se ven las opciones que no están elegidas.",
        "Sonido queda en medio de la barra.",
        "Inicio: el cuadro de arriba tiene varias mezclas que se deslizan, y tocarlas las abre. Las de «Hechas para ti» llevan cuatro portadas.",
        "Tu foto lleva la misma forma que los artistas.",
        "En Sonido, «Bits y frecuencia» tiene su propia fila. Ya no hace falta encender las opciones avanzadas para verlos.",
        "«Ordenar y filtrar» tiene los géneros a la vista, y el orden, la forma de ver y los filtros en una sola hoja.",
        "Ajustes es más corto: los temas están en Apariencia, el visualizador y el video en «Mientras suena», y tus carpetas en Biblioteca.",
        "Apariencia enseña cómo queda el reproductor antes de salir, y los temas se escogen viéndolos.",
        "Las páginas de Sonido, «Dónde suena», «Al terminar», Analizar mi música, Acerca de y las opciones de un álbum, una lista o un artista tienen el mismo estilo.",
        "Juntos está en páginas: compartir tu música, controlar otro teléfono, modo fiesta y tus teléfonos."
    ),
    "Nepantla 0.30.0 Beta" to listOf(
        "Si puntúas con estrellas, solo las de 5 son favoritas. Las de 4 tienen su propia lista, Preferentes, debajo de Favoritas.",
        "Tocar la insignia de calidad en el reproductor revisa la canción: su espectro, hasta dónde llega el sonido y, en palabras sencillas, si de verdad es de alta calidad.",
        "Widget para tu pantalla de inicio: lo que suena y sus botones, con los colores, las esquinas y la letra de tu tema. Un tema tuyo puede traer su propio widget. Está en Ajustes › Temas.",
        "Los audiolibros siguen donde te quedaste, los abras desde donde los abras, y dicen cuánto te falta. Mientras suena uno puedes ponerle marcas, darles nombre y volver a ellas: están en el menú del reproductor y en las opciones del libro.",
        "Los bits y la frecuencia que escojas en Sonido valen aunque no tengas encendidas las opciones avanzadas.",
        "Respaldo automático cada día, cada semana o cada mes, en la carpeta que escojas. Conserva los últimos 3, 5 o 10. Viene apagado: está en Ajustes › Respaldo.",
        "En Ajustes › Biblioteca, «Preferir la imagen de la carpeta» pone cover.jpg o folder.jpg antes que la que trae la canción.",
        "El temporizador ya no se quita ni pausa la música si controlas otro teléfono y escoges otro álbum, y cuenta también los minutos que el teléfono pasó dormido.",
        "En Android 10, borrar varias canciones no se queda a medias si Android cierra la pantalla mientras pregunta."
    ),
    "Nepantla 0.29.0 Beta" to listOf(
        "Marca estaciones de radio como favoritas: van primero en el dial. También verás las que escuchaste hace poco.",
        "Escoge una carpeta para tus audiolibros. Cada carpeta de adentro, o cada archivo suelto, es un libro, y quedan aparte de tu música."
    ),
    "Interfaz 0.34.0" to listOf(
        "En Radio, tus estaciones pasan como tarjetas y el dial se mueve con ellas. Si ya sonaba la radio, al soltarlo cambia de estación.",
        "Los géneros están arriba de las estaciones, y los audiolibros tienen su lugar en la pestaña Radio."
    ),
    "Nepantla 0.28.0 Beta" to listOf(
        "Mira tu música por carpetas: el botón está arriba, en Canciones.",
        "Ordena y filtra tus canciones por estrellas, si puntúas con ellas.",
        "Busca un ajuste con la lupa de Ajustes. También encuentra los de Sonido.",
        "Comparte tu perfil como imagen: escoges qué enseñar, la forma y el fondo.",
        "Las estaciones de radio salen en la búsqueda.",
        "Al quitar canciones de una lista aparece «Deshacer»."
    ),
    "Interfaz 0.33.0" to listOf(
        "En tu perfil, las barras alrededor de tu foto siguen la música, y el color de cada cifra dice qué tan cerca está de tu mejor mes.",
        "Las listas llevan juntas las portadas de sus cuatro primeros álbumes, y por dentro dicen qué tienen distinto: su ecualizador, su mezcla o su velocidad.",
        "Los filtros puestos se ven arriba de la biblioteca, y cada uno se quita tocándolo."
    ),
    "Nepantla 0.27.0 Beta" to listOf(
        "Comparte la letra como imagen: escoges hasta cinco líneas, el fondo, la forma y el tamaño. También la puedes guardar, o mandar solo el texto.",
        "Los detalles de la canción dicen también su ritmo y su tono."
    ),
    "Interfaz 0.32.0" to listOf(
        "Desliza el reproductor hacia arriba y sale la fila. Bajando desde arriba, vuelve. El botón sigue en su lugar.",
        "Detalles de la canción por grupos, con la portada en forma de galleta."
    ),
    "Nepantla 0.26.0 Beta" to listOf(
        "Temporizador a tu gusto: de 5 minutos a 3 horas, y te dice a qué hora se pausa.",
        "Velocidad por ritmo: súbela o bájala de un pulso en un pulso, o toca con el dedo al ritmo que quieras.",
        "«Recordar para esta canción» guarda la velocidad y el tono solo para ella. Manda sobre los de su lista y los generales. Al pasar a una canción con otra velocidad no hay mezcla ni unión sin pausas.",
        "El ecualizador de un álbum se asigna desde su menú, y el de una lista, también al mantenerla presionada."
    ),
    "Interfaz 0.31.0" to listOf(
        "El ecualizador dice arriba qué estás ajustando: el global, una lista, una pista, un álbum o un dispositivo. El de Sonido es solo el global; el de una pista está en su menú, en «Asignar EQ».",
        "En el modo gráfico, la curva pasa por encima de las barras, y cada barra lleva bolitas cada 6 dB.",
        "El temporizador y la velocidad, con las opciones juntas y la grande abajo."
    ),
    "Nepantla 0.25.0 Beta" to listOf(
        "Puntúa tus canciones con «Me gusta» y «No me gusta», o con estrellas. Se elige en Ajustes › Biblioteca › Puntuar canciones; de fábrica siguen solo las favoritas.",
        "Las que te gustan, y las de 4 y 5 estrellas, entran en Favoritas. La mezcla de hoy deja fuera las que no te gustan."
    ),
    "Interfaz 0.30.0" to listOf("La puntuación, en pequeño, encima del título del reproductor y en el menú de cada canción. Con estrellas, las listas de canciones dicen cuántas lleva cada una."),
    "Nepantla 0.24.0 Beta" to listOf(
        "Pestaña Sonido: arriba ves cómo suena de verdad la canción de ahora, y abajo eliges BitperfectXMixed, BitPerfect o Automática. Ahí están también el ecualizador, el volumen parejo y todo lo que estaba en Audio y salida y en Motor y mezcla.",
        "Tus listas están ahora en Biblioteca, junto a álbumes, canciones y artistas.",
        "«Conectar teléfonos» se llama «Juntos», y se abre desde Inicio y desde Ajustes.",
        "La lupa de Inicio busca en toda tu música."
    ),
    "Interfaz 0.29.0" to listOf(
        "El mini reproductor y las pestañas son una sola pieza. Un tema que pide los suyos los conserva aparte.",
        "Ajustes más corto, y un solo interruptor de «Opciones avanzadas» para toda la app.",
        "El ajolote y su familia, con las branquias más definidas."
    ),
    "Interfaz 0.28.1" to listOf("«Tu imagen»: vuelven las chispas de antes, con menos en pantalla, y la letra va al centro."),
    "Nepantla 0.23.0 Beta" to listOf(
        "Al pausar, la música baja suave y al seguir vuelve igual. Se cambia o se apaga en Ajustes › Audio y salida. La radio todavía se corta de golpe.",
        "Balance, para subir un lado más que el otro, y sonido mono. En Ajustes › Audio y salida.",
        "Compresor, sonido más abierto y reverberación, debajo del ecualizador. Vienen apagados, y cada uno explica para qué sirve.",
        "«Mis audífonos», en el ecualizador: busca tu modelo entre unos 6000 y se carga un ajuste hecho para él."
    ),
    "Interfaz 0.28.0" to listOf("Los ajustes nuevos de Audio y salida, los efectos debajo del ecualizador y la lista de audífonos con buscador."),
    "Motor 0.42.0" to listOf("Fundido al pausar y al seguir, balance, mono, compresor, sonido más abierto y reverberación. Con todo apagado, el sonido es el de siempre, idéntico."),
    "Interfaz 0.27.1" to listOf("El foquito de cada VU parpadea cuando la música pasa de 0, y brilla más cerca del final."),
    "Nepantla 0.22.0 Beta" to listOf("Conectar teléfonos: a los 5 minutos sin nadie queda en reposo. Ya no busca, pero si el otro teléfono abre Nepantla se conectan solos. Su notificación se queda, y desde ahí se apaga."),
    "Nepantla 0.21.0 Beta" to listOf(
        "Las extensiones que son otra app vienen apagadas. Al activar una ves quién la firmó y qué permisos pide, y si después cambia la firma, Nepantla vuelve a preguntarte.",
        "Las que ya tenías también empiezan apagadas: actívalas en Ajustes › Extensiones.",
        "Cada extensión dice si es «De Nepantla» o «De terceros». Se comprueba con la firma, no con el nombre.",
        "«Tu imagen»: las chispas suben desde abajo y se deshacen, y la lluvia es más realista. Hay pocas en lo tranquilo de la canción y muchas cuando sube. Se quitó el fuego."
    ),
    "Interfaz 0.27.0" to listOf(
        "El aviso al activar una extensión, y un interruptor para cada una.",
        "Los medidores VU son más pequeños, con el fondo negro, y se pueden quitar en las opciones de «Tu imagen».",
        "«Novedades» se explica con palabras más sencillas, y ya cuenta lo que faltaba.",
        "La política de privacidad habla de las extensiones y de los videos. Las extensiones que son otra app son responsabilidad de quien las instala, y se dice también en Ajustes › Extensiones."
    ),
    "Nepantla 0.20.0 Beta" to listOf(
        "Modo fiesta: escoges si es por turnos o abierta. En la abierta cada quien pone las canciones que quiera.",
        "Solo quien hace la fiesta puede acomodar la fila: arrastra una canción a donde quieras que suene."
    ),
    "Interfaz 0.26.0" to listOf("La fila de la fiesta se acomoda arrastrando, con un botón para volver a los turnos o al orden en que llegaron."),
    "Nepantla 0.19.0 Beta" to listOf("«Siempre activado», para los visualizadores: el que escojas se ve en el reproductor. Viene apagado, en Ajustes › Extensiones y en las opciones del visualizador."),
    "Interfaz 0.25.0" to listOf("Con «Siempre activado», a los 5 segundos sin tocar se desvanecen los controles y queda solo el visualizador. Tócalo para que vuelvan."),
    "Nepantla 0.18.0 Beta" to listOf(
        "Visualizador «Tu imagen»: escoges si se mueve con los graves, la voz o todo; partículas (fuego, chispas, lluvia, arena o nieve), y la letra, si está sincronizada.",
        "Sin una imagen tuya usa la portada de cada canción, y puedes volver a ella. La imagen que escoges ya se ve al momento: antes se podía quedar la anterior.",
        "El agujero negro lanza chorros cuando la música sube, y las estrellas se mueven con el ritmo.",
        "Si un visualizador se adelanta a lo que oyes, lo puedes retrasar.",
        "Con el USB exclusivo ya se ven los videos musicales, y no sale el aviso de que la música suena en otro teléfono.",
        "Al compartir biblioteca, de un álbum que ya tienes solo aparece lo que te falta, aunque en el otro teléfono las etiquetas estén escritas distinto o el disco sea un solo archivo."
    ),
    "Interfaz 0.24.0" to listOf(
        "VU redondos. Los visualizadores llenan toda la pantalla, y sus botones quedan debajo de la cámara.",
        "Para salir de un visualizador, atrás dos veces. El aviso se quita solo."
    ),
    "Motor 0.41.2" to listOf("Los visualizadores van más a tiempo: a veces se adelantaban un poquito a la música. El sonido no cambia."),
    "Nepantla 0.17.0 Beta" to listOf(
        "Modo fiesta, en Conectar teléfonos: tu teléfono toca, y tus invitados entran con un QR o un código para poner canciones de tu música o de la suya, y ver la fila.",
        "Tú decides cuántas puede pedir cada quien, si van por turnos y si las apruebas antes. Al terminar se borra lo que mandaron y los teléfonos se olvidan."
    ),
    "Interfaz 0.23.0" to listOf("Las pantallas de la fiesta, animadas: el ajolote con gorro que baila, confeti, y una invitación que se comparte como GIF o como imagen."),
    "Nepantla 0.16.0 Beta" to listOf(
        "Videos musicales: si junto a la canción hay un video con su mismo nombre, el reproductor lo muestra mientras suena. El sonido sigue siendo el de la canción.",
        "El Descargador, la primera extensión que es una app aparte: baja canciones, y su video si quieres, y las deja listas para Nepantla. Se instala por separado."
    ),
    "Interfaz 0.22.0" to listOf(
        "Un video vertical llena el reproductor. Tócalo para quitar los controles, y con el botón de arriba vuelves a la portada."
    ),
    "Nepantla 0.15.0 Beta" to listOf(
        "Extensiones: se encienden en Ajustes › Extensiones, y vienen apagadas.",
        "Tres visualizadores: tu imagen, que se mueve con la música y lleva un VU por canal; un agujero negro que avanza según su velocidad, y las bandas.",
        "Una extensión también puede ser una app aparte: si la instalas, aparece ahí."
    ),
    "Interfaz 0.21.0" to listOf("«Visualizador», en los tres puntos del reproductor. Los temas tienen su propia página en Ajustes."),
    "Nepantla 0.14.3 Beta" to listOf(
        "Después de una llamada de más de 10 minutos, la música vuelve sola: Android la había detenido y ya no volvía.",
        "Si los audífonos pierden el contacto un momento con la pantalla apagada, la música sigue sola, como con la pantalla encendida.",
        "Si la salida de audio cambia varias veces seguidas, como al conectar Bluetooth, la música insiste hasta un minuto en vez de quedarse en pausa.",
        "«Exportar reporte» dice por qué se detuvo la música las últimas 40 veces.",
        "Conectar teléfonos: con la pantalla apagada, el teléfono que comparte sigue despierto para mandar las canciones, y si la conexión se corta vuelve en segundos.",
        "Al desconectarse ya no se queda buscando: descansa a los 5 minutos sin nadie, o a los 30 segundos si fue a propósito. Al abrir la app busca otra vez."
    ),
    "Nepantla 0.14.1 Beta" to listOf(
        "La versión rápida de la app ya abre: se cerraba al iniciar.",
        "El temporizador de apagado funciona con la pantalla apagada: ahí nunca pausaba la música. En «Fin de la canción» para justo al terminar, y si escoges otra canción vale para esa.",
        "En Android 10, eliminar una canción la borra de verdad después de dar el permiso."
    ),
    "Interfaz 0.20.0" to listOf(
        "Al escoger una canción, la animación es la misma en Canciones, en la búsqueda, en un artista y en los álbumes.",
        "NepantlaFy es siempre oscuro. «Modo claro», en Apariencia, lo pone claro.",
        "Los álbumes y las listas cambian con NepantlaFy, NepantlaBuz y NepantlaMusic, y cualquier tema puede cambiarlos.",
        "La canción que suena se ve igual en la fila de reproducción que en las demás listas."
    ),
    "Nepantla 0.14.0 Beta" to listOf("«Recordar al abrir», en Audio y salida: vuelve a BitPerfect o a BitperfectXMixed si está el DAC. Viene apagado."),
    "Interfaz 0.19.1" to listOf("Si la app se cerró de golpe con el DAC en modo directo, avisa al abrir y puede devolverlo como estaba."),
    "Nepantla 0.13.0 Beta" to listOf("La vibración con la música se puede ajustar: con qué vibra (graves, voz o general), qué tan fuerte y cuánto sigue."),
    "Interfaz 0.19.0" to listOf("Los controles de la vibración, en Ajustes › Comportamiento."),
    "Interfaz 0.18.0" to listOf(
        "El color de la app tiene tres opciones: Clásico, Vibrante y Sistema. Las dos primeras, con tres intensidades. Se quita «Estilo de color».",
        "Con un tema puesto, esas opciones se apagan y aparece «Reiniciar tema».",
        "El aspecto de la app sin tema se llama «$SIN_TEMA».",
        "En el reproductor, un título largo se achica para caber, y NepantlaBuz ya no lleva el sello de calidad."
    ),
    "Interfaz 0.17.1" to listOf("La burbuja del reproductor dice por dónde sale el audio y su calidad, sin el formato. Si va directo al DAC, dice BitPerfect o BitperfectXMixed."),
    "Nepantla 0.12.1 Beta" to listOf("La app queda limpia: lo que guardaron versiones anteriores ya no se convierte, y parte puede empezar de cero."),
    "Interfaz 0.17.0" to listOf("La letra de la app es Google Sans. En Apariencia puedes volver a la de tu teléfono, y un tema puede escoger cualquiera de las dos."),
    "Nepantla 0.12.0 Beta" to listOf("Todo junto en una sola app: los temas nuevos, las listas con su propio sonido, BitperfectXMixed y la vibración con la música."),
    "Interfaz 0.16.0" to listOf("Junta la página Comportamiento, el editor de listas avanzadas, los temas nuevos y el botón de Audio y salida."),
    "Nepantla 0.11.0 Beta" to listOf(
        "Los temas pueden cambiar también el reproductor: su barra, sus controles, la portada y el fondo. Y el mini reproductor y la barra de abajo.",
        "Un tema puede llevar su propia fuente. Se revisa antes de usarla.",
        "Temas nuevos: ZoeTheme, NepantlaFy, NepantlaBuz y NepantlaMusic."
    ),
    "Interfaz 0.15.0" to listOf(
        "Cambiar de tema tiene su animación.",
        "Las barras del editor de temas son como las de «Velocidad y tono»."
    ),
    "Nepantla 0.10.0 Beta" to listOf(
        "Cada lista «Avanzada» puede tener su propia velocidad y tono, cambio de canción y volumen parejo. Al salir de ella vuelve lo general.",
        "El teléfono puede vibrar con los golpes graves de la música, en Ajustes › Comportamiento. Apagado de fábrica."
    ),
    "Interfaz 0.14.0" to listOf(
        "En Editar lista › Avanzada, los cuatro ajustes ya funcionan: en cada uno eliges «Usar el general» o uno propio de la lista.",
        "Con el ecualizador apagado, sus controles se bloquean hasta que lo enciendes.",
        "«BitperfectXMixed», en Audio y salida: directo al DAC, con el ecualizador y todos tus ajustes. Solo Nepantla procesa la música.",
        "Reemplaza a «Modo exclusivo (prototipo)» de Nepantla Depuración.",
        "Página nueva en Ajustes: Comportamiento."
    ),
    "Nepantla 0.9.0 Beta" to listOf("Botón «BitPerfect»: con un DAC USB, la música le llega directo y sin cambios, y si una canción no llega intacta te dice por qué."),
    "Nepantla 0.8.0 Beta" to listOf(
        "Todo junto en una sola app: el modo USB exclusivo (prototipo, en Nepantla Depuración), los temas, el reporte completo y los arreglos del motor.",
        "Volumen parejo tiene un modo Automático, que viene puesto: por álbum cuando oyes un disco en su orden, y por canción cuando vas mezclando.",
        "El volumen de la canción que suena se mide sin esperar a que termine el análisis de tu música."
    ),
    "Interfaz 0.13.1" to listOf("«BitPerfect» se pone en dorado al encenderlo.", "«BitperfectXMixed» y «Nativo» salen como «Próximamente», para teléfonos con un DAC interno dedicado."),
    "Interfaz 0.13.0" to listOf(
        "El botón «BitPerfect», en Audio y salida. Al apagarlo, tus ajustes vuelven como los tenías.",
        "Se quita «Regla de BitPerfect (prueba)» de Motor y mezcla: la reemplaza el botón."
    ),
    "Interfaz 0.12.1" to listOf("Con el USB exclusivo encendido, Audio y el reproductor dicen «USB directo», y ya no avisan que Android convierte la música.",
        "El registro anota cuándo entras y sales de Nepantla."),
    "Interfaz 0.12.0" to listOf("«Volumen parejo» explica cada modo, y se puede desactivar."),
    "Interfaz 0.11.1" to listOf("Al corregir el BPM de una canción, «÷2» y «×2» lo cambian a la mitad o al doble con un toque."),
    "Interfaz 0.11.0" to listOf("«Exportar reporte» dice también qué DAC está conectado y cómo va el modo USB exclusivo."),
    "Nepantla 0.7.0 Beta" to listOf(
        "Temas: cambia los colores, el fondo, la letra, las esquinas y la portada de fondo de toda la app.",
        "Haz el tuyo, ábrelo o compártelo en un archivo .neptema. Vienen cinco de muestra. De fábrica no hay ninguno puesto."
    ),
    "Interfaz 0.10.0" to listOf(
        "Los temas están en Ajustes › Apariencia y en Ajustes › Extensiones y temas, con vista previa de noche y de día.",
        "Si un tema trae colores que no se leerían, Nepantla los ajusta."
    ),
    "Nepantla 0.6.0 Beta" to listOf(
        "Numeración nueva: la app, el motor y la interfaz llevan cada uno su versión, y sube la de lo que cambia.",
        "La interfaz 1.6.1 ahora es la 0.8.1. Las de antes conservan aquí el número que tenían.",
        "«Acerca de» separa el ecosistema Nepantla de las tecnologías externas, con la versión de cada una."
    ),
    "Interfaz 0.9.1" to listOf(
        "Nepantla Depuración: «Exportar reporte» lleva ahora el informe completo del motor (.nadreport) y su versión legible (.txt), y puedes quitar títulos y nombres.",
        "El reporte dice también por qué Android cerró la app, cómo están la batería y la memoria, tus ajustes de audio y los formatos de tu biblioteca.",
        "Un cierre inesperado ya no se pierde si después falla una canción, y también se guarda si la app sonaba sin abrir la pantalla.",
        "Corregido: al exportar una grabación sin títulos, dos avisos todavía los llevaban."
    ),
    "Interfaz 0.9.0" to listOf(
        "Al apagar el modo exclusivo en un teléfono con MediaTek, Nepantla puede avisarle a Android para no tener que reconectar el DAC. Es una prueba y necesita Shizuku: se activa en Nepantla Depuración › DAC USB."
    ),
    "Interfaz 0.8.5" to listOf(
        "Al apagar el modo exclusivo solo se pide reconectar el DAC en los teléfonos con MediaTek, donde de verdad hace falta.",
        "Nepantla Depuración › DAC USB: una prueba para reiniciar el DAC al salir."
    ),
    "Interfaz 0.8.4" to listOf("Al encender el modo exclusivo, los datos del DAC son los del que está conectado, y no los del anterior."),
    "Interfaz 0.8.3" to listOf(
        "Nepantla Depuración › DAC USB muestra a qué va el DAC, su búfer y si hubo cortes.",
        "Al salir del modo exclusivo no se reproduce nada hasta reconectar el DAC, y se dice por qué."
    ),
    "Interfaz 0.8.2" to listOf(
        "Al buscar fotos, descripciones o artistas, el texto del avance ya no parpadea ni dice que espera el Wi-Fi cuando no es eso.",
        "La búsqueda va más rápido, sin pasar del límite de MusicBrainz."
    ),
    "Interfaz 0.8.1" to listOf(
        "Ajustes › Respaldo: guarda en un archivo .nep tus ajustes, ecualizadores, favoritos, listas e historial, y restáuralos en este teléfono o en otro.",
        "Fotos y descripciones de artistas y álbumes, con su fuente y su licencia. Vienen apagadas: se encienden en Ajustes › Biblioteca › Artistas.",
        "Con esa opción, los álbumes sin portada, como las ISO de SACD, también la buscan en internet.",
        "Vuelve el botón para borrar los datos de MusicBrainz, que no se veía.",
        "En Audio › Salida puedes elegir AudioTrack, la salida clásica de Android."
    ),
    "Interfaz 1.5.5" to listOf(
        "Las ISO de SACD encuentran su portada aunque la imagen no se llame «cover», también en una carpeta de escaneos.",
        "«Detalles» muestra el año, el artista del álbum y el formato de los archivos que Android no sabe abrir."
    ),
    "Interfaz 1.5.4" to listOf(
        "Los discos en un solo archivo con hoja .cue, y las ISO de SACD, salen separados en sus canciones, en su álbum y en orden."
    ),
    "Interfaz 1.5.3" to listOf(
        "Al conectar un teléfono se dice qué se va a compartir, y tú decides de quién recibes archivos."
    ),
    "Interfaz 1.5.2" to listOf(
        "Política de privacidad nueva, con contacto.",
        "Nepantla Depuración ya no marca uso del motor en pausa o sin música."
    ),
    "Interfaz 1.5.1" to listOf(
        "La radio se minimiza deslizándola, y desde el minirreproductor se vuelve a ella con un toque.",
        "PlaylistDJ, el experimento de Nepantla Depuración: en horizontal, con la rejilla de golpes y efectos en bucle."
    ),
    "Interfaz 1.5.0" to listOf(
        "Radio por internet: pon tus propias estaciones. Las tres de muestra se pueden borrar.",
        "«Compartir letra» ya funciona.",
        "Un ecualizador para cada dispositivo: audífonos, bocina o DAC."
    ),
    "Interfaz 1.4.1" to listOf(
        "Las playlists automáticas, en Inicio: «Hechas para ti».",
        "Tus favoritos, listas e historial siguen a cada canción si la mueves o si Android le cambia el número interno.",
        "Ya abren las licencias, el código fuente y la política de privacidad."
    ),
    "Interfaz 1.3.1" to listOf(
        "Se ve cuando la música del otro teléfono se está sincronizando, y cuántas canciones llegaron.",
        "Si al controlar otro teléfono no llega su música, se dice por qué."
    ),
    "Interfaz 1.3.0" to listOf(
        "Conectar teléfonos: con un QR, con su dirección o sin código si ya se conocen.",
        "Enviar canciones y álbumes al otro teléfono, guardarlos aquí y ver cómo van.",
        "Al controlar otro teléfono ves también su música, para ponerla ahí.",
        "El volumen del reproductor mueve el del teléfono que controlas."
    ),
    "Interfaz 1.2.0" to listOf(
        "Ajustes nuevos, en Simple o Avanzado, con el ajolote.",
        "Tema de día, de noche y negro AMOLED, y de dónde sale el color.",
        "Portada animada: el cover.mp4 del álbum, en el Álbum y el Reproductor.",
        "Seis modos de repetición, discos y lados de vinilo, y etiquetas de Single y EP.",
        "Listas en .m3u8.",
        "Ecualizador nuevo, gráfico y paramétrico: para todo, una canción, un álbum o una lista."
    ),
    "Motor 0.41.1" to listOf("Los visualizadores y los últimos arreglos del USB directo, juntos."),
    "Motor 0.41.0" to listOf("Para los visualizadores, mide el volumen de cada canal, las bandas y la velocidad de lo que se oye. El sonido no cambia."),
    "Motor 0.40.2" to listOf(
        "En USB directo, una canción ya no se queda quieta al saltar muy rápido de una a otra. Pasaba muy rara vez.",
        "El reporte cuenta también los cortes del USB directo justo al empezar la música."
    ),
    "Motor 0.40.1" to listOf("Al volver a entrar al modo directo después de un cierre de golpe, recuerda el volumen y el reloj que tenía el DAC."),
    "Motor 0.40.0" to listOf("Para la vibración, encuentra también los golpes de la voz o de todo, con más o menos detalle. El sonido no cambia."),
    "Motor 0.39.1" to listOf("La vibración y el reporte de qué frenó al teléfono en cada corte, juntos."),
    "Motor 0.39.0" to listOf("Encuentra los golpes graves de lo que suena y dice cuándo se oyen, para vibrar con ellos. El sonido no cambia."),
    "Motor 0.38.1" to listOf("En USB exclusivo, si la música se corta, el reporte dice también qué frenó al teléfono."),
    "Motor 0.38.0" to listOf("Dice, canción por canción, si llega intacta al DAC y, si no, todo lo que la cambia."),
    "Motor 0.37.1" to listOf("En USB exclusivo, la música se prepara con más tiempo, para que no se corte al cambiar de aplicación.",
        "El reporte dice «USB directo» cuando la música sale así, y si se cortó, cuánto tardó en volver."),
    "Motor 0.37.0" to listOf("El USB exclusivo, la segunda opción de BPM y los formatos nuevos, juntos."),
    "Motor 0.36.0" to listOf(
        "Un disco en un solo FLAC con su hoja .cue por dentro sale separado en sus canciones.",
        "Suenan los DFF comprimidos con DST, y las grabaciones 3GP con AMR.",
        "Los MKA y WebM hechos con ffmpeg muestran su título, su artista, su álbum y su portada.",
        "PlaylistDJ ya no puede cerrarse al quitar los audífonos o al salir de la consola."
    ),
    "Motor 0.35.3" to listOf("Al salir del modo USB exclusivo se comprueba en qué frecuencia quedó el reloj del DAC, y se anota en el diagnóstico."),
    "Motor 0.35.2" to listOf("Al salir del modo USB exclusivo, el DAC recupera también la frecuencia de su reloj."),
    "Motor 0.35.1" to listOf("Al salir del modo USB exclusivo, el DAC recupera el volumen que tenía. Antes se quedaba con el de Nepantla, y Android sonaba casi mudo."),
    "Motor 0.35.0" to listOf(
        "USB exclusivo (prototipo, apagado al abrir la app): la música va directo al DAC, cada canción en su frecuencia si el DAC la tiene.",
        "Empieza a −40 dB, y si el DAC se desconecta, pausa sin pasar a la bocina."
    ),
    "Motor 0.34.7" to listOf(
        "Una canción detectada a menos de 70 BPM ya no se muestra al doble.",
        "Se guarda la segunda opción de BPM, por si se contó el doble o la mitad: tu música se vuelve a analizar."
    ),
    "Motor 0.34.6" to listOf("Salida por AudioTrack, opcional. Si no abre, la música sigue por AAudio."),
    "Motor 0.34.5" to listOf(
        "Lee el índice de pistas de las ISO de SACD.",
        "Mide la salida por la que de verdad suena, también si el teléfono manda Nepantla a otro dispositivo que el resto.",
        "Si la salida cambia de frecuencia, se ajusta sola (Android 14 en adelante)."
    ),
    "Motor 0.34.3" to listOf(
        "Los archivos dañados o cortados se avisan y la música sigue.",
        "Los MP3 pegados de distinto formato suenan todos, y en un Ogg con varias canciones se salta la que no se puede leer.",
        "Algunos HE-AAC ya no suenan lentos ni con un lado menos.",
        "PlaylistDJ encuentra mejor los golpes en canciones con partes tranquilas."
    ),
    "Motor 0.34.2" to listOf(
        "Si Android corta la salida de audio, la música vuelve en la misma posición.",
        "Al cambiar de audífonos o bocina se usa la frecuencia del nuevo.",
        "BPM y tonalidad con un detector propio: tu música se vuelve a analizar."
    ),
    "Motor 0.34.1" to listOf("Menos trabajo mientras suena, sobre todo con una fila larga."),
    "Motor 0.34.0" to listOf(
        "El Vorbis en 5.1 de calidad baja y algunos MP3 ya no salen mal ni pierden trozos.",
        "Suenan los WAV de más de 4 GB (RF64) y los M4A de 88.2 y 96 kHz, y los FLAC de 32 bits ya no suenan a ruido.",
        "Los MP3 pegados y los Ogg con varias canciones suenan enteros."
    ),
    "Motor 0.33.0" to listOf("Suenan las ISO de SACD comprimidas con DST."),
    "Motor 0.32.0" to listOf(
        "Todo el sonido se procesa en 64 bits, y se convierte una sola vez al entregarlo.",
        "La fase y el filtro empinado de SoXR ahora sí se aplican: el estilo Cálido suena como debía.",
        "A 16 bits, el ruido del dither se lleva a donde menos se oye (noise shaping). A 24 bits también hay dither.",
        "Crossfeed para audífonos, en Audio y salida. Apagado de fábrica.",
        "Ecualizador gráfico de 12 bandas. Los perfiles de 10 se convierten solos.",
        "Ahorro para teléfonos modestos, en Motor y mezcla."
    ),
    "Motor 0.31.0" to listOf(
        "Formatos nuevos: AC-3, E-AC-3, DTS y DTS-HD, HE-AAC, Musepack, Speex, AMR, WavPack con DSD e ISO de SACD sin comprimir.",
        "El diagnóstico dice qué decodificador usa cada canción."
    ),
    "Motor 0.28.0" to listOf("Revisa si tus archivos están dañados y calcula su ritmo y su tono."),
    "Motor 0.27.0" to listOf("La biblioteca abre al momento y se puede buscar por la letra."),
    "Motor 0.26.0" to listOf("Recuerda el formato de salida de cada dispositivo."),
    "También" to listOf("Mezcla entre canciones (crossfade) y control de velocidad y tono.")
)

// Para pegarlo en un reporte: nada personal
fun datosDelEquipo(app: String, motor: String?, interfaz: String, modelo: String, android: String): String =
    "Nepantla $app · Motor ${motor ?: "no disponible"} · Interfaz $interfaz · $modelo · Android $android"

@Composable
internal fun AjustesAcercaDe(onAbrir: (SeccionAjustes) -> Unit) {
    val context = LocalContext.current
    // Llamada al motor (JNI): una sola vez, no en cada recomposición
    val versionMotor = remember { MotorNepantla.version() }
    var error by remember { mutableStateOf(RegistroErrores.leer(context)) }
    var viendoError by remember { mutableStateOf(false) }

    if (PreferenciasVisuales.ajolote) TarjetaAjolote(AJOLOTE_MEXICANO, "Nepantla ${BuildConfig.VERSION_NAME}", "Una app de México para el mundo.", anchoDibujo = 200.dp)
    GrupoDeFilas {
        fila("novedades") { FilaQueAbre("Novedades", "Lo nuevo y lo corregido", R.drawable.ic_sparkle) { onAbrir(SeccionAjustes.NOVEDADES) } }
    }
    SeccionDeFilas("Ecosistema Nepantla") {
        fila("app") {
            // 7 toques seguidos: Nepantla Depuración
            var toques by remember { mutableIntStateOf(0) }
            val aviso = remember { arrayOfNulls<Toast>(1) }
            fun avisar(texto: String) {
                aviso[0]?.cancel()
                aviso[0] = Toast.makeText(context, texto, Toast.LENGTH_SHORT).also { it.show() }
            }
            LaunchedEffect(toques) { if (toques > 0) { delay(3_000); toques = 0 } }
            FilaDato("Nepantla", BuildConfig.VERSION_NAME, "La app") {
                if (Depuracion.activa) avisar("Nepantla Depuración ya está activada")
                else {
                    toques++
                    avisoDeToques(toques)?.let(::avisar)
                    if (toques >= TOQUES_PARA_DEPURAR) { toques = 0; Depuracion.activar(context) }
                }
            }
        }
        fila("motor") { FilaDato("Motor", versionMotor ?: "No incluido", "Nepantla Core: el sonido") }
        fila("interfaz") { FilaDato("Interfaz", BuildConfig.VERSION_INTERFAZ, "Las pantallas") }
        fila("codecs") { FilaDato("Nepantla Codecs", VERSION_CODECS, "AC-3, E-AC-3, DTS, ADPCM, Matroska, ISO de SACD y más\nMPL 2.0") }
        fila("cuiclatl") { FilaDato("Nepantla Cuiclatl", VERSION_CUICLATL, "BPM, tonalidad, golpes y calidad") }
    }
    SeccionDeFilas("Creador y desarrollador principal") { fila("creador") { Creador { onAbrir(SeccionAjustes.DESARROLLO) } } }
    SeccionDeFilas("Ayuda y privacidad") {
        fila("reportar") { FilaAjuste("Reportar un problema", "Cuéntanos qué falló", icono = R.drawable.ic_flag, onClick = { onAbrir(SeccionAjustes.REPORTAR) }) }
        fila("error") {
            FilaAjuste(
                "Último error registrado", error?.lineSequence()?.drop(4)?.firstOrNull { it.isNotBlank() } ?: "Ninguno", icono = R.drawable.ic_info,
                onClick = if (error != null) ({ viendoError = true }) else null
            )
        }
        fila("privacidad") { FilaAjuste("Política de privacidad", "Qué se guarda y qué sale de tu teléfono", icono = R.drawable.ic_shield, onClick = { onAbrir(SeccionAjustes.PRIVACIDAD) }) }
    }
    SeccionDeFilas("Código y licencias") {
        fila("tecnologias") { FilaQueAbre("Tecnologías", "Lo que otras personas hicieron y Nepantla usa", R.drawable.ic_vinyl) { onAbrir(SeccionAjustes.TECNOLOGIAS) } }
        fila("codigo") { FilaAjuste("Código fuente", "Dónde descargar el código de las librerías", icono = R.drawable.ic_code, onClick = { onAbrir(SeccionAjustes.CODIGO) }) }
        fila("licencias") { FilaAjuste("Ver licencias", "Textos completos y autores", icono = R.drawable.ic_check, onClick = { onAbrir(SeccionAjustes.LICENCIAS) }) }
    }
    if (!PreferenciasVisuales.ajolote) Text(
        "Una app de México para el mundo.", Modifier.fillMaxWidth().padding(24.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
    )
    if (viendoError) error?.let { texto ->
        DialogoError(texto, onCerrar = { viendoError = false }) { RegistroErrores.borrar(context); error = null; viendoError = false }
    }
}

@Composable
internal fun AjustesTecnologias() {
    SeccionDeFilas("En las pantallas") { CREDITOS_INTERFAZ.forEach { c -> fila(c.nombre) { FilaExterna(c) } } }
    SeccionDeFilas("En el motor") { CREDITOS_MOTOR.forEach { c -> fila(c.nombre) { FilaExterna(c) } } }
    NotaDeSeccion("Sus textos completos están en Licencias.")
}

@Composable
private fun FilaExterna(c: Credito) = FilaDato(c.nombre, c.version.orEmpty(), listOfNotNull(c.nota, c.licencia).joinToString("\n"))

// Nombre a la izquierda y el dato a la derecha
@Composable
internal fun FilaDato(nombre: String, dato: String, nota: String? = null, onClick: (() -> Unit)? = null) {
    Row(
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(nombre, style = MaterialTheme.typography.bodyLarge)
            nota?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Text(dato, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun Creador(onDesarrollo: () -> Unit) {
    val enlaces = LocalUriHandler.current
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxWidth().clickable(onClick = onDesarrollo).padding(16.dp)
        ) {
            Text("Andrew Skarlet", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("Sobre el desarrollo de Nepantla ›", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
        FilledTonalIconButton({ runCatching { enlaces.openUri(GITHUB_CREADOR) } }, Modifier.size(56.dp), shape = CircleShape) {
            Icon(painterResource(R.drawable.ic_code), "GitHub de Andrew Skarlet", Modifier.size(26.dp))
        }
        Text("GitHub", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun DialogoError(texto: String, onCerrar: () -> Unit, onLimpiar: () -> Unit) {
    val copiar = rememberCopiar()
    AlertDialog(
        onDismissRequest = onCerrar,
        title = { BarrasDeHoja(ajustarBordes = false); Text("Último error registrado") },
        text = { Text(texto, style = MaterialTheme.typography.bodySmall, maxLines = 18, overflow = TextOverflow.Ellipsis) },
        confirmButton = { TextButton({ copiar("Error de Nepantla", texto, "Error copiado") }) { Text("Copiar") } },
        dismissButton = { TextButton(onLimpiar) { Text("Limpiar") } }
    )
}

@Composable
private fun rememberCopiar(): (etiqueta: String, texto: String, aviso: String) -> Unit {
    val context = LocalContext.current
    val portapapeles = LocalClipboard.current
    val alcance = rememberCoroutineScope()
    return { etiqueta, texto, aviso ->
        alcance.launch { portapapeles.setClipEntry(ClipEntry(ClipData.newPlainText(etiqueta, texto))) }
        Toast.makeText(context, aviso, Toast.LENGTH_SHORT).show()
    }
}

// ----- Páginas de texto -----

@Composable
internal fun Parrafo(texto: String) = Text(texto, style = MaterialTheme.typography.bodyLarge)

@Composable
internal fun AjustesNovedades() = NOVEDADES.forEach { (version, cambios) ->
    SeccionDeFilas(version) {
        fila(version) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                cambios.forEach { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Text("•"); Text(it, style = MaterialTheme.typography.bodyMedium) } }
            }
        }
    }
}

@Composable
internal fun AjustesDesarrollo() {
    TarjetaFuncion("Sobre el desarrollo de Nepantla") {
        Parrafo("Nepantla es un proyecto de desarrollo independiente, concebido y dirigido desde México.")
        Parrafo(
            "Durante su desarrollo hemos utilizado herramientas de inteligencia artificial como apoyo en tareas de programación, análisis, depuración e " +
                "investigación técnica. La que más colaboró fue Claude Code, de Anthropic."
        )
        Parrafo("Creemos que la inteligencia artificial es una herramienta de ingeniería, no un sustituto del criterio, la responsabilidad ni las decisiones de quienes desarrollan un producto.")
        Parrafo(
            "La arquitectura, la dirección técnica, los objetivos, las decisiones de implementación y la validación del proyecto están bajo la responsabilidad " +
                "de su desarrollador principal."
        )
        Parrafo("No buscamos ocultar las herramientas que utilizamos. Preferimos que nuestro trabajo sea evaluado por lo que construimos, la calidad de su implementación y la experiencia que ofrecemos.")
        if (PreferenciasVisuales.ajolote) Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) { Dibujo(AJOLOTE_CON_CORAZON, Modifier.width(152.dp)) }
        Text(
            "Nepantla no está afiliada ni respaldada por Anthropic.", Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// Con los informes que ya hace la app. A dónde se mandan aún no se decide
@Composable
internal fun AjustesReportar() {
    val copiar = rememberCopiar()
    var viendoSesiones by remember { mutableStateOf(false) }
    val context = LocalContext.current
    TarjetaAjolote(AJOLOTE_DETECTIVE, "Cuéntanos qué falló", "Anota qué estabas haciendo y qué pasó. Si puedes, agrega una captura y estos datos.", enFila = true, anchoDibujo = 110.dp)
    val motor = remember { MotorNepantla.version() }
    val error = remember { RegistroErrores.leer(context) }
    SeccionDeFilas("Datos que ayudan") {
        fila("app") { FilaDato("Nepantla", BuildConfig.VERSION_NAME) }
        fila("motor") { FilaDato("Motor", motor ?: "No disponible") }
        fila("telefono") { FilaDato("Teléfono", "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}") }
        fila("error") { FilaDato("Último error", if (error == null) "Ninguno" else "Está en Acerca de") }
    }
    BotonGrande("Copiar los datos", Modifier.padding(horizontal = 16.dp, vertical = MARGEN_DE_BLOQUE)) {
        copiar(
            "Equipo", datosDelEquipo(BuildConfig.VERSION_NAME, motor, BuildConfig.VERSION_INTERFAZ, "${Build.MANUFACTURER} ${Build.MODEL}", Build.VERSION.RELEASE),
            "Datos copiados"
        )
    }
    GrupoDeFilas {
        fila("sesiones") { FilaQueAbre("Sesiones guardadas", "Lo que grabaste del motor, para compartirlo", R.drawable.ic_stats) { viendoSesiones = true } }
    }
    NotaDeSeccion("$PROXIMAMENTE: mandarlo desde aquí.")
    if (viendoSesiones) HistorialDiagnostico(onCerrar = { viendoSesiones = false })
}
