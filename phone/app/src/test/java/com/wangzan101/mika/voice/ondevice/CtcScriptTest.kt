package com.wangzan101.mika.voice.ondevice

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CtcScriptTest {
    @get:Rule val tmp = TemporaryFolder()

    private val tokens = listOf("<blank> 0", "\u2581ئۈ 1", "a 2", "中 3", "كۈ 4", "ش 5", "Tuۈ 6", "< 7")

    private fun floats(file: File, offset: Int, n: Int): List<Float> {
        val b = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        return List(n) { b.getFloat(offset + it * 4) }
    }

    @Test
    fun keepsOnlyUyghurPiecesAndControlTokens() {
        assertEquals(setOf(0, 1, 4, 5), CtcScript.kept(tokens))
    }

    @Test
    fun limitsThenRestoresTheModelFile() {
        val dir = tmp.newFolder()
        val tok = File(dir, "tokens.txt").apply { writeText(tokens.joinToString("\n") + "\n") }
        val bytes = ByteBuffer.allocate(3 + 8 * 4 + 2).order(ByteOrder.LITTLE_ENDIAN)
        bytes.put(byteArrayOf(9, 9, 9))
        repeat(8) { bytes.putFloat(it * 0.5f) }
        bytes.put(byteArrayOf(7, 7))
        val model = File(dir, "model.onnx").apply { writeBytes(bytes.array()) }

        assertFalse(CtcScript.apply(model, 3, tok, null))
        assertArrayEquals(bytes.array(), model.readBytes())

        assertTrue(CtcScript.apply(model, 3, tok, "ug"))
        val limited = floats(model, 3, 8)
        listOf(0, 1, 4, 5).forEach { assertEquals(it * 0.5f, limited[it]) }
        listOf(2, 3, 6, 7).forEach { assertTrue(limited[it] < -9000f) }
        assertEquals(bytes.array().size.toLong(), model.length())
        assertFalse(CtcScript.apply(model, 3, tok, "ug"))

        assertTrue(CtcScript.apply(model, 3, tok, "zh"))
        assertArrayEquals(bytes.array(), model.readBytes())
        assertFalse(CtcScript.apply(model, 3, tok, null))
    }

    @Test
    fun staleStateCannotHideAnInterruptedWrite() {
        val dir = tmp.newFolder()
        val tok = File(dir, "tokens.txt").apply { writeText(tokens.joinToString("\n")) }
        val model = File(dir, "model.onnx").apply { writeBytes(ByteArray(32)) }
        assertTrue(CtcScript.apply(model, 0, tok, "ug"))
        // The model bytes are the state; a leftover marker claiming another script changes nothing.
        File(model.path + ".script").writeText("zh")
        assertFalse(CtcScript.apply(model, 0, tok, "ug"))
        // Simulate a torn write: restore is driven by the saved baseline, not by the marker.
        model.writeBytes(ByteArray(32))
        assertTrue(CtcScript.apply(model, 0, tok, "ug"))
        assertTrue(CtcScript.apply(model, 0, tok, null))
        assertArrayEquals(ByteArray(32), model.readBytes())
    }

    @Test
    fun aBiasRegionOutsideTheModelIsRejected() {
        val dir = tmp.newFolder()
        val tok = File(dir, "tokens.txt").apply { writeText(tokens.joinToString("\n")) }
        val model = File(dir, "model.onnx").apply { writeBytes(ByteArray(8)) }
        assertTrue(runCatching { CtcScript.apply(model, 0, tok, "ug") }.isFailure)
    }

    @Test
    fun bundledOffsetsPointAtTheOutputBias() {
        val catalog = VoicePackCatalog.parse(File("src/main/assets/voice-models/catalog.json").readText()) { _, _ -> true }
        val withBias = catalog.packs.filter { p -> p.files.any { it.vocabBias != null } }
        assertEquals(listOf("dolphin-base-ctc-int8", "dolphin-small-ctc-int8"), withBias.map { it.id })
        withBias.forEach { p ->
            val f = p.files.single { it.vocabBias != null }
            assertEquals("model", f.role)
            assertTrue(f.vocabBias!! + 40002 * 4 <= f.size)
        }
    }
}
