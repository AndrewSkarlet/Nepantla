package com.project.nepantla.artistas.musicbrainz

// Lector de JSON mínimo (objetos, listas, textos, números, booleanos y null) sin Android ni
// dependencias: las respuestas de MusicBrainz se leen igual en el teléfono y en las pruebas.
// Devuelve Map<String, Any?>, List<Any?>, String, Double, Boolean o null.
object MiniJson {
    class ErrorJson(mensaje: String) : Exception(mensaje)

    fun leer(texto: String): Any? {
        val p = Lector(texto)
        p.espacios()
        val v = p.valor()
        p.espacios()
        if (!p.fin()) throw ErrorJson("Texto sobrante en la posición ${p.pos}")
        return v
    }

    @Suppress("UNCHECKED_CAST")
    fun objeto(v: Any?): Map<String, Any?>? = v as? Map<String, Any?>
    @Suppress("UNCHECKED_CAST")
    fun lista(v: Any?): List<Any?> = (v as? List<Any?>) ?: emptyList()

    private const val MAX_HONDO = 200

    private class Lector(val t: String) {
        var pos = 0
        // Se lee por recursión: sin tope, una respuesta con miles de corchetes acabaría con la pila y cerraría la app
        private var hondo = 0
        fun fin() = pos >= t.length
        fun espacios() { while (pos < t.length && t[pos].isWhitespace()) pos++ }

        fun valor(): Any? {
            if (fin()) throw ErrorJson("Fin inesperado")
            return when (val c = t[pos]) {
                '{', '[' -> {
                    if (++hondo > MAX_HONDO) throw ErrorJson("Demasiados niveles")
                    (if (c == '{') objeto() else lista()).also { hondo-- }
                }
                '"' -> texto()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> if (c == '-' || c.isDigit()) numero() else throw ErrorJson("Carácter inesperado «$c» en $pos")
            }
        }

        fun literal(palabra: String, v: Any?): Any? {
            if (!t.startsWith(palabra, pos)) throw ErrorJson("Se esperaba $palabra en $pos")
            pos += palabra.length
            return v
        }

        fun numero(): Double {
            val ini = pos
            while (pos < t.length && (t[pos].isDigit() || t[pos] in "+-.eE")) pos++
            return t.substring(ini, pos).toDoubleOrNull() ?: throw ErrorJson("Número inválido en $ini")
        }

        fun texto(): String {
            pos++ // "
            val sb = StringBuilder()
            while (true) {
                if (fin()) throw ErrorJson("Texto sin cerrar")
                val c = t[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (fin()) throw ErrorJson("Escape incompleto")
                        when (val e = t[pos++]) {
                            '"' -> sb.append('"'); '\\' -> sb.append('\\'); '/' -> sb.append('/')
                            'b' -> sb.append('\b'); 'f' -> sb.append('\u000C'); 'n' -> sb.append('\n')
                            'r' -> sb.append('\r'); 't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > t.length) throw ErrorJson("Escape \\u incompleto")
                                sb.append(t.substring(pos, pos + 4).toIntOrNull(16)?.toChar() ?: throw ErrorJson("Escape \\u inválido"))
                                pos += 4
                            }
                            else -> throw ErrorJson("Escape desconocido \\$e")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }

        fun lista(): List<Any?> {
            pos++ // [
            val salida = ArrayList<Any?>()
            espacios()
            if (!fin() && t[pos] == ']') { pos++; return salida }
            while (true) {
                espacios(); salida += valor(); espacios()
                if (fin()) throw ErrorJson("Lista sin cerrar")
                when (t[pos++]) { ',' -> continue; ']' -> return salida; else -> throw ErrorJson("Se esperaba , o ] en ${pos - 1}") }
            }
        }

        fun objeto(): Map<String, Any?> {
            pos++ // {
            val salida = LinkedHashMap<String, Any?>()
            espacios()
            if (!fin() && t[pos] == '}') { pos++; return salida }
            while (true) {
                espacios()
                if (fin() || t[pos] != '"') throw ErrorJson("Se esperaba una clave en $pos")
                val k = texto()
                espacios()
                if (fin() || t[pos++] != ':') throw ErrorJson("Se esperaba : tras la clave")
                espacios(); salida[k] = valor(); espacios()
                if (fin()) throw ErrorJson("Objeto sin cerrar")
                when (t[pos++]) { ',' -> continue; '}' -> return salida; else -> throw ErrorJson("Se esperaba , o } en ${pos - 1}") }
            }
        }
    }
}
