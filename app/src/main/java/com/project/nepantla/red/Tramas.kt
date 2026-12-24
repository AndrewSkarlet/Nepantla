package com.project.nepantla.red

import org.json.JSONObject
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

// ---------- Cómo viajan los mensajes (docs/PROTOCOLO_RED.md) ----------
//
// Este paquete no usa nada de Android salvo en los archivos que terminan en «Android»: el resto corre igual en una PC.
//
// Una trama: 4 bytes con el largo (el más significativo primero), 1 byte con el tipo y el contenido. Todo lo que llega se
// mira antes de usarlo, aunque venga de un teléfono emparejado: puede traer un error, o no ser ya quien era.

class ErrorDeProtocolo(mensaje: String) : IOException(mensaje)

object Tramas {
    const val JSON = 1
    const val DATOS = 2
    const val MAXIMO_JSON = 1024 * 1024
    const val MAXIMO_DATOS = 256 * 1024

    class Trama(val tipo: Int, val contenido: ByteArray)

    fun escribir(salida: OutputStream, tipo: Int, contenido: ByteArray) {
        require(contenido.size <= maximo(tipo)) { "Trama demasiado grande: ${contenido.size}" }
        val n = contenido.size
        // De una sola vez: en TLS, cada escritura es un registro
        val todo = ByteArray(5 + n)
        for (i in 0..3) todo[i] = (n ushr (24 - 8 * i)).toByte()
        todo[4] = tipo.toByte()
        contenido.copyInto(todo, 5)
        salida.write(todo)
        salida.flush()
    }

    fun escribir(salida: OutputStream, mensaje: JSONObject) = escribir(salida, JSON, mensaje.toString().toByteArray())

    // El largo se comprueba antes de reservar memoria. EOFException si se cerró
    fun leer(entrada: InputStream, maximoJson: Int = MAXIMO_JSON): Trama {
        val d = entrada as? DataInputStream ?: DataInputStream(entrada)
        val n = d.readInt()
        val tipo = d.readUnsignedByte()
        if (n < 0 || n > minOf(maximo(tipo), if (tipo == JSON) maximoJson else MAXIMO_DATOS)) throw ErrorDeProtocolo("Trama de tipo $tipo y $n bytes")
        return Trama(tipo, ByteArray(n).also(d::readFully))
    }

    fun leerMensaje(entrada: InputStream, maximoJson: Int = MAXIMO_JSON): JSONObject {
        val t = leer(entrada, maximoJson)
        if (t.tipo != JSON) throw ErrorDeProtocolo("Se esperaba un mensaje")
        return aMensaje(t.contenido)
    }

    // org.json lee lo anidado con recursión: un mensaje hecho a propósito acaba la pila, y eso tampoco cierra la app
    fun aMensaje(contenido: ByteArray): JSONObject =
        try { JSONObject(String(contenido, Charsets.UTF_8)) }
        catch (e: Exception) { throw ErrorDeProtocolo("Mensaje que no es JSON") }
        catch (e: StackOverflowError) { throw ErrorDeProtocolo("Mensaje demasiado anidado") }

    private fun maximo(tipo: Int) = when (tipo) { JSON -> MAXIMO_JSON; DATOS -> MAXIMO_DATOS; else -> -1 }
}
