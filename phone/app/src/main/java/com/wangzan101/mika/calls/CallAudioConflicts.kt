package com.wangzan101.mika.calls

import android.content.Context
import androidx.annotation.StringRes
import com.wangzan101.mika.R
import com.wangzan101.mika.core.device.VendorFamily
import com.wangzan101.mika.device.DeviceProfiles

/**
 * 手机自带的通话录音、AI 通话助手这类功能会先占住通话音频(安卓同一时刻一般只让一方录通话),
 * Mika 就只通一个方向:听不到对方,或对方听不到 Mika。Mika 读不到别人占着通话音频,
 * 所以在设置页、疑似单向的通话记录和电话状态里提示用户关掉;认得出品牌时直接点名那几项设置。
 */
internal object CallAudioConflicts {
    /**
     * 这一族手机上要关掉的那几项设置(接在通用提示后面);认不出、没有专门说法的为 null,只给通用提示。
     * 续加品牌:给那一族加一行,文案加到各语言的 strings。
     */
    @StringRes
    fun vendorHint(family: VendorFamily): Int? = when (family) {
        VendorFamily.Xiaomi -> R.string.calls_audio_conflict_hint_xiaomi
        else -> null
    }

    /** 这通电话像是只通了一个方向:通话音频中途断了、Mika 说了话却一次没听到对方说话,或 Mika 的声音没被电话收下。 */
    fun oneWay(record: CallRecord): Boolean {
        if (record.audioFailed) return true
        val r = record.audioReport ?: return false
        return (r.receivedAudioBytes > 0L && r.speechStarts == 0L) || (r.pipeWrittenBytes > 0L && r.deviceAcceptedBytes == 0L)
    }

    fun hint(context: Context, family: VendorFamily = DeviceProfiles.family): String {
        val generic = context.getString(R.string.calls_audio_conflict_hint)
        return vendorHint(family)?.let { generic + "\n" + context.getString(it) } ?: generic
    }
}
