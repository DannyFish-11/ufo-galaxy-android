package com.wangzan101.mika.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.wangzan101.mika.settings.FeatureFlags
import java.io.File
import java.io.IOException
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 从一张图里居中切出的正方形:左上角和边长(像素)。 */
data class LogoCrop(val left: Int, val top: Int, val side: Int)

/**
 * 自定义 logo:用户从相册选的一张图,居中裁成正方形、边长不超过 [SIDE],存在 `files/logo/logo.webp`。
 * 重新编码,原图的 EXIF 不带进来。版本号在 [FeatureFlags.logoVersion],0 是默认 logo。
 * App 内和悬浮胶囊的 logo 跟着换;关于页始终用原 logo。
 */
object LogoImage {
    const val SIDE = 512
    private const val DIR = "logo"
    private const val FILE = "logo.webp"

    private fun file(context: Context) = File(File(context.filesDir, DIR), FILE)

    fun squareCrop(width: Int, height: Int): LogoCrop {
        val side = min(width, height)
        return LogoCrop((width - side) / 2, (height - side) / 2, side)
    }

    /** 读图、裁成正方形、存下,成功后换新版本让界面当场换上。读不出返回 false,原来的不动。 */
    suspend fun import(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val decoded = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                val w = info.size.width
                val h = info.size.height
                // 解码时就缩小,短边不超过 SIDE:大照片不会整张进内存
                val scale = min(1f, SIDE.toFloat() / min(w, h))
                decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } catch (e: IOException) {
            return@withContext false
        } catch (e: RuntimeException) {
            return@withContext false
        }
        val crop = squareCrop(decoded.width, decoded.height)
        val square = Bitmap.createBitmap(decoded, crop.left, crop.top, crop.side, crop.side)
        if (square !== decoded) decoded.recycle()
        val target = file(context)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "$FILE.tmp")
        val written = try {
            tmp.outputStream().use { square.compress(lossyWebp(), 90, it) }
        } catch (e: IOException) {
            false
        } finally {
            square.recycle()
        }
        if (!written || !tmp.renameTo(target)) {
            tmp.delete()
            return@withContext false
        }
        cached = null
        FeatureFlags.get(context).setLogoVersion(System.currentTimeMillis())
        true
    }

    /** 换回默认 logo,删掉存下的图。 */
    fun clear(context: Context) {
        FeatureFlags.get(context).setLogoVersion(0L)
        file(context).delete()
        cached = null
    }

    /** 进程里只留一份解码好的图(按版本),各处共用。 */
    @Volatile private var cached: Pair<Long, ImageBitmap>? = null

    fun cachedFor(version: Long): ImageBitmap? = cached?.takeIf { it.first == version }?.second

    /** 版本号是 0 或文件读不出时为 null,调用方用默认 logo。 */
    fun load(context: Context, version: Long): ImageBitmap? {
        if (version == 0L) return null
        cachedFor(version)?.let { return it }
        val bitmap = BitmapFactory.decodeFile(file(context).path) ?: return null
        return bitmap.asImageBitmap().also { cached = version to it }
    }
}
