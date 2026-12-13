package com.project.nepantla.sonda.directo

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Lector mínimo de ELF64 little-endian (arm64 y x86_64): la tabla de símbolos dinámicos (.dynsym +
 * .dynstr) y los segmentos PT_LOAD. Solo lee bytes; no carga ni ejecuta nada. No depende de Android.
 */
class ElfSimbolos private constructor(
    private val buf: ByteBuffer,
    val maquina: Int,
    /** Segmentos PT_LOAD: (vaddr, offset en el archivo, tamaño en el archivo). */
    val cargas: List<Carga>,
    private val simbolos: Map<String, Long>,
    /** Nombres de .dynsym por índice (también los importados, sin definir). */
    val nombresPorIndice: List<String>,
    val secciones: List<Seccion>,
) {
    data class Carga(val vaddr: Long, val offset: Long, val tamano: Long)
    data class Seccion(val nombre: String, val tipo: Int, val vaddr: Long, val offset: Long, val tamano: Long)

    fun seccion(nombre: String): Seccion? = secciones.firstOrNull { it.nombre == nombre }

    /** Palabra de 32 bits (little-endian) en una dirección virtual, sin signo; null si está fuera del archivo. */
    fun u32(vaddr: Long): Long? {
        val off = offsetDe(vaddr) ?: return null
        if (off < 0 || off + 4 > buf.capacity()) return null
        return buf.getInt(off.toInt()).toLong() and 0xFFFFFFFFL
    }

    /** Ranura de la GOT → símbolo importado (relocaciones de .rela.plt, R_AARCH64_JUMP_SLOT / R_X86_64_JUMP_SLOT). */
    fun ranurasPlt(): Map<Long, String> {
        val rela = seccion(".rela.plt") ?: return emptyMap()
        val mapa = HashMap<Long, String>()
        var e = rela.offset
        while (e + 24 <= rela.offset + rela.tamano && e + 24 <= buf.capacity()) {
            val ranura = buf.getLong(e.toInt())
            val info = buf.getLong((e + 8).toInt())
            val tipo = (info and 0xFFFFFFFFL).toInt()
            val indice = (info ushr 32).toInt()
            if ((tipo == 1026 || tipo == 7) && indice in nombresPorIndice.indices) mapa[ranura] = nombresPorIndice[indice]
            e += 24
        }
        return mapa
    }

    /** Dirección virtual (st_value) de un símbolo definido, o null si no existe. */
    fun valor(nombre: String): Long? = simbolos[nombre]

    /** vaddr del primer PT_LOAD redondeado a página: base de carga = inicio del mapeo con offset 0 − esto. */
    val primeraCarga: Long get() = (cargas.minOfOrNull { it.vaddr } ?: 0L) and 0xFFFL.inv()

    /** Offset en el archivo de una dirección virtual (para comparar con la memoria), o null. */
    fun offsetDe(vaddr: Long): Long? =
        cargas.firstOrNull { vaddr >= it.vaddr && vaddr < it.vaddr + it.tamano }?.let { vaddr - it.vaddr + it.offset }

    /** [n] bytes del archivo a partir de una dirección virtual. */
    fun bytesEn(vaddr: Long, n: Int): ByteArray? {
        val off = offsetDe(vaddr) ?: return null
        if (off < 0 || off + n > buf.capacity()) return null
        return ByteArray(n).also { arr -> for (i in 0 until n) arr[i] = buf.get((off + i).toInt()) }
    }

    companion object {
        const val EM_AARCH64 = 183
        const val EM_X86_64 = 62
        private const val SHT_DYNSYM = 11
        private const val PT_LOAD = 1

        /** Lanza IllegalArgumentException si no es un ELF64 little-endian válido. */
        fun leer(bytes: ByteArray): ElfSimbolos {
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(bytes.size >= 64 && bytes[0] == 0x7F.toByte() && bytes[1] == 'E'.code.toByte() &&
                bytes[2] == 'L'.code.toByte() && bytes[3] == 'F'.code.toByte()) { "No es un ELF" }
            require(bytes[4].toInt() == 2) { "No es ELF de 64 bits" }
            require(bytes[5].toInt() == 1) { "No es little-endian" }
            val maquina = b.getShort(18).toInt() and 0xFFFF
            val phoff = b.getLong(32)
            val shoff = b.getLong(40)
            val phentsize = b.getShort(54).toInt() and 0xFFFF
            val phnum = b.getShort(56).toInt() and 0xFFFF
            val shentsize = b.getShort(58).toInt() and 0xFFFF
            val shnum = b.getShort(60).toInt() and 0xFFFF

            val cargas = (0 until phnum).mapNotNull { i ->
                val p = (phoff + i.toLong() * phentsize).toInt()
                if (p + 56 > bytes.size || b.getInt(p) != PT_LOAD) null
                else Carga(vaddr = b.getLong(p + 16), offset = b.getLong(p + 8), tamano = b.getLong(p + 32))
            }

            fun seccion(i: Int) = (shoff + i.toLong() * shentsize).toInt()
            fun cadena(off: Long): String {
                var fin = off.toInt()
                while (fin < bytes.size && bytes[fin] != 0.toByte()) fin++
                return String(bytes, off.toInt(), fin - off.toInt(), Charsets.US_ASCII)
            }
            val shstrndx = b.getShort(62).toInt() and 0xFFFF
            val shstrOff = if (shstrndx < shnum && seccion(shstrndx) + 64 <= bytes.size) b.getLong(seccion(shstrndx) + 24) else -1L
            val secciones = (0 until shnum).mapNotNull { i ->
                val s = seccion(i)
                if (s + 64 > bytes.size) null else ElfSimbolos.Seccion(
                    nombre = if (shstrOff >= 0) cadena(shstrOff + (b.getInt(s).toLong() and 0xFFFFFFFFL)) else "",
                    tipo = b.getInt(s + 4), vaddr = b.getLong(s + 16), offset = b.getLong(s + 24), tamano = b.getLong(s + 32),
                )
            }
            val simbolos = HashMap<String, Long>()
            val nombresPorIndice = ArrayList<String>()
            for (i in 0 until shnum) {
                val s = seccion(i)
                if (s + 64 > bytes.size || b.getInt(s + 4) != SHT_DYNSYM) continue
                val symOff = b.getLong(s + 24)
                val symSize = b.getLong(s + 32)
                val entsize = b.getLong(s + 56).takeIf { it > 0 } ?: 24L
                val strSec = seccion(b.getInt(s + 40))
                val strOff = b.getLong(strSec + 24)
                val strSize = b.getLong(strSec + 32)
                var e = symOff
                while (e + 24 <= symOff + symSize && e + 24 <= bytes.size) {
                    val nombreOff = b.getInt(e.toInt()).toLong() and 0xFFFFFFFFL
                    val shndx = b.getShort((e + 6).toInt()).toInt() and 0xFFFF
                    val valor = b.getLong((e + 8).toInt())
                    val nombre = if (nombreOff in 1 until strSize) cadena(strOff + nombreOff) else ""
                    nombresPorIndice += nombre
                    if (shndx != 0 && nombre.isNotEmpty()) simbolos[nombre] = valor
                    e += entsize
                }
            }
            return ElfSimbolos(b, maquina, cargas, simbolos, nombresPorIndice, secciones)
        }
    }
}

/** Dónde quedó cargada una librería en el proceso (de /proc/self/maps). */
object MapasProceso {
    /** Inicio del mapeo de [ruta] con offset 0 en el archivo, o null si no está cargada. */
    fun inicio(maps: String, ruta: String): Long? = maps.lineSequence().firstNotNullOfOrNull { l ->
        val partes = l.trim().split(Regex("\\s+"), limit = 6)
        if (partes.size < 6 || partes[5] != ruta) return@firstNotNullOfOrNull null
        if (partes[2].toLongOrNull(16) != 0L) return@firstNotNullOfOrNull null
        partes[0].substringBefore('-').toLongOrNull(16)
    }
}
