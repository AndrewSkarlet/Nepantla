package com.project.nepantla

import com.project.nepantla.artistas.Artista
import com.project.nepantla.busqueda.Normalizacion

// ---------- Orden de Álbumes, Canciones y Artistas en Biblioteca (sin Android) ----------

enum class CriterioBiblioteca(
    private val nombre: String,   // admite {o}
    private val asc: String,     // qué significa «ascendente»; {x} = álbumes / canciones / artistas; {o} = o / a
    private val desc: String,
    val ascPorDefecto: Boolean,
    val necesitaExtras: Boolean = false
) {
    AGREGADO("Añadid{o}s recientemente", "Lo más antiguo primero", "L{o}s últim{o}s {x} incorporad{o}s primero", false),
    TITULO("Título", "A–Z", "Z–A", true),
    ARTISTA("Artista", "Agrupad{o}s alfabéticamente por artista", "Agrupad{o}s por artista, de Z a A", true),
    ANIO("Año de lanzamiento", "Más antigu{o}s primero", "Más recientes primero", false, true),
    CANCIONES("Número de canciones", "Menor cantidad primero", "Mayor cantidad primero", false),
    DURACION("Duración total", "L{o}s más cort{o}s primero", "L{o}s más larg{o}s primero", false),
    ULTIMA("Última reproducción", "L{o}s escuchad{o}s hace más tiempo", "L{o}s {x} escuchad{o}s recientemente", false),
    REPRODUCCIONES("Reproducciones", "L{o}s menos escuchad{o}s primero", "L{o}s más escuchad{o}s primero", false),
    // Solo se ofrece a quien puntúa con estrellas (Puntuar.kt)
    ESTRELLAS("Estrellas", "L{o}s de menos estrellas primero", "L{o}s de más estrellas primero", false);

    // «Canciones» es femenino: «Añadidas», «Las últimas canciones»; álbumes y artistas, masculino
    fun titulo(plural: String) = concordar(nombre, plural)

    fun detalle(ascendente: Boolean, plural: String) = concordar(if (ascendente) asc else desc, plural)

    // Para una pastilla: «Agregadas», «Más oídas»
    fun corto(plural: String) = concordar(
        when (this) {
            AGREGADO -> "Agregad{o}s"; TITULO -> "Título"; ARTISTA -> "Artista"; ANIO -> "Año"; CANCIONES -> "Canciones"
            DURACION -> "Duración"; ULTIMA -> "Última vez"; REPRODUCCIONES -> "Más oíd{o}s"; ESTRELLAS -> "Estrellas"
        }, plural
    )

    private fun concordar(texto: String, plural: String): String {
        val genero = if (plural == pluralDe(SeccionBiblioteca.CANCIONES) || plural == pluralDe(SeccionBiblioteca.LISTAS)) "a" else "o"
        // «Los» es la excepción: su femenino es «Las»
        return texto
            .replace("L{o}s", if (genero == "a") "Las" else "Los")
            .replace("{o}", genero)
            .replace("{x}", plural)
    }

    // Solo el título y el artista dan letras para el índice A–Z
    val alfabetico: Boolean get() = this == TITULO || this == ARTISTA
}

data class OrdenBiblioteca(val criterio: CriterioBiblioteca = CriterioBiblioteca.TITULO, val ascendente: Boolean = true) {
    val esPredeterminado: Boolean get() = criterio == CriterioBiblioteca.TITULO && ascendente

    fun serializar() = "${criterio.name}:${if (ascendente) "asc" else "desc"}"

    companion object {
        fun deTexto(texto: String?): OrdenBiblioteca {
            val partes = texto?.split(':') ?: return OrdenBiblioteca()
            val c = CriterioBiblioteca.entries.firstOrNull { it.name == partes.getOrNull(0) } ?: return OrdenBiblioteca()
            return OrdenBiblioteca(c, partes.getOrNull(1) != "desc")
        }
        fun alElegir(c: CriterioBiblioteca) = OrdenBiblioteca(c, c.ascPorDefecto)
    }
}

// Qué criterios tiene cada sección
fun criteriosDe(seccion: SeccionBiblioteca): List<CriterioBiblioteca> = when (seccion) {
    SeccionBiblioteca.ALBUMES -> CriterioBiblioteca.entries - CriterioBiblioteca.ESTRELLAS
    SeccionBiblioteca.CANCIONES -> listOf(
        CriterioBiblioteca.TITULO, CriterioBiblioteca.ARTISTA, CriterioBiblioteca.AGREGADO, CriterioBiblioteca.ANIO,
        CriterioBiblioteca.DURACION, CriterioBiblioteca.ULTIMA, CriterioBiblioteca.REPRODUCCIONES, CriterioBiblioteca.ESTRELLAS
    )
    SeccionBiblioteca.ARTISTAS -> listOf(
        CriterioBiblioteca.TITULO, CriterioBiblioteca.AGREGADO, CriterioBiblioteca.CANCIONES,
        CriterioBiblioteca.DURACION, CriterioBiblioteca.ULTIMA, CriterioBiblioteca.REPRODUCCIONES
    )
    SeccionBiblioteca.LISTAS -> emptyList()
}

fun pluralDe(seccion: SeccionBiblioteca) = when (seccion) {
    SeccionBiblioteca.ALBUMES -> "álbumes"
    SeccionBiblioteca.CANCIONES -> "canciones"
    SeccionBiblioteca.ARTISTAS -> "artistas"
    SeccionBiblioteca.LISTAS -> "listas"
}

// Lo que se sabe de un elemento para ordenarlo
class Metricas(
    val titulo: String,
    val artista: String,
    val agregado: Long,        // segundos desde 1970
    val anio: Int,             // 0 = no se sabe
    val canciones: Int,
    val duracionMs: Long,
    val recencia: Int,         // 0 = nunca sonó; mayor = sonó más recientemente
    val reproducciones: Int,
    val estrellas: Int = 0     // 0 = sin puntuar
)

private fun metricasDe(
    ids: List<Long>, veces: Map<Long, Int>, recientes: List<Long>, extras: Map<Long, ExtrasCancion>
): Triple<Int, Int, Int> {
    var rep = 0
    var mejor = 0
    var anio = 0
    for (id in ids) {
        rep += veces[id] ?: 0
        val pos = recientes.indexOf(id)
        if (pos >= 0) mejor = maxOf(mejor, recientes.size - pos)
        anio = maxOf(anio, extras[id]?.anio ?: 0)
    }
    return Triple(rep, mejor, anio)
}

fun metricasAlbum(g: GrupoAlbum, extras: Map<Long, ExtrasCancion>, veces: Map<Long, Int>, recientes: List<Long>): Metricas {
    val (rep, rec, anio) = metricasDe(g.pistas.map { it.id }, veces, recientes, extras)
    return Metricas(g.nombre, g.artista, g.pistas.maxOfOrNull { it.fechaAgregada } ?: 0L, anio,
        g.pistas.size, g.pistas.sumOf { it.duracionMs }, rec, rep)
}

fun metricasCancion(c: Cancion, extras: Map<Long, ExtrasCancion>, veces: Map<Long, Int>, recientes: List<Long>, estrellas: (Long) -> Int = { 0 }): Metricas {
    val (rep, rec, anio) = metricasDe(listOf(c.id), veces, recientes, extras)
    return Metricas(c.titulo, c.artista, c.fechaAgregada, anio, 1, c.duracionMs, rec, rep, estrellas(c.id))
}

fun metricasArtista(a: Artista, extras: Map<Long, ExtrasCancion>, veces: Map<Long, Int>, recientes: List<Long>): Metricas {
    val (rep, rec, anio) = metricasDe(a.canciones.map { it.id }, veces, recientes, extras)
    return Metricas(a.nombre, a.nombre, a.canciones.maxOfOrNull { it.fechaAgregada } ?: 0L, anio,
        a.canciones.size, a.canciones.sumOf { it.duracionMs }, rec, rep)
}

// Orden estable. Lo que no tiene el dato (año 0, nunca sonó) va SIEMPRE al final, en cualquier dirección.
// Desempates: título A–Z.
// El título y el artista se normalizan una sola vez por elemento, no en cada comparación.
private class Ordenable<T>(val item: T, val metricas: Metricas, val titulo: String, val artista: String)

fun <T> ordenarBiblioteca(items: List<T>, orden: OrdenBiblioteca, metricas: (T) -> Metricas): List<T> {
    val porArtista = orden.criterio == CriterioBiblioteca.ARTISTA
    val m = items.map {
        val x = metricas(it)
        Ordenable(it, x, Normalizacion.normalizar(x.titulo), if (porArtista) Normalizacion.normalizar(x.artista) else "")
    }
    val titulo = Comparator<Ordenable<T>> { a, b -> a.titulo.compareTo(b.titulo) }
    fun texto(sel: (Ordenable<T>) -> String) = Comparator<Ordenable<T>> { a, b ->
        val c = sel(a).compareTo(sel(b))
        if (orden.ascendente) c else -c
    }
    fun numero(sel: (Metricas) -> Long, ausente: (Metricas) -> Boolean = { false }) = Comparator<Ordenable<T>> { a, b ->
        val x = ausente(a.metricas); val y = ausente(b.metricas)
        when {
            x && y -> 0
            x -> 1
            y -> -1
            else -> sel(a.metricas).compareTo(sel(b.metricas)).let { if (orden.ascendente) it else -it }
        }
    }
    val base: Comparator<Ordenable<T>> = when (orden.criterio) {
        CriterioBiblioteca.TITULO -> texto { it.titulo }
        CriterioBiblioteca.ARTISTA -> texto { it.artista }
        CriterioBiblioteca.AGREGADO -> numero({ it.agregado })
        CriterioBiblioteca.ANIO -> numero({ it.anio.toLong() }, { it.anio <= 0 })
        CriterioBiblioteca.CANCIONES -> numero({ it.canciones.toLong() })
        CriterioBiblioteca.DURACION -> numero({ it.duracionMs })
        CriterioBiblioteca.ULTIMA -> numero({ it.recencia.toLong() }, { it.recencia <= 0 })
        CriterioBiblioteca.REPRODUCCIONES -> numero({ it.reproducciones.toLong() })
        CriterioBiblioteca.ESTRELLAS -> numero({ it.estrellas.toLong() }, { it.estrellas <= 0 })
    }
    return m.sortedWith(base.then(titulo)).map { it.item }
}

// Texto que da la letra del índice A–Z para este orden (null = sin índice)
fun textoDeIndice(orden: OrdenBiblioteca, m: Metricas): String? = when (orden.criterio) {
    CriterioBiblioteca.TITULO -> m.titulo
    CriterioBiblioteca.ARTISTA -> m.artista
    else -> null
}
