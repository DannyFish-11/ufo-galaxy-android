package com.wangzan101.mika.cap.phonedata

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.provider.CalendarContract
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.TimeZone

/** 日历事件直接读写;原来的 phone_add_calendar_event(打开填好的新建页)照旧在。 */
internal class CalendarData(private val context: Context) {
    private val resolver = context.contentResolver

    private fun Cursor.str(col: String) = getColumnIndex(col).takeIf { it >= 0 }?.let { getString(it) }
    private fun Cursor.long(col: String) = getColumnIndex(col).takeIf { it >= 0 }?.let { getLong(it) } ?: 0L

    fun search(args: JsonObject): JsonObject {
        val from = parseTime(args.s("from")) ?: System.currentTimeMillis()
        val to = parseTimeEnd(args.s("to")) ?: (from + 30L * DAY)
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, from); ContentUris.appendId(it, to)
        }.build()
        val q = args.s("query")
        val cols = arrayOf(CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.DESCRIPTION, CalendarContract.Instances.CALENDAR_DISPLAY_NAME)
        val sel = q?.let { "(${CalendarContract.Instances.TITLE} LIKE ? OR ${CalendarContract.Instances.DESCRIPTION} LIKE ? OR ${CalendarContract.Instances.EVENT_LOCATION} LIKE ?)" }
        val vals = q?.let { arrayOf("%$it%", "%$it%", "%$it%") }
        val items = mutableListOf<JsonObject>()
        resolver.query(uri, cols, sel, vals, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
            while (items.size < args.limit() && c.moveToNext()) items += buildJsonObject {
                put("id", c.long(CalendarContract.Instances.EVENT_ID).toString())
                put("title", c.str(CalendarContract.Instances.TITLE))
                val b = c.long(CalendarContract.Instances.BEGIN); val e = c.long(CalendarContract.Instances.END)
                val allDay = c.long(CalendarContract.Instances.ALL_DAY) == 1L
                put("start", calendarTime(b, allDay)); put("end", calendarTime(e, allDay)); put("start_ms", b); put("end_ms", e)
                put("all_day", allDay)
                c.str(CalendarContract.Instances.EVENT_LOCATION)?.takeIf { it.isNotBlank() }?.let { put("location", it) }
                c.str(CalendarContract.Instances.DESCRIPTION)?.takeIf { it.isNotBlank() }?.let { put("description", it) }
                put("calendar", c.str(CalendarContract.Instances.CALENDAR_DISPLAY_NAME))
            }
        }
        return okResult { put("from", iso(from)); put("to", iso(to)); put("count", items.size); put("events", JsonArray(items)) }
    }

    private fun event(id: String): JsonObject? {
        val n = id.toLongOrNull() ?: return null
        return eventRow(id, n)
    }

    private fun eventRow(id: String, n: Long): JsonObject? = resolver.query(
        ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, n),
        arrayOf(CalendarContract.Events.TITLE, CalendarContract.Events.DTSTART, CalendarContract.Events.DTEND, CalendarContract.Events.ALL_DAY,
            CalendarContract.Events.EVENT_LOCATION, CalendarContract.Events.DESCRIPTION, CalendarContract.Events.DELETED),
        null, null, null,
    )?.use { c ->
        if (!c.moveToFirst() || c.long(CalendarContract.Events.DELETED) == 1L) null else {
            val allDay = c.long(CalendarContract.Events.ALL_DAY) == 1L
            buildJsonObject {
                put("id", id); put("title", c.str(CalendarContract.Events.TITLE))
                put("start", calendarTime(c.long(CalendarContract.Events.DTSTART), allDay))
                c.long(CalendarContract.Events.DTEND).takeIf { it > 0 }?.let { put("end", calendarTime(it, allDay)) }
                put("all_day", allDay)
                c.str(CalendarContract.Events.EVENT_LOCATION)?.takeIf { it.isNotBlank() }?.let { put("location", it) }
                c.str(CalendarContract.Events.DESCRIPTION)?.takeIf { it.isNotBlank() }?.let { put("description", it) }
            }
        }
    }

    private fun writableCalendar(): Long? = resolver.query(CalendarContract.Calendars.CONTENT_URI,
        arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.VISIBLE),
        "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ${CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR}", null,
        "${CalendarContract.Calendars.IS_PRIMARY} DESC, ${CalendarContract.Calendars._ID} ASC")?.use { c ->
        var first: Long? = null
        while (c.moveToNext()) { if (c.getInt(1) != 0) return@use c.getLong(0); if (first == null) first = c.getLong(0) }
        first
    }

    fun save(args: JsonObject): JsonObject {
        val f = args.obj("fields")
        val id = args.s("id")
        val before = id?.let(::event)
        if (id != null && before == null) return failResult("not_found", "No event with id $id.")
        val allDay = f.s("all_day")?.toBooleanStrictOrNull()
        val values = ContentValues().apply {
            f.s("title")?.let { put(CalendarContract.Events.TITLE, it) }
            f.s("location")?.let { put(CalendarContract.Events.EVENT_LOCATION, it) }
            f.s("description")?.let { put(CalendarContract.Events.DESCRIPTION, it) }
            val start = parseTime(f.s("start"))
            val end = parseTime(f.s("end")) ?: start?.let { if (allDay == true) it + DAY else it + HOUR }
            if (allDay == true) {
                // 全天事件按 UTC 零点存
                start?.let { put(CalendarContract.Events.DTSTART, utcMidnight(it)) }
                end?.let { put(CalendarContract.Events.DTEND, utcMidnight(it)) }
                put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
            } else {
                start?.let { put(CalendarContract.Events.DTSTART, it) }
                end?.let { put(CalendarContract.Events.DTEND, it) }
                if (start != null) put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            }
            allDay?.let { put(CalendarContract.Events.ALL_DAY, if (it) 1 else 0) }
        }
        val eventId: String
        if (id == null) {
            if (!values.containsKey(CalendarContract.Events.TITLE) || !values.containsKey(CalendarContract.Events.DTSTART)) {
                return failResult("missing_field", "fields.title and fields.start are required for a new event.")
            }
            val cal = writableCalendar() ?: return failResult("no_calendar", "No writable calendar on this phone.")
            values.put(CalendarContract.Events.CALENDAR_ID, cal)
            eventId = resolver.insert(CalendarContract.Events.CONTENT_URI, values)?.lastPathSegment
                ?: return failResult("calendar_write_failed", "The calendar did not accept the event.")
        } else {
            if (values.size() > 0) resolver.update(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id.toLong()), values, null, null)
            eventId = id
        }
        f.s("reminder_minutes")?.toIntOrNull()?.let { minutes ->
            resolver.insert(CalendarContract.Reminders.CONTENT_URI, ContentValues().apply {
                put(CalendarContract.Reminders.EVENT_ID, eventId.toLong()); put(CalendarContract.Reminders.MINUTES, minutes)
                put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
            })
        }
        return readback(before ?: JsonNull, event(eventId) ?: JsonNull) { put("id", eventId) }
    }

    fun delete(args: JsonObject): JsonObject {
        val id = args.s("id") ?: return failResult("missing_id", "Give an event id.")
        val before = event(id) ?: return failResult("not_found", "No event with id $id.")
        resolver.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id.toLong()), null, null)
        return readback(before, event(id) ?: JsonNull, JsonNull)
    }

    private fun utcMidnight(ms: Long): Long {
        val local = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        return local.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
    }

    private companion object {
        const val HOUR = 3_600_000L
        const val DAY = 24 * HOUR
    }
}
