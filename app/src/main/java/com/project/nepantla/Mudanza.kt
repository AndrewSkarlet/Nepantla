package com.project.nepantla

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

// ---------- Un archivo que cambia de id sigue siendo el mismo ----------
//
// Favoritos, playlists, historial, marcas de audiolibro, EQ por canción y correcciones apuntan al id de Android (o al
// de su carpeta). Al mover un archivo, o si Android rehace su base, ese id cambia: aquí se busca cuál es ahora.
//
// El archivo puede faltar en una lectura y aparecer en otra, así que lo que desaparece se recuerda (tabla
// `desaparecidos`). Y si Android le dio ese id a otra canción, lo tuyo se guarda aparte, con un id que no es de nadie,
// hasta que la suya vuelva: si no, quedaría como favorita una canción que no elegiste.

// Lo que permite reconocer un archivo. `segundos`: su fecha; la de las carpetas viene en milisegundos
data class SenasArchivo(
    val id: Long, val nombre: String, val tamano: Long, val segundos: Long, val duracionMs: Long, val titulo: String, val artista: String, val ruta: String?
) {
    val exacta: Any get() = Triple(nombre, tamano, segundos)

    // Al copiar a la tarjeta la fecha puede cambiar. null = sin duración no hay bastante para asegurarlo
    val parecida: Any? get() = if (duracionMs > 0) listOf(nombre, tamano, duracionMs, titulo, artista) else null
}

fun senasDe(f: FilaArchivo) = SenasArchivo(
    f.id, f.nombre, f.tamano, if (f.origen == OrigenArchivo.CARPETA) f.modificado / 1000 else f.modificado, f.duracionMs, f.titulo, f.artista, f.ruta
)

// Con el mismo id: ¿el mismo archivo, aunque lo renombraran, lo movieran o le cambiaran las etiquetas?
private fun enSuSitio(a: SenasArchivo, b: SenasArchivo) = (a.ruta != null && a.ruta == b.ruta) || (a.tamano == b.tamano && a.segundos == b.segundos)
private fun sigueSiendo(a: SenasArchivo, b: SenasArchivo) = enSuSitio(a, b) || (a.titulo == b.titulo && a.artista == b.artista)

class PlanMudanza(
    val ids: Map<Long, Long>,            // viejo → nuevo. Se aplican todos a la vez: dos pueden cruzarse
    val recordar: List<SenasArchivo>,    // los que faltan
    val olvidar: Set<Long>               // de los que faltaban, los que ya no
)

// `antes`: las filas guardadas de los ids que se borran o se ponen. `perdidas`: las que faltaban de otras lecturas.
// `rehecha`: Android empezó su base de nuevo, y un id pudo pasar a otro archivo. `quedan`: las que no cambian
fun planMudanza(antes: List<FilaArchivo>, c: CambiosBiblioteca, perdidas: List<SenasArchivo>, rehecha: Boolean, quedan: () -> List<SenasArchivo>): PlanMudanza {
    val puestas = c.poner.associate { it.id to senasDe(it) }
    val viejas = LinkedHashMap<Long, SenasArchivo>()
    // Movidos y editados con el mismo id, o cruzados: solo cambian de id si su archivo de antes está en otro
    val dudosas = ArrayList<SenasArchivo>()
    for (v in perdidas) if (puestas[v.id]?.let { sigueSiendo(v, it) } != true) viejas[v.id] = v
    for (f in antes) {
        if (!f.musica && !f.audiolibro) continue
        val v = senasDe(f)
        val ahora = puestas[f.id]
        if (ahora == null || (rehecha && !sigueSiendo(v, ahora))) viejas[f.id] = v
        else if (!enSuSitio(v, ahora)) dudosas += v
    }
    val ids = LinkedHashMap<Long, Long>()

    // A cada una, un archivo distinto: dos copias que se mueven siguen siendo dos
    val conocidos = antes.mapTo(HashSet()) { it.id }
    val libres = c.poner.filter { it.presente && (it.musica || it.audiolibro) }.map(::senasDe).sortedBy { it.id in conocidos && it.id !in viejas }.toMutableList()
    val porExacta = libres.groupByTo(HashMap()) { it.exacta }
    for (v in viejas.values + dudosas) porExacta[v.exacta]?.removeFirstOrNull()?.let { ids[v.id] = it.id }
    val tomados = ids.values.toHashSet()
    libres.removeAll { it.id in tomados }

    // Sin la misma fecha, solo si no hay duda de cuál es
    fun unicas(l: Collection<SenasArchivo>) = l.filter { it.parecida != null }.groupBy { it.parecida!! }.filterValues { it.size == 1 }.mapValues { it.value[0] }
    val parecidas = unicas(libres)
    for ((clave, v) in unicas(viejas.values.filter { it.id !in ids })) parecidas[clave]?.let { ids[v.id] = it.id }

    // Copiar y después borrar: la copia pudo llegar en una lectura anterior
    val sinSitio = viejas.values.filter { it.id !in ids && it.id in c.borrar }
    if (sinSitio.isNotEmpty()) {
        val l = quedan()
        val exactas = l.associateBy { it.exacta }
        val unaSola = unicas(l)
        for (v in sinSitio) (exactas[v.exacta] ?: v.parecida?.let { unaSola[it] })?.let { ids[v.id] = it.id }
    }

    val recordar = ArrayList<SenasArchivo>()
    for (v in viejas.values) if (v.id !in ids) {
        if (v.id !in puestas) recordar += v
        else {
            val aparte = idArchivoPropio("aparte:${v.id}:${v.nombre}:${v.tamano}:${v.segundos}")
            ids[v.id] = aparte
            recordar += v.copy(id = aparte)
        }
    }
    val faltan = recordar.mapTo(HashSet()) { it.id }
    return PlanMudanza(ids, recordar, perdidas.mapNotNullTo(HashSet()) { p -> p.id.takeIf { it !in faltan } })
}

// Cada id por el suyo de ahora, todos a la vez
fun Iterable<Long>.mudados(ids: Map<Long, Long>): List<Long> = map { ids[it] ?: it }

// ---------- Pasar lo tuyo al id nuevo ----------

object LoTuyo {
    private const val TAG = "NepantlaBiblioteca"

    // Lo que la base apuntó y falta de pasar. Fuera del hilo principal, y sin candados que él pueda esperar. Se quita de
    // la lista al terminar: si la app se cierra antes, se hace la próxima vez
    fun mudar(context: Context, tablas: TablasBiblioteca) {
        val app = context.applicationContext
        for ((lote, ids) in tablas.mudanzasPendientes()) {
            // La pantalla y el servicio los cambian en el principal: ahí no se pisan
            runBlocking(Dispatchers.Main.immediate) {
                Colecciones.de(app).mudar(ids)
                Historial.mudar(app, ids)
                MarcasAudiolibro.mudar(app, ids)
                CorreccionesMusicales.mudar(app, ids)
            }
            runBlocking { AlmacenEq.mudarCanciones(app, ids) }
            tablas.mudanzaHecha(lote)
            runCatching { Log.i(TAG, "Cambiaron de id ${ids.size} archivos: favoritos, listas e historial los siguen") }
        }
    }
}
