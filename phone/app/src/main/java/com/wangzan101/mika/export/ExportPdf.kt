package com.wangzan101.mika.export

import android.app.Activity
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintManager

/**
 * 导出 PDF:把这次的 HTML 导出(附件和截图都在暂存目录里)放进一个不显示的 WebView,排版好后交给系统打印,
 * 用户在系统打印界面选「另存为 PDF」。系统打印和「另存为 PDF」是安卓自带的,所有手机都有,不用另带 PDF 库。
 * 打印界面关掉(存了或取消)后释放 WebView 和暂存目录。
 */
internal object ExportPdf {
    fun print(activity: Activity, preview: ExportPreview.Html, jobName: String) {
        var session: HtmlPreviewSession? = null
        session = HtmlPreviewSession(activity, preview) { webView ->
            val inner = webView.createPrintDocumentAdapter(jobName)
            val adapter = object : PrintDocumentAdapter() {
                override fun onStart() = inner.onStart()

                override fun onLayout(
                    oldAttributes: PrintAttributes?,
                    newAttributes: PrintAttributes,
                    cancellationSignal: CancellationSignal?,
                    callback: LayoutResultCallback,
                    extras: Bundle?,
                ) = inner.onLayout(oldAttributes, newAttributes, cancellationSignal, callback, extras)

                override fun onWrite(
                    pages: Array<out PageRange>,
                    destination: ParcelFileDescriptor,
                    cancellationSignal: CancellationSignal?,
                    callback: WriteResultCallback,
                ) = inner.onWrite(pages, destination, cancellationSignal, callback)

                override fun onFinish() {
                    inner.onFinish()
                    session?.release()
                }
            }
            activity.getSystemService(PrintManager::class.java)
                .print(jobName, adapter, PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).build())
        }
    }
}
