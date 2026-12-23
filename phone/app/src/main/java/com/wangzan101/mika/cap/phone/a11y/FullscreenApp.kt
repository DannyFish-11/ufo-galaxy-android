package com.wangzan101.mika.cap.phone.a11y

/** 前台 App 窗口在屏上的范围(像素)。 */
data class AppBounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** Fullscreen means a main-display app covers the screen with the status bar hidden.
 * Edge-to-edge layouts with visible bars, split screen and unknown state do not qualify. */
object FullscreenApp {
    fun matches(width: Int, height: Int, statusBarVisible: Boolean?, app: AppBounds?,
        navigationInset: Int = 0, leftInset: Int = 0, topInset: Int = 0, rightInset: Int = 0): Boolean =
        statusBarVisible == false && width > 0 && height > 0 && app != null &&
            app.left <= leftInset.coerceIn(0, width / 2) && app.top <= topInset.coerceIn(0, height / 2) &&
            app.right >= width - rightInset.coerceIn(0, width / 2) &&
            app.bottom >= height - navigationInset.coerceIn(0, height / 2)
}
