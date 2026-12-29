package com.project.nepantla

import android.annotation.SuppressLint
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------- Respaldo automático (Andrew, 28 dic 2026) ----------
//
// Guarda un .nep cada cierto tiempo en la carpeta que se eligió. Apagado de fábrica. Lo lanza Android cuando le conviene (JobScheduler),
// con la app cerrada también; tras reiniciar el teléfono, al abrirla.

enum class CadaCuanto(val titulo: String, val dias: Int) { DIA("Cada día", 1), SEMANA("Cada semana", 7), MES("Cada mes", 30) }

val CUANTOS_CONSERVAR = listOf(3, 5, 10)
private const val DIA_MS = 86_400_000L
// Android no lo lanza a la hora exacta: si faltan menos de seis horas ya toca. Si no, «cada día» acabaría siendo cada dos
private const val MARGEN_MS = DIA_MS / 4

// `ultimo`: null = ninguno. Si el reloj se atrasó, el último queda en el futuro y no volvería a tocar en mucho tiempo: también toca
fun tocaRespaldar(cada: CadaCuanto?, ultimo: Long?, ahora: Long): Boolean =
    cada != null && (ultimo == null || ultimo > ahora || ahora - ultimo >= cada.dias * DIA_MS - MARGEN_MS)

private const val PREFIJO_AUTOMATICO = "Nepantla automático "
private val AUTOMATICO = Regex("""Nepantla automático \d{4}-\d{2}-\d{2} \d{2}\.\d{2}\.nep""")
fun nombreDeAutomatico(ms: Long): String = PREFIJO_AUTOMATICO + SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.US).format(Date(ms)) + EXTENSION_NEP

// Los que sobran, los más viejos primero. Solo los que hizo esto y con su nombre completo: los que guardó la persona no se tocan nunca
fun respaldosQueSobran(nombres: List<String>, conservar: Int): List<String> =
    nombres.filter { AUTOMATICO.matches(it) }.sorted().dropLast(conservar.coerceAtLeast(1))

object RespaldoAutomatico {
    private const val TAG = "NepantlaRespaldo"
    private const val PREFS = "nepantla_respaldo"
    // Desde la pantalla y desde el trabajo de Android a la vez, uno espera al otro
    private val turno = Mutex()
    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun cada(c: Context): CadaCuanto? = CadaCuanto.entries.firstOrNull { it.name == prefs(c).getString("cada", null) }
    fun conservar(c: Context): Int = prefs(c).getInt("conservar", 5).takeIf { it in CUANTOS_CONSERVAR } ?: 5
    fun carpeta(c: Context): Uri? = prefs(c).getString("carpeta", null)?.let(Uri::parse)
    fun ultimo(c: Context): Long? = prefs(c).getLong("ultimo", 0).takeIf { it > 0 }
    fun fallo(c: Context): Boolean = prefs(c).getBoolean("fallo", false)

    fun cambiarCada(c: Context, cada: CadaCuanto?) {
        prefs(c).edit().putString("cada", cada?.name).putBoolean("fallo", false).apply()
        if (cada == null) c.getSystemService(JobScheduler::class.java)?.cancel(TrabajoRespaldo.ID) else TrabajoRespaldo.programar(c)
    }

    fun cambiarConservar(c: Context, n: Int) = prefs(c).edit().putInt("conservar", n).apply()

    // false = Android no dio el permiso de escribir ahí
    fun elegirCarpeta(c: Context, arbol: Uri): Boolean {
        val permiso = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        if (runCatching { c.contentResolver.takePersistableUriPermission(arbol, permiso) }.isFailure) return false
        val antes = carpeta(c)
        prefs(c).edit().putString("carpeta", arbol.toString()).putBoolean("fallo", false).apply()
        // La de antes ya no hace falta, salvo que sea también una de las de música
        if (antes != null && antes != arbol) runCatching {
            c.contentResolver.releasePersistableUriPermission(antes, if (antes in CarpetasMusica.lista(c)) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else permiso)
        }
        return true
    }

    fun nombreDeCarpeta(arbol: Uri): String = nombreCarpeta(runCatching { DocumentsContract.getTreeDocumentId(arbol) }.getOrNull())

    // Al abrir la app: vuelve a dejar el trabajo puesto y hace el que esté atrasado
    suspend fun alAbrir(context: Context) {
        val app = context.applicationContext
        if (cada(app) == null) return
        TrabajoRespaldo.programar(app)
        siToca(app)
    }

    // true = no hacía falta, o se guardó
    suspend fun siToca(app: Context): Boolean = turno.withLock {
        if (carpeta(app) == null || !tocaRespaldar(cada(app), ultimo(app), System.currentTimeMillis())) true else guardar(app)
    }

    suspend fun ahora(context: Context): Boolean = turno.withLock { guardar(context.applicationContext) }

    private suspend fun guardar(app: Context): Boolean {
        val arbol = carpeta(app) ?: return false
        val bien = runCatching {
            val dir = DocumentsContract.buildDocumentUriUsingTree(arbol, DocumentsContract.getTreeDocumentId(arbol))
            val momento = System.currentTimeMillis()
            val nuevo = DocumentsContract.createDocument(app.contentResolver, dir, "application/octet-stream", nombreDeAutomatico(momento))
                ?: throw java.io.IOException("Android no creó el archivo")
            if (RespaldosNep.guardar(app, nuevo) == null) {
                // A medias no sirve, y contaría como uno bueno al quitar los viejos
                runCatching { DocumentsContract.deleteDocument(app.contentResolver, nuevo) }
                throw java.io.IOException("No quedó bien guardado")
            }
            prefs(app).edit().putLong("ultimo", momento).apply()
            // Si no se puede quitar uno viejo, el nuevo ya está a salvo
            runCatching { quitarViejos(app, arbol) }.onFailure { Log.w(TAG, "No se pudieron quitar los respaldos viejos", it) }
        }.onFailure { Log.w(TAG, "No se hizo el respaldo automático", it) }.isSuccess
        prefs(app).edit().putBoolean("fallo", !bien).apply()
        return bien
    }

    private fun quitarViejos(app: Context, arbol: Uri) {
        val hijos = DocumentsContract.buildChildDocumentsUriUsingTree(arbol, DocumentsContract.getTreeDocumentId(arbol))
        val documentos = HashMap<String, String>()
        app.contentResolver.query(
            hijos, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null
        )?.use { while (it.moveToNext()) documentos[it.getString(1) ?: continue] = it.getString(0) ?: continue }
        for (n in respaldosQueSobran(documentos.keys.toList(), conservar(app)))
            DocumentsContract.deleteDocument(app.contentResolver, DocumentsContract.buildDocumentUriUsingTree(arbol, documentos.getValue(n)))
    }
}

@SuppressLint("SpecifyJobSchedulerIdRange") // No hay WorkManager con quien chocar
class TrabajoRespaldo : JobService() {
    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var trabajo: Job? = null

    override fun onStartJob(p: JobParameters): Boolean {
        trabajo = alcance.launch {
            val bien = runCatching { RespaldoAutomatico.siToca(applicationContext) }.getOrDefault(false)
            // Es periódico: si falló, la siguiente vez que toque se intenta otra vez
            jobFinished(p, !bien)
        }
        return true
    }

    override fun onStopJob(p: JobParameters): Boolean { trabajo?.cancel(); return false }

    companion object {
        internal const val ID = 2801

        // Se asoma una vez al día y mira si toca: así cambiar cada cuánto no lo vuelve a empezar
        internal fun programar(c: Context) {
            val js = c.getSystemService(JobScheduler::class.java) ?: return
            if (js.getPendingJob(ID) != null) return
            val trabajo = JobInfo.Builder(ID, ComponentName(c, TrabajoRespaldo::class.java)).setPeriodic(DIA_MS).setRequiresBatteryNotLow(true).build()
            if (js.schedule(trabajo) != JobScheduler.RESULT_SUCCESS) Log.w("NepantlaRespaldo", "Android no aceptó el trabajo")
        }
    }
}
