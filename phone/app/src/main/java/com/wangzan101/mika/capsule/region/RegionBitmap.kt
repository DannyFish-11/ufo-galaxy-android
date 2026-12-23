package com.wangzan101.mika.capsule.region

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import java.io.ByteArrayOutputStream
private const val MARK_INK = 0xFFE23B2F.toInt()

/** 把标注画进截图,马赛克和涂抹改掉像素,再只留下选区。整屏那张用完由调用方回收,这里不另存一份。 */
internal object RegionBitmap {
    const val JPEG_QUALITY = 88

    fun render(src: Bitmap, crop: PxRect, marks: List<RegionMark>): Bitmap {
        require(crop.width > 0 && crop.height > 0)
        require(crop.l >= 0 && crop.t >= 0 && crop.r <= src.width && crop.b <= src.height)
        val full = src.copy(Bitmap.Config.ARGB_8888, true)
        try {
            for (mark in marks) {
                when (mark) {
                    is RegionMark.Mosaic -> mosaicStrokeBitmap(full, mark)
                    is RegionMark.Smear -> smearBitmap(full, mark)
                    is RegionMark.Box -> drawBox(Canvas(full), mark.rect)
                    is RegionMark.Oval -> drawOval(Canvas(full), mark.rect)
                    is RegionMark.Arrow -> drawArrow(Canvas(full), mark)
                    is RegionMark.Label -> drawLabel(Canvas(full), mark)
                }
            }
            val out = Bitmap.createBitmap(crop.width, crop.height, Bitmap.Config.ARGB_8888)
            Canvas(out).drawBitmap(full, Rect(crop.l, crop.t, crop.r, crop.b), Rect(0, 0, crop.width, crop.height), null)
            return out
        } finally {
            full.recycle()
        }
    }

    fun jpeg(bmp: Bitmap): ByteArray =
        ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }.toByteArray()

    private fun mosaicStrokeBitmap(bmp: Bitmap, mark: RegionMark.Mosaic) {
        if (mark.points.isEmpty()) return
        val pixels = IntArray(bmp.width * bmp.height)
        bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        val next = mosaicStrokePixels(pixels, bmp.width, bmp.height, mark.points, mark.radius)
        bmp.setPixels(next, 0, bmp.width, 0, 0, bmp.width, bmp.height)
    }

    private fun smearBitmap(bmp: Bitmap, mark: RegionMark.Smear) {
        if (mark.points.isEmpty()) return
        val pixels = IntArray(bmp.width * bmp.height)
        bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        val next = smearPixels(pixels, bmp.width, bmp.height, mark.points, mark.radius, SMEAR_INK)
        bmp.setPixels(next, 0, bmp.width, 0, 0, bmp.width, bmp.height)
    }

    private fun drawBox(canvas: Canvas, rect: PxRect) {
        val paint = strokePaint()
        val box = RectF(rect.l.toFloat(), rect.t.toFloat(), rect.r.toFloat(), rect.b.toFloat())
        paint.color = MARK_INK
        paint.strokeWidth = 6f
        canvas.drawRect(box, paint)
    }

    private fun drawOval(canvas: Canvas, rect: PxRect) {
        val paint = strokePaint()
        paint.color = MARK_INK
        paint.strokeWidth = 6f
        canvas.drawOval(RectF(rect.l.toFloat(), rect.t.toFloat(), rect.r.toFloat(), rect.b.toFloat()), paint)
    }

    private fun drawArrow(canvas: Canvas, mark: RegionMark.Arrow) {
        val paint = strokePaint()
        paint.color = MARK_INK
        paint.strokeWidth = 6f
        val head = arrowHead(mark.x1, mark.y1, mark.x2, mark.y2) ?: return
        canvas.drawLine(mark.x1, mark.y1, (head.leftX + head.rightX) / 2f, (head.leftY + head.rightY) / 2f, paint)
        val path = Path().apply {
            moveTo(head.tipX, head.tipY)
            lineTo(head.leftX, head.leftY)
            lineTo(head.rightX, head.rightY)
            close()
        }
        paint.style = Paint.Style.FILL
        canvas.drawPath(path, paint)
    }

    private fun strokePaint() = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    private fun drawLabel(canvas: Canvas, mark: RegionMark.Label) {
        val runs = layoutLabel(mark)
        if (runs.isEmpty()) return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = labelFontPx(mark)
            typeface = Typeface.DEFAULT_BOLD
        }
        val checkpoint = canvas.save()
        canvas.clipRect(
            mark.bounds.l.toFloat(),
            mark.bounds.t.toFloat(),
            mark.bounds.r.toFloat(),
            mark.bounds.b.toFloat(),
        )
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (paint.textSize / 6f).coerceAtLeast(2f)
        paint.color = Color.BLACK
        runs.forEach { canvas.drawText(it.text, it.x, it.baseline, paint) }
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        runs.forEach { canvas.drawText(it.text, it.x, it.baseline, paint) }
        canvas.restoreToCount(checkpoint)
    }
}
