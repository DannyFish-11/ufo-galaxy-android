package com.wangzan101.mika.voice.ondevice

import com.wangzan101.mika.voice.model.SttBinding
import com.wangzan101.mika.voice.model.SttProtocol
import com.wangzan101.mika.voice.model.VoiceAccount
import com.wangzan101.mika.voice.model.VoiceCapability
import com.wangzan101.mika.voice.model.VoiceModel
import com.wangzan101.mika.voice.model.VoiceModelOrigin
import com.wangzan101.mika.voice.model.VoiceModelRef
import com.wangzan101.mika.voice.model.VoiceService

/**
 * 已安装的语音包在语音目录里的样子:固定服务 [SERVICE] 下,每个包一个模型(模型 id 就是包 id)。
 * 和其他模型一样存进目录快照(不像 android-system 那样每次临时生成),备援链、整理规则都不用特殊处理;
 * 文件不在时模型和选择照留,用到时报 [com.wangzan101.mika.voice.model.VoiceModelError.PackMissing]。
 */
object OnDeviceCatalog {
    const val SERVICE_ID = "on-device"
    val SERVICE = VoiceService(SERVICE_ID, "On-device", VoiceAccount.None)

    fun model(entry: VoicePackEntry): VoiceModel = VoiceModel(
        serviceId = SERVICE_ID,
        id = entry.id,
        displayName = entry.displayName,
        stt = SttBinding(SttProtocol.OnDevice, endpoint = entry.id),
        origin = VoiceModelOrigin.Builtin,
    )

    fun ref(packId: String): VoiceModelRef = VoiceModelRef(SERVICE_ID, packId, VoiceCapability.STT)

    fun isOnDevice(ref: VoiceModelRef): Boolean = ref.serviceId == SERVICE_ID

    /**
     * AI 电话能用的模型族:一次把整句解码出来的非自回归模型(SenseVoice、CTC),电话频宽的一句话在手机上解码只要
     * 零点几秒。Whisper 这类逐字生成的太慢(5 秒语音要 4 秒左右),通话不用。
     */
    val CALL_FAMILIES = setOf("sense_voice", "dolphin")

    /** 包 id → 模型族;语音环境建好时接上随 APK 带的语音包清单([VoiceModelEnvironment])。认不出为 null。 */
    @Volatile var familyOf: (packId: String) -> String? = { null }

    /** 这个语音包能不能给 AI 电话听写(见 [CALL_FAMILIES])。 */
    fun callCapable(ref: VoiceModelRef): Boolean = isOnDevice(ref) && familyOf(ref.modelId) in CALL_FAMILIES
}
