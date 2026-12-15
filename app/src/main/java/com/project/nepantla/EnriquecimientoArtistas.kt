package com.project.nepantla

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.project.nepantla.artistas.Artista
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
// Todo pasa por aquí y solo si el usuario enciende «Enriquecer información con MusicBrainz» y
// pulsa Iniciar. La biblioteca nunca espera a este servicio. Lo único que sale del teléfono es el
// nombre normalizado de un artista y, solo para desempatar, hasta 3 títulos de sus álbumes.
object EnriquecimientoArtistas {
    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var almacen: AlmacenMusicBrainz? = null
    private var colaInterna: ColaEnriquecimiento? = null
    // Un limitador para toda la app: respeta el ritmo aunque se reinicie la cola
    private val limitador = LimitadorRitmo()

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

    // Wi-Fi o Ethernet siempre; datos móviles solo si el usuario lo permitió
    fun redPermitida(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val red = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(red) ?: return false
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
        val enCasa = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        return enCasa || AjustesArtistas.permitirDatosMoviles
    }

    fun trabajos(artistas: List<Artista>): List<TrabajoMB> = artistas.map { a ->
        TrabajoMB(a.clave, a.albumes.map { it.nombre }.filter { it.isNotBlank() }.distinct().take(3))
    }

    fun iniciar(context: Context, artistas: List<Artista>) {
        if (!AjustesArtistas.enriquecerMusicBrainz) return
        cola(context).iniciar(alcance, trabajos(artistas))
    }

    fun pausar(context: Context) = cola(context).pausar()
    fun reanudar(context: Context) = cola(context).reanudar()

    fun apagar(context: Context) {
        colaInterna?.detener()
    }

    fun reintentar(context: Context, artistas: List<Artista>) {
        almacen(context).reintentarSinCoincidenciaYErrores()
        iniciar(context, artistas)
    }

    fun borrarDatos(context: Context) {
        colaInterna?.detener()
        almacen(context).borrarTodo()
    }

    // Línea discreta de la página del artista (datos ya guardados; no consulta nada)
    fun info(context: Context, artista: Artista): String? = InfoMusicBrainz.texto(almacen(context)[artista.clave])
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
