package com.wangzan101.mika.core.export

import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

enum class ExportPhase { Preparing, Rendering, Packaging, Delivering }

data class ExportProgress(
    val phase: ExportPhase,
    val done: Int,
    val total: Int,
    val bytesWritten: Long = 0,
)

/** 后端往暂存目录里写条目;路径由 [ExportNames.entryPath] 校验。 */
interface ExportSink {
    fun open(path: String): OutputStream
}

class DirectoryExportSink(private val root: File) : ExportSink {
    override fun open(path: String): OutputStream {
        val safe = ExportNames.entryPath(path)
        val file = File(root, safe)
        file.parentFile?.mkdirs()
        return FileOutputStream(file)
    }
}

/** 一种格式的渲染器;按格式编号查哪个后端由调用方的映射决定。 */
interface ExportBackend {
    /** 写出的主文件是 `document.<extension>`。 */
    val extension: String

    suspend fun render(
        document: ExportDocument,
        assets: ExportAssetReader,
        sink: ExportSink,
        progress: (ExportProgress) -> Unit,
    )
}
