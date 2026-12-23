package com.project.nepantla.busqueda

// ---------- Índice de búsqueda ----------
//
// Se construye UNA vez por lectura de la biblioteca y no cambia: cada consulta solo lo lee
// (varias búsquedas a la vez son seguras). Guarda el vocabulario (palabras distintas ya
// normalizadas) y, para cada palabra, en qué documentos aparece y con qué peso de campo.
// Así la consulta recorre las palabras distintas, no todas las canciones, y no vuelve a
// normalizar texto de la biblioteca.
//
// Independiente de Android.

// Cuánto vale encontrar una palabra en cada campo. Los campos SECUNDARIO (género,
// compositor, año, archivo…) cuentan poco: ayudan a encontrar, pero nunca pasan por
// delante de un título o un artista.
enum class TipoCampo(val peso: Float) {
    TITULO(1.0f),
    ARTISTA(0.8f),
    ALBUM(0.6f),
    ARTISTA_ALBUM(0.5f),
    SECUNDARIO(0.3f),
    // La letra de la canción: en su propio índice (local/IndiceLetras.kt)
    LETRA(0.3f)
}

// `normalizado`: el texto ya pasó por Normalizacion (cada renglón por su cuenta)
class Campo(val tipo: TipoCampo, val texto: String, val normalizado: Boolean = false)

// La posición del documento en la lista con que se construye el índice es su identidad
class Documento(val campos: List<Campo>)

class IndiceBusqueda private constructor(
    val numDocumentos: Int,
    internal val vocabulario: Array<String>,
    internal val desplazamientos: IntArray,   // vocabulario.size + 1: dónde empieza cada lista
    internal val documentos: IntArray,        // lista de documentos de cada palabra
    internal val pesos: FloatArray,           // peso del campo en que apareció (el mayor)
    internal val titulos: Array<String>,      // título normalizado de cada documento
    internal val principales: Array<String>,  // título + artista + álbum normalizados
    internal val principalesSinEspacios: Array<String>   // los mismos sin espacios (respaldo del Buscador)
) {
    val tamanoVocabulario: Int get() = vocabulario.size

    // Estimación del peso en memoria (bytes) de un objeto JVM de 64 bits con cadenas
    // compactas: ~48 B por cadena + su contenido + 8 B de referencia.
    fun estimarBytes(): Long {
        var total = 0L
        for (p in vocabulario) total += 48 + p.length + 8
        total += desplazamientos.size * 4L + documentos.size * 4L + pesos.size * 4L
        for (t in titulos) total += 48 + t.length + 8
        for (p in principales) total += 48 + p.length + 8
        for (p in principalesSinEspacios) total += 48 + p.length + 8
        return total
    }

    companion object {
        val VACIO = construir(emptyList())

        // Uno guardado en un archivo, sin títulos (el de las letras): todas las palabras con el mismo peso
        internal fun restaurar(numDocumentos: Int, vocabulario: Array<String>, desplazamientos: IntArray, documentos: IntArray, peso: Float): IndiceBusqueda {
            val vacios = Array(numDocumentos) { "" }
            return IndiceBusqueda(
                numDocumentos, vocabulario, desplazamientos, documentos, FloatArray(documentos.size).apply { fill(peso) }, vacios, vacios, vacios
            )
        }

        fun construir(docs: List<Documento>): IndiceBusqueda {
            val ids = HashMap<String, Int>()
            val vocabulario = ArrayList<String>()
            var capacidad = 1024
            var palabraDe = IntArray(capacidad)
            var documentoDe = IntArray(capacidad)
            var pesoDe = FloatArray(capacidad)
            var n = 0
            val titulos = Array(docs.size) { "" }
            val principales = Array(docs.size) { "" }

            docs.forEachIndexed { d, doc ->
                val titulo = StringBuilder()
                val principal = StringBuilder()
                for (campo in doc.campos) {
                    val norm = if (campo.normalizado) campo.texto else Normalizacion.normalizar(campo.texto)
                    if (norm.isEmpty()) continue
                    when (campo.tipo) {
                        TipoCampo.TITULO -> {
                            if (titulo.isNotEmpty()) titulo.append(' ')
                            titulo.append(norm)
                            if (principal.isNotEmpty()) principal.append(' ')
                            principal.append(norm)
                        }
                        TipoCampo.ARTISTA, TipoCampo.ALBUM, TipoCampo.ARTISTA_ALBUM -> {
                            if (principal.isNotEmpty()) principal.append(' ')
                            principal.append(norm)
                        }
                        TipoCampo.SECUNDARIO, TipoCampo.LETRA -> Unit
                    }
                    for (palabra in if (campo.normalizado) norm.split(' ', '\n') else norm.split(' ')) {
                        if (palabra.isEmpty()) continue
                        val id = ids.getOrPut(palabra) { vocabulario.add(palabra); vocabulario.size - 1 }
                        if (n == capacidad) {
                            capacidad *= 2
                            palabraDe = palabraDe.copyOf(capacidad)
                            documentoDe = documentoDe.copyOf(capacidad)
                            pesoDe = pesoDe.copyOf(capacidad)
                        }
                        palabraDe[n] = id; documentoDe[n] = d; pesoDe[n] = campo.tipo.peso
                        n++
                    }
                }
                titulos[d] = titulo.toString()
                principales[d] = principal.toString()
            }

            // Ordena las apariciones por palabra (cuenta + reparto); dentro de cada palabra
            // quedan en orden de documento porque se añadieron en ese orden.
            val v = vocabulario.size
            val inicio = IntArray(v + 1)
            for (k in 0 until n) inicio[palabraDe[k] + 1]++
            for (i in 0 until v) inicio[i + 1] += inicio[i]
            val siguiente = inicio.copyOf(v)
            val docs1 = IntArray(n)
            val pesos1 = FloatArray(n)
            for (k in 0 until n) {
                val p = siguiente[palabraDe[k]]++
                docs1[p] = documentoDe[k]; pesos1[p] = pesoDe[k]
            }
            // Si una palabra se repite en un documento (en varios campos), queda una vez
            // con el mayor peso
            val desplazamientos = IntArray(v + 1)
            var w = 0
            for (t in 0 until v) {
                desplazamientos[t] = w
                var k = inicio[t]
                val fin = inicio[t + 1]
                while (k < fin) {
                    val d = docs1[k]
                    var mayor = pesos1[k]
                    k++
                    while (k < fin && docs1[k] == d) {
                        if (pesos1[k] > mayor) mayor = pesos1[k]
                        k++
                    }
                    docs1[w] = d; pesos1[w] = mayor
                    w++
                }
            }
            desplazamientos[v] = w
            return IndiceBusqueda(
                numDocumentos = docs.size,
                vocabulario = vocabulario.toTypedArray(),
                desplazamientos = desplazamientos,
                documentos = docs1.copyOf(w),
                pesos = pesos1.copyOf(w),
                titulos = titulos,
                principales = principales,
                principalesSinEspacios = Array(principales.size) { principales[it].replace(" ", "") }
            )
        }
    }
}
