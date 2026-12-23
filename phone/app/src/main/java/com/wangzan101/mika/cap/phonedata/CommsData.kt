package com.wangzan101.mika.cap.phonedata

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentProviderOperation
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds
import android.provider.Telephony
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.wangzan101.mika.core.device.shell.PermissionCommands
import com.wangzan101.mika.core.cap.phonedata.VerificationCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicInteger

/** 短信、通话记录、联系人的读写。 */
internal class CommsData(private val context: Context, private val shell: ShellBroker) {
    private val resolver = context.contentResolver

    private fun Cursor.str(col: String) = getColumnIndex(col).takeIf { it >= 0 }?.let { getString(it) }
    private fun Cursor.long(col: String) = getColumnIndex(col).takeIf { it >= 0 }?.let { getLong(it) } ?: 0L
    private fun Cursor.int(col: String) = getColumnIndex(col).takeIf { it >= 0 }?.let { getInt(it) } ?: 0

    private fun range(args: JsonObject, col: String, sel: MutableList<String>, vals: MutableList<String>) {
        parseTime(args.s("from"))?.let { sel += "$col >= ?"; vals += it.toString() }
        parseTimeEnd(args.s("to"))?.let { sel += "$col <= ?"; vals += it.toString() }
    }

    // ---- 短信 ----

    private fun smsJson(c: Cursor) = buildJsonObject {
        put("id", c.long(Telephony.Sms._ID).toString())
        put("thread_id", c.long(Telephony.Sms.THREAD_ID).toString())
        put("address", c.str(Telephony.Sms.ADDRESS))
        put("body", c.str(Telephony.Sms.BODY))
        val date = c.long(Telephony.Sms.DATE)
        put("date", iso(date)); put("date_ms", date)
        put("box", when (c.int(Telephony.Sms.TYPE)) { 1 -> "inbox"; 2 -> "sent"; 3 -> "draft"; 4 -> "outbox"; 5 -> "failed"; 6 -> "queued"; else -> "other" })
        put("read", c.int(Telephony.Sms.READ) == 1)
    }

    private val smsCols = arrayOf(Telephony.Sms._ID, Telephony.Sms.THREAD_ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.TYPE, Telephony.Sms.READ)

    fun sms(args: JsonObject): JsonObject {
        val sel = mutableListOf<String>(); val vals = mutableListOf<String>()
        args.s("query")?.let { sel += "(${Telephony.Sms.BODY} LIKE ? OR ${Telephony.Sms.ADDRESS} LIKE ?)"; vals += "%$it%"; vals += "%$it%" }
        range(args, Telephony.Sms.DATE, sel, vals)
        when (args.s("type")) {
            "inbox" -> sel += "${Telephony.Sms.TYPE} = 1"
            "sent" -> sel += "${Telephony.Sms.TYPE} = 2"
            "draft" -> sel += "${Telephony.Sms.TYPE} = 3"
        }
        val limit = args.limit()
        val items = query(Telephony.Sms.CONTENT_URI, smsCols, sel, vals, "${Telephony.Sms.DATE} DESC", limit, ::smsJson)
        return okResult { put("count", items.size); put("messages", JsonArray(items)) }
    }

    /**
     * 等验证码短信:先看最近 2 分钟(或 from 之后)收到的,没有就每秒看一次,最多等 seconds 秒(默认 60)。
     * 返回最新一条带验证码的短信里的码、发件人和原文;query 只看正文或发件人里有这几个字的。
     */
    suspend fun smsCode(args: JsonObject): JsonObject {
        val wait = (args.i("seconds") ?: 60).coerceIn(1, 600)
        val since = parseTime(args.s("from")) ?: (System.currentTimeMillis() - 120_000)
        val query = args.s("query")
        val deadline = System.currentTimeMillis() + wait * 1000L
        while (true) {
            latestCode(since, query)?.let { return it }
            if (System.currentTimeMillis() >= deadline) {
                return failResult("no_code", "No SMS with a verification code arrived within $wait seconds. Check that the app sent one (tap its send button again if it allows), then read sms_code again.")
            }
            delay(1000)
        }
    }

    private fun latestCode(since: Long, query: String?): JsonObject? {
        val sel = mutableListOf("${Telephony.Sms.TYPE} = 1", "${Telephony.Sms.DATE} >= ?")
        val vals = mutableListOf(since.toString())
        query?.let { sel += "(${Telephony.Sms.BODY} LIKE ? OR ${Telephony.Sms.ADDRESS} LIKE ?)"; vals += "%$it%"; vals += "%$it%" }
        val recent = query(Telephony.Sms.CONTENT_URI, smsCols, sel, vals, "${Telephony.Sms.DATE} DESC", 10, ::smsJson)
        for (m in recent) {
            val body = (m["body"] as? JsonPrimitive)?.contentOrNull ?: continue
            val code = VerificationCode.find(body) ?: continue
            return okResult {
                put("code", code)
                m["address"]?.let { put("from", it) }
                put("body", body)
                m["date"]?.let { put("date", it) }
                m["id"]?.let { put("id", it) }
            }
        }
        return null
    }

    fun thread(args: JsonObject): JsonObject {
        val id = args.s("id") ?: return failResult("missing_id", "Give the thread_id (or a message id) from an sms read.")
        val threadId = smsRow(id)?.get("thread_id")?.let { (it as JsonPrimitive).content } ?: id
        val items = query(Telephony.Sms.CONTENT_URI, smsCols, listOf("${Telephony.Sms.THREAD_ID} = ?"), listOf(threadId),
            "${Telephony.Sms.DATE} DESC", args.limit(), ::smsJson).reversed()
        return okResult { put("thread_id", threadId); put("count", items.size); put("messages", JsonArray(items)) }
    }

    private fun smsRow(id: String): JsonObject? =
        query(Telephony.Sms.CONTENT_URI, smsCols, listOf("${Telephony.Sms._ID} = ?"), listOf(id), null, 1, ::smsJson).firstOrNull()

    suspend fun smsInsert(args: JsonObject): JsonObject {
        val f = args.obj("fields")
        val address = f.s("address") ?: return failResult("missing_field", "fields.address is required.")
        val body = f.s("body") ?: args.s("value") ?: return failResult("missing_field", "fields.body is required.")
        val box = when (f.s("box")) { "sent" -> 2; "draft" -> 3; else -> 1 }
        val date = parseTime(f.s("date")) ?: System.currentTimeMillis()
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address); put(Telephony.Sms.BODY, body); put(Telephony.Sms.DATE, date)
            put(Telephony.Sms.TYPE, box); put(Telephony.Sms.READ, 1); put(Telephony.Sms.SEEN, 1)
        }
        val uri = runCatching { resolver.insert(Telephony.Sms.CONTENT_URI, values) }.getOrNull()
        var id = uri?.lastPathSegment?.takeIf { it.toLongOrNull()?.let { n -> n > 0 } == true && smsRow(it) != null }
        if (id == null) {
            // 不是默认短信 App 时系统可能悄悄不写:改由助手(shell 有写短信的权限)写
            val binds = listOf("address:s:$address", "body:s:$body", "date:l:$date", "type:i:$box", "read:i:1", "seen:i:1")
                .joinToString(" ") { "--bind " + PermissionCommands.quote(it) }
            shell.run("content insert --uri content://sms $binds")
            id = query(Telephony.Sms.CONTENT_URI, smsCols, listOf("${Telephony.Sms.ADDRESS} = ?", "${Telephony.Sms.DATE} = ?"), listOf(address, date.toString()),
                "${Telephony.Sms._ID} DESC", 1, ::smsJson).firstOrNull()?.let { (it["id"] as JsonPrimitive).content }
        }
        val after = id?.let(::smsRow)
        return readback(JsonNull, after ?: JsonNull) { id?.let { put("id", it) } }
    }

    suspend fun smsMarkRead(args: JsonObject): JsonObject {
        val id = args.s("id") ?: return failResult("missing_id", "Give a message id or thread_id.")
        val isMessage = smsRow(id) != null
        val where = if (isMessage) "${Telephony.Sms._ID} = ?" else "${Telephony.Sms.THREAD_ID} = ?"
        fun unread() = query(Telephony.Sms.CONTENT_URI, arrayOf(Telephony.Sms._ID), listOf(where, "${Telephony.Sms.READ} = 0"), listOf(id), null, 500) { JsonPrimitive(it.long(Telephony.Sms._ID)) }.size
        val before = unread()
        runCatching { resolver.update(Telephony.Sms.CONTENT_URI, ContentValues().apply { put(Telephony.Sms.READ, 1); put(Telephony.Sms.SEEN, 1) }, where, arrayOf(id)) }
        if (unread() > 0) shell.run("content update --uri content://sms --bind read:i:1 --bind seen:i:1 --where ${PermissionCommands.quote(where.replace("?", "'$id'"))}")
        return readback(JsonPrimitive(before), JsonPrimitive(unread()), JsonPrimitive(0)) { put("unit", "unread messages") }
    }

    suspend fun smsDelete(args: JsonObject): JsonObject {
        val id = args.s("id") ?: return failResult("missing_id", "Give a message id.")
        val before = smsRow(id) ?: return failResult("not_found", "No message with id $id.")
        runCatching { resolver.delete(Uri.parse("content://sms/$id"), null, null) }
        if (smsRow(id) != null) shell.run("content delete --uri content://sms/$id")
        return readback(before, smsRow(id) ?: JsonNull, JsonNull)
    }

    suspend fun send(to: String, text: String, sim: String?): JsonObject {
        val subId = sim?.toIntOrNull()
        // createForSubscriptionId 是安卓 12 才有的;安卓 10、11 用同样作用的 getSmsManagerForSubscriptionId。
        val manager = if (Build.VERSION.SDK_INT >= 31) {
            val base = context.getSystemService(SmsManager::class.java)
            subId?.let { base.createForSubscriptionId(it) } ?: base
        } else {
            @Suppress("DEPRECATION")
            subId?.let { SmsManager.getSmsManagerForSubscriptionId(it) } ?: SmsManager.getDefault()
        }
        val parts = manager.divideMessage(text)
        val action = "com.wangzan101.mika.SMS_SENT.${seq.incrementAndGet()}"
        val results = CompletableDeferred<List<Int>>()
        val got = mutableListOf<Int>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                synchronized(got) { got += resultCode; if (got.size == parts.size) results.complete(got.toList()) }
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            val intents = ArrayList(parts.indices.map {
                PendingIntent.getBroadcast(context, it, Intent(action).setPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
            })
            manager.sendMultipartTextMessage(to, null, parts, intents, null)
            val codes = withTimeoutOrNull(SEND_WAIT_MS) { results.await() }
            return when {
                codes == null -> okResult { put("status", "submitted"); put("parts", parts.size); put("note", "The system took the message but did not report the result in time; check the sent box before saying it was sent.") }
                codes.all { it == Activity.RESULT_OK } -> okResult { put("status", "sent"); put("parts", parts.size); put("to", to) }
                else -> failResult("sms_send_failed", "The radio reported error codes ${codes.joinToString()} (e.g. no service or SIM).")
            }
        } finally {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    // ---- 通话记录 ----

    private val callCols = arrayOf(CallLog.Calls._ID, CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION)

    private fun callJson(c: Cursor) = buildJsonObject {
        put("id", c.long(CallLog.Calls._ID).toString())
        put("number", c.str(CallLog.Calls.NUMBER)); put("name", c.str(CallLog.Calls.CACHED_NAME))
        put("type", when (c.int(CallLog.Calls.TYPE)) {
            CallLog.Calls.INCOMING_TYPE -> "incoming"; CallLog.Calls.OUTGOING_TYPE -> "outgoing"; CallLog.Calls.MISSED_TYPE -> "missed"
            CallLog.Calls.REJECTED_TYPE -> "rejected"; CallLog.Calls.BLOCKED_TYPE -> "blocked"; CallLog.Calls.VOICEMAIL_TYPE -> "voicemail"; else -> "other"
        })
        val date = c.long(CallLog.Calls.DATE)
        put("date", iso(date)); put("date_ms", date); put("duration_s", c.long(CallLog.Calls.DURATION))
    }

    fun calls(args: JsonObject): JsonObject {
        val sel = mutableListOf<String>(); val vals = mutableListOf<String>()
        args.s("query")?.let { sel += "(${CallLog.Calls.NUMBER} LIKE ? OR ${CallLog.Calls.CACHED_NAME} LIKE ?)"; vals += "%$it%"; vals += "%$it%" }
        range(args, CallLog.Calls.DATE, sel, vals)
        when (args.s("type")) {
            "missed" -> sel += "${CallLog.Calls.TYPE} = ${CallLog.Calls.MISSED_TYPE}"
            "incoming" -> sel += "${CallLog.Calls.TYPE} = ${CallLog.Calls.INCOMING_TYPE}"
            "outgoing" -> sel += "${CallLog.Calls.TYPE} = ${CallLog.Calls.OUTGOING_TYPE}"
        }
        val items = query(CallLog.Calls.CONTENT_URI, callCols, sel, vals, "${CallLog.Calls.DATE} DESC", args.limit(), ::callJson)
        return okResult { put("count", items.size); put("calls", JsonArray(items)) }
    }

    private fun callRow(id: String) = query(CallLog.Calls.CONTENT_URI, callCols, listOf("${CallLog.Calls._ID} = ?"), listOf(id), null, 1, ::callJson).firstOrNull()

    suspend fun callDelete(args: JsonObject): JsonObject {
        val id = args.s("id") ?: return failResult("missing_id", "Give a call id.")
        val before = callRow(id) ?: return failResult("not_found", "No call with id $id.")
        runCatching { resolver.delete(CallLog.Calls.CONTENT_URI, "${CallLog.Calls._ID} = ?", arrayOf(id)) }
        if (callRow(id) != null) shell.run("content delete --uri content://call_log/calls --where ${PermissionCommands.quote("_id=$id")}")
        return readback(before, callRow(id) ?: JsonNull, JsonNull)
    }

    // ---- 联系人 ----

    fun contacts(args: JsonObject): JsonObject {
        val q = args.s("query")
        val sel = mutableListOf("${ContactsContract.Data.MIMETYPE} IN (?, ?, ?)")
        val vals = mutableListOf(CommonDataKinds.Phone.CONTENT_ITEM_TYPE, CommonDataKinds.Email.CONTENT_ITEM_TYPE, CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
        if (q != null) {
            sel += "(${ContactsContract.Data.DISPLAY_NAME} LIKE ? OR ${ContactsContract.Data.DATA1} LIKE ? OR REPLACE(REPLACE(${ContactsContract.Data.DATA1}, ' ', ''), '-', '') LIKE ?)"
            vals += "%$q%"; vals += "%$q%"; vals += "%${q.filter { !it.isWhitespace() && it != '-' }}%"
        }
        val byContact = linkedMapOf<Long, Triple<String?, MutableSet<String>, MutableSet<String>>>()
        resolver.query(ContactsContract.Data.CONTENT_URI, arrayOf(ContactsContract.Data.CONTACT_ID, ContactsContract.Data.DISPLAY_NAME, ContactsContract.Data.MIMETYPE, ContactsContract.Data.DATA1),
            sel.joinToString(" AND "), vals.toTypedArray(), "${ContactsContract.Data.DISPLAY_NAME} ASC")?.use { c ->
            while (c.moveToNext() && byContact.size <= args.limit()) {
                val id = c.long(ContactsContract.Data.CONTACT_ID)
                val entry = byContact.getOrPut(id) { Triple(c.str(ContactsContract.Data.DISPLAY_NAME), mutableSetOf(), mutableSetOf()) }
                val data = c.str(ContactsContract.Data.DATA1) ?: continue
                when (c.str(ContactsContract.Data.MIMETYPE)) {
                    CommonDataKinds.Phone.CONTENT_ITEM_TYPE -> entry.second += data
                    CommonDataKinds.Email.CONTENT_ITEM_TYPE -> entry.third += data
                }
            }
        }
        val items = byContact.entries.take(args.limit()).map { (id, e) -> buildJsonObject {
            put("id", id.toString()); put("name", e.first)
            put("phones", JsonArray(e.second.map(::JsonPrimitive))); put("emails", JsonArray(e.third.map(::JsonPrimitive)))
        } }
        return okResult { put("count", items.size); put("contacts", JsonArray(items)) }
    }

    fun contact(args: JsonObject): JsonObject {
        val id = args.s("id") ?: return failResult("missing_id", "Give a contact id.")
        return contactRow(id)?.let { okResult { put("contact", it) } } ?: failResult("not_found", "No contact with id $id.")
    }

    private fun contactRow(id: String): JsonObject? {
        var name: String? = null
        val phones = mutableListOf<JsonElement>(); val emails = mutableListOf<JsonElement>(); val addresses = mutableListOf<JsonElement>()
        var org: String? = null; var title: String? = null; var note: String? = null; var birthday: String? = null
        var found = false
        resolver.query(ContactsContract.Data.CONTENT_URI, null, "${ContactsContract.Data.CONTACT_ID} = ?", arrayOf(id), null)?.use { c ->
            while (c.moveToNext()) {
                found = true
                name = name ?: c.str(ContactsContract.Data.DISPLAY_NAME)
                val d1 = c.str(ContactsContract.Data.DATA1)
                when (c.str(ContactsContract.Data.MIMETYPE)) {
                    CommonDataKinds.Phone.CONTENT_ITEM_TYPE -> phones += JsonPrimitive(d1)
                    CommonDataKinds.Email.CONTENT_ITEM_TYPE -> emails += JsonPrimitive(d1)
                    CommonDataKinds.StructuredPostal.CONTENT_ITEM_TYPE -> addresses += JsonPrimitive(d1)
                    CommonDataKinds.Organization.CONTENT_ITEM_TYPE -> { org = d1; title = c.str(CommonDataKinds.Organization.TITLE) }
                    CommonDataKinds.Note.CONTENT_ITEM_TYPE -> note = d1
                    CommonDataKinds.Event.CONTENT_ITEM_TYPE -> if (c.int(CommonDataKinds.Event.TYPE) == CommonDataKinds.Event.TYPE_BIRTHDAY) birthday = d1
                }
            }
        }
        if (!found) return null
        return buildJsonObject {
            put("id", id); put("name", name)
            put("phones", JsonArray(phones)); put("emails", JsonArray(emails)); put("addresses", JsonArray(addresses))
            org?.let { put("org", it) }; title?.let { put("title", it) }; note?.let { put("note", it) }; birthday?.let { put("birthday", it) }
        }
    }

    private fun JsonObject.list(key: String): List<String>? = when (val v = this[key]) {
        is JsonArray -> v.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        is JsonPrimitive -> v.contentOrNull?.let { listOf(it) }
        else -> null
    }

    fun contactSave(args: JsonObject): JsonObject {
        val f = args.obj("fields")
        val id = args.s("id")
        val before = id?.let(::contactRow)
        if (id != null && before == null) return failResult("not_found", "No contact with id $id.")
        val ops = ArrayList<ContentProviderOperation>()
        val rawId: Long?
        if (id == null) {
            rawId = null
            ops += ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null).withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null).build()
        } else {
            rawId = resolver.query(ContactsContract.RawContacts.CONTENT_URI, arrayOf(ContactsContract.RawContacts._ID),
                "${ContactsContract.RawContacts.CONTACT_ID} = ?", arrayOf(id), null)?.use { if (it.moveToFirst()) it.getLong(0) else null }
                ?: return failResult("not_found", "Contact $id has no editable entry.")
        }
        fun row(mime: String, values: Map<String, Any?>) {
            val b = ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
            if (rawId == null) b.withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0) else b.withValue(ContactsContract.Data.RAW_CONTACT_ID, rawId)
            b.withValue(ContactsContract.Data.MIMETYPE, mime)
            values.forEach { (k, v) -> b.withValue(k, v) }
            ops += b.build()
        }
        fun replace(mime: String) {
            if (rawId != null) ops += ContentProviderOperation.newDelete(ContactsContract.Data.CONTENT_URI)
                .withSelection("${ContactsContract.Data.RAW_CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} = ?", arrayOf(rawId.toString(), mime)).build()
        }
        f.s("name")?.let { replace(CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE); row(CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE, mapOf(CommonDataKinds.StructuredName.DISPLAY_NAME to it)) }
        f.list("phones")?.let { list -> replace(CommonDataKinds.Phone.CONTENT_ITEM_TYPE); list.forEach { row(CommonDataKinds.Phone.CONTENT_ITEM_TYPE, mapOf(CommonDataKinds.Phone.NUMBER to it, CommonDataKinds.Phone.TYPE to CommonDataKinds.Phone.TYPE_MOBILE)) } }
        f.list("emails")?.let { list -> replace(CommonDataKinds.Email.CONTENT_ITEM_TYPE); list.forEach { row(CommonDataKinds.Email.CONTENT_ITEM_TYPE, mapOf(CommonDataKinds.Email.ADDRESS to it, CommonDataKinds.Email.TYPE to CommonDataKinds.Email.TYPE_OTHER)) } }
        f.list("addresses")?.let { list -> replace(CommonDataKinds.StructuredPostal.CONTENT_ITEM_TYPE); list.forEach { row(CommonDataKinds.StructuredPostal.CONTENT_ITEM_TYPE, mapOf(CommonDataKinds.StructuredPostal.FORMATTED_ADDRESS to it)) } }
        if (f.s("org") != null || f.s("title") != null) { replace(CommonDataKinds.Organization.CONTENT_ITEM_TYPE); row(CommonDataKinds.Organization.CONTENT_ITEM_TYPE, mapOf(CommonDataKinds.Organization.COMPANY to f.s("org"), CommonDataKinds.Organization.TITLE to f.s("title"))) }
        f.s("note")?.let { replace(CommonDataKinds.Note.CONTENT_ITEM_TYPE); row(CommonDataKinds.Note.CONTENT_ITEM_TYPE, mapOf(CommonDataKinds.Note.NOTE to it)) }
        f.s("birthday")?.let { replace(CommonDataKinds.Event.CONTENT_ITEM_TYPE); row(CommonDataKinds.Event.CONTENT_ITEM_TYPE, mapOf(CommonDataKinds.Event.START_DATE to it, CommonDataKinds.Event.TYPE to CommonDataKinds.Event.TYPE_BIRTHDAY)) }
        if (ops.size <= (if (id == null) 1 else 0)) return failResult("missing_field", "fields needs at least one of name, phones, emails, addresses, org, title, note, birthday.")
        val results = resolver.applyBatch(ContactsContract.AUTHORITY, ops)
        val contactId = id ?: results.firstOrNull()?.uri?.let { raw ->
            resolver.query(raw, arrayOf(ContactsContract.RawContacts.CONTACT_ID), null, null, null)?.use { if (it.moveToFirst()) it.getLong(0).toString() else null }
        }
        val after = contactId?.let(::contactRow)
        return readback(before ?: JsonNull, after ?: JsonNull) { contactId?.let { put("id", it) } }
    }

    fun contactDelete(args: JsonObject): JsonObject {
        val id = args.s("id") ?: return failResult("missing_id", "Give a contact id.")
        val before = contactRow(id) ?: return failResult("not_found", "No contact with id $id.")
        resolver.delete(Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_URI, id), null, null)
        return readback(before, contactRow(id) ?: JsonNull, JsonNull)
    }

    private fun <T> query(uri: Uri, cols: Array<String>?, sel: List<String>, vals: List<String>, order: String?, limit: Int, map: (Cursor) -> T): List<T> {
        val out = mutableListOf<T>()
        resolver.query(uri, cols, sel.joinToString(" AND ").ifEmpty { null }, vals.toTypedArray().ifEmpty { null }, order)?.use { c ->
            while (out.size < limit && c.moveToNext()) out += map(c)
        }
        return out
    }

    private companion object {
        val seq = AtomicInteger()
        const val SEND_WAIT_MS = 30_000L
    }
}
