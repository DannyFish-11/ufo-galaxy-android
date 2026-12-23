package com.wangzan101.mika.voicecall

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** 语音通话的出声设备。Speaker 外放;Earpiece/Wired/Bluetooth 都是「私密听音设备」(声音不外放)。 */
enum class RouteDevice { Speaker, Earpiece, Wired, Bluetooth }

/**
 * 免提路由决策,纯函数,全组合可测。
 *
 * 策略,三态 [speakerRequested]:
 * - `true`(用户要免提):扬声器在场就用,不在场退回私密最优。
 * - `false`(用户关免提):私密最优——有线 > 蓝牙 > 听筒,无私密设备才留扬声器(平板形态)。
 * - `null`(还没表态,自动):有线 > 蓝牙 > 扬声器——插着的耳机几乎总是用户刚接上的,直接接管;
 *   没人贴耳听助手说话,所以自动态跳过听筒。
 * 决策本身与 SDK 无关:[sdkInt] 只在落地层分流(API 31+ setCommunicationDevice,以下 speakerphone 开关),
 * 参数保留在签名里让调用点不必另写分流。
 */
fun chooseRoute(available: List<RouteDevice>, sdkInt: Int, speakerRequested: Boolean?): RouteDevice {
    val set = available.toSet()
    if (speakerRequested == true && RouteDevice.Speaker in set) return RouteDevice.Speaker
    when {
        RouteDevice.Wired in set -> return RouteDevice.Wired
        RouteDevice.Bluetooth in set -> return RouteDevice.Bluetooth
    }
    return when {
        speakerRequested == false && RouteDevice.Earpiece in set -> RouteDevice.Earpiece
        RouteDevice.Speaker in set -> RouteDevice.Speaker
        RouteDevice.Earpiece in set -> RouteDevice.Earpiece
        else -> RouteDevice.Speaker
    }
}

/**
 * 通话免提路由:把 [chooseRoute] 的决策落到系统音频上。
 *
 * - API 31+:只从系统通信设备([AudioManager.availableCommunicationDevices])里选目标,setCommunicationDevice 精确选中;
 *   媒体输出里的 USB 附件等不是合法通信设备,拿去选会被系统拒。挂断 clearCommunicationDevice 恢复默认。
 * - API 29–30:speakerphone 开关(私密设备的选择由系统按连接状态自动完成);挂断恢复通话前的开关状态。
 * - 选中态始终读系统实际通信设备([route] 只反映系统读数,不记账自己的意图)。
 * - AudioDeviceCallback 热插拔:设备增减时重新决策并应用;API 31+ 另有通信设备变更监听同步系统改选。
 *   监听带会话代次,重开后旧会话遗留的回调直接忽略。
 *
 * 装配顺序:先让通话音频实现进入 MODE_IN_COMMUNICATION([VoiceCallAudio.requestCallAudio]),再 [begin];
 * 挂断先 [end] 恢复路由,再 abandonCallAudio 退模式。本类不碰音频模式与焦点(那是 VoiceCallAudio 的地盘)。
 */
// isSpeakerphoneOn/isWiredHeadsetOn/isBluetoothScoOn 已弃用,但它们是 API 29–30 的唯一落地路径,31+ 不走这里
@Suppress("DEPRECATION")
class VoiceCallAudioRoute(context: Context) {
    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(AudioManager::class.java)

    private val _route = MutableStateFlow(RouteDevice.Speaker)
    /** 当前生效的出声设备,读系统实际状态,不是「我们希望的状态」。 */
    val route: StateFlow<RouteDevice> = _route

    private val lock = Any()
    private var active = false
    private var speakerRequested: Boolean? = null // 没表态:自动——插着的耳机接管,否则外放(见 chooseRoute)
    private var legacySpeakerBefore = false

    /** API 31+:本次通话是否成功设过显式通信设备覆盖;拒选失败时据此清掉旧覆盖。 */
    private var explicitOverride = false

    /** 每次 begin 激活递增;重开后旧会话遗留的回调凭旧代次被忽略。 */
    private var sessionGen = 0L

    /** 热插拔回调是否注册成功;失败时 end 不去摘一个没挂上的监听。 */
    private var hotPlugRegistered = false

    /** API 31+ 的通信设备变更监听;注册成功才记句柄。 */
    private var commListener: AudioManager.OnCommunicationDeviceChangedListener? = null

    private val hotPlug = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refresh()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = refresh()
    }

    /** 通话开始:接管路由并注册热插拔与通信设备变更监听。可重复调用(幂等);[speaker] 只由界面上的免提开关给。 */
    fun begin(speaker: Boolean? = null) {
        synchronized(lock) {
            if (!active) {
                active = true
                val gen = ++sessionGen
                explicitOverride = false
                legacySpeakerBefore = manager.isSpeakerphoneOn
                // 系统监听注册可能抛异常,别冲破主线程的状态收集器;注册失败只是少了回调,路由照常落地
                hotPlugRegistered = runCatching {
                    manager.registerAudioDeviceCallback(hotPlug, null)
                }.isSuccess
                if (Build.VERSION.SDK_INT >= 31) {
                    // 系统改选通信设备时只回读发布,不重新决策,免得和用户/系统的选择打架;旧代次的回调直接忽略
                    val listener = AudioManager.OnCommunicationDeviceChangedListener { device ->
                        synchronized(lock) {
                            if (!active || gen != sessionGen) return@synchronized
                            routeOf(device)?.let { _route.value = it }
                        }
                    }
                    commListener = runCatching {
                        manager.addOnCommunicationDeviceChangedListener(appContext.mainExecutor, listener)
                        listener
                    }.getOrNull()
                }
            }
            speakerRequested = speaker
        }
        refresh()
    }

    /** 免提开关:请求外放或回到私密设备。 */
    fun setSpeakerRequested(requested: Boolean) {
        synchronized(lock) { speakerRequested = requested }
        refresh()
    }

    /** 挂断:恢复通话前的路由并摘掉监听。可重复调用(幂等);每一步独立兜底,一步失败不跳过其余清理。 */
    fun end() {
        synchronized(lock) {
            if (!active) return
            // 先置 false:end 之后迟到的热插拔/通信设备回调会立即返回,绝不再选设备
            active = false
            sessionGen++
            explicitOverride = false
            if (hotPlugRegistered) {
                runCatching { manager.unregisterAudioDeviceCallback(hotPlug) }
                hotPlugRegistered = false
            }
            commListener?.let { listener ->
                if (Build.VERSION.SDK_INT >= 31) {
                    runCatching { manager.removeOnCommunicationDeviceChangedListener(listener) }
                }
                commListener = null
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= 31) {
                    manager.clearCommunicationDevice()
                } else {
                    manager.isSpeakerphoneOn = legacySpeakerBefore
                }
            }
        }
    }

    /** 热插拔或外部改变路由后:重新决策、应用、并把系统实际选中态刷进 [route]。 */
    private fun refresh() {
        val decision = synchronized(lock) {
            if (!active) return
            val available = availableDevices()
            available to chooseRoute(available, Build.VERSION.SDK_INT, speakerRequested)
        }
        applyLocked(desired = decision.second, available = decision.first)
    }

    private fun applyLocked(desired: RouteDevice, available: List<RouteDevice>) {
        if (Build.VERSION.SDK_INT >= 31) {
            if (routeOf(manager.communicationDevice) != desired) {
                // 只从系统通信设备里找目标:媒体输出里的 USB 附件等不是合法通信设备,交给 setCommunicationDevice 会被拒
                val target = manager.availableCommunicationDevices.firstOrNull { routeOf(it) == desired }
                // 枚举与设置之间设备可能被拔掉,或系统拒选:抛 IllegalArgumentException 也不崩
                val selected = target != null && runCatching { manager.setCommunicationDevice(target) }.getOrDefault(false)
                synchronized(lock) {
                    if (selected) {
                        explicitOverride = true
                    } else if (explicitOverride) {
                        // 之前设过显式覆盖,这次拒选:清掉旧覆盖交给系统默认,别留在错误设备上
                        if (runCatching { manager.clearCommunicationDevice() }.isSuccess) explicitOverride = false
                    }
                }
            }
        } else {
            val wantSpeaker = desired == RouteDevice.Speaker
            if (manager.isSpeakerphoneOn != wantSpeaker) {
                runCatching { manager.isSpeakerphoneOn = wantSpeaker }
            }
        }
        synchronized(lock) {
            if (active) _route.value = readSystemRoute(available)
        }
    }

    /** 系统当前实际通信设备;读不到通信设备时保留上一次的值,不拿可用集合猜听筒/扬声器。 */
    private fun readSystemRoute(available: List<RouteDevice>): RouteDevice {
        if (Build.VERSION.SDK_INT >= 31) {
            return routeOf(manager.communicationDevice) ?: _route.value
        }
        return when {
            manager.isSpeakerphoneOn -> RouteDevice.Speaker
            manager.isWiredHeadsetOn -> RouteDevice.Wired
            manager.isBluetoothScoOn -> RouteDevice.Bluetooth
            RouteDevice.Earpiece in available -> RouteDevice.Earpiece
            else -> RouteDevice.Speaker
        }
    }

    /** 可参与决策的设备:API 31+ 只认系统通信设备;API 29–30 用全部媒体输出(行为不变)。 */
    private fun availableDevices(): List<RouteDevice> =
        if (Build.VERSION.SDK_INT >= 31) {
            manager.availableCommunicationDevices.mapNotNull { routeOf(it) }.distinct()
        } else {
            manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).mapNotNull { routeOf(it) }.distinct()
        }

    private companion object {
        fun routeOf(device: AudioDeviceInfo?): RouteDevice? = when (device?.type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> RouteDevice.Speaker
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> RouteDevice.Earpiece
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            -> RouteDevice.Wired
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_HEARING_AID,
            -> RouteDevice.Bluetooth
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_ACCESSORY,
            -> RouteDevice.Wired
            else -> null
        }
    }
}
