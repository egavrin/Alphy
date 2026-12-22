package com.alpha.assistant.memory

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.json.JSONObject

internal data class LessonWindow(val calendar: Long, val day: LocalDate, val zone: String) {
    override fun toString() = "LessonWindow(redacted)"
}

internal data class LessonSlot(val start: Long, val end: Long, val zone: String) {
    override fun toString() = "LessonSlot(redacted)"
}

internal class TimeCalendar(val id: Long, val title: String) {
    override fun toString() = "TimeCalendar(redacted)"
}

/** Local busy-time check of one chosen calendar. Reads no event text and writes nothing. */
internal object LessonCalendar {
    private const val ACCESS = "local-calendar-time"
    private const val LENGTH = 20 * 60_000L
    private const val DAY = 86_400_000L
    private const val LIMIT = 100
    private val USABLE = "${Calendars.VISIBLE}=1 AND ${Calendars.SYNC_EVENTS}=1 AND " +
        "${Calendars.CALENDAR_ACCESS_LEVEL}>=?"

    fun allowed(app: Context): Boolean = runCatching {
        app.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun choices(app: Context): List<TimeCalendar> = runCatching {
        val found = mutableListOf<TimeCalendar>()
        if (allowed(app)) app.contentResolver.query(
            Calendars.CONTENT_URI, arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME),
            USABLE, arrayOf(Calendars.CAL_ACCESS_READ.toString()),
            "${Calendars.CALENDAR_DISPLAY_NAME} COLLATE NOCASE, ${Calendars._ID}",
        )?.use { rows ->
            while (found.size < 40 && rows.moveToNext()) {
                val title = rows.getString(1)
                if (rows.getLong(0) > 0 && !title.isNullOrBlank()) found += TimeCalendar(rows.getLong(0), title)
            }
        }
        if (allowed(app)) found else emptyList()
    }.getOrDefault(emptyList())

    fun attach(state: JSONObject, window: LessonWindow) {
        require(window.calendar > 0 && window.zone == ZoneId.systemDefault().id)
        require(window.day == LocalDate.now(ZoneId.of(window.zone)).plusDays(1))
        state.remove("slot")
        state.put("window", JSONObject().put("access", ACCESS).put("calendar", window.calendar)
            .put("day", window.day.toString()).put("zone", window.zone))
    }

    fun prepare(app: Context, state: JSONObject, now: Long) {
        state.remove("slot")
        runCatching {
            val window = window(state)
            require(window.day == today(now, window.zone).plusDays(1))
            val (slot, revision) = checkNotNull(observe(app, window))
            state.put("slot", JSONObject().put("start", slot.start).put("end", slot.end)
                .put("zone", slot.zone).put("revision", revision))
        }
    }

    fun current(app: Context, state: JSONObject, now: Long): LessonSlot? = runCatching {
        val saved = state.getJSONObject("slot")
        val window = window(state)
        val offer = LessonSlot(saved.getLong("start"), saved.getLong("end"), saved.getString("zone"))
        val date = today(now, window.zone)
        require((window.day == date || window.day == date.plusDays(1)) && now < offer.start)
        val (seen, revision) = checkNotNull(observe(app, window))
        offer.takeIf { it == seen && revision == saved.getString("revision") }
    }.getOrNull()

    fun clear(state: JSONObject) {
        state.remove("window")
        state.remove("slot")
    }

    private fun window(state: JSONObject): LessonWindow {
        val saved = state.getJSONObject("window")
        require(saved.getString("access") == ACCESS)
        return LessonWindow(
            saved.getLong("calendar"), LocalDate.parse(saved.getString("day")), saved.getString("zone"),
        )
    }

    private fun today(now: Long, zone: String): LocalDate =
        Instant.ofEpochMilli(now).atZone(ZoneId.of(zone)).toLocalDate()

    private fun live(app: Context, window: LessonWindow): Boolean =
        window.calendar > 0 && window.zone == ZoneId.systemDefault().id && allowed(app) &&
            app.contentResolver.query(
                Calendars.CONTENT_URI, arrayOf(Calendars._ID), "${Calendars._ID}=? AND $USABLE",
                arrayOf(window.calendar.toString(), Calendars.CAL_ACCESS_READ.toString()), null,
            )?.use { it.count == 1 && it.moveToFirst() && it.getLong(0) == window.calendar } == true && allowed(app)

    private fun observe(app: Context, window: LessonWindow): Pair<LessonSlot, String>? {
        if (!live(app, window)) return null
        val zone = ZoneId.of(window.zone)
        val opens = window.day.atTime(18, 0).atZone(zone).toInstant().toEpochMilli()
        val closes = window.day.atTime(21, 0).atZone(zone).toInstant().toEpochMilli()
        val date = window.day.toEpochDay() * DAY
        val busy = intervals(app, window.calendar, opens, closes, "0") ?: return null
        val allDay = intervals(app, window.calendar, date, date + DAY, "1") ?: return null
        if (allDay.isNotEmpty() || !live(app, window)) return null
        var start = opens
        for ((begin, end) in busy) {
            if (begin - start >= LENGTH) break
            start = maxOf(start, end)
        }
        if (closes - start < LENGTH) return null
        val evidence = "${window.calendar}|${window.day}|${window.zone}|" +
            busy.joinToString(";") { "${it.first},${it.second}" }
        val revision = MessageDigest.getInstance("SHA-256").digest(evidence.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return LessonSlot(start, start + LENGTH, window.zone) to revision
    }

    private fun intervals(
        app: Context, calendar: Long, opens: Long, closes: Long, allDay: String,
    ): List<Pair<Long, Long>>? {
        val uri = Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(uri, opens)
        ContentUris.appendId(uri, closes)
        return app.contentResolver.query(
            uri.build(), arrayOf(Instances.BEGIN, Instances.END, Events.ALL_DAY),
            "${Events.CALENDAR_ID}=? AND ${Events.ALL_DAY}=? AND ${Events.DELETED}=0 AND " +
                "(${Events.STATUS} IS NULL OR ${Events.STATUS}!=?)",
            arrayOf(calendar.toString(), allDay, Events.STATUS_CANCELED.toString()), null,
        )?.use { rows ->
            if (rows.count > LIMIT) return null
            val found = mutableListOf<Pair<Long, Long>>()
            while (rows.moveToNext()) {
                if (rows.isNull(0) || rows.isNull(1) || rows.getString(2) != allDay) return null
                val begin = rows.getLong(0)
                val end = rows.getLong(1)
                if (end <= begin) return null
                if (begin < closes && end > opens) found += begin to end
            }
            found.sortedWith(compareBy<Pair<Long, Long>> { it.first }.thenBy { it.second })
        }
    }
}
