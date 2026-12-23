package com.wangzan101.mika.channel

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.IOException

data class PreparedInboundImage(val bytes: ByteArray, val extension: String)

/**
 * 聊天通道收到的图片进任务工作区前缩一缩,落在 read_file 的图片预算内(5 MiB,见 SandboxTools 的 MAX_IMAGE),
 * 格式只留 read_file 认的 png / jpg / webp。本来就在预算里的 png、jpg、webp 原样返回;其余(gif、超预算的、别的格式)
 * 按边界采样解码后重编码,最长边 4096、像素不超过 8M,不整张解原尺寸。解不开抛 [IOException],调用方按图片收不下来处理。
 */
fun prepareInboundImage(bytes: ByteArray, extension: String): PreparedInboundImage {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val width = bounds.outWidth
    val height = bounds.outHeight
    if (width <= 0 || height <= 0 || width.toLong() * height > 64L * 1024 * 1024)
        throw IOException("Invalid image dimensions")
    var sample = 1
    // Round up: an odd dimension such as 8193 must not decode to 4097 at sample=2.
    while ((width + sample - 1) / sample > 4096 || (height + sample - 1) / sample > 4096 ||
        ((width + sample - 1) / sample).toLong() * ((height + sample - 1) / sample) > 8L * 1024 * 1024) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    var bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        ?: throw IOException("Cannot decode image")
    try {
        if (sample == 1 && bytes.size <= MODEL_IMAGE_BYTES && extension in setOf("png", "jpg", "jpeg", "webp"))
            return PreparedInboundImage(bytes, extension)
        val png = bitmap.hasAlpha()
        while (true) {
            val output = ByteArrayOutputStream()
            if (!bitmap.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, output))
                throw IOException("Cannot prepare image")
            if (output.size() <= MODEL_IMAGE_BYTES)
                return PreparedInboundImage(output.toByteArray(), if (png) "png" else "jpg")
            val smaller = Bitmap.createScaledBitmap(bitmap, (bitmap.width / 2).coerceAtLeast(1),
                (bitmap.height / 2).coerceAtLeast(1), true)
            if (smaller === bitmap) throw IOException("Cannot fit image into task input")
            bitmap.recycle()
            bitmap = smaller
        }
    } finally { bitmap.recycle() }
}

/** 图片的扩展名(小写):文件名里是认识的图片扩展名就沿用(IMG.jpg 不会因为 Content-Type 是 image/jpeg 变成 .jpeg),
 *  否则看 Content-Type(image/heic → heic),都给不出按 [fallback]。 */
fun inboundImageExtension(contentType: String?, filename: String, fallback: String = "jpg"): String {
    val fromName = filename.lowercase().substringAfterLast('.', "").takeIf { it in IMAGE_EXTENSIONS }
    val type = contentType?.lowercase().orEmpty()
    return fromName ?: type.takeIf { it.startsWith("image/") && it.length > "image/".length }
        ?.removePrefix("image/")?.substringBefore(';') ?: fallback
}

/** 把文件名的扩展名换成 [extension];原名没有扩展名就接在后面。 */
fun withInboundExtension(name: String, extension: String): String = name.substringBeforeLast('.', name) + "." + extension

private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif")
private const val MODEL_IMAGE_BYTES = 5 * 1024 * 1024
