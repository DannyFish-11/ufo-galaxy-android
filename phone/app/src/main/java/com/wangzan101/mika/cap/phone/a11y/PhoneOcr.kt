package com.wangzan101.mika.cap.phone.a11y

import com.wangzan101.mika.diag.MikaLog
import android.graphics.Bitmap
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.wangzan101.mika.core.screen.uistate.VisibleTextLine
import com.wangzan101.mika.core.screen.uistate.normalize
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 两套内置模型均在本机运行；同一帧并行识别，完成后才释放位图。两套都出错时抛异常(不当成没字)。
 * 界面语言是维吾尔语时再加一套认阿拉伯字母的([ArabicScriptOcr]);它出错或没装上都不影响另外两套。
 */
internal object PhoneOcr {
    private const val TAG = "PhoneOcr"

    /** App 启动时装上;没装(测试、别的进程)就只有两套内置模型。 */
    @Volatile var arabicScript: ArabicScriptOcr? = null
    private val arabicThread by lazy { Executors.newSingleThreadExecutor { Thread(it, "arabic-ocr").apply { isDaemon = true } } }

    private val chinese: TextRecognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }
    private val latin: TextRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    suspend fun read(bitmap: Bitmap): List<VisibleTextLine> {
        val recognizers = try { listOf(chinese, latin) } catch (e: Exception) {
            bitmap.recycle()
            throw e
        }
        val image = try { InputImage.fromBitmap(bitmap, 0) } catch (e: Exception) {
            bitmap.recycle()
            throw e
        }
        return suspendCancellableCoroutine { continuation ->
            val configured = arabicScript
            val arabicEnabled = configured != null && runCatching { configured.enabled() }.getOrDefault(false)
            if (configured != null && !arabicEnabled) configured.release()
            val arabic = configured?.takeIf { arabicEnabled }
            val remaining = AtomicInteger(recognizers.size + if (arabic != null) 1 else 0)
            val succeeded = AtomicInteger(0)
            val lines = Collections.synchronizedList(mutableListOf<VisibleTextLine>())
            val arabicLines = Collections.synchronizedList(mutableListOf<VisibleTextLine>())

            fun finish(result: Text?) {
                if (result != null) succeeded.incrementAndGet()
                result?.textBlocks?.forEach { block -> block.lines.forEach { line ->
                    val box = line.boundingBox ?: return@forEach
                    val value = line.text.trim()
                    // 有的识别模型不给置信度(为 0),当作没有
                    if (value.isNotEmpty()) lines += VisibleTextLine(value, listOf(
                        normalize(box.left, bitmap.width), normalize(box.top, bitmap.height),
                        normalize(box.right, bitmap.width), normalize(box.bottom, bitmap.height),
                    ), line.confidence.takeIf { it > 0f })
                } }
                if (remaining.decrementAndGet() == 0) {
                    val complete = ArabicScriptLines.merge(lines.toList(), arabicLines.toList())
                    bitmap.recycle()
                    // 两套都出错不是「屏上没字」:照实报错,读屏结果才写得出 ocr: failed
                    if (continuation.isActive) {
                        if (succeeded.get() == 0) continuation.resumeWithException(IllegalStateException("text recognition failed"))
                        else continuation.resume(complete)
                    }
                }
            }

            if (arabic != null) try {
                arabicThread.execute {
                    try {
                        val found = arabic.read(bitmap)
                        if (found != null) {
                            arabicLines += found
                            succeeded.incrementAndGet()
                        }
                    } catch (e: Throwable) {
                        MikaLog.w(TAG, "Arabic-script recognizer failed", e)
                    }
                    finish(null)
                }
            } catch (e: Exception) {
                MikaLog.w(TAG, "Arabic-script recognizer failed", e)
                finish(null)
            }

            for (recognizer in recognizers) try {
                val task: Task<Text> = recognizer.process(image)
                task.addOnCompleteListener { done ->
                    if (!done.isSuccessful) MikaLog.w(TAG, "recognizer failed", done.exception)
                    finish(if (done.isSuccessful) done.result else null)
                }
            } catch (e: Exception) {
                MikaLog.w(TAG, "recognizer failed", e)
                finish(null)
            }
        }
    }
}
