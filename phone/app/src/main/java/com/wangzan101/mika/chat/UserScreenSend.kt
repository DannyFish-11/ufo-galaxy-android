package com.wangzan101.mika.chat

import com.wangzan101.mika.diag.MikaLog
import android.content.Context
import android.widget.Toast
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.core.screen.user.CapturedScreen
import com.wangzan101.mika.core.screen.user.UserScreenMessage
import com.wangzan101.mika.i18n.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 用户截下的屏幕连同附言发出,悬浮胶囊和默认数字助理共用:先看这一屏的 App 还让不让分享,存进这句话要去的那个对话
 * ([conversationId] 这时才取,新对话这时就定下编号),存完再看一次,写成带屏幕的一句话([UserScreenMessage])交给 [submit]。
 * 不让分享了就提示、调 [onExpired];存不下就不发。在主线程调,[scope] 也在主线程。
 */
object UserScreenSend {
    private const val TAG = "MikaUserScreenSend"

    fun send(
        context: Context,
        scope: CoroutineScope,
        shot: CapturedScreen,
        words: String,
        conversationId: () -> String,
        onExpired: () -> Unit,
        submit: (text: String, conversationId: String) -> Unit,
    ) {
        val app = context.applicationContext as MikaApp
        val access = app.appAccess.current()
        if (shot.sourcePackages.any { !access.canShare(it) }) {
            expired(context, onExpired)
            return
        }
        val id = conversationId()
        scope.launch {
            val saved = runCatching { app.userScreens.save(id, shot) }
                .onFailure { MikaLog.w(TAG, "could not save the screen", it) }.getOrNull() ?: return@launch
            val latest = app.appAccess.current()
            if (shot.sourcePackages.any { !latest.canShare(it) }) {
                expired(context, onExpired)
                return@launch
            }
            submit(UserScreenMessage.compose(saved.id, words), id)
        }
    }

    private fun expired(context: Context, onExpired: () -> Unit) {
        onExpired()
        Toast.makeText(context, tr(R.string.appaccess_share_expired), Toast.LENGTH_SHORT).show()
    }
}
