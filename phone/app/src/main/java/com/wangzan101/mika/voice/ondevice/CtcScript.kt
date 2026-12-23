package com.wangzan101.mika.voice.ondevice

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Limits a multilingual CTC model to the letters of one language, so that noisy or short speech is not
 * written in another script. The model adds one float32 per token to its output ([VoicePackFile.vocabBias]
 * is where those floats start in the file); tokens outside the language get a large negative value there.
 * The untouched original floats are kept atomically next to the model; the current file contents decide
 * whether the limit is applied, so an interrupted write is repaired on the next call.
 */
object CtcScript {
    private const val UYGHUR = "ئاەبپتجچخدرزژسشغفقكگڭلمنھوۇۆۈۋېىي"
    private const val OFF = -1e4f

    /** Model language codes that have a letter set here. */
    fun supports(code: String?) = code == "ug"

    /** Whether [token] stays: control tokens (`<blank>`), and pieces made only of the language's letters and word breaks. */
    internal fun keeps(token: String): Boolean =
        (token.length > 1 && token.startsWith("<") && token.endsWith(">")) ||
            (token.isNotEmpty() && token.all { it in UYGHUR || it == '▁' || it == ' ' })

    /** Token ids of `tokens.txt` (`token id` per line) that stay. */
    internal fun kept(tokens: List<String>): Set<Int> = tokens.mapNotNull { line ->
        val cut = line.lastIndexOf(' ')
        val id = line.substring(cut + 1).trim().toIntOrNull()
        if (cut >= 0 && id != null && keeps(line.substring(0, cut))) id else null
    }.toSet()

    /**
     * Makes [model] recognize only [code]'s letters (null or unsupported: every language again).
     * Returns true when the file was rewritten and a loaded recognizer has to be reloaded.
     */
    fun apply(model: File, offset: Long, tokens: File, code: String?): Boolean {
        val wanted = code?.takeIf(::supports).orEmpty()
        val saved = File(model.path + ".bias")
        val lines = tokens.readLines().filter { it.isNotEmpty() }
        val biasSize = lines.size.toLong() * 4
        check(offset >= 0 && biasSize <= model.length() - offset) {
            "vocabBias $offset and ${biasSize} bytes are outside ${model.name} (${model.length()} bytes)"
        }
        RandomAccessFile(model, "rw").use { file ->
            val stored = saved.takeIf { it.isFile }?.readBytes()
            if (stored == null && wanted.isEmpty()) return false
            val baseline = stored ?: ByteArray(biasSize.toInt()).also {
                file.seek(offset)
                file.readFully(it)
            }
            check(baseline.size.toLong() == biasSize) { "${saved.name} does not match ${tokens.name}" }
            if (stored == null) saveBaseline(saved, baseline)
            val target = if (wanted.isEmpty()) baseline else limited(baseline, lines)
            val current = ByteArray(target.size)
            file.seek(offset)
            file.readFully(current)
            if (current.contentEquals(target)) return false
            file.seek(offset)
            file.write(target)
            file.fd.sync()
            return true
        }
    }

    private fun limited(baseline: ByteArray, lines: List<String>): ByteArray {
        val bias = ByteBuffer.wrap(baseline.copyOf()).order(ByteOrder.LITTLE_ENDIAN)
        val kept = kept(lines)
        for (id in lines.indices) if (id !in kept) bias.putFloat(id * 4, bias.getFloat(id * 4) + OFF)
        return bias.array()
    }

    private fun saveBaseline(saved: File, bytes: ByteArray) {
        val tmp = File(saved.path + ".tmp")
        FileOutputStream(tmp).use { out ->
            out.write(bytes)
            out.fd.sync()
        }
        try {
            Files.move(tmp.toPath(), saved.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), saved.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
