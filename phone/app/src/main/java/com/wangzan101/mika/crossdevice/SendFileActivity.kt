package com.wangzan101.mika.crossdevice

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.i18n.tr
import kotlinx.coroutines.launch
import java.io.IOException

/** 电脑要一个文件,人点了通知:打开系统的选文件界面,选中的那一个发过去。只拿得到人选中的,不用存储权限;自己没有界面。 */
class SendFileActivity : ComponentActivity() {
    private val pick = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) finish() else send(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) runCatching { pick.launch(arrayOf("*/*")) }.onFailure { finish() }
    }

    private fun send(uri: Uri) {
        // 读权限跟着这个界面走:留好一份才退
        lifecycleScope.launch {
            val said = try {
                (application as MikaApp).centerHost.sendPicked(intent.getStringExtra(TRANSFER).orEmpty(), uri)
                R.string.cross_device_file_sending
            } catch (e: IOException) {
                MikaLog.w("MikaCrossDevice", "could not read the picked file", e)
                R.string.cross_device_files_failed
            } catch (e: SecurityException) {
                MikaLog.w("MikaCrossDevice", "could not read the picked file", e)
                R.string.cross_device_files_failed
            }
            Toast.makeText(applicationContext, tr(said), Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    companion object {
        private const val TRANSFER = "transfer"

        fun open(context: Context, transfer: String): PendingIntent = PendingIntent.getActivity(
            context, transfer.hashCode(),
            Intent(context, SendFileActivity::class.java).setIdentifier(transfer).putExtra(TRANSFER, transfer).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
