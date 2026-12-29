package com.project.nepantla

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.project.nepantla.busqueda.Normalizacion

// ---------- Buscar un ajuste (Andrew, 28 dic 2026) ----------
//
// La lupa de Ajustes solo busca ajustes, también los de Sonido; la música se busca en Inicio y en Biblioteca. La lista se escribe a mano:
// lo que una página enseña depende de lo que esté encendido, y aquí tiene que salir siempre. BuscarAjusteTest revisa que cada
// título siga existiendo en la app.

internal class AjusteBuscable(
    val titulo: String, val detalle: String,
    // Otras formas de llamarlo
    val palabras: String = "",
    val seccion: SeccionAjustes? = null, val sonido: PaginaSonido? = null
) {
    val lugar: String get() = if (sonido != null) "Sonido › ${sonido.titulo}" else seccion!!.let { s -> listOfNotNull(s.padre?.titulo, s.titulo).joinToString(" › ") }
}

private fun s(p: PaginaSonido, titulo: String, detalle: String, palabras: String = "") = AjusteBuscable(titulo, detalle, palabras, sonido = p)
private fun a(p: SeccionAjustes, titulo: String, detalle: String, palabras: String = "") = AjusteBuscable(titulo, detalle, palabras, seccion = p)

internal val AJUSTES_BUSCABLES: List<AjusteBuscable> = listOf(
    a(SeccionAjustes.PERFIL, "Perfil", "Tu nombre, tu foto y lo que más escuchas", "cuenta usuario avatar estadisticas"),
    a(SeccionAjustes.APARIENCIA, "Negro AMOLED", "El fondo del modo oscuro, negro puro", "oscuro noche pantalla oled"),
    a(SeccionAjustes.APARIENCIA, "Portada de fondo", "La portada de lo que suena, detrás de toda la app", "caratula difuminada fondo"),
    a(SeccionAjustes.APARIENCIA, "Luz", "De día, de noche o lo que diga el teléfono", "tema claro oscuro modo automatico"),
    a(SeccionAjustes.APARIENCIA, "Color", "Los colores de la portada, los del teléfono o uno tuyo", "tema material you acento claro oscuro"),
    a(SeccionAjustes.APARIENCIA, "Letra", "El tipo de letra de la app", "fuente tipografia"),
    a(SeccionAjustes.APARIENCIA, "Portada ligera", "Para teléfonos modestos", "rendimiento lento desenfoque"),
    a(SeccionAjustes.APARIENCIA, "Animaciones", "Apágalas para ahorrar batería", "movimiento bateria"),
    a(SeccionAjustes.COMPORTAMIENTO, "Permitir portadas animadas", "El cover.mp4 de tus álbumes", "video caratula"),
    a(SeccionAjustes.APARIENCIA, "Mostrar al ajolote", "La mascota en Ajustes y Biblioteca", "mascota"),
    a(SeccionAjustes.TEMAS, "Temas", "Hechos por ti o por otros", "neptema apariencia css"),
    a(SeccionAjustes.TEMAS, "Poner el widget", "Lo que suena, en la pantalla de inicio", "inicio escritorio launcher"),
    a(SeccionAjustes.COMPORTAMIENTO, "Vibrar con la música", "El teléfono vibra con los graves", "vibracion haptica"),
    a(SeccionAjustes.CARPETAS, "Agregar carpeta", "De dónde sale tu biblioteca", "directorio ruta sd"),
    a(SeccionAjustes.CARPETAS, "Solo estas carpetas", "Esconde lo que está fuera de ellas", "excluir ocultar whatsapp"),
    a(SeccionAjustes.CARPETAS, "Omitir grabaciones", "Sin las de la grabadora ni las de llamadas", "excluir ocultar llamadas"),
    a(SeccionAjustes.BIBLIOTECA, "Preferir la imagen de la carpeta", "Antes que la que trae cada canción", "portada caratula cover folder incrustada"),
    a(SeccionAjustes.BIBLIOTECA, "Portadas como foto de artista", "Para los que no tienen foto", "imagen artista"),
    a(SeccionAjustes.BIBLIOTECA, "Completar con MusicBrainz", "Identifica a tus artistas", "internet datos artista"),
    a(SeccionAjustes.BIBLIOTECA, "Fotos y descripciones", "De tus artistas y álbumes, de internet", "imagen wikipedia biografia portadas"),
    a(SeccionAjustes.PUNTUAR, "Puntuar canciones", "Con favoritas, «Me gusta» o estrellas", "calificar rating favoritas corazon"),
    a(SeccionAjustes.BIBLIOTECA, "Reconstruir biblioteca", "Vuelve a leer todo desde cero", "borrar etiquetas arreglar"),
    a(SeccionAjustes.ANALIZADOR, "Analizar mi música", "Archivos dañados, ritmo y tono", "bpm tonalidad cuiclatl revisar"),
    a(SeccionAjustes.CONECTAR, "Juntos", "Otros teléfonos y modo fiesta", "red wifi compartir conectar control remoto codigo qr"),
    a(SeccionAjustes.RESPALDO, "Guardar un respaldo", "Tus listas, favoritas y ajustes en un archivo", "copia seguridad exportar nep"),
    a(SeccionAjustes.RESPALDO, "Restaurar un respaldo", "De un archivo .nep", "copia seguridad importar nep"),
    a(SeccionAjustes.RESPALDO, "Respaldo automático", "Cada día, cada semana o cada mes", "copia seguridad programar solo nep"),
    a(SeccionAjustes.COMPORTAMIENTO, "Visualizador", "Lo que se mueve con la música", "ondas espectro vu"),
    a(SeccionAjustes.EXTENSIONES, "Extensiones", "De otras apps", "plugin complemento descargar"),
    a(SeccionAjustes.COMPORTAMIENTO, "Video en el reproductor", "Si la canción tiene uno al lado", "clip musical"),
    a(SeccionAjustes.ACERCA, "Opciones avanzadas", "Más detalles técnicos", "experto simple"),
    a(SeccionAjustes.NOVEDADES, "Novedades", "Lo nuevo y lo corregido", "version cambios actualizacion"),
    a(SeccionAjustes.REPORTAR, "Reportar un problema", "Cuéntanos qué falló", "error falla informe ayuda"),
    a(SeccionAjustes.PRIVACIDAD, "Política de privacidad", "Qué se guarda y qué sale de tu teléfono", "datos permisos"),
    a(SeccionAjustes.TECNOLOGIAS, "Tecnologías", "Lo que otras personas hicieron y Nepantla usa", "librerias creditos versiones"),
    a(SeccionAjustes.LICENCIAS, "Licencias", "Textos completos y autores", "codigo creditos"),
    s(PaginaSonido.ESTILO, "Estilo", "Cómo suena Nepantla, sin mover el ecualizador", "calido neutro soxr"),
    s(PaginaSonido.ECUALIZADOR, "Ecualizador", "El de toda tu música", "eq graves agudos bajos bandas preset"),
    s(PaginaSonido.ECUALIZADOR, "Compresor", "Acerca lo suave a lo fuerte", "efectos volumen noche"),
    s(PaginaSonido.ECUALIZADOR, "Reverberación", "Como si sonara en una sala", "efectos eco sala"),
    s(PaginaSonido.VOLUMEN, "Volumen parejo", "Que todas suenen igual de fuerte", "replaygain normalizar sonoridad lufs"),
    s(PaginaSonido.CAMBIO, "Cambio de canción", "Sin pausas, o mezclando una con otra", "crossfade gapless transicion mezcla"),
    s(PaginaSonido.CAMBIO, "Fundido al pausar", "El volumen baja y sube suave", "fade pausa"),
    s(PaginaSonido.AUDIFONOS, "Mis audífonos", "Un ajuste hecho para tu modelo", "autoeq auriculares"),
    s(PaginaSonido.AUDIFONOS, "Balance", "Más de un lado que del otro", "izquierda derecha oido"),
    s(PaginaSonido.AUDIFONOS, "Sonido mono", "Lo mismo en los dos lados", "un oido accesibilidad"),
    s(PaginaSonido.AUDIFONOS, "Crossfeed para audífonos", "Como escuchar bocinas", "auriculares"),
    s(PaginaSonido.DISPOSITIVOS, "Cambiar salida de audio", "Bocina, Bluetooth o cable", "altavoz dispositivo bluetooth dac"),
    s(PaginaSonido.DISPOSITIVOS, "Ver la salida en el reproductor", "En la píldora de en medio", "mezclador frecuencia"),
    s(PaginaSonido.TECNICO, "Remuestreador", "Quién cambia la frecuencia", "soxr rubato resampler calidad"),
    s(PaginaSonido.TECNICO, "Bits del motor", "16, 24 o flotante", "profundidad dither"),
    s(PaginaSonido.TECNICO, "Frecuencia de muestreo", "La de la salida", "khz hz 48 96 192"),
    s(PaginaSonido.TECNICO, "Seguir si el DAC no acepta una canción", "En BitPerfect", "usb dac bitperfect detener frecuencia"),
    s(PaginaSonido.TECNICO, "Volumen máximo", "Directo al DAC, hasta 120", "volumen extra usb dac bitperfect bitperfectxmixed más fuerte subir potencia 110 120"),
    s(PaginaSonido.TECNICO, "Salida de BitperfectXMixed", "La misma frecuencia para todas", "usb dac bitperfectxmixed fija khz"),
    s(PaginaSonido.TECNICO, "Recordar el modo", "BitPerfect al abrir con el DAC conectado", "usb dac exclusivo bitperfect")
)

// Todas las palabras tienen que estar. Primero las que lo llevan en el título
internal fun buscarAjustes(consulta: String): List<AjusteBuscable> {
    val pedidas = Normalizacion.normalizar(consulta).split(' ').filter { it.isNotEmpty() }
    if (pedidas.isEmpty()) return emptyList()
    return AJUSTES_BUSCABLES.mapNotNull { x ->
        val titulo = Normalizacion.normalizar(x.titulo)
        val todo = "$titulo ${Normalizacion.normalizar(x.detalle)} ${x.palabras} ${Normalizacion.normalizar(x.lugar)}"
        // Desde el inicio de una palabra: «eq» no es «bosque»
        fun esta(texto: String, p: String) = texto.startsWith(p) || " $p" in texto
        when {
            pedidas.all { esta(titulo, it) } -> 0 to x
            pedidas.all { esta(todo, it) } -> 1 to x
            else -> null
        }
    }.sortedBy { it.first }.map { it.second }
}

@Composable
internal fun ResultadosDeAjustes(consulta: String, onSeccion: (SeccionAjustes) -> Unit) {
    val encontrados = remember(consulta) { buscarAjustes(consulta) }
    Column {
        encontrados.groupBy { it.lugar }.forEach { (lugar, grupo) ->
            SeccionDeFilas(lugar) {
                grupo.forEach { x ->
                    fila(x.titulo) {
                        FilaQueAbre(x.titulo, x.detalle, x.seccion?.icono ?: R.drawable.ic_waveform) {
                            if (x.sonido != null) EstadoUI.paginaDeSonidoPedida = x.sonido.name else onSeccion(x.seccion!!)
                        }
                    }
                }
            }
        }
        MensajeSuave(
            if (consulta.isBlank() || encontrados.isNotEmpty()) "Aquí solo salen ajustes. La música se busca en Inicio y en Biblioteca."
            else "Ningún ajuste se llama así. La música se busca en Inicio y en Biblioteca."
        )
    }
}
