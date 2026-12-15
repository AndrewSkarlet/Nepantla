package com.project.nepantla

import org.w3c.dom.Element
import org.w3c.dom.Node
import javax.xml.parsers.DocumentBuilderFactory

// ---------- Letras TTML (el formato de Apple Music) ----------
//
// <p begin end ttm:agent> es una línea; sus <span begin end> son las palabras;
// <span ttm:role="x-bg"> son los coros. Traducciones y romanizaciones se omiten.

fun esTtml(texto: String): Boolean {
    val inicio = texto.trimStart('﻿', ' ', '\n', '\r', '\t')
    return inicio.startsWith("<") && Regex("<tt[\\s>]").containsMatchIn(inicio)
}

// «1:02.345», «00:01:02.345», «62.345s», «500ms»
fun tiempoTtml(valor: String): Long? {
    val v = valor.trim()
    if (v.endsWith("ms")) return v.dropLast(2).toDoubleOrNull()?.toLong()
    val partes = v.removeSuffix("s").split(':')
    var segundos = 0.0
    for (p in partes) segundos = segundos * 60 + (p.toDoubleOrNull() ?: return null)
    return Math.round(segundos * 1000)
}

fun interpretarTtml(texto: String): Letra? {
    // Sin DOCTYPE: un archivo de letra no lo necesita y puede traer entidades abusivas
    if (texto.contains("<!DOCTYPE", ignoreCase = true)) return null
    val documento = runCatching {
        DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(texto.trimStart('﻿', ' ', '\n', '\r', '\t').byteInputStream())
    }.getOrNull() ?: return null

    fun elementos(nombre: String): List<Element> {
        val nodos = documento.getElementsByTagName(nombre)
        return (0 until nodos.length).map { nodos.item(it) as Element }
    }
    // Los «grupo» (cantan todos) van del lado principal; la primera persona también
    val grupos = elementos("ttm:agent").filter { it.getAttribute("type") == "group" }.map { it.getAttribute("xml:id") }.toSet()
    var principal: String? = null

    val conTiempo = mutableListOf<LineaLetra>()
    val sueltas = mutableListOf<String>()
    for (p in elementos("p")) {
        val palabras = mutableListOf<Palabra>()
        val coros = mutableListOf<Palabra>()
        val plano = StringBuilder()
        leerTramo(p, palabras, coros, plano)
        val linea = plano.toString().replace(Regex("\\s+"), " ").trim()
        val inicio = tiempoTtml(p.getAttribute("begin")) ?: palabras.firstOrNull()?.inicioMs
        if (inicio == null) {
            if (linea.isNotEmpty()) sueltas += linea
            continue
        }
        val agente = p.getAttribute("ttm:agent")
        val voz = if (agente.isEmpty() || agente in grupos) 1 else {
            if (principal == null) principal = agente
            if (agente == principal) 1 else 2
        }
        conTiempo += LineaLetra(inicio, linea, recortar(palabras), voz, recortar(coros))
    }
    if (conTiempo.isNotEmpty()) return Letra(conTiempo.sortedBy { it.tiempoMs }, true)
    return if (sueltas.isEmpty()) null else Letra(sueltas.map { LineaLetra(0, it) }, false)
}

// Recorre una línea: palabras con tiempo, coros aparte y texto suelto
private fun leerTramo(nodo: Node, palabras: MutableList<Palabra>, coros: MutableList<Palabra>, plano: StringBuilder) {
    val hijos = nodo.childNodes
    for (i in 0 until hijos.length) {
        val hijo = hijos.item(i)
        if (hijo.nodeType == Node.TEXT_NODE) {
            val t = hijo.nodeValue.replace(Regex("\\s+"), " ")
            plano.append(t)
            // El espacio entre dos palabras se queda con la anterior
            if (t.isNotEmpty() && t.isBlank() && palabras.isNotEmpty()) {
                val ultima = palabras.last()
                if (!ultima.texto.endsWith(" ")) palabras[palabras.lastIndex] = ultima.copy(texto = ultima.texto + " ")
            }
            continue
        }
        val e = hijo as? Element ?: continue
        when (e.getAttribute("ttm:role")) {
            "x-translation", "x-roman" -> continue
            "x-bg" -> {
                leerTramo(e, coros, coros, StringBuilder())
                continue
            }
        }
        val inicio = tiempoTtml(e.getAttribute("begin"))
        val fin = tiempoTtml(e.getAttribute("end"))
        if (e.tagName == "span" && inicio != null && fin != null) {
            palabras += Palabra(inicio, fin, e.textContent)
            plano.append(e.textContent)
        } else {
            if (e.tagName == "br") plano.append(' ')
            leerTramo(e, palabras, coros, plano)
        }
    }
}

private fun recortar(palabras: List<Palabra>): List<Palabra> =
    if (palabras.isEmpty()) palabras
    else palabras.dropLast(1) + palabras.last().let { it.copy(texto = it.texto.trimEnd()) }
