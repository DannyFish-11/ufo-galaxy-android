package com.ufo.galaxy.model

import android.util.Log
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 把手机本地模型缺的文件下好。
 *
 * 应用启动和连接服务启动各会叫一次:同一时间只有一个在下(写的是同一个临时文件),后到的等前一个下完,
 * 再看还缺不缺。人说一句话时**不**在这里等 —— 一两个 GB 下完之前,手机先用不靠模型的那几个动作顶着。
 */
class ModelFetch(private val assets: ModelAssetManager, private val downloader: ModelDownloader) {

    private val oneAtATime = Mutex()

    /** @return 现在文件齐不齐 */
    suspend fun ensure(): Boolean = oneAtATime.withLock {
        if (complete()) return@withLock true
        val specs = assets.downloadSpecsForMissing()
        for (spec in specs) {
            var tenth = -1
            val ok = downloader.downloadSync(spec) { status ->
                if (status is ModelDownloader.DownloadStatus.Progress && status.totalBytes > 0) {
                    val now = (status.bytesDownloaded * 10 / status.totalBytes).toInt()
                    if (now != tenth) Log.i(TAG, "${spec.modelId}: ${now * 10}%")
                    tenth = now
                }
                if (status is ModelDownloader.DownloadStatus.Failure) Log.e(TAG, "${spec.modelId}: ${status.error}")
            }
            // 首次下成之后记下摘要,往后每次核对都有依据(损坏、被换掉都看得出来)
            if (ok && assets.effectiveChecksum(spec.modelId) == null) assets.persistComputedChecksum(spec.modelId)
        }
        complete()
    }

    private fun complete(): Boolean = assets.verifyAll().values.none {
        it == ModelAssetManager.ModelStatus.MISSING || it == ModelAssetManager.ModelStatus.CORRUPTED
    }

    private companion object {
        const val TAG = "ModelFetch"
    }
}
