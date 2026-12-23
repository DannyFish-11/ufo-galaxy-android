package com.wangzan101.mika.skydive

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import com.wangzan101.mika.cap.phone.skydive.SkydiveRecents
import com.wangzan101.mika.cap.phone.skydive.SkydiveStage
import com.wangzan101.mika.skydive.ui.HomeApp
import com.wangzan101.mika.skydive.ui.HomeSearchRequest
import com.wangzan101.mika.skydive.ui.SkydiveHome
import com.wangzan101.mika.skydive.ui.loadLaunchableApps
import com.wangzan101.mika.skydive.ui.nextHomeSearchRequest
import com.wangzan101.mika.ui.theme.MikaTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 实时操控页那块虚拟屏上的「桌面」:顶上一个搜索框、一行最近用过,下面是手机上能打开的全部 App;点哪个就在这块屏上打开哪个。
 * 只由内置助手放到 Mika 的虚拟屏上(exported 是为了让 shell 身份的 am start 能启动它),不出现在最近任务里。
 * 带 [SkydiveStage.EXTRA_SEARCH] 打开时(Skydive 按了 Cmd+空格)直接把光标放进搜索框。
 */
class SkydiveHomeActivity : ComponentActivity() {
    /** 每次要求进搜索递增序号,界面据此清空并重新聚焦搜索框。 */
    private val searchRequest = mutableStateOf(HomeSearchRequest())
    private val apps = mutableStateOf<List<HomeApp>>(emptyList())
    private val recents = mutableStateOf<List<String>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 桌面页是这块屏的底:返回键不把它关掉,不然屏上什么都没有,Skydive 还以为停在桌面
        onBackPressedDispatcher.addCallback(this) {}
        if (savedInstanceState == null) noteSearch(intent)
        setContent {
            MikaTheme(dark = false) {
                SkydiveHome(
                    apps = apps.value,
                    recents = recents.value,
                    searchRequest = searchRequest.value,
                    onSearchReady = { token -> SkydiveStage.current?.onSearchReady(token) },
                    onOpen = ::open,
                )
            }
        }
        lifecycleScope.launch {
            loadLaunchableApps(applicationContext) { loaded -> apps.value = loaded }
        }
    }

    override fun onStart() {
        super.onStart()
        lifecycleScope.launch {
            recents.value = withContext(Dispatchers.IO) { SkydiveRecents.list(applicationContext) }
        }
    }

    /** 启动 App 要等一会儿,不能占着主线程:按键注入在等这一下处理完,等久了会被当成没按成。 */
    private fun open(pkg: String) {
        lifecycleScope.launch {
            val opened = withContext(Dispatchers.IO) { SkydiveStage.current?.openAppNow(pkg) == true }
            if (!opened) packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        noteSearch(intent)
    }

    private fun noteSearch(intent: Intent?) {
        val search = intent?.getBooleanExtra(SkydiveStage.EXTRA_SEARCH, false) == true
        val token = intent?.getIntExtra(SkydiveStage.EXTRA_SEARCH_ID, 0) ?: 0
        searchRequest.value = nextHomeSearchRequest(searchRequest.value, search, token)
    }
}
