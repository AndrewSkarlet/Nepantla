package com.project.nepantla

import org.json.JSONObject

// ---------- El EQ de cada canción de la cola (0.16.0 #4D) ----------
//
// La app decide qué perfil suena en cada canción (perfilEfectivo: playlist de origen > canción >
// álbum > dispositivo > global > ninguno) y se lo manda a Core con la petición por pista (campo `eq`, #4B). Core
// lo cambia en la frontera (#4C). Todo lo de aquí es lógica pura (con pruebas); la base la pone
// AlmacenEq y el reproductor la llama en su hilo del motor.

// Lo que suena en una pista: de qué nivel sale y el perfil (texto v1 para Core), o sin EQ
data class EqDePista(val fuente: FuenteEq, val perfilId: Long?, val nombre: String?, val texto: String?) {
    // El hash del texto (el mismo que calcula Core): identifica la memoria del preamp adaptativo
    val hash: String? = texto?.let(MemoriaAdaptativo::hashPerfil)

    // El objeto que viaja a Core: el perfil con su nombre y nivel (datos extra que Core muestra en
    // sus eventos; no cambian el sonido ni el hash, que es el del texto sin ellos)
    fun objetoMotor(): JSONObject? = texto?.let {
        JSONObject(it).put("nombre", nombre ?: JSONObject.NULL).put("nivel", fuente.name)
    }

    // Para fijarEcualizadorPista: el perfil con nombre, o el TEXTO "null" (sin EQ)
    val textoMotor: String get() = objetoMotor()?.toString() ?: MotorNepantla.EQ_PISTA_SIN_EQ

    // Para el diagnóstico (EQ_PISTA_APLICADO)
    fun aJson(): JSONObject = JSONObject()
        .put("nivel", fuente.name)
        .put("perfil", nombre ?: JSONObject.NULL)
        .put("perfil_id", perfilId ?: JSONObject.NULL)
        .put("hash", hash ?: JSONObject.NULL)

    fun descripcion(): String = when (fuente) {
        FuenteEq.NINGUNO -> "sin ecualizador"
        else -> "«${nombre ?: "?"}» (${NOMBRES_NIVEL_EQ.getValue(fuente)})"
    }

    companion object {
        val NINGUNO = EqDePista(FuenteEq.NINGUNO, null, null, null)

        fun de(efectivo: EqEfectivo, guardado: PerfilGuardado?): EqDePista =
            if (guardado == null) NINGUNO
            else EqDePista(efectivo.fuente, guardado.id, guardado.nombre, guardado.perfil.aJson())
    }
}

val NOMBRES_NIVEL_EQ = mapOf(
    FuenteEq.PLAYLIST to "playlist", FuenteEq.CANCION to "canción", FuenteEq.ALBUM to "álbum",
    FuenteEq.DISPOSITIVO to "dispositivo",
    FuenteEq.GLOBAL to "global", FuenteEq.NINGUNO to "ninguno"
)

// El contexto de una canción de la cola, con lo que lleva su MediaItem: id de MediaStore, álbum
// (la clave de claveAlbumEq, desde los metadatos) y la playlist de origen
fun contextoEqDe(mediaId: String?, album: String?, artistaAlbum: String?, artista: String?, playlist: String?): ContextoEq =
    ContextoEq(
        // Las de las carpetas elegidas (APE, WavPack, DSD…) tienen id negativo; un archivo abierto de fuera no es de la biblioteca
        mediaId = mediaId?.toLongOrNull()?.takeIf { it >= 0 || UrisCanciones.conoce(it) },
        // La misma clave que Cancion.claveAlbumEq (la que guarda la interfaz)
        album = claveAlbumEq(album, artistaAlbum, artista),
        playlist = playlist
    )

// La petición por pista (JSON de ganancia) con el EQ de la pista: `eq` (objeto o null) y, si hay
// perfil, su hash y lo que se recuerda del preamp adaptativo para esta canción con él
fun peticionConEq(peticion: String, eq: EqDePista, memoriaDb: Double?): String {
    val j = runCatching { JSONObject(peticion) }.getOrNull() ?: JSONObject()
    j.remove("eq_adaptativo_db")
    j.remove("eq_perfil")
    if (eq.texto == null) {
        j.put("eq", JSONObject.NULL)
    } else {
        j.put("eq", eq.objetoMotor())
        j.put("eq_perfil", eq.hash)
        memoriaDb?.let { j.put("eq_adaptativo_db", it) }
    }
    return j.toString()
}

// Edición en vivo: ¿hay que avisar a Core? Solo si cambió lo que suena (el hash; los dos sin EQ
// cuentan como iguales). Un cambio de nivel o de nombre con el mismo perfil no toca el audio.
fun cambiaElSonido(antes: EqDePista?, ahora: EqDePista): Boolean = antes == null || antes.hash != ahora.hash

// Caché del EQ por contexto. Se vacía cuando cambia la generación de AlmacenEq (cualquier cambio
// de perfiles o asignaciones). La generación se lee ANTES de calcular: si algo cambia mientras se
// calcula, la siguiente consulta ve otra generación y vuelve a calcular.
class CacheEqPistas(
    private val generacion: () -> Long,
    private val maximo: Int = 256,
    private val calcular: (ContextoEq) -> EqDePista
) {
    private val valores = HashMap<ContextoEq, EqDePista>()
    private var vista = Long.MIN_VALUE
    var calculos = 0
        private set

    @Synchronized
    fun de(c: ContextoEq): EqDePista {
        val g = generacion()
        if (g != vista) { valores.clear(); vista = g }
        valores[c]?.let { return it }
        if (valores.size >= maximo) valores.clear()
        calculos++
        return calcular(c).also { valores[c] = it }
    }
}

// ---------- Migración del EQ global temporal (una sola vez) ----------
//
// Hasta 0.16.0 el EQ era un texto suelto (AjustesAudio.perfilEcualizador, la pantalla temporal).
// La primera vez se guarda como perfil «Global» y se asigna como global. Idempotente: queda
// marcada en la base (eq_migraciones) en la misma transacción, y nunca sobrescribe un «Global» que
// ya exista.

const val NOMBRE_PERFIL_GLOBAL = "Global"
const val MIGRACION_GLOBAL = "global_temporal_v1"

enum class ResultadoMigracionEq {
    YA_HECHA,           // marcada: no se repite
    SIN_PERFIL,         // no había EQ temporal
    GLOBAL_YA_ASIGNADO, // ya hay un global elegido: no se toca
    INVALIDO,           // el texto guardado no es un perfil válido
    CREADO,             // perfil «Global» nuevo, asignado
    EXISTENTE_IGUAL,    // ya había un «Global» con lo mismo: se asigna
    CREADO_COPIA        // había un «Global» distinto: no se sobrescribe; se crea «Global (copia)»
}

fun migrarGlobalTemporal(base: BaseSql, perfiles: PerfilesEq, asignaciones: AsignacionesEqSql, texto: String): ResultadoMigracionEq =
    base.transaccion {
        val hecha = base.consultar("SELECT 1 FROM eq_migraciones WHERE clave = ?", MIGRACION_GLOBAL).isNotEmpty()
        if (hecha) return@transaccion ResultadoMigracionEq.YA_HECHA
        val perfil = texto.takeIf { it.isNotBlank() }?.let { PerfilEq.desdeJson(it).valor }
        val r = when {
            texto.isBlank() -> ResultadoMigracionEq.SIN_PERFIL
            asignaciones.global() != null -> ResultadoMigracionEq.GLOBAL_YA_ASIGNADO
            perfil == null -> ResultadoMigracionEq.INVALIDO
            else -> {
                val existente = perfiles.listar().firstOrNull { claveNombreEq(it.nombre) == claveNombreEq(NOMBRE_PERFIL_GLOBAL) }
                when {
                    existente == null -> perfiles.crear(NOMBRE_PERFIL_GLOBAL, perfil).valor
                        ?.also { asignaciones.fijarGlobal(it.id) }
                        ?.let { ResultadoMigracionEq.CREADO } ?: ResultadoMigracionEq.INVALIDO
                    existente.perfil == perfil -> {
                        asignaciones.fijarGlobal(existente.id)
                        ResultadoMigracionEq.EXISTENTE_IGUAL
                    }
                    else -> perfiles.crear(nombreDeCopia(NOMBRE_PERFIL_GLOBAL) { perfiles.nombreOcupado(it) }, perfil).valor
                        ?.also { asignaciones.fijarGlobal(it.id) }
                        ?.let { ResultadoMigracionEq.CREADO_COPIA } ?: ResultadoMigracionEq.INVALIDO
                }
            }
        }
        base.ejecutar("INSERT INTO eq_migraciones (clave, hecha) VALUES (?, ?)", MIGRACION_GLOBAL, System.currentTimeMillis())
        r
    }

// ---------- La pantalla temporal del EQ editaba el perfil global ----------
//
// Ya no la usa la app (Interfaz 1.2.0 #19: EqBorradores.kt); queda con sus pruebas.
// Desde #4D la pantalla temporal (deslizadores) cambia el perfil
// asignado como global; si no hay, usa o crea «Global» y lo asigna. "" (Sin EQ) = sin global.
// Devuelve el id del global que quedó (null = sin global).
fun guardarComoGlobal(base: BaseSql, perfiles: PerfilesEq, asignaciones: AsignacionesEqSql, texto: String): Long? = base.transaccion {
    if (texto.isBlank()) {
        if (asignaciones.global() != null) asignaciones.fijarGlobal(null)
        return@transaccion null
    }
    val perfil = PerfilEq.desdeJson(texto).valor ?: return@transaccion asignaciones.global()
    val actual = asignaciones.global()?.let { perfiles.obtener(it) }
        ?: perfiles.listar().firstOrNull { claveNombreEq(it.nombre) == claveNombreEq(NOMBRE_PERFIL_GLOBAL) }
    val id = when {
        actual == null -> perfiles.crear(NOMBRE_PERFIL_GLOBAL, perfil).valor?.id
        actual.perfil != perfil -> perfiles.guardar(actual.id, perfil).valor?.id
        else -> actual.id
    }
    if (id != null && asignaciones.global() != id) asignaciones.fijarGlobal(id)
    id
}

// ---------- Playlist renombrada o borrada (0.16.0 #4D) ----------
//
// Colecciones solo guarda las listas. Aquí lo demás: la cola en memoria (reproductor vivo) y la
// guardada siguen el nombre nuevo (o dejan de venir de una playlist si se borró), y el EQ asignado
// a la playlist se mueve con ella (o se va). Llamar en el hilo principal.
object PlaylistsEnCola {
    fun renombrada(context: android.content.Context, viejo: String, nuevo: String) = cambiar(context, viejo, nuevo)

    fun borrada(context: android.content.Context, nombre: String) = cambiar(context, nombre, null)

    private fun cambiar(context: android.content.Context, viejo: String, nuevo: String?) {
        if (viejo == nuevo) return
        val app = context.applicationContext
        ReproductorNepantla.activo?.get()?.renombrarPlaylistEnCola(viejo, nuevo)
        AlmacenEq.moverBorrador(app, ObjetivoEq.playlist(viejo), nuevo?.let(ObjetivoEq::playlist))
        runCatching { AlmacenCola.hilo.execute { AlmacenCola.renombrarPlaylist(app, viejo, nuevo) } }
        AlmacenEq.enSegundoPlano {
            val a = AlmacenEq.asignaciones(app)
            if (nuevo == null) a.borrarPlaylist(viejo) else a.renombrarPlaylist(viejo, nuevo)
        }
    }
}
