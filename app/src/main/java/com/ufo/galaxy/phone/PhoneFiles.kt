package com.ufo.galaxy.phone

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import android.webkit.MimeTypeMap
import android.widget.Toast
import com.ufo.galaxy.UFOGalaxyApplication
import com.ufo.galaxy.network.GalaxyWebSocketClient
import com.ufo.galaxy.text.ProcessTextActivity
import com.ufo.galaxy.ui.MainActivity
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** 把 [FileRelay] 接到连接、「下载」目录和通知上。 */
object PhoneFiles {
    private const val TAG = "PhoneFiles"
    private const val FOLDER = "Galaxy"

    @Volatile
    private var relay: FileRelay? = null
    private lateinit var scope: CoroutineScope

    fun install(client: GalaxyWebSocketClient, context: Context, scope: CoroutineScope) {
        val app = context.applicationContext
        this.scope = scope
        relay = FileRelay(
            dir = File(app.filesDir, "files_with_pc"),
            base = { FileRelay.httpBase(client.currentServerUrl()) },
            token = { UFOGalaxyApplication.appSettings.gatewayToken },
            deviceId = client::currentDeviceId,
            publish = { file, name -> publish(app, file, name) },
            sent = { name, why -> if (why == null) say(app, "发到电脑了", name) else say(app, "没发成", "$name:$why") },
        )
        client.addListener(object : GalaxyWebSocketClient.Listener {
            override fun onConnected() = sendAll()
            override fun onDisconnected() = Unit
            override fun onMessage(message: String) = Unit
            override fun onError(error: String) = Unit
        })
    }

    /** 电脑发来一个文件:后台收,收完放进「下载/Galaxy」、弹一条通知。 */
    fun save(order: FileRelay.Order) {
        val r = relay ?: throw PhoneActionFailed("手机上的收发文件还没准备好")
        scope.launch(Dispatchers.IO) { r.save(order) }
    }

    /** 人选好 / 分享过来的文件:先留一份,连着就马上发,没连着等连上再发。 */
    fun send(context: Context, transferId: String?, uris: List<Uri>, then: (Boolean) -> Unit) {
        val r = relay ?: return then(false)
        val app = context.applicationContext
        scope.launch(Dispatchers.IO) {
            val ok = uris.all { uri ->
                runCatching {
                    val input = app.contentResolver.openInputStream(uri) ?: throw IOException("打不开")
                    r.keep(transferId, nameOf(app, uri), input)
                }.onFailure { Log.w(TAG, "这个文件读不出来: ${it.message}") }.isSuccess
            }
            launch(Dispatchers.Main) { then(ok) }
            r.sendAll()
        }
    }

    private fun sendAll() {
        val r = relay ?: return
        scope.launch(Dispatchers.IO) { r.sendAll() }
    }

    private fun nameOf(app: Context, uri: Uri): String =
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment.orEmpty()

    private fun publish(app: Context, file: File, name: String): String {
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            // 老系统往公共「下载」里写要存储权限;放应用自己的下载目录,文件管理器里看得到
            val folder = app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: throw IOException("没有可写的存储")
            val target = generateSequence(0) { it + 1 }
                .map { n -> File(folder, if (n == 0) name else "${name.substringBeforeLast('.')} ($n).${name.substringAfterLast('.', "")}".trimEnd('.')) }
                .first { !it.exists() }
            file.copyTo(target)
            say(app, "电脑发来了文件", target.name)
            return target.path
        }
        val resolver = app.contentResolver
        val row = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, row) ?: throw IOException("「下载」里放不进去")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("「下载」里放不进去")).use { out -> file.inputStream().use { it.copyTo(out) } }
        } catch (e: IOException) {
            resolver.delete(uri, null, null)
            throw e
        }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        val open = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        say(app, "电脑发来了文件", nameOf(app, uri), open)
        return "下载/$FOLDER/${nameOf(app, uri)}"
    }

    /** 弹通知;没给通知权限也不影响文件已经收好。 */
    private fun say(app: Context, title: String, text: String, open: Intent? = null) {
        runCatching { AndroidPhoneEffects(app).tellAboutFile(title, text, open) }
            .onFailure { Log.i(TAG, "通知没弹出来: ${it.message}") }
    }
}

/**
 * 选一个文件发到电脑。两种来法:
 * - 智能体要一个文件([EXTRA_TRANSFER]),人点了通知 → 打开系统的选文件界面;
 * - 在相册、文件管理器里点「分享 → Galaxy」。
 *
 * 用系统的选择和分享,只拿得到人选中的那几个,不申请存储权限。自己没有界面,完事就退。
 */
class SendFileActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return // 转屏重建:选择界面还开着
        val shared = shared(intent)
        when {
            shared.isNotEmpty() -> hand(null, shared)
            // 分享的是一段文字、一个链接,不是文件:放进对话框,和「选中文字 → 问 Galaxy」一样
            intent.action == Intent.ACTION_SEND && !intent.getStringExtra(Intent.EXTRA_TEXT).isNullOrBlank() -> {
                startActivity(
                    Intent(this, MainActivity::class.java).setAction(ProcessTextActivity.ACTION_PREFILL_CHAT)
                        .putExtra(ProcessTextActivity.EXTRA_PREFILL, intent.getStringExtra(Intent.EXTRA_TEXT))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                )
                finish()
            }
            intent.hasExtra(EXTRA_TRANSFER) -> runCatching {
                startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK
                )
            }.onFailure { finish() }
            else -> finish()
        }
    }

    @Deprecated("Activity 没有新的写法可用;这里不引 AppCompat")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode == PICK && resultCode == RESULT_OK && uri != null) hand(intent.getStringExtra(EXTRA_TRANSFER), listOf(uri))
        else finish()
    }

    private fun hand(transferId: String?, uris: List<Uri>) {
        // 读权限跟着这个界面走:留好一份才退
        PhoneFiles.send(this, transferId, uris) { ok ->
            Toast.makeText(applicationContext, if (ok) "正在发到电脑" else "这个文件读不出来", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    @Suppress("DEPRECATION") // 带类型的 getParcelableExtra 要 API 33;minSdk 26
    private fun shared(i: Intent): List<Uri> = when (i.action) {
        Intent.ACTION_SEND -> listOfNotNull(i.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri)
        Intent.ACTION_SEND_MULTIPLE -> i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        else -> emptyList()
    }.filter { it.scheme == "content" } // 别的应用给 file:// 就是想让我们读自己的私有文件

    companion object {
        const val EXTRA_TRANSFER = "com.ufo.galaxy.TRANSFER_ID"
        private const val PICK = 1
    }
}
