package com.wangzan101.mika.voice

import com.wangzan101.mika.core.model.Pcm16

/** 16 位单声道 PCM 和标准 WAV(44 字节头 + 小端数据)互转:上传给服务商的转文字接口,或读回自带的录音。 */
object Wav {
    const val RATE = 16_000

    fun encode(pcm16: ShortArray, rate: Int = RATE): ByteArray = Pcm16.wav(Pcm16.toBytes(pcm16), rate)

    /**
     * 取出 16 位单声道 WAV 里的 PCM 采样(小端)。按块找 `data`,前面有别的块(LIST 等)也能读;
     * 找不到 `data` 块时按标准 44 字节头之后的数据处理。不做重采样、不混音,格式要和 [encode] 一致。见 [Pcm16.rawSamples]。
     */
    fun decode(wav: ByteArray): ShortArray = Pcm16.rawSamples(wav)

    /** 一段全零的静音 WAV,用来试探某个模型能不能转文字(不需要真录音)。 */
    fun silence(ms: Int, rate: Int = RATE): ByteArray = encode(ShortArray(rate * ms / 1000), rate)
}
