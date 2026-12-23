package com.wangzan101.mika.media

import android.content.Intent
import android.graphics.Bitmap
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.cap.web.UploadStaging
import com.wangzan101.mika.core.workspace.SandboxPaths
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.ttsModel
import com.wangzan101.mika.voice.model.VoiceModelEnvironment
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 聊天页在本机放的东西:工作区里生成的音频、视频,朗读回答,视频卡片的封面。整个进程一份,由 [MikaApp.chatMedia] 持有。
 */
class ChatMedia(private val app: MikaApp) {

    /** 播放工作区里的一段音频(生成结果);读不到时什么都不做。 */
    suspend fun playWorkspaceAudio(conversationId: String, path: String) {
        val prefix = SandboxPaths.WORKSPACE + "/"
        if (!path.startsWith(prefix)) return
        val rel = path.removePrefix(prefix)
        if (rel.isEmpty() || rel.split('/').any { it.isEmpty() || it == "." || it == ".." }) return
        val bytes = withContext(Dispatchers.IO) {
            try {
                val dirs = SandboxDirs(app)
                val key = app.workspaceResolver.resolve(conversationId)
                dirs.tree.shared {
                    dirs.gate.openRead(dirs.workspace(key), rel).use { g ->
                        if (g.size > 20L * 1024 * 1024) null else g.read(0, g.size.toInt())
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        } ?: return
        val mime = MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(path.substringAfterLast('.', "").lowercase())
            ?.takeIf { it.startsWith("audio/") } ?: "audio/wav"
        app.voicePlayer.play(bytes, mime)
    }

    /** 合成一句话并在本机播放;关闭或未配置时跳过,失败交给聊天页显示。 */
    suspend fun speak(
        text: String,
        synthesize: suspend (String) -> Unit = { words ->
            val voiceModels = VoiceModelEnvironment.get(app)
            if (voiceModels.tts.migrated) {
                readAloudMigrated(
                    words,
                    app.voiceSettings,
                    app,
                    voiceModels.tts,
                    play = { model, requests, streaming -> app.voicePlayer.playRequests(model, requests, streaming) },
                )
            } else {
                readAloud(
                    words,
                    app.voiceSettings,
                    model = { choice, caps -> ProviderStore.get(app).ttsModel(choice, caps) },
                    play = { model, requests, streaming -> app.voicePlayer.playRequests(model, requests, streaming) },
                )
            }
        },
    ) = synthesize(text)

    /**
     * 在系统播放器里打开工作区的一段视频:经关口复制到缓存中转区再交出去,工作区本身不开放。
     * 中转区只留最近一次的副本(换一段播放时删掉上一段),其余的启动时清掉。
     */
    suspend fun playWorkspaceVideo(conversationId: String, path: String) {
        val dirs = SandboxDirs(app)
        val root = File(app.cacheDir, VIDEO_PLAY_DIR)
        val staging = UploadStaging(
            root,
            dirs.gate,
            maxFileBytes = AndroidVideoPort.MAX_BYTES,
            maxTotalBytes = AndroidVideoPort.MAX_BYTES,
        )
        val staged = dirs.tree.shared {
            withContext(Dispatchers.IO) {
                root.listFiles()?.forEach { it.deleteRecursively() }
                staging.stage(dirs.workspace(app.workspaceResolver.resolve(conversationId)), listOf(path))
            }
        }
        val file = (staged as? UploadStaging.Result.Ok)?.staged?.files?.firstOrNull() ?: return
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.videoplay", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "video/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(intent) }
    }

    /** 取工作区一段视频的首帧当聊天卡片封面(直接在闸门句柄上解码,不复制视频);读不出来返回 null。 */
    suspend fun videoPoster(conversationId: String, path: String): Bitmap? =
        AndroidVideoPort(app, conversationId).poster(path, maxSide = 320)

    companion object {
        /** 聊天视频卡片点开时的播放副本目录(cacheDir 下);和 res/xml/video_playback_files.xml 对应。 */
        const val VIDEO_PLAY_DIR = "videoplay"
    }
}
