package com.wangzan101.mika.cap.phone.display

/* 小窗上的触点和虚拟屏坐标之间的换算:界面量出归一化坐标,运行时按虚拟屏尺寸还原。 */

/** 将视图内像素位置归一化为 [0f, 1f]。 */
fun normalizeTouchCoord(px: Float, extent: Int): Float {
    if (extent <= 0 || !px.isFinite()) return 0f
    return (px / extent.toFloat()).coerceIn(0f, 1f)
}

/** 将 [0f, 1f] 归一化坐标换算到虚拟屏逻辑像素区间 [0, displayExtent - 1]。 */
fun scaleTouchToDisplay(norm: Float, displayExtent: Int): Float {
    if (displayExtent <= 1 || !norm.isFinite()) return 0f
    return (norm.coerceIn(0f, 1f) * (displayExtent - 1).toFloat()).coerceIn(0f, (displayExtent - 1).toFloat())
}
