package com.wangzan101.mika.capsule

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.chat.ui.AttachFiles
import com.wangzan101.mika.chat.ui.rememberAttachPickers

/**
 * 发送框「＋」里的拍照、照片、文件:浮层自己开不了系统界面,由这一页透明的代开,挑完交回发送框([CapsuleController.picked])就关。
 * 它没有画面,不算进了 Mika([AppForeground]),侧键照常在。
 */
class CapsulePickActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val kind = intent.getStringExtra(KIND)?.let { runCatching { PickKind.valueOf(it) }.getOrNull() } ?: return finish()
        setContent {
            var asked by rememberSaveable { mutableStateOf(false) }
            val pickers = rememberAttachPickers(::done)
            LaunchedEffect(Unit) {
                if (asked) return@LaunchedEffect
                asked = true
                when (kind) {
                    PickKind.Camera -> pickers.camera()
                    PickKind.Album -> pickers.album()
                    PickKind.Files -> pickers.files()
                }
            }
        }
    }

    private fun done(uris: List<String>) {
        AttachFiles.hold(applicationContext, uris)
        (application as MikaApp).capsule.picked(uris)
        finish()
    }

    companion object {
        const val KIND = "kind"
    }
}
