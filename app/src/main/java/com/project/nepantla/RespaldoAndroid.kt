package com.project.nepantla

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.UUID

// ---------- Respaldos .nep: leer y escribir en el teléfono ----------
//
// Restaurar reemplaza. Antes se guarda solo cómo estaba todo (`antes.nep`), para poder deshacerlo.

// Un respaldo ya leído, con sus imágenes en una carpeta temporal y cada canción con la suya de aquí
class RespaldoListo(val respaldo: Respaldo, val emparejadas: Emparejadas, internal val imagenes: File)

object RespaldosNep {
    private const val TAG = "NepantlaRespaldo"

    // Fuera de la copia de seguridad de Android: con las imágenes podría pasar de su límite, y otro teléfono tiene que tener el suyo
    private fun carpeta(c: Context) = File(c.noBackupFilesDir, "respaldo").apply { mkdirs() }
    private fun antes(c: Context) = File(carpeta(c), "antes$EXTENSION_NEP")
    private fun temporal(c: Context) = File(c.cacheDir, "respaldo").apply { mkdirs() }

    // Cuándo se restauró por última vez; null = no hay nada que deshacer
    fun fechaDeAntes(c: Context): Long? = antes(c).takeIf { it.exists() }?.lastModified()

    private fun instalacion(c: Context): String {
        val f = File(carpeta(c), "instalacion")
        return runCatching { f.readText() }.getOrNull()?.ifBlank { null } ?: UUID.randomUUID().toString().also { f.writeText(it) }
    }

    // ---------- Guardar ----------

    private fun carpetasDeImagenes(c: Context) = mapOf("listas" to File(c.filesDir, "listas"), "artistas" to File(c.filesDir, "artistas"))

    private fun imagenesDeAqui(c: Context): Map<String, () -> InputStream> = buildMap {
        PerfilUsuario.archivoFoto(c).let { f -> if (f.isFile) put("imagenes/perfil.jpg") { f.inputStream() } }
        for ((nombre, dir) in carpetasDeImagenes(c)) for (f in dir.listFiles().orEmpty()) if (f.isFile) put("imagenes/$nombre/${f.name}") { f.inputStream() }
        // Leídos de lo guardado y no de TemasUsuario: el respaldo automático corre también con la app sin abrir
        val temas = TemasUsuario.leerGuardados(c.getSharedPreferences("nepantla_temas", Context.MODE_PRIVATE).getString("guardados", null))
        for (h in temas.mapNotNullTo(HashSet()) { it.fuente }) File(FuentesTema.carpeta(c), "$h.ttf").let { f -> if (f.isFile) put("fuentes/${f.name}") { f.inputStream() } }
    }

    // La biblioteca de aquí: sus canciones y las pistas de sus discos
    private class Aqui(val canciones: List<CancionDeAqui>, val pistas: Map<Pair<Long, Int>, Long>, val perdidas: List<SenasArchivo>)

    private fun aqui(c: Context): Aqui {
        val fuente = BibliotecaCompartida.fuente(c)
        // Lo que cambió de id y falta de pasar: si no, se guardarían los de antes
        LoTuyo.mudar(c, fuente.tablas)
        val canciones = fuente.tablas.archivos().filter { it.musica || it.audiolibro }.map { CancionDeAqui(senasDe(it), it.album, it.presente) }
        val pistas = fuente.discos().flatMap { d -> d.pistas.mapNotNull { p -> p.tramo?.let { (d.archivo.id to it.inicio) to p.id } } }.toMap()
        return Aqui(canciones, pistas, fuente.tablas.desaparecidos())
    }

    private suspend fun crear(c: Context): Respaldo {
        val a = aqui(c)
        val ajustes = ajustesParaGuardar { c.getSharedPreferences(it, Context.MODE_PRIVATE).all }
        val eq = AlmacenEq.respaldo(c) { it.leer() }
        val porId = a.canciones.associateBy { it.senas.id }
        val perdidas = a.perdidas.associateBy { it.id }
        val pistas = a.pistas.entries.associate { (k, id) -> id to k }
        val canciones = LinkedHashMap<Long, SenasRespaldo>()
        for (id in idsEnAjustes(ajustes) + RespaldoEq.idsDeCanciones(eq)) {
            val pista = pistas[id]
            val s = porId[pista?.first ?: id]?.let { SenasRespaldo(it.senas, it.album, pista?.second) } ?: perdidas[id]?.let { SenasRespaldo(it, "") }
            if (s != null) canciones[id] = s
        }
        return Respaldo(System.currentTimeMillis(), "Nepantla ${BuildConfig.VERSION_NAME}", instalacion(c), ajustes, eq, canciones)
    }

    // Se arma aparte y se cambia al final: uno a medias no pisa el bueno
    private suspend fun guardarEn(c: Context, destino: File): Respaldo {
        val r = crear(c)
        val nuevo = File(destino.path + ".tmp")
        try {
            nuevo.outputStream().use { escribirNep(it, r, imagenesDeAqui(c)) }
            if (nuevo.inputStream().use { leerNep(it, null) } !is LecturaNep.Bien) throw java.io.IOException("No se puede volver a leer")
            if (!nuevo.renameTo(destino)) throw java.io.IOException("No se pudo cambiar ${destino.name}")
        } finally { nuevo.delete() }
        return r
    }

    // Lo guardado, ya comprobado leyéndolo de vuelta; null = no se pudo
    // Sigue aunque se salga de la pantalla: si no, quedaría un archivo a medias
    suspend fun guardar(context: Context, uri: Uri): Respaldo? = withContext(NonCancellable + Dispatchers.IO) {
        val app = context.applicationContext
        val listo = File(temporal(app), "guardar$EXTENSION_NEP")
        try {
            val r = guardarEn(app, listo)
            app.contentResolver.openOutputStream(uri, "wt")!!.use { s -> listo.inputStream().use { it.copyTo(s) } }
            r.takeIf { app.contentResolver.openInputStream(uri)!!.use { leerNep(it, null) } is LecturaNep.Bien }
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo guardar el respaldo", e)
            null
        } finally { listo.delete() }
    }

    // ---------- Restaurar ----------

    // Lo lee y busca sus canciones, sin cambiar nada
    suspend fun abrir(context: Context, uri: Uri): Pair<LecturaNep, RespaldoListo?> = abrir(context) { it.contentResolver.openInputStream(uri)!! }
    suspend fun abrirAntes(context: Context): Pair<LecturaNep, RespaldoListo?> = abrir(context) { antes(it).inputStream() }

    private suspend fun abrir(context: Context, entrada: (Context) -> InputStream): Pair<LecturaNep, RespaldoListo?> = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val dir = File(temporal(app), "restaurar")
        try {
            dir.deleteRecursively()
            val l = entrada(app).use { e -> leerNep(e) { nombre -> File(dir, nombre).also { it.parentFile?.mkdirs() }.outputStream() } }
            if (l !is LecturaNep.Bien) { dir.deleteRecursively(); return@withContext l to null }
            // Recién instalada, la biblioteca puede no haberse leído
            val biblioteca = BibliotecaCompartida.de(app)
            if (!biblioteca.estado.value.cargada) biblioteca.actualizar().join()
            val a = aqui(app)
            l to RespaldoListo(l.respaldo, emparejar(l.respaldo.canciones, a.canciones, a.pistas, a.perdidas), dir)
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo leer el respaldo", e)
            dir.deleteRecursively()
            LecturaNep.Danado to null
        }
    }

    fun descartar(l: RespaldoListo) { l.imagenes.deleteRecursively() }

    // Reemplaza lo de aquí y vuelve a abrir la app, porque casi todo se lee solo al empezar. Si vuelve, es que no se pudo
    // Tampoco se detiene al salir de la pantalla: quedarían los ecualizadores de uno y los favoritos del otro
    suspend fun restaurar(context: Context, l: RespaldoListo): Boolean = withContext(NonCancellable) { reemplazar(context, l) }

    private suspend fun reemplazar(context: Context, l: RespaldoListo): Boolean {
        val app = context.applicationContext
        val r = l.respaldo
        val misma = r.instalacion == withContext(Dispatchers.IO) { instalacion(app) }
        val id = { viejo: Long -> l.emparejadas.ids[viejo] ?: viejo.takeIf { misma } }
        val ajustes = conIdsDeAqui(r.ajustes, id)
        // Lo que suena escribe el historial: se calla antes de cambiarlo
        withContext(Dispatchers.Main) {
            ReproductorNepantla.activo?.get()?.pause()
            Radio.fuente.detener()
        }
        try {
            withContext(Dispatchers.IO) { guardarEn(app, antes(app)) }
        } catch (e: Exception) {
            Log.w(TAG, "Sin poder guardar lo de ahora, no se restaura", e)
            return false
        }
        val global = try {
            withContext(Dispatchers.IO) {
                BibliotecaCompartida.fuente(app).tablas.recordar(l.emparejadas.recordar)
                // Todo o nada: si falla, sigue lo de antes
                val texto = AlmacenEq.respaldo(app) { it.poner(r.ecualizadores, id); it.textoGlobal() }
                // Una imagen que no se pueda copiar no detiene lo demás
                runCatching { ponerImagenes(app, l.imagenes) }.onFailure { Log.w(TAG, "Faltaron imágenes", it) }
                texto
            }
        } catch (e: Exception) {
            Log.w(TAG, "No se pudieron restaurar los ecualizadores", e)
            return false
        }
        // Y de aquí al final sin soltar el hilo principal: nadie más escribe encima
        withContext(Dispatchers.Main) {
            for ((archivo, valores) in ajustes) ponerAjustes(app.getSharedPreferences(archivo, Context.MODE_PRIVATE), archivo, valores)
            app.getSharedPreferences("nepantla_ajustes", Context.MODE_PRIVATE).edit().putString(CLAVE_ECUALIZADOR, global).commit()
            l.imagenes.deleteRecursively()
            app.packageManager.getLaunchIntentForPackage(app.packageName)?.component?.let { app.startActivity(Intent.makeRestartActivityTask(it)) }
            Runtime.getRuntime().exit(0)
        }
        return true
    }

    // Lo que el respaldo no trae vuelve a su valor de fábrica; lo que no se guarda en un .nep se queda como está
    private fun ponerAjustes(p: SharedPreferences, archivo: String, valores: Map<String, Any>) {
        val e = p.edit()
        for (k in p.all.keys) if (k !in valores && tipoDeAjuste(archivo, k) != null) e.remove(k)
        for ((k, v) in valores) when (v) {
            is Boolean -> e.putBoolean(k, v)
            is Int -> e.putInt(k, v)
            is Float -> e.putFloat(k, v)
            is String -> e.putString(k, v)
            is Set<*> -> e.putStringSet(k, v.filterIsInstanceTo(HashSet()))
        }
        e.commit()
    }

    private fun ponerImagenes(c: Context, de: File) {
        val raiz = File(de, "imagenes")
        PerfilUsuario.archivoFoto(c).let { f -> f.delete(); File(raiz, "perfil.jpg").let { if (it.isFile) it.copyTo(f, overwrite = true) } }
        for ((nombre, dir) in carpetasDeImagenes(c)) {
            dir.mkdirs()
            dir.listFiles().orEmpty().forEach { it.delete() }
            File(raiz, nombre).listFiles().orEmpty().forEach { it.copyTo(File(dir, it.name), overwrite = true) }
        }
        // Puede ser el respaldo de otra persona: se revisan como al elegirlas. Las de aquí se quedan; las que sobren se limpian solas
        File(de, "fuentes").listFiles().orEmpty().forEach { f -> if (f.length() <= MAXIMO_FUENTE + 2_000L) (revisarFuente(f.readBytes()) as? LecturaFuente.Bien)?.let { FuentesTema.guardar(it.datos) } }
    }
}
