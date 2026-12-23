package com.wangzan101.mika.settings

import com.wangzan101.mika.core.workspace.AtomicFiles
import java.io.File

/** 网页版 AI 的授权记录([com.wangzan101.mika.core.remote.RemoteOAuth] 的存档)整份加密原子保存。令牌本来就只存摘要。 */
class RelayOAuthStore(private val dir: File, private val cipher: KeyCipher) {
    private val file = File(dir, "remote-oauth.bin")

    @Synchronized fun load(): String? = if (!file.exists()) null else cipher.decrypt(file.readBytes()).let { bytes ->
        try { bytes.toString(Charsets.UTF_8) } finally { bytes.fill(0) }
    }

    @Synchronized fun save(text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        dir.mkdirs(); val tmp = File(dir, file.name + ".tmp")
        try { AtomicFiles.write(file, cipher.encrypt(bytes), durable = false, temp = tmp) } finally { bytes.fill(0); tmp.delete() }
    }
}
