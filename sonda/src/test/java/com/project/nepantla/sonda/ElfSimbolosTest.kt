package com.project.nepantla.sonda

import com.project.nepantla.sonda.directo.ElfSimbolos
import com.project.nepantla.sonda.directo.MapasProceso
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ElfSimbolosTest {

    /**
     * ELF64 arm64 mínimo: un PT_LOAD, .dynstr, .dynsym (nulo, dos definidos y uno sin definir),
     * .shstrtab y unos bytes de «código» en 0x300 y 0x310.
     */
    private fun elfDePrueba(): ByteArray {
        val b = ByteBuffer.allocate(0x600).order(ByteOrder.LITTLE_ENDIAN)
        // Encabezado
        b.put(0, 0x7F); b.put(1, 'E'.code.toByte()); b.put(2, 'L'.code.toByte()); b.put(3, 'F'.code.toByte())
        b.put(4, 2); b.put(5, 1); b.put(6, 1)
        b.putShort(16, 3); b.putShort(18, ElfSimbolos.EM_AARCH64.toShort()); b.putInt(20, 1)
        b.putLong(32, 64); b.putLong(40, 0x500)
        b.putShort(52, 64); b.putShort(54, 56); b.putShort(56, 1); b.putShort(58, 64); b.putShort(60, 4); b.putShort(62, 3)
        // PT_LOAD
        b.putInt(64, 1); b.putInt(68, 5); b.putLong(72, 0); b.putLong(80, 0); b.putLong(88, 0)
        b.putLong(96, 0x600); b.putLong(104, 0x600); b.putLong(112, 0x1000)
        // .dynstr en 0x100
        val dynstr = "\u0000_Znwm\u0000_ZN7android10AudioTrack5startEv\u0000sinDefinir\u0000".toByteArray()
        dynstr.forEachIndexed { i, v -> b.put(0x100 + i, v) }
        val nZnwm = 1
        val nStart = nZnwm + "_Znwm".length + 1
        val nSin = nStart + "_ZN7android10AudioTrack5startEv".length + 1
        // .dynsym en 0x200: nulo, _Znwm, start, sinDefinir (shndx 0)
        fun sym(i: Int, nombre: Int, shndx: Int, valor: Long) {
            val o = 0x200 + i * 24
            b.putInt(o, nombre); b.put(o + 4, 0x12); b.putShort(o + 6, shndx.toShort()); b.putLong(o + 8, valor)
        }
        sym(1, nZnwm, 1, 0x300); sym(2, nStart, 1, 0x310); sym(3, nSin, 0, 0)
        // «Código»
        for (i in 0 until 16) { b.put(0x300 + i, (0xA0 + i).toByte()); b.put(0x310 + i, (0xB0 + i).toByte()) }
        // .shstrtab en 0x400
        val shstr = "\u0000.dynstr\u0000.dynsym\u0000.shstrtab\u0000".toByteArray()
        shstr.forEachIndexed { i, v -> b.put(0x400 + i, v) }
        // Secciones en 0x500: nula, .dynstr (STRTAB), .dynsym (DYNSYM, link 1), .shstrtab
        fun sec(i: Int, nombre: Int, tipo: Int, off: Long, tam: Long, link: Int, entsize: Long) {
            val o = 0x500 + i * 64
            b.putInt(o, nombre); b.putInt(o + 4, tipo); b.putLong(o + 24, off); b.putLong(o + 32, tam)
            b.putInt(o + 40, link); b.putLong(o + 56, entsize)
        }
        sec(1, 1, 3, 0x100, dynstr.size.toLong(), 0, 0)
        sec(2, 9, 11, 0x200, 4 * 24L, 1, 24)
        sec(3, 17, 3, 0x400, shstr.size.toLong(), 0, 0)
        return b.array()
    }

    @Test
    fun simbolosDefinidosYNoDefinidos() {
        val e = ElfSimbolos.leer(elfDePrueba())
        assertEquals(ElfSimbolos.EM_AARCH64, e.maquina)
        assertEquals(0x300L, e.valor("_Znwm"))
        assertEquals(0x310L, e.valor("_ZN7android10AudioTrack5startEv"))
        // Importado (shndx 0) o inexistente: null
        assertNull(e.valor("sinDefinir"))
        assertNull(e.valor("_ZN7android10AudioTrack4stopEv"))
    }

    @Test
    fun direccionesYBytes() {
        val e = ElfSimbolos.leer(elfDePrueba())
        assertEquals(0L, e.primeraCarga)
        assertEquals(0x310L, e.offsetDe(0x310))
        assertNull(e.offsetDe(0x10_000))
        assertArrayEquals(byteArrayOf(0xB0.toByte(), 0xB1.toByte(), 0xB2.toByte(), 0xB3.toByte()), e.bytesEn(0x310, 4))
    }

    @Test
    fun rechazaLoQueNoEsElf64() {
        assertTrue(runCatching { ElfSimbolos.leer(ByteArray(64)) }.isFailure)
        val de32 = elfDePrueba().also { it[4] = 1 }
        assertTrue(runCatching { ElfSimbolos.leer(de32) }.isFailure)
    }

    @Test
    fun inicioEnProcSelfMaps() {
        val maps = """
            7c2a5c0000-7c2a5d1000 r--p 00000000 fe:00 1200    /system/lib64/libutils.so
            7c2a5d1000-7c2a5f9000 r--p 00000000 fe:00 1234    /system/lib64/libaudioclient.so
            7c2a5f9000-7c2a6aa000 r-xp 00027000 fe:00 1234    /system/lib64/libaudioclient.so
            7c2a6aa000-7c2a6ab000 rw-p 00000000 00:00 0
        """.trimIndent()
        assertEquals(0x7c2a5d1000L, MapasProceso.inicio(maps, "/system/lib64/libaudioclient.so"))
        assertEquals(0x7c2a5c0000L, MapasProceso.inicio(maps, "/system/lib64/libutils.so"))
        assertNull(MapasProceso.inicio(maps, "/system/lib64/libc++.so"))
    }
}
