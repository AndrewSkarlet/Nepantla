package com.project.nepantla

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.project.nepantla.artistas.BibliotecaArtistas
import com.project.nepantla.artistas.SinCorrecciones
import com.project.nepantla.artistas.agruparArtistas
import com.project.nepantla.artistas.musicbrainz.EstadoMB
import com.project.nepantla.artistas.musicbrainz.confirmado
import com.project.nepantla.artistas.musicbrainz.AlmacenMusicBrainz
import com.project.nepantla.artistas.musicbrainz.ClienteLimitado
import com.project.nepantla.artistas.musicbrainz.ClienteMusicBrainzHttp
import com.project.nepantla.artistas.musicbrainz.ColaEnriquecimiento
import com.project.nepantla.artistas.musicbrainz.InfoMusicBrainz
import com.project.nepantla.artistas.musicbrainz.LimitadorRitmo
import com.project.nepantla.artistas.musicbrainz.Persistencia
import com.project.nepantla.artistas.musicbrainz.ResolutorMusicBrainz
import com.project.nepantla.artistas.musicbrainz.TrabajoMB
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

// ---------- MusicBrainz en el teléfono (opcional) ----------
//
// Las fotos y las descripciones son otra opción, y pasan por FichasInternet.kt.
// Todo pasa por aquí y solo si el usuario enciende «Enriquecer información con MusicBrainz» y
// pulsa Iniciar. La biblioteca nunca espera a este servicio. Lo único que sale del teléfono es el
// nombre normalizado de un artista y, solo para desempatar, hasta 3 títulos de sus álbumes.
object EnriquecimientoArtistas {
    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var almacen: AlmacenMusicBrainz? = null
    private var colaInterna: ColaEnriquecimiento? = null
    // Un limitador para toda la app: respeta el ritmo aunque se reinicie la cola
    internal val limitador = LimitadorRitmo()

    @Synchronized
    fun almacen(context: Context): AlmacenMusicBrainz =
        almacen ?: AlmacenMusicBrainz(PersistenciaArchivo(File(context.applicationContext.filesDir, "musicbrainz.tsv"))).also { almacen = it }

    @Synchronized
    fun cola(context: Context): ColaEnriquecimiento {
        colaInterna?.let { return it }
        val app = context.applicationContext
        val cliente = ClienteLimitado(ClienteMusicBrainzHttp(ClienteMusicBrainzHttp.agente(BuildConfig.VERSION_NAME)), limitador)
        return ColaEnriquecimiento(
            resolutor = ResolutorMusicBrainz(cliente),
            almacen = almacen(app),
            redPermitida = { redPermitida(app) }
        ).also { colaInterna = it }
    }

    // Wi-Fi o Ethernet siempre; datos móviles solo si el usuario lo permitió. Con una VPN (Proton, etc.)
    // la red activa es la VPN y muchas no dicen qué hay debajo: si no se cobra por datos, es Wi-Fi o cable
    fun redPermitida(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val red = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(red) ?: return false
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
        val enCasa = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
            (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && !cm.isActiveNetworkMetered)
        return enCasa || AjustesArtistas.permitirDatosMoviles
    }

    // Qué consultar: primero los nombres que aún están SIN RESOLVER (si MusicBrainz los confirma con una
    // coincidencia fiable pasan a ser identidades) y después las identidades verificadas (para su MBID,
    // tipo, país y año). Los créditos completos no verificados («A & B») no se consultan: no son un nombre.
    fun trabajos(bib: BibliotecaArtistas): List<TrabajoMB> =
        bib.candidatos.map { TrabajoMB(it.clave, it.albumes) } +
            bib.artistas.filter { it.verificado }.map { a ->
                TrabajoMB(a.clave, a.albumes.map { it.nombre }.filter { it.isNotBlank() }.distinct().take(3))
            }

    fun iniciar(context: Context, bib: BibliotecaArtistas) {
        if (!AjustesArtistas.enriquecerMusicBrainz) return
        cola(context).iniciar(alcance, trabajos(bib))
    }

    // ----- La evidencia de MusicBrainz llega al resolutor de artistas -----
    // Solo cuenta lo RESUELTO con MBID: lo ambiguo, lo que no tuvo coincidencia y los errores no son evidencia.
    // Cambia cuando se confirma (o se borra) un artista: las pantallas vuelven a agrupar solo entonces.
    fun firma(context: Context): Int = almacen(context).todas().count { it.estado == EstadoMB.RESUELTO && !it.mbid.isNullOrBlank() }

    fun agrupar(context: Context, canciones: List<com.project.nepantla.Cancion>, albumes: List<com.project.nepantla.GrupoAlbum>): BibliotecaArtistas {
        val a = almacen(context)
        return agruparArtistas(canciones, albumes, SinCorrecciones) { a.confirmado(it) }
    }

    // Lo que ya calculó la lectura de la biblioteca, salvo que MusicBrainz haya confirmado algo
    fun resolver(context: Context, datos: DatosBiblioteca): BibliotecaArtistas =
        if (firma(context) == 0) datos.artistas else agrupar(context, datos.unicas, datos.albumes)

    // El identificador de un solo artista, con las mismas reglas y sin repetir lo ya consultado. null = no se sabe quién es
    suspend fun identificar(context: Context, artista: com.project.nepantla.artistas.Artista): String? {
        val guardado = almacen(context)
        val ahora = System.currentTimeMillis()
        if (!guardado.pendiente(artista.clave, ahora)) return guardado[artista.clave]?.takeIf { it.estado == EstadoMB.RESUELTO }?.mbid
        val cliente = ClienteLimitado(ClienteMusicBrainzHttp(ClienteMusicBrainzHttp.agente(BuildConfig.VERSION_NAME)), limitador)
        val entrada = ResolutorMusicBrainz(cliente).resolver(
            artista.clave, artista.albumes.map { it.nombre }.filter { it.isNotBlank() }.distinct().take(3), ahora, guardado[artista.clave]?.intentos ?: 0
        )
        guardado.guardar(entrada)
        return entrada.mbid
    }

    fun pausar(context: Context) = cola(context).pausar()
    fun reanudar(context: Context) = cola(context).reanudar()

    fun apagar(context: Context) {
        colaInterna?.detener()
    }

    fun reintentar(context: Context, bib: BibliotecaArtistas) {
        almacen(context).reintentarSinCoincidenciaYErrores()
        iniciar(context, bib)
    }

    fun borrarDatos(context: Context) {
        colaInterna?.detener()
        almacen(context).borrarTodo()
    }

    // Línea discreta de la página del artista (datos ya guardados; no consulta nada)
    fun info(context: Context, artista: com.project.nepantla.artistas.Artista): String? = InfoMusicBrainz.texto(almacen(context)[artista.clave])
}

// Archivo con escritura atómica: se escribe uno temporal y se renombra
private class PersistenciaArchivo(private val archivo: File) : Persistencia {
    override fun leer(): String? = runCatching { archivo.takeIf { it.exists() }?.readText(Charsets.UTF_8) }.getOrNull()

    override fun escribir(texto: String) {
        runCatching {
            val temporal = File(archivo.parentFile, archivo.name + ".tmp")
            temporal.writeText(texto, Charsets.UTF_8)
            if (!temporal.renameTo(archivo)) {
                archivo.delete()
                temporal.renameTo(archivo)
            }
        }
    }
}
