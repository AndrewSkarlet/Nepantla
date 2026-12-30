package com.project.nepantla

import com.project.nepantla.busqueda.Normalizacion
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.abs

// ---------- Respaldos .nep ----------
//
// Un .nep es un ZIP con `respaldo.json` y las imágenes que elegiste. Aquí va lo que no toca Android (con pruebas en
// RespaldoTest); leer y escribir en el teléfono, en RespaldoAndroid.kt. El formato, en docs/FORMATO_NEP.md.
//
// Los favoritos, las listas y el historial apuntan a ids de este teléfono, que en otro son de otras canciones. Por eso el
// archivo lleva las señas de cada canción (nombre, tamaño, título…), y al restaurar se busca cuál es aquí.

const val EXTENSION_NEP = ".nep"
private const val FORMATO_NEP = "nepantla-respaldo"
const val VERSION_NEP = 1
private const val ENTRADA_JSON = "respaldo.json"
// Va al final, vacía: ZipInputStream no avisa si el archivo se cortó justo entre dos entradas
private const val ENTRADA_FIN = "fin"

// Topes para un archivo dañado o elegido por error: sin ellos podría llenar la memoria o el disco
internal const val MAXIMO_JSON_NEP = 32_000_000
private const val MAXIMO_IMAGEN_NEP = 8_000_000L
private const val MAXIMO_IMAGENES_NEP = 5_000
private const val MAXIMO_TODAS_NEP = 500_000_000L
private const val PROFUNDIDAD_NEP = 64

// ---------- Qué se guarda ----------

enum class TipoAjuste { SI_NO, ENTERO, DECIMAL, TEXTO, CONJUNTO }

// Solo esto se lee y se escribe, y con su tipo: un valor de otro tipo cerraría la app cada vez que se abre.
// Un ajuste nuevo va aquí o en AJUSTES_FUERA (lo revisa RespaldoTest)
val AJUSTES_NEP: Map<String, Map<String, TipoAjuste>> = mapOf(
    "nepantla_ajustes" to
        deTipo(
            TipoAjuste.SI_NO, "audioAvanzado", "volumenVisible", "portadaLigera", "remuestreo_empinado", "limitador_suave", AjustesAudio.CLAVE_AHORRO,
            AjustesAudio.CLAVE_CROSSFADE_LINEAL, AjustesAudio.CLAVE_CROSSFADE_ALBUMES, AjustesAudio.CLAVE_MANTENER_TONO, AjustesAudio.CLAVE_MONO,
            "negro_amoled", "fondo_con_portada", "animaciones", "mostrar_ajolote", "video_cancion", AjustesVisual.CLAVE_LETRA, AjustesVisual.CLAVE_VU, AjustesVisual.CLAVE_SIEMPRE, "acepto_avanzado", "fiestaTurnos", "fiestaAprobar", Vibracion.CLAVE, AjustesAudio.CLAVE_DIRECTO_RECORDAR, AjustesAudio.CLAVE_DIRECTO_SOLTAR, AjustesAudio.CLAVE_SEGUIR_SI_NO_CABE
        ) +
        deTipo(TipoAjuste.ENTERO, "remuestreo_longitud_sinc", "frecuencia_salida", "fiestaTope", AjustesAudio.CLAVE_CROSSFADE, AjustesAudio.CLAVE_BALANCE, AjustesAudio.CLAVE_ANCHO, AjustesAudio.CLAVE_REVERBERACION, Vibracion.CLAVE_INTENSIDAD, Vibracion.CLAVE_DETALLE, AjustesVisual.CLAVE_RETRASO, AjustesAudio.CLAVE_FRECUENCIA_XMIXED, AjustesAudio.CLAVE_TOPE_VOLUMEN) +
        deTipo(TipoAjuste.DECIMAL, "rg_preamp", "rg_referencia", "margen_remuestreo", AjustesAudio.CLAVE_VELOCIDAD, AjustesAudio.CLAVE_SEMITONOS) +
        deTipo(
            TipoAjuste.TEXTO, "modo_audio", "remuestreo_tipo", "remuestreo_calidad", "remuestreo_fase", "bits_salida", AjustesAudio.CLAVE_RG_MODO, AjustesAudio.CLAVE_CROSSFEED, Vibracion.CLAVE_FUENTE,
            AjustesAudio.CLAVE_FUNDIDO_PAUSA, AjustesAudio.CLAVE_COMPRESOR, AjustesAudio.CLAVE_SALA,
            AjustesVisual.CLAVE_FUENTE, AjustesVisual.CLAVE_PARTICULAS, AjustesVisual.CLAVE_ULTIMO,
            "perfilNombre", "color_app", "intensidad_color", "tema", "backend_salida", "letra_app"
        ) +
        deTipo(TipoAjuste.CONJUNTO, Extensiones.CLAVE),
    // Cada tema se vuelve a revisar al abrir la app (TemasUsuario)
    "nepantla_temas" to deTipo(TipoAjuste.TEXTO, "guardados", "elegido") + deTipo(TipoAjuste.SI_NO, "claro"),
    "nepantla_biblioteca" to deTipo(TipoAjuste.TEXTO, "orden_albumes", "orden_canciones", "orden_artistas") +
        deTipo(TipoAjuste.ENTERO, "col_albumes", "col_canciones", "col_artistas"),
    "nepantla_artistas" to deTipo(TipoAjuste.SI_NO, "portadasDeAlbum"),
    "nepantla_carpetas" to deTipo(TipoAjuste.SI_NO, "omitir_grabaciones", "portada_de_carpeta"),
    "nepantla_analisis" to deTipo(TipoAjuste.SI_NO, "solo_cargando"),
    "nepantla_radio" to deTipo(TipoAjuste.TEXTO, "estaciones", "escuchadas") + deTipo(TipoAjuste.SI_NO, "directorio") + deTipo(TipoAjuste.ENTERO, "integradas"),
    COLECCIONES_NEP to deTipo(TipoAjuste.CONJUNTO, "favoritos", "no_gustan", "listas_avanzadas") +
        deTipo(TipoAjuste.TEXTO, "listas", "ordenes", "sonido_listas", "puntuar", "estrellas", "tempo_canciones"),
    // Las claves que acaban en «*» llevan detrás un id o un mes
    HISTORIAL_NEP to deTipo(TipoAjuste.TEXTO, "recientes", "mes_*") + deTipo(TipoAjuste.ENTERO, "veces_*"),
    CORRECCIONES_NEP to deTipo(TipoAjuste.TEXTO, "*"),
    AUDIOLIBROS_NEP to deTipo(TipoAjuste.CONJUNTO, "marcados", "quitados") + deTipo(TipoAjuste.TEXTO, LibrosEnCurso.CLAVE_PUNTOS, LibrosEnCurso.CLAVE_MARCAS)
)

// Lo que se queda fuera, y por qué
val AJUSTES_FUERA: Map<String, String> = mapOf(
    "nepantla_ajustes/$CLAVE_ECUALIZADOR" to "sale de la base de ecualizadores",
    "nepantla_ajustes/directo_modo" to "el que estaba encendido, con el DAC de este teléfono",
    "nepantla_ajustes/directo_al_maximo" to "se acepta en cada teléfono, con el DAC conectado",
    "nepantla_ajustes/directo_sin_terminar" to "si volver a él cerró la app, en este teléfono",
    "nepantla_ajustes/${Extensiones.CLAVE_ACEPTADAS}" to "se acepta en cada teléfono, viendo quién la firmó",
    "nepantla_artistas/musicbrainz" to "sale a internet: se acepta en cada teléfono",
    "nepantla_artistas/datosMoviles" to "va con MusicBrainz",
    "nepantla_artistas/fotosDeInternet" to "sale a internet: se acepta en cada teléfono",
    "nepantla_carpetas/arboles" to "el permiso de Android no se puede pasar",
    "nepantla_audiolibros/carpetas" to "el permiso de Android no se puede pasar",
    "nepantla_carpetas/solo_estas" to "sin sus carpetas, la biblioteca saldría vacía",
    "nepantla_analisis/activo" to "analizar gasta batería: se empieza a mano",
    "nepantla_temas/fuente_pruebas" to "cuántas veces no abrió la app con una fuente, en este teléfono",
    "nepantla_respaldo/*" to "la carpeta del respaldo automático es de este teléfono",
    "nepantla_red/*" to "la llave de los teléfonos emparejados no sale del teléfono",
    "nepantla_depuracion/*" to "diagnóstico",
    "nepantla_consumo/*" to "diagnóstico",
    "nepantla_privacidad/*" to "los nombres Bluetooth que se quitan de los informes",
    "nepantla_widget/*" to "lo último que sonó en este teléfono: solo es para dibujar el widget"
)

internal const val COLECCIONES_NEP = "nepantla_colecciones"
internal const val HISTORIAL_NEP = "nepantla_historial"
internal const val CORRECCIONES_NEP = "nepantla_correcciones_musica"
internal const val AUDIOLIBROS_NEP = "nepantla_audiolibros"

private fun deTipo(t: TipoAjuste, vararg claves: String) = claves.associateWith { t }

// null = esa clave no se guarda
fun tipoDeAjuste(archivo: String, clave: String): TipoAjuste? {
    val claves = AJUSTES_NEP[archivo] ?: return null
    return claves[clave] ?: claves.entries.firstOrNull { (c, _) -> c.endsWith("*") && clave.startsWith(c.dropLast(1)) }?.value
}

private fun leerValor(v: Any?, t: TipoAjuste): Any? = when (t) {
    TipoAjuste.SI_NO -> v as? Boolean
    TipoAjuste.ENTERO -> (v as? Number)?.toInt()
    TipoAjuste.DECIMAL -> (v as? Number)?.toFloat()?.takeIf { it.isFinite() }
    TipoAjuste.TEXTO -> v as? String
    TipoAjuste.CONJUNTO -> when (v) {
        is JSONArray -> (0 until v.length()).mapNotNullTo(LinkedHashSet()) { v.opt(it) as? String }
        is Set<*> -> v.filterIsInstanceTo(LinkedHashSet<String>())
        else -> null
    }
}

// Archivo de ajustes → clave → valor, solo con lo que se guarda y con su tipo
typealias AjustesGuardados = Map<String, Map<String, Any>>

fun ajustesParaGuardar(todos: (archivo: String) -> Map<String, *>): AjustesGuardados = AJUSTES_NEP.keys.associateWith { archivo ->
    todos(archivo).entries.mapNotNull { (k, v) -> tipoDeAjuste(archivo, k)?.let { leerValor(v, it) }?.let { k to it } }.toMap()
}

// ---------- Las señas de cada canción ----------

// `inicio`: es una pista de una hoja .cue o de un SACD, y las demás señas son las del archivo entero
data class SenasRespaldo(val archivo: SenasArchivo, val album: String, val inicio: Int? = null) {
    fun aJson(id: Long): JSONObject = JSONObject().put("id", id).put("nombre", archivo.nombre).put("tamano", archivo.tamano).put("segundos", archivo.segundos)
        .put("duracion_ms", archivo.duracionMs).put("titulo", archivo.titulo).put("artista", archivo.artista).put("album", album)
        .apply { archivo.ruta?.let { put("ruta", it) }; inicio?.let { put("inicio", it) } }

    companion object {
        fun deJson(j: JSONObject): Pair<Long, SenasRespaldo>? {
            val id = (j.opt("id") as? Number)?.toLong() ?: return null
            val nombre = j.optString("nombre").ifEmpty { return null }
            return id to SenasRespaldo(
                SenasArchivo(id, nombre, j.optLong("tamano"), j.optLong("segundos"), j.optLong("duracion_ms"), j.optString("titulo"), j.optString("artista"), j.opt("ruta") as? String),
                j.optString("album"), (j.opt("inicio") as? Number)?.toInt()
            )
        }
    }
}

// Una canción de aquí. `presente` = false: en una memoria que ahora no está puesta
class CancionDeAqui(val senas: SenasArchivo, val album: String, val presente: Boolean = true)

// `ids`: del respaldo → de aquí. `recordar`: las que no están; si llegan después, la biblioteca las reconoce (Mudanza.kt).
// `faltan`: cuántas no están
class Emparejadas(val ids: Map<Long, Long>, val recordar: List<SenasArchivo>, val faltan: Int)

private const val HOLGURA_MS = 2_000L

// La ruta sin la memoria en la que está: la tarjeta de otro teléfono se llama distinto
private fun rutaSinMemoria(ruta: String?): String? = rutaLegible(ruta)?.let {
    java.text.Normalizer.normalize(it.replace(Regex("""^/storage/(emulated/\d+|[^/]+)/"""), ""), java.text.Normalizer.Form.NFC).lowercase()
}

// `pistas`: (archivo de aquí, inicio) → id de la pista. `perdidas`: lo que esta biblioteca ya sabe que le falta
fun emparejar(
    respaldo: Map<Long, SenasRespaldo>, aqui: Collection<CancionDeAqui>, pistas: Map<Pair<Long, Int>, Long> = emptyMap(), perdidas: Collection<SenasArchivo> = emptyList()
): Emparejadas {
    val hay = aqui.sortedByDescending { it.presente }
    val porRuta = HashMap<String, CancionDeAqui>()
    for (c in hay) rutaSinMemoria(c.senas.ruta)?.let { porRuta.putIfAbsent(it, c) }
    val porNombre = hay.groupBy { it.senas.nombre.lowercase() }
    fun titulo(s: SenasArchivo) = Normalizacion.normalizar(s.artista) + "|" + Normalizacion.normalizar(s.titulo)
    val porTitulo = hay.groupBy { titulo(it.senas) }

    fun mismaDuracion(a: SenasArchivo, b: SenasArchivo) = a.duracionMs > 0 && b.duracionMs > 0 && abs(a.duracionMs - b.duracionMs) <= HOLGURA_MS
    fun mismoTitulo(a: SenasArchivo, b: SenasArchivo) = titulo(a) == titulo(b)
    // De varias iguales, la que comparte más carpetas
    fun masCerca(l: List<CancionDeAqui>, ruta: String?): CancionDeAqui? {
        val partes = ruta?.split('/')?.asReversed().orEmpty()
        return l.maxByOrNull { c -> rutaSinMemoria(c.senas.ruta)?.split('/')?.asReversed().orEmpty().zip(partes).takeWhile { (a, b) -> a == b }.size }
    }

    fun buscar(r: SenasRespaldo): CancionDeAqui? {
        val v = r.archivo
        val ruta = rutaSinMemoria(v.ruta)
        // En el mismo sitio puede haber otra canción: tiene que parecerse en algo más
        ruta?.let(porRuta::get)?.takeIf { it.senas.tamano == v.tamano || mismoTitulo(it.senas, v) }?.let { return it }
        val tocayas = porNombre[v.nombre.lowercase()].orEmpty()
        masCerca(tocayas.filter { it.senas.tamano == v.tamano }, ruta)?.let { return it }
        // Le cambiaron las etiquetas o la portada: pesa distinto
        masCerca(tocayas.filter { mismoTitulo(it.senas, v) && mismaDuracion(it.senas, v) }, ruta)?.let { return it }
        // En otro formato o con otro nombre. Sin artista o sin título, no hay con qué asegurarlo
        if (v.titulo.isBlank() || v.artista.isBlank() || v.artista == "Artista desconocido") return null
        val iguales = porTitulo[titulo(v)].orEmpty().filter { mismaDuracion(it.senas, v) }
        val album = Normalizacion.normalizar(r.album)
        return masCerca(iguales.filter { Normalizacion.normalizar(it.album) == album }, ruta) ?: iguales.singleOrNull()
    }

    val conocidas = perdidas.associateBy { it.exacta }
    val ids = LinkedHashMap<Long, Long>()
    val recordar = LinkedHashMap<Long, SenasArchivo>()
    var faltan = 0
    for ((id, r) in respaldo) {
        val c = buscar(r)
        if (r.inicio != null) {
            // Sin su hoja no hay pista a la que apuntar: se vuelve a restaurar cuando el disco esté
            val pista = c?.let { pistas[it.senas.id to r.inicio] }
            if (pista != null) ids[id] = pista else faltan++
        } else if (c != null) ids[id] = c.senas.id
        else {
            faltan++
            // El id del respaldo puede ser aquí el de otra canción: se guarda con uno que no es de nadie
            val v = r.archivo
            val aparte = conocidas[v.exacta]?.id ?: idArchivoPropio("aparte:$id:${v.nombre}:${v.tamano}:${v.segundos}")
            ids[id] = aparte
            recordar[aparte] = v.copy(id = aparte)
        }
    }
    return Emparejadas(ids, recordar.values.toList(), faltan)
}

// ---------- Pasar lo guardado a los ids de aquí ----------

// Los ids de canciones que aparecen en lo guardado
fun idsEnAjustes(a: AjustesGuardados): Set<Long> = buildSet {
    val c = a[COLECCIONES_NEP].orEmpty()
    listOf("favoritos", "no_gustan").forEach { k -> (c[k] as? Set<*>)?.forEach { (it as? String)?.toLongOrNull()?.let(::add) } }
    addAll(leerEstrellas(c["estrellas"] as? String).keys)
    addAll(leerTempos(c["tempo_canciones"] as? String).keys)
    leerListas(c["listas"] as? String).values.forEach(::addAll)
    for ((k, v) in a[HISTORIAL_NEP].orEmpty()) when {
        k == "recientes" -> (v as String).split(',').forEach { t -> t.toLongOrNull()?.let(::add) }
        k.startsWith("veces_") -> k.removePrefix("veces_").toLongOrNull()?.let(::add)
        k.startsWith("mes_") -> addAll(Historial.leerMes(v as String).keys)
    }
    a[CORRECCIONES_NEP].orEmpty().keys.forEach { k -> k.toLongOrNull()?.let(::add) }
    val libros = a[AUDIOLIBROS_NEP].orEmpty()
    libros.values.forEach { v -> (v as? Set<*>)?.forEach { (it as? String)?.toLongOrNull()?.let(::add) } }
    addAll(leerPuntos(libros[LibrosEnCurso.CLAVE_PUNTOS] as? String).keys)
    addAll(leerMarcasDeLibro(libros[LibrosEnCurso.CLAVE_MARCAS] as? String).keys)
}

internal fun leerListas(texto: String?): Map<String, List<Long>> = runCatching {
    val j = JSONObject(texto ?: return emptyMap())
    val m = LinkedHashMap<String, List<Long>>()
    for (n in j.keys()) j.optJSONArray(n)?.let { l -> m[n] = (0 until l.length()).mapNotNull { (l.opt(it) as? Number)?.toLong() } }
    m
}.getOrDefault(emptyMap())

private fun escribirListas(l: Map<String, List<Long>>): String = JSONObject().apply { l.forEach { (n, ids) -> put(n, JSONArray(ids)) } }.toString()

// `id`: el de aquí, o null si no se sabe cuál es y hay que quitarla
fun conIdsDeAqui(a: AjustesGuardados, id: (Long) -> Long?): AjustesGuardados = a.mapValues { (archivo, valores) ->
    fun conjunto(v: Any) = (v as Set<*>).mapNotNullTo(LinkedHashSet()) { (it as? String)?.toLongOrNull()?.let(id)?.toString() }
    when (archivo) {
        COLECCIONES_NEP -> valores.mapValues { (k, v) ->
            when (k) {
                "favoritos", "no_gustan" -> conjunto(v)
                "estrellas" -> escribirEstrellas(leerEstrellas(v as String).entries.mapNotNull { (i, n) -> id(i)?.let { it to n } }.toMap())
                "tempo_canciones" -> escribirTempos(leerTempos(v as String).entries.mapNotNull { (i, t) -> id(i)?.let { it to t } }.toMap())
                "listas" -> escribirListas(leerListas(v as String).mapValues { (_, l) -> l.mapNotNull(id).distinct() })
                else -> v
            }
        }
        HISTORIAL_NEP -> buildMap {
            for ((k, v) in valores) when {
                k == "recientes" -> put(k, (v as String).split(',').mapNotNull { it.toLongOrNull()?.let(id) }.distinct().joinToString(","))
                // Dos copias que aquí son una: se suma
                k.startsWith("veces_") -> k.removePrefix("veces_").toLongOrNull()?.let(id)?.let { n -> put("veces_$n", (get("veces_$n") as? Int ?: 0) + v as Int) }
                k.startsWith("mes_") -> put(k, Historial.escribirMes(Historial.sumar(Historial.leerMes(v as String).mapNotNull { (i, e) -> id(i)?.let { mapOf(it to e) } })))
            }
        }
        CORRECCIONES_NEP -> valores.entries.mapNotNull { (k, v) -> k.toLongOrNull()?.let(id)?.let { "$it" to v } }.toMap()
        AUDIOLIBROS_NEP -> valores.mapValues { (k, v) ->
            when (k) {
                LibrosEnCurso.CLAVE_PUNTOS -> escribirPuntos(leerPuntos(v as String).entries.mapNotNull { (i, p) -> id(i)?.let { it to p } }.toMap())
                LibrosEnCurso.CLAVE_MARCAS -> escribirMarcasDeLibro(leerMarcasDeLibro(v as String).entries.mapNotNull { (i, m) -> id(i)?.let { it to m } }.toMap())
                else -> conjunto(v)
            }
        }
        else -> valores
    }
}

// ---------- Los ecualizadores ----------

// La base entera de ecualizadores, de ida y de vuelta. Síncrono: fuera del hilo principal
class RespaldoEq(private val base: BaseSql) {
    init { EsquemaEq.crear(base) }

    private val tablas = mapOf(FuenteEq.PLAYLIST to ("eq_playlist" to "playlist"), FuenteEq.ALBUM to ("eq_album" to "album"),
        FuenteEq.DISPOSITIVO to ("eq_dispositivo" to "dispositivo"), FuenteEq.CANCION to ("eq_cancion" to "media_id"))

    fun leer(): JSONObject {
        fun filas(sql: String, vararg campos: String) = JSONArray().apply {
            for (r in base.consultar(sql)) put(JSONObject().apply { campos.forEachIndexed { i, c -> r[i]?.let { put(c, it) } } })
        }
        val usos = JSONArray()
        base.consultar("SELECT perfil_id FROM eq_global").forEach { usos.put(uso(FuenteEq.GLOBAL.name, "", it[0])) }
        for ((nivel, t) in tablas) base.consultar("SELECT ${t.second}, perfil_id FROM ${t.first}").forEach { usos.put(uso(nivel.name, it[0].toString(), it[1])) }
        return JSONObject()
            .put("perfiles", filas("SELECT id, nombre, perfil, creado, modificado FROM perfiles_eq ORDER BY id", "id", "nombre", "perfil", "creado", "modificado"))
            .put("usos", usos)
            .put("propios", filas("SELECT nivel, clave, perfil_id FROM eq_propio", "nivel", "clave", "perfil"))
            .put("sin_guardar", filas("SELECT nivel, clave, perfil, nombre, base_id, suena FROM eq_borrador", "nivel", "clave", "perfil", "nombre", "base", "suena"))
    }

    private fun uso(nivel: String, clave: String, perfil: Any?) = JSONObject().put("nivel", nivel).put("clave", clave).put("perfil", perfil)

    // Reemplaza todo, o no cambia nada si algo falla. Lo que no se entienda se salta
    fun poner(j: JSONObject, id: (Long) -> Long?) = base.transaccion {
        for (t in tablas.values.map { it.first } + listOf("eq_global", "eq_borrador", "eq_propio", "perfiles_eq")) base.ejecutar("DELETE FROM $t")
        val (ids, nombres) = HashSet<Long>() to HashSet<String>()
        for (p in j.filas("perfiles")) {
            val n = p.largo("id")?.takeIf { it > 0 && it !in ids } ?: continue
            val nombre = p.optString("nombre")
            val perfil = PerfilEq.desdeJson(p.optString("perfil")).valor?.takeIf { validarPerfilEq(it).isEmpty() } ?: continue
            if (erroresNombreEq(nombre).isNotEmpty() || !nombres.add(claveNombreEq(nombre))) continue
            ids += n
            base.ejecutar(
                "INSERT INTO perfiles_eq (id, nombre, nombre_clave, perfil, creado, modificado) VALUES (?, ?, ?, ?, ?, ?)",
                n, limpiarNombreEq(nombre), claveNombreEq(nombre), perfil.aJson(), p.optLong("creado"), p.optLong("modificado")
            )
        }
        // La clave de aquí; null = no se sabe de qué canción es
        fun clave(nivel: FuenteEq, c: String): String? = if (nivel == FuenteEq.CANCION) c.toLongOrNull()?.let(id)?.toString() else c
        fun de(f: JSONObject): Pair<FuenteEq, String>? {
            val nivel = FuenteEq.entries.firstOrNull { it.name == f.optString("nivel") && it != FuenteEq.NINGUNO } ?: return null
            return clave(nivel, f.optString("clave"))?.let { nivel to it }
        }
        for (u in j.filas("usos")) {
            val (nivel, c) = de(u) ?: continue
            val perfil = u.largo("perfil")?.takeIf { it in ids } ?: continue
            if (nivel == FuenteEq.GLOBAL) base.ejecutar("INSERT OR REPLACE INTO eq_global (id, perfil_id) VALUES (1, ?)", perfil)
            else tablas.getValue(nivel).let { (tabla, columna) ->
                base.ejecutar("INSERT OR REPLACE INTO $tabla ($columna, perfil_id) VALUES (?, ?)", if (nivel == FuenteEq.CANCION) c.toLong() else c, perfil)
            }
        }
        for (u in j.filas("propios")) {
            val (nivel, c) = de(u) ?: continue
            val perfil = u.largo("perfil")?.takeIf { it in ids } ?: continue
            base.ejecutar("INSERT OR REPLACE INTO eq_propio (nivel, clave, perfil_id) VALUES (?, ?, ?)", nivel.name, c, perfil)
        }
        val borradores = BorradoresEqSql(base)
        for (b in j.filas("sin_guardar")) {
            val (nivel, c) = de(b) ?: continue
            val perfil = PerfilEq.desdeJson(b.optString("perfil")).valor?.takeIf { validarPerfilEq(it).isEmpty() } ?: continue
            borradores.poner(ObjetivoEq(nivel, c), BorradorEq(perfil, b.opt("nombre") as? String, b.largo("base")?.takeIf { it in ids }, b.optInt("suena", 1) == 1))
        }
    }

    // El que Core usa en lo que no trae el suyo; "" = ninguno
    fun textoGlobal(): String = (BorradoresEqSql(base).todos()[ObjetivoEq.GLOBAL]?.perfil
        ?: AsignacionesEqSql(base).global()?.let { PerfilesEq(base).obtener(it)?.perfil })?.aJson() ?: ""

    companion object {
        private fun JSONObject.largo(k: String) = (opt(k) as? Number)?.toLong()
        private fun JSONObject.filas(k: String): List<JSONObject> = optJSONArray(k)?.let { l -> (0 until l.length()).mapNotNull { l.optJSONObject(it) } }.orEmpty()

        fun idsDeCanciones(j: JSONObject): Set<Long> = listOf("usos", "propios", "sin_guardar").flatMap { j.filas(it) }
            .filter { it.optString("nivel") == FuenteEq.CANCION.name }.mapNotNullTo(HashSet()) { it.optString("clave").toLongOrNull() }
    }
}

// ---------- El archivo ----------

// `instalacion`: un número al azar de esta instalación. Si es la misma, un id sin señas (una canción de otro teléfono) sigue valiendo
class Respaldo(
    val creado: Long, val version: String, val instalacion: String, val ajustes: AjustesGuardados, val ecualizadores: JSONObject, val canciones: Map<Long, SenasRespaldo>
) {
    val favoritos: Int get() = (ajustes[COLECCIONES_NEP]?.get("favoritos") as? Set<*>)?.size ?: 0
    val listas: Int get() = leerListas(ajustes[COLECCIONES_NEP]?.get("listas") as? String).size
    val perfilesEq: Int get() = ecualizadores.optJSONArray("perfiles")?.length() ?: 0

    fun aJson(): String = JSONObject().put("formato", FORMATO_NEP).put("version", VERSION_NEP).put("creado", creado).put("app", version).put("instalacion", instalacion)
        .put("ajustes", JSONObject().apply {
            ajustes.forEach { (archivo, valores) ->
                put(archivo, JSONObject().apply { valores.forEach { (k, v) -> put(k, when (v) { is Set<*> -> JSONArray(v); is Float -> v.toDouble(); else -> v }) } })
            }
        })
        .put("ecualizadores", ecualizadores)
        .put("canciones", JSONArray().apply { canciones.forEach { (id, s) -> put(s.aJson(id)) } }).toString()

    companion object {
        fun deJson(texto: String): LecturaNep {
            if (!pocoProfundo(texto)) return LecturaNep.Danado
            return runCatching {
                val j = JSONObject(texto)
                if (j.optString("formato") != FORMATO_NEP) return LecturaNep.NoEsRespaldo
                val version = (j.opt("version") as? Number)?.toInt() ?: return LecturaNep.Danado
                if (version > VERSION_NEP) return LecturaNep.MasNuevo
                val guardados = j.optJSONObject("ajustes") ?: return LecturaNep.Danado
                val ajustes = ajustesParaGuardar { archivo ->
                    guardados.optJSONObject(archivo)?.let { o -> o.keys().asSequence().associateWith { o.opt(it) } }.orEmpty()
                }
                val canciones = LinkedHashMap<Long, SenasRespaldo>()
                j.optJSONArray("canciones")?.let { l -> for (i in 0 until l.length()) l.optJSONObject(i)?.let(SenasRespaldo::deJson)?.let { canciones[it.first] = it.second } }
                LecturaNep.Bien(Respaldo(j.optLong("creado"), j.optString("app"), j.optString("instalacion"), ajustes, j.optJSONObject("ecualizadores") ?: JSONObject(), canciones))
            }.getOrDefault(LecturaNep.Danado)
        }

        // org.json baja por recursión y sin tope: uno muy anidado acabaría con la pila
        internal fun pocoProfundo(texto: String): Boolean {
            var nivel = 0
            var enTexto = false
            var i = 0
            while (i < texto.length) {
                when (texto[i]) {
                    '\\' -> if (enTexto) i++
                    '"' -> enTexto = !enTexto
                    '[', '{' -> if (!enTexto && ++nivel > PROFUNDIDAD_NEP) return false
                    ']', '}' -> if (!enTexto) nivel--
                }
                i++
            }
            return true
        }
    }
}

sealed interface LecturaNep {
    class Bien(val respaldo: Respaldo) : LecturaNep
    data object NoEsRespaldo : LecturaNep
    data object Danado : LecturaNep
    data object MasNuevo : LecturaNep
}

fun textoDeError(l: LecturaNep): String = when (l) {
    is LecturaNep.Bien -> ""
    LecturaNep.NoEsRespaldo -> "Ese archivo no es un respaldo de Nepantla"
    LecturaNep.Danado -> "El respaldo está dañado o incompleto. No se cambió nada"
    LecturaNep.MasNuevo -> "Ese respaldo es de una versión más nueva de Nepantla. Actualiza la app y vuelve a intentarlo"
}

// La única forma que puede tener el nombre de una imagen: así un archivo hecho a propósito no escribe fuera de su carpeta
// También las fuentes de los temas, que se llaman como su huella
private val IMAGEN_NEP = Regex("""imagenes/(perfil|(listas|artistas)/[A-Za-z0-9_-]{1,250})\.jpg|fuentes/[0-9a-f]{64}\.ttf""")

// `imagenes`: «imagenes/perfil.jpg», «imagenes/listas/….jpg» → cómo abrirla
fun escribirNep(salida: OutputStream, r: Respaldo, imagenes: Map<String, () -> InputStream>) {
    val json = r.aJson().toByteArray()
    // Uno que después no se podría leer no sirve de respaldo
    if (json.size > MAXIMO_JSON_NEP) throw java.io.IOException("El respaldo no cabe: ${json.size} bytes")
    ZipOutputStream(salida).use { z ->
        z.putNextEntry(ZipEntry(ENTRADA_JSON))
        z.write(json)
        z.closeEntry()
        for ((nombre, abrir) in imagenes) if (IMAGEN_NEP.matches(nombre)) {
            z.putNextEntry(ZipEntry(nombre))
            abrir().use { it.copyTo(z) }
            z.closeEntry()
        }
        z.putNextEntry(ZipEntry(ENTRADA_FIN))
        z.closeEntry()
    }
}

// `imagen`: dónde dejar cada una; null = solo mirar. El ZIP se lee entero, para saber que no está cortado ni dañado
fun leerNep(entrada: InputStream, imagen: ((nombre: String) -> OutputStream)?): LecturaNep {
    var lectura: LecturaNep? = null
    var completo = false
    var imagenes = 0
    var total = 0L
    val bien = runCatching {
        ZipInputStream(entrada).use { z ->
            val b = ByteArray(65_536)
            fun copiar(maximo: Long, salida: OutputStream?) {
                var suma = 0L
                while (true) {
                    val n = z.read(b)
                    if (n < 0) return
                    suma += n
                    total += n
                    if (suma > maximo || total > MAXIMO_TODAS_NEP) throw java.io.IOException("Demasiado grande")
                    salida?.write(b, 0, n)
                }
            }
            while (true) {
                val e = z.nextEntry ?: break
                when {
                    // Va primero: lo que no empieza así no es un respaldo, y no se lee más
                    lectura == null -> {
                        if (e.name != ENTRADA_JSON) return LecturaNep.NoEsRespaldo
                        val texto = java.io.ByteArrayOutputStream().also { copiar(MAXIMO_JSON_NEP.toLong(), it) }.toString("UTF-8")
                        lectura = Respaldo.deJson(texto)
                        if (lectura !is LecturaNep.Bien) return lectura!!
                    }
                    IMAGEN_NEP.matches(e.name) && ++imagenes <= MAXIMO_IMAGENES_NEP ->
                        if (imagen == null) copiar(MAXIMO_IMAGEN_NEP, null) else imagen(e.name).use { copiar(MAXIMO_IMAGEN_NEP, it) }
                    else -> { copiar(MAXIMO_IMAGEN_NEP, null); completo = completo || e.name == ENTRADA_FIN }
                }
            }
        }
    }.isSuccess
    return if (!bien) LecturaNep.Danado else lectura?.let { if (completo) it else LecturaNep.Danado } ?: LecturaNep.NoEsRespaldo
}

// ---------- Lo que se dice ----------

private fun cuantas(n: Int, una: String, varias: String) = "$n ${if (n == 1) una else varias}"

// «120 favoritas · 5 listas · 3 ecualizadores»
fun resumenDeRespaldo(r: Respaldo): String = listOf(
    cuantas(r.favoritos, "favorita", "favoritas"), cuantas(r.listas, "lista", "listas"), cuantas(r.perfilesEq, "ecualizador", "ecualizadores")
).joinToString(" · ")

fun textoDeEmparejadas(total: Int, faltan: Int): String = when {
    total == 0 || faltan == 0 -> ""
    else -> "De ${cuantas(total, "canción", "canciones")} con favoritos, listas o historial, " +
        (if (faltan == 1) "1 no está en este teléfono" else "$faltan no están en este teléfono") +
        ". Si las copias después, Nepantla intentará reconocerlas. Las de discos .cue o SACD necesitan que restaures otra vez."
}
