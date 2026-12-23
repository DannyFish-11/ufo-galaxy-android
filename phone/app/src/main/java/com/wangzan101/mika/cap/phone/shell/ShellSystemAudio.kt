package com.wangzan101.mika.cap.phone.shell

import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.core.model.Pcm16
import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import java.io.DataOutputStream
import kotlin.concurrent.thread

/**
 * 录手机正在放的声音(系统声音),以 shell 身份。先走 AudioPlaybackCapture(要一个 MediaProjection:shell 自己向
 * media_projection 服务要,不弹框),声音照常从扬声器出来;拿不到时退回 REMOTE_SUBMIX(录音期间扬声器可能没声)。
 * 输出 WAV(44.1 kHz、双声道、16 位)写进管道,时长到了就关。App 不允许被录(allowAudioPlaybackCapture=false)的声音录不到。
 */
@SuppressLint("PrivateApi", "MissingPermission")
internal class ShellSystemAudio(private val context: Context) {
    /** 返回 [管道读端, 信息]:信息里 source 是 playback_capture 或 submix。开不起来抛出。 */
    fun open(seconds: Int): Pair<ParcelFileDescriptor, Bundle> {
        val secs = seconds.coerceIn(1, MAX_SECONDS)
        var source = "playback_capture"
        val record = runCatching { playbackCapture() }.getOrElse { e ->
            MikaLog.w(TAG, "playback capture unavailable, trying submix", e)
            source = "submix"
            submix()
        }
        check(record.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord did not initialize." }
        val pipe = ParcelFileDescriptor.createPipe()
        thread(name = "mika-system-audio", isDaemon = true) {
            val total = secs * RATE * FRAME
            try {
                DataOutputStream(ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).buffered()).use { out ->
                    out.write(header(total))
                    record.startRecording()
                    val buf = ByteArray(RATE / 10 * FRAME)
                    var left = total
                    while (left > 0) {
                        val n = record.read(buf, 0, minOf(buf.size, left))
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        left -= n
                    }
                    // 没录满(读出错):补静音,头里写的长度仍然对得上
                    while (left > 0) { val n = minOf(buf.size, left); buf.fill(0, 0, n); out.write(buf, 0, n); left -= n }
                }
            } catch (t: Throwable) {
                MikaLog.w(TAG, "system audio capture stopped", t)
            } finally {
                runCatching { record.stop() }
                record.release()
                projection?.let { runCatching { it.stop() } }
                projection = null
            }
        }
        return pipe[0] to Bundle().apply { putString("source", source); putInt("seconds", secs) }
    }

    private var projection: MediaProjection? = null

    private fun format() = AudioFormat.Builder()
        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()

    private fun bufferSize() = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT), RATE / 5 * FRAME)

    private fun playbackCapture(): AudioRecord {
        val sm = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
            .invoke(null, "media_projection") as IBinder
        val mgr = Class.forName("android.media.projection.IMediaProjectionManager\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, sm)
        val create = mgr.javaClass.methods.first { it.name == "createProjection" }
        // (uid, package, type=TYPE_SCREEN_CAPTURE 0, permanentGrant=false);个别版本多一个 displayId 参数
        val args: Array<Any?> = when (create.parameterTypes.size) {
            4 -> arrayOf(android.os.Process.myUid(), ShellContext.SHELL_PACKAGE, 0, false)
            5 -> arrayOf(android.os.Process.myUid(), ShellContext.SHELL_PACKAGE, 0, false, 0)
            else -> error("Unknown createProjection signature")
        }
        val impl = create.invoke(mgr, *args)
        val implClass = Class.forName("android.media.projection.IMediaProjection")
        val ctor = MediaProjection::class.java.declaredConstructors.first { c ->
            c.parameterTypes.size >= 2 && c.parameterTypes[0] == Context::class.java && c.parameterTypes[1] == implClass
        }.apply { isAccessible = true }
        val p = (if (ctor.parameterTypes.size == 2) ctor.newInstance(context, impl) else ctor.newInstance(context, impl, null)) as MediaProjection
        projection = p
        val config = AudioPlaybackCaptureConfiguration.Builder(p)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        return AudioRecord.Builder().apply {
            if (Build.VERSION.SDK_INT >= 31) setContext(context)
            setAudioFormat(format()); setBufferSizeInBytes(bufferSize()); setAudioPlaybackCaptureConfig(config)
        }.build()
    }

    private fun submix(): AudioRecord = AudioRecord.Builder().apply {
        if (Build.VERSION.SDK_INT >= 31) setContext(context)
        setAudioSource(MediaRecorder.AudioSource.REMOTE_SUBMIX); setAudioFormat(format()); setBufferSizeInBytes(bufferSize())
    }.build()

    private fun header(dataBytes: Int): ByteArray = Pcm16.wavHeader(dataBytes, RATE, FRAME / 2)

    companion object {
        private const val TAG = "MikaSystemAudio"
        const val RATE = 44_100
        const val FRAME = 4
        const val MAX_SECONDS = 600
    }
}
