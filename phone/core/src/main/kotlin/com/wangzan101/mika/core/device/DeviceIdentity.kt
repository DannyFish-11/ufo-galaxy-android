package com.wangzan101.mika.core.device

/**
 * 这台手机是什么:厂商、型号、系统版本、支持的 ABI(按偏好排序),都来自系统公开的 Build 字段。
 * 反馈模板、诊断信息、兼容性自检都从同一份取(app 一侧见 `DeviceProfiles.identity`)。
 */
data class DeviceIdentity(
    val manufacturer: String,
    val model: String,
    val androidRelease: String,
    val sdk: Int,
    val abis: List<String>,
) {
    /** 机型,见 [modelName]。 */
    val modelName: String get() = modelName(manufacturer, model)

    companion object {
        /** 机型:型号里已带厂商名时只写型号,否则写「厂商 型号」。 */
        fun modelName(manufacturer: String, model: String): String =
            if (model.startsWith(manufacturer, ignoreCase = true)) model.trim() else "$manufacturer $model".trim()
    }
}
