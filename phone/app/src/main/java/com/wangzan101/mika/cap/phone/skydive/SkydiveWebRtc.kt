package com.wangzan101.mika.cap.phone.skydive

import android.content.Context
import android.graphics.Bitmap
import com.wangzan101.mika.core.cap.phone.skydive.SkydiveLink
import com.wangzan101.mika.core.cap.phone.skydive.SkydiveProtocol
import com.wangzan101.mika.diag.MikaLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.webrtc.AnyH264EncoderFactory
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.JavaI420Buffer
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SoftwareVideoDecoderFactory
import org.webrtc.VideoFrame
import org.webrtc.VideoSource
import org.webrtc.YuvHelper
import org.webrtc.audio.JavaAudioDeviceModule
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 给 ChatGPT Skydive 的一路 WebRTC 连接:手机屏的画面(取自 frame)按 [FPS] 帧/秒推成 H.264 视频,
 * 带一条不开麦克风的音频轨(服务端要有)和数据通道 skydive_v1。Skydive 回的声音不放出来(说话的是 Mika)。
 * 画面按长边 [MAX_LONG_EDGE] 缩小、宽高对齐到 16;模型的坐标按这个大小给。
 */
internal object SkydiveWebRtc {
    private val TYPES = Regex("\"type\":\"([a-z_.]+)\"")
    private const val TAG = "SkydiveWebRtc"
    /** 推给 Skydive 的画面长边:再小字和图标在它眼里只有十几像素,容易认错、点偏。 */
    const val MAX_LONG_EDGE = 1280
    const val FPS = 15
    private const val ICE_GATHER_MS = 5_000L
    /** WebRTC 一帧音频的时长。 */
    private const val SILENT_FRAME_MS = 10L

    private var factory: PeerConnectionFactory? = null
    private var encoders: AnyH264EncoderFactory? = null
    private var adm: JavaAudioDeviceModule? = null

    /** 这台手机能不能开(WebRTC 原生库只带了 arm64-v8a,且要有 H.264 编码器)。 */
    fun supported(context: Context): Boolean = runCatching { factory(context); encoders?.codecName() != null }.getOrDefault(false)

    @Synchronized
    private fun factory(context: Context): PeerConnectionFactory = factory ?: run {
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context.applicationContext).createInitializationOptions())
        val adm = JavaAudioDeviceModule.builder(context.applicationContext)
            // 没开采集时(没录音权限、任务里不用麦克风)库的录音线程不等待、全速往发送队列塞静音帧,十来秒就把内存吃光闪退:
            // 这里按一帧的时长(10ms)等一下。真在录音时 read 自己会等,不用管
            .setAudioBufferCallback { _, _, _, _, bytesRead, captureTimeNs ->
                if (bytesRead <= 0) Thread.sleep(SILENT_FRAME_MS)
                captureTimeNs
            }
            .setSamplesReadyCallback { s -> _micLevel.value = if (micOn) level(s.data) else 0f }
            // Skydive 说话的音量(放出来的声音),页面上圆钮跟着它跳
            .setPlaybackSamplesReadyCallback { s -> _speakLevel.value = level(s.data) }
            // 外放时它的声音会被麦克风收回去:用手机的回声消除、降噪
            .setUseHardwareAcousticEchoCanceler(true)
            .setUseHardwareNoiseSuppressor(true)
            .createAudioDeviceModule()
        prepareSkydiveMicForOpen(false, adm::setAudioRecordEnabled, adm::setMicrophoneMute)
        adm.setSpeakerMute(true)
        this.adm = adm
        val enc = AnyH264EncoderFactory()
        android.util.Log.i(TAG, "h264 encoder: ${enc.codecName()}")
        encoders = enc
        PeerConnectionFactory.builder()
            .setAudioDeviceModule(adm)
            .setVideoEncoderFactory(enc)
            .setVideoDecoderFactory(SoftwareVideoDecoderFactory())
            .createPeerConnectionFactory()
            .also { factory = it }
    }

    @Volatile private var micOn = false
    private val _micLevel = kotlinx.coroutines.flow.MutableStateFlow(0f)
    /** 麦克风此刻的音量(0–1,开着时才有),实时操控页的圆钮跟着它跳。 */
    val micLevel: kotlinx.coroutines.flow.StateFlow<Float> = _micLevel

    private val _speakLevel = kotlinx.coroutines.flow.MutableStateFlow(0f)
    /** Skydive 此刻说话的音量(0–1,从放出来的声音算;静音时也照样算,用来知道它在不在说)。 */
    val speakLevel: kotlinx.coroutines.flow.StateFlow<Float> = _speakLevel

    /**
     * 外放:通话类的声音默认走听筒,贴着耳朵才听得见;实时操控页要用扬声器。[on] 为 false 时还原。
     */
    fun routeToSpeaker(context: Context, on: Boolean) {
        val am = context.getSystemService(android.media.AudioManager::class.java) ?: return
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                if (on) am.availableCommunicationDevices.firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    ?.let { am.setCommunicationDevice(it) }
                else am.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = on
            }
        }
    }

    /** 16 位 PCM 的均方根,按说话的常见范围拉到 0–1。 */
    private fun level(pcm: ByteArray): Float {
        var sum = 0.0
        var n = 0
        var i = 0
        while (i + 1 < pcm.size) {
            val v = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xff)).toShort().toDouble()
            sum += v * v; n++; i += 2
        }
        if (n == 0) return 0f
        val rms = kotlin.math.sqrt(sum / n) / 32768.0
        return (rms * 8).coerceIn(0.0, 1.0).toFloat()
    }

    /** 麦克风开关:开麦时一并启用底层录音采集再解除静音,关麦时先静音再停采集。 */
    fun setMicOn(on: Boolean) {
        micOn = on
        if (!on) _micLevel.value = 0f
        adm?.let { applySkydiveMicState(on, it::setAudioRecordEnabled, it::setMicrophoneMute) }
    }

    /** 放不放出 Skydive 的声音。 */
    fun setSpeakerOn(on: Boolean) { adm?.setSpeakerMute(!on) }

    /** 画面大小:长边不超过 [MAX_LONG_EDGE],对齐到 16。 */
    fun videoSize(screenW: Int, screenH: Int): Pair<Int, Int> {
        val long = maxOf(screenW, screenH)
        val scale = if (long > MAX_LONG_EDGE) MAX_LONG_EDGE.toDouble() / long else 1.0
        fun align(v: Double) = maxOf(16, (v.toInt() + 8) and 15.inv())
        return align(screenW * scale) to align(screenH * scale)
    }

    /**
     * 开一路连接;收齐候选地址、拿到 offer 才返回。[frame] 给出缩到某个宽度的最新画面(调用方会 recycle)。
     * [mic] 为真时建连阶段允许初始化麦克风(先静音,连上后由 [setMicOn] 打开);
     * 为假时不初始化 AudioRecord(无录音权限或任务模式),实时操控页在用户随后授权后可由 [setMicOn] 动态开启。
     */
    suspend fun open(context: Context, screenW: Int, screenH: Int, mic: Boolean = false, frame: (width: Int) -> Bitmap?): SkydiveLink {
        val f = factory(context)
        micOn = false
        _micLevel.value = 0f
        adm?.let { prepareSkydiveMicForOpen(mic, it::setAudioRecordEnabled, it::setMicrophoneMute) }
        val (vw, vh) = videoSize(screenW, screenH)
        return Link(f, vw, vh, frame).also {
            try {
                it.start()
            } catch (t: Throwable) {
                it.close()
                adm?.let { a -> applySkydiveMicState(false, a::setAudioRecordEnabled, a::setMicrophoneMute) }
                throw t
            }
        }
    }

    private class Link(
        private val f: PeerConnectionFactory,
        override val videoWidth: Int,
        override val videoHeight: Int,
        private val frame: (Int) -> Bitmap?,
    ) : SkydiveLink {
        override val messages = Channel<String>(Channel.UNLIMITED)
        private val opened = CompletableDeferred<Boolean>()
        private val gathered = CompletableDeferred<Unit>()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private var pc: PeerConnection? = null
        private var dc: DataChannel? = null
        private var video: VideoSource? = null
        private val audio = f.createAudioSource(MediaConstraints())
        override var offerSdp: String = ""

        suspend fun start() {
            val config = PeerConnection.RTCConfiguration(emptyList()).apply {
                sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_ONCE
            }
            val pc = f.createPeerConnection(config, object : PeerConnection.Observer {
                override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {
                    if (state == PeerConnection.IceGatheringState.COMPLETE) gathered.complete(Unit)
                }
                override fun onConnectionChange(state: PeerConnection.PeerConnectionState) {
                    android.util.Log.i(TAG, "connection $state")
                    if (state == PeerConnection.PeerConnectionState.FAILED || state == PeerConnection.PeerConnectionState.CLOSED) messages.close()
                }
                override fun onSignalingChange(state: PeerConnection.SignalingState) {}
                override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {}
                override fun onIceConnectionReceivingChange(receiving: Boolean) {}
                override fun onIceCandidate(candidate: IceCandidate) {}
                override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) {}
                override fun onAddStream(stream: MediaStream) {}
                override fun onRemoveStream(stream: MediaStream) {}
                override fun onDataChannel(channel: DataChannel) {}
                override fun onRenegotiationNeeded() {}
                override fun onAddTrack(receiver: RtpReceiver, streams: Array<out MediaStream>) {}
            }) ?: error("createPeerConnection failed")
            this.pc = pc
            pc.addTrack(f.createAudioTrack("audio0", audio), listOf("stream0"))
            val video = f.createVideoSource(false).also { this.video = it }
            // 视频只发不收:建成收发两用时本地要有同一编码的解码器才设得上 offer,有的手机(或这份库)没有 H.264 解码器就整个失败
            pc.addTransceiver(
                f.createVideoTrack("video0", video),
                org.webrtc.RtpTransceiver.RtpTransceiverInit(org.webrtc.RtpTransceiver.RtpTransceiverDirection.SEND_ONLY, listOf("stream0")),
            )
            val dc = pc.createDataChannel(SkydiveProtocol.DATA_CHANNEL, DataChannel.Init().apply { ordered = true })
            this.dc = dc
            dc.registerObserver(object : DataChannel.Observer {
                override fun onBufferedAmountChange(previous: Long) {}
                override fun onStateChange() {
                    when (dc.state()) {
                        DataChannel.State.OPEN -> opened.complete(true)
                        DataChannel.State.CLOSED -> { opened.complete(false); messages.close() }
                        else -> Unit
                    }
                }
                override fun onMessage(buffer: DataChannel.Buffer) {
                    if (buffer.binary) return
                    val bytes = ByteArray(buffer.data.remaining()).also { buffer.data.get(it) }
                    val text = String(bytes, Charsets.UTF_8)
                    // 只记消息和指令的类型,不记内容(里面可能有用户要它打的字);协议里多了没见过的指令,从这里看得出来
                    android.util.Log.d(TAG, "recv " + TYPES.findAll(text).joinToString(" ") { it.groupValues[1] }.ifEmpty { "?" }.take(300))
                    messages.trySend(text)
                }
            })
            val offer = sdp { pc.createOffer(it, MediaConstraints()) }
            unit { pc.setLocalDescription(it, offer) }
            withTimeoutOrNull(ICE_GATHER_MS) { gathered.await() }
            offerSdp = pc.localDescription?.description ?: offer.description
            pushFrames(video)
        }

        /** 按帧率取画面推进视频源;画面没变也照发,编码器不会停。 */
        private fun pushFrames(video: VideoSource) {
            val observer = video.capturerObserver
            observer.onCapturerStarted(true)
            scope.launch {
                val stride = videoWidth * 4
                val rgba = ByteBuffer.allocateDirect(stride * videoHeight).order(ByteOrder.nativeOrder())
                val interval = 1000L / FPS
                var pushed = 0L
                while (isActive) {
                    val started = System.nanoTime()
                    val bmp = runCatching { frame(videoWidth) }.getOrNull()
                    if (bmp != null) {
                        try {
                            val scaled = if (bmp.width == videoWidth && bmp.height == videoHeight) bmp
                                else Bitmap.createScaledBitmap(bmp, videoWidth, videoHeight, true)
                            rgba.clear()
                            scaled.copyPixelsToBuffer(rgba)
                            rgba.rewind()
                            if (scaled !== bmp) scaled.recycle()
                            val i420 = JavaI420Buffer.allocate(videoWidth, videoHeight)
                            // Android 的 ARGB_8888 内存里是 R,G,B,A,libyuv 管它叫 ABGR
                            YuvHelper.ABGRToI420(rgba, stride, i420.dataY, i420.strideY, i420.dataU, i420.strideU,
                                i420.dataV, i420.strideV, videoWidth, videoHeight)
                            val vf = VideoFrame(i420, 0, System.nanoTime())
                            observer.onFrameCaptured(vf)
                            vf.release()
                            if (pushed++ == 0L) android.util.Log.i(TAG, "first frame ${videoWidth}x$videoHeight")
                        } catch (t: Throwable) {
                            MikaLog.w(TAG, "frame push failed: ${t.javaClass.simpleName}")
                        } finally {
                            bmp.recycle()
                        }
                    }
                    delay((interval - (System.nanoTime() - started) / 1_000_000).coerceAtLeast(5))
                }
            }
        }

        override suspend fun accept(answerSdp: String) {
            val pc = pc ?: error("closed")
            unit { pc.setRemoteDescription(it, SessionDescription(SessionDescription.Type.ANSWER, answerSdp)) }
        }

        override suspend fun awaitOpen(timeoutMs: Long): Boolean = withTimeoutOrNull(timeoutMs) { opened.await() } ?: false

        override fun send(text: String): Boolean {
            if (text.contains("\"failed\"")) MikaLog.w(TAG, "ack ${text.take(400)}")
            val dc = dc ?: return false
            return dc.state() == DataChannel.State.OPEN && dc.send(DataChannel.Buffer(ByteBuffer.wrap(text.toByteArray(Charsets.UTF_8)), false))
        }

        override fun close() {
            scope.cancel()
            messages.close()
            video?.let { v -> runCatching { v.capturerObserver.onCapturerStopped() } }
            dc?.let { d -> runCatching { d.unregisterObserver(); d.close(); d.dispose() } }
            pc?.let { p -> runCatching { p.dispose() } }
            video?.let { v -> runCatching { v.dispose() } }
            runCatching { audio.dispose() }
            pc = null; dc = null; video = null
        }

        private suspend fun sdp(call: (SdpObserver) -> Unit): SessionDescription = suspendCancellableCoroutine { c ->
            call(object : SdpObserver {
                override fun onCreateSuccess(d: SessionDescription) { c.resume(d) }
                override fun onCreateFailure(e: String?) { c.resumeWithException(IllegalStateException("createOffer: $e")) }
                override fun onSetSuccess() {}
                override fun onSetFailure(e: String?) {}
            })
        }

        private suspend fun unit(call: (SdpObserver) -> Unit): Unit = suspendCancellableCoroutine { c ->
            call(object : SdpObserver {
                override fun onCreateSuccess(d: SessionDescription) {}
                override fun onCreateFailure(e: String?) {}
                override fun onSetSuccess() { c.resume(Unit) }
                override fun onSetFailure(e: String?) { c.resumeWithException(IllegalStateException("setDescription: $e")) }
            })
        }
    }
}

/** 建连前准备底层录音状态:先静音,[recordEnabled] 为真才允许初始化 AudioRecord(无权限或任务模式为假)。 */
internal fun prepareSkydiveMicForOpen(
    recordEnabled: Boolean,
    setRecordEnabled: (Boolean) -> Unit,
    setMicrophoneMute: (Boolean) -> Unit,
) {
    setMicrophoneMute(true)
    setRecordEnabled(recordEnabled)
}

/**
 * 把麦克风开关落到 WebRTC 音频设备模块:
 * 开麦先启底层采集再解除静音(即使建连时因无权限未启 AudioRecord,授权后也能动态拉起);关麦先静音再停采集。
 */
internal fun applySkydiveMicState(
    on: Boolean,
    setRecordEnabled: (Boolean) -> Unit,
    setMicrophoneMute: (Boolean) -> Unit,
) {
    if (on) {
        setRecordEnabled(true)
        setMicrophoneMute(false)
    } else {
        setMicrophoneMute(true)
        setRecordEnabled(false)
    }
}
