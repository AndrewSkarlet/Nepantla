package com.project.nepantla.sonda

import com.project.nepantla.sonda.directo.ElfSimbolos
import com.project.nepantla.sonda.directo.PatronAudioTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ELF arm64 sintético con la misma secuencia que libmedia_jni del G8 (Android 14):
 * mov w0,#0x520 · bl _Znwm@plt · mov x21,x0 · bl AudioTrack::AudioTrack()@plt · ldr x8,[x21] ·
 * ldur x8,[x8,#-0x18] · add x0,x21,x8 · bl RefBase::incStrong@plt.
 */
class PatronAudioTrackTest {

    private fun bl(desde: Int, hacia: Int) = 0x94000000.toInt() or (((hacia - desde) / 4) and 0x3FFFFFF)

    private fun elf(constructorCorrecto: Boolean = true): ByteArray {
        val b = ByteBuffer.allocate(0x2000).order(ByteOrder.LITTLE_ENDIAN)
        b.put(0, 0x7F); b.put(1, 'E'.code.toByte()); b.put(2, 'L'.code.toByte()); b.put(3, 'F'.code.toByte())
        b.put(4, 2); b.put(5, 1); b.put(6, 1)
        b.putShort(16, 3); b.putShort(18, ElfSimbolos.EM_AARCH64.toShort()); b.putInt(20, 1)
        b.putLong(32, 64); b.putLong(40, 0x700)
        b.putShort(52, 64); b.putShort(54, 56); b.putShort(56, 1); b.putShort(58, 64); b.putShort(60, 7); b.putShort(62, 6)
        // Un PT_LOAD que cubre todo (vaddr = offset)
        b.putInt(64, 1); b.putLong(72, 0); b.putLong(80, 0); b.putLong(96, 0x2000); b.putLong(104, 0x2000)
        // .dynstr
        val nombres = listOf(PatronAudioTrack.NEW, PatronAudioTrack.CONSTRUCTOR, PatronAudioTrack.INC_STRONG)
        val dynstr = ("\u0000" + nombres.joinToString("\u0000") + "\u0000").toByteArray()
        dynstr.forEachIndexed { i, v -> b.put(0x100 + i, v) }
        var off = 1
        val offsets = nombres.map { n -> off.also { off += n.length + 1 } }
        // .dynsym: nulo + 3 importados (shndx 0)
        offsets.forEachIndexed { i, o -> b.putInt(0x200 + (i + 1) * 24, o); b.put(0x200 + (i + 1) * 24 + 4, 0x12) }
        // .rela.plt: ranuras GOT 0x1000, 0x1008, 0x1010 → símbolos 1, 2, 3 (R_AARCH64_JUMP_SLOT)
        for (k in 0 until 3) {
            b.putLong(0x300 + k * 24, 0x1000L + k * 8)
            b.putLong(0x300 + k * 24 + 8, ((k + 1).toLong() shl 32) or 1026L)
        }
        // .plt: stubs en 0x400, 0x410, 0x420 (adrp x16, 0x1000 · ldr x17, [x16, #k*8])
        for (k in 0 until 3) {
            b.putInt(0x400 + k * 16, 0xB0000010.toInt())
            b.putInt(0x404 + k * 16, 0xF9400211.toInt() or ((k) shl 10))
        }
        // .text en 0x500
        b.putInt(0x500, 0x5280A400.toInt())                       // mov w0, #0x520
        b.putInt(0x504, bl(0x504, 0x400))                        // bl _Znwm
        b.putInt(0x508, 0xAA0003F5.toInt())                       // mov x21, x0
        b.putInt(0x50C, bl(0x50C, if (constructorCorrecto) 0x410 else 0x420)) // bl AudioTrack()
        b.putInt(0x510, 0xF94002A8.toInt())                       // ldr x8, [x21]
        b.putInt(0x514, 0xF85E8108.toInt())                       // ldur x8, [x8, #-0x18]
        b.putInt(0x518, 0x8B0802A0.toInt())                       // add x0, x21, x8
        b.putInt(0x51C, bl(0x51C, 0x420))                        // bl incStrong
        // .shstrtab
        val shstr = "\u0000.dynstr\u0000.dynsym\u0000.rela.plt\u0000.plt\u0000.text\u0000.shstrtab\u0000".toByteArray()
        shstr.forEachIndexed { i, v -> b.put(0x600 + i, v) }
        fun sec(i: Int, nombre: Int, tipo: Int, o: Long, tam: Long, link: Int = 0, entsize: Long = 0) {
            val p = 0x700 + i * 64
            b.putInt(p, nombre); b.putInt(p + 4, tipo); b.putLong(p + 16, o); b.putLong(p + 24, o); b.putLong(p + 32, tam)
            b.putInt(p + 40, link); b.putLong(p + 56, entsize)
        }
        sec(1, 1, 3, 0x100, dynstr.size.toLong())
        sec(2, 9, 11, 0x200, 4 * 24L, link = 1, entsize = 24)
        sec(3, 17, 4, 0x300, 3 * 24L, entsize = 24)
        sec(4, 27, 1, 0x400, 0x30)
        sec(5, 32, 1, 0x500, 0x20)
        sec(6, 38, 3, 0x600, shstr.size.toLong())
        return b.array()
    }

    @Test
    fun ranurasDeLaPlt() {
        val e = ElfSimbolos.leer(elf())
        assertEquals(PatronAudioTrack.CONSTRUCTOR, e.ranurasPlt()[0x1008L])
    }

    @Test
    fun tamanoYDesplazamientoDelFramework() {
        val r = PatronAudioTrack.analizar(ElfSimbolos.leer(elf()))
        assertEquals(1, r.coincidencias)
        assertEquals(0x520, r.tamano)
        assertEquals(-0x18, r.desplazamientoVbase)
        assertTrue(r.valido)
    }

    @Test
    fun sinElConstructorNoHayPatron() {
        val r = PatronAudioTrack.analizar(ElfSimbolos.leer(elf(constructorCorrecto = false)))
        assertEquals(0, r.coincidencias)
        assertFalse(r.valido)
    }
}
