package com.wangzan101.mika.settings

import android.content.Context
import com.wangzan101.mika.core.cap.phone.skydive.SkydiveAccount
import com.wangzan101.mika.core.cap.phone.skydive.SkydiveAuth
import com.wangzan101.mika.core.cap.phone.skydive.SkydiveTokens
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.wangzan101.mika.core.workspace.AtomicFiles
import java.io.File

/**
 * ChatGPT Skydive 的登录(聊天页右上角 ⋯ 菜单 › Skydive 实时操控):令牌整份加密存在 settings/skydive.bin。
 * 登录了任务里才有 skydive_operate;退出就删掉文件。
 */
class SkydiveAccountStore private constructor(dir: File) {
    private val file = File(dir, "skydive.bin")
    private val cipher = KeystoreKeyCipher("mika-skydive-account")
    val auth = SkydiveAuth(ProviderStore.shortHttp)
    private val _account = MutableStateFlow(read())
    /** 当前登录的账号;没登录为 null。 */
    val account: StateFlow<SkydiveAccount?> = _account.asStateFlow()
    val tokens = SkydiveTokens(auth, load = { _account.value }, save = ::save)

    @Synchronized private fun read(): SkydiveAccount? = runCatching {
        if (!file.exists()) null else SkydiveAccount.fromJson(cipher.decrypt(file.readBytes()).toString(Charsets.UTF_8))
    }.getOrNull()

    @Synchronized fun save(account: SkydiveAccount?) {
        if (account == null) file.delete() else {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            try { AtomicFiles.write(file, cipher.encrypt(account.toJson().toByteArray(Charsets.UTF_8)), durable = false, temp = tmp) } finally { tmp.delete() }
        }
        _account.value = account
    }

    companion object {
        @Volatile private var instance: SkydiveAccountStore? = null
        fun get(context: Context): SkydiveAccountStore = instance ?: synchronized(this) {
            instance ?: SkydiveAccountStore(File(context.applicationContext.filesDir, "settings")).also { instance = it }
        }
    }
}
