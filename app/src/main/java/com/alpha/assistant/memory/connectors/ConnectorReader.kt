package com.alpha.assistant.memory.connectors

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.health.connect.AggregateRecordsRequest
import android.health.connect.AggregateRecordsResponse
import android.health.connect.HealthConnectException
import android.health.connect.HealthConnectManager
import android.health.connect.TimeInstantRangeFilter
import android.health.connect.datatypes.SleepSessionRecord
import android.health.connect.datatypes.StepsRecord
import android.net.Uri
import android.os.OutcomeReceiver
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import android.provider.ContactsContract
import android.provider.ContactsContract.Contacts
import com.alpha.assistant.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

private const val CONTACT_PREFIX = "android.contacts:"
private const val CALENDAR_PREFIX = "android.calendar:"
private const val HEALTH_PREFIX = "android.health:"
internal const val CALENDAR_DAYS = 7
internal const val CALENDAR_LIMIT = 40

internal val ConnectorKind.permission: String
    get() = when (this) {
        ConnectorKind.CONTACT -> Manifest.permission.READ_CONTACTS
        ConnectorKind.CALENDAR_EVENT -> Manifest.permission.READ_CALENDAR
        ConnectorKind.STEPS -> "android.permission.health.READ_STEPS"
        ConnectorKind.SLEEP -> "android.permission.health.READ_SLEEP"
    }

internal sealed interface ConnectorReadResult {
    data class Found(val snapshot: ConnectorSnapshot) : ConnectorReadResult
    data class CalendarChoices(val choices: List<CalendarChoice>, val limited: Boolean) : ConnectorReadResult
    data object Deleted : ConnectorReadResult
    data object Empty : ConnectorReadResult
    data object Denied : ConnectorReadResult
    data object Unavailable : ConnectorReadResult
}

internal data class CalendarChoice(val source: ConnectorSource, val label: String, val date: String)

internal class ConnectorReader(private val context: Context) {
    private val resolver get() = context.contentResolver

    fun hasAccess(kind: ConnectorKind) =
        context.checkSelfPermission(kind.permission) == PackageManager.PERMISSION_GRANTED

    fun healthAvailable() = context.getSystemService(HealthConnectManager::class.java) != null

    suspend fun readPickedContact(uri: Uri): ConnectorReadResult = read {
        val path = uri.pathSegments
        if (uri.scheme != "content" || uri.authority != ContactsContract.AUTHORITY || path.firstOrNull() != "contacts") {
            return@read ConnectorReadResult.Unavailable
        }
        val singleContact = (path.size == 2 && path[1].toLongOrNull() != null) ||
            (path.getOrNull(1) == "lookup" && path.size in 3..4)
        if (!singleContact) return@read ConnectorReadResult.Unavailable
        contact(uri, null)
    }

    suspend fun readCalendar(day: LocalDate, zone: ZoneId): ConnectorReadResult = read(ConnectorKind.CALENDAR_EVENT) {
        val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = day.plusDays(CALENDAR_DAYS.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
        // All-day dates use UTC. Include their exact calendar dates regardless of local offset.
        val utcStart = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val utcEnd = day.plusDays(CALENDAR_DAYS.toLong()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val projection = arrayOf(Instances.EVENT_ID, Instances.BEGIN, Events.TITLE, Events.ALL_DAY,
            Events.RRULE, Events.RDATE, Events.ORIGINAL_ID, Events.ORIGINAL_INSTANCE_TIME)
        val selection = "${Calendars.VISIBLE}=1 AND ${Events.DELETED}=0 AND " +
            "(${Events.STATUS} IS NULL OR ${Events.STATUS}!=?) AND " +
            "((${Events.ALL_DAY}=0 AND ${Instances.BEGIN}>=? AND ${Instances.BEGIN}<?) OR " +
            "(${Events.ALL_DAY}=1 AND ${Instances.BEGIN}>=? AND ${Instances.BEGIN}<?))"
        val arguments = arrayOf(Events.STATUS_CANCELED.toString(), start.toString(), end.toString(),
            utcStart.toString(), utcEnd.toString())
        resolver.query(instancesUri(minOf(start, utcStart), maxOf(end, utcEnd)), projection, selection,
            arguments, "${Instances.BEGIN} ASC, ${Instances.EVENT_ID} ASC")?.use { cursor ->
            val candidates = linkedMapOf<ConnectorSource, CalendarChoice>()
            while (candidates.size <= CALENDAR_LIMIT && cursor.moveToNext()) {
                val eventId = cursor.getLong(0)
                val begin = cursor.getLong(1)
                val originalBegin = when {
                    !cursor.isNull(6) && !cursor.isNull(7) -> cursor.getLong(7)
                    !cursor.getString(4).isNullOrEmpty() || !cursor.getString(5).isNullOrEmpty() -> begin
                    else -> null
                }
                val source = calendarSource(if (originalBegin != null && !cursor.isNull(6)) cursor.getLong(6) else eventId,
                    originalBegin)
                val label = eventLabel(cursor.getString(2))
                val date = eventDate(Instant.ofEpochMilli(begin), cursor.getInt(3) != 0, zone)
                candidates.putIfAbsent(source, CalendarChoice(source, label, date))
            }
            if (candidates.isEmpty()) ConnectorReadResult.Empty
            else ConnectorReadResult.CalendarChoices(candidates.values.take(CALENDAR_LIMIT), candidates.size > CALENDAR_LIMIT)
        } ?: ConnectorReadResult.Unavailable
    }

    suspend fun readHealth(kind: ConnectorKind, day: LocalDate, zone: ZoneId): ConnectorReadResult =
        refresh(ConnectorSource(kind, "${healthPrefix(kind)}$day/$zone"))

    suspend fun refresh(source: ConnectorSource): ConnectorReadResult = read(source.kind) {
        when (source.kind) {
            ConnectorKind.CONTACT -> {
                val key = source.id.removePrefix(CONTACT_PREFIX)
                if (key.isBlank() || key == source.id) return@read ConnectorReadResult.Unavailable
                contact(Contacts.CONTENT_LOOKUP_URI.buildUpon().appendPath(key).build(), source)
            }
            ConnectorKind.CALENDAR_EVENT -> calendarEvent(source)
            ConnectorKind.STEPS, ConnectorKind.SLEEP -> healthTotal(source)
        }
    }

    private fun contact(uri: Uri, source: ConnectorSource?): ConnectorReadResult {
        return resolver.query(uri, arrayOf(Contacts.LOOKUP_KEY, Contacts.DISPLAY_NAME_PRIMARY),
            null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) {
                return@use if (source == null) ConnectorReadResult.Empty else ConnectorReadResult.Deleted
            }
            val key = cursor.getString(0)?.takeIf(String::isNotBlank) ?: return@use ConnectorReadResult.Unavailable
            val name = cursor.getString(1)?.takeIf(String::isNotBlank) ?: return@use ConnectorReadResult.Empty
            if (cursor.moveToNext()) return@use ConnectorReadResult.Unavailable
            val identity = source ?: ConnectorSource(ConnectorKind.CONTACT, CONTACT_PREFIX + key)
            ConnectorReadResult.Found(ConnectorSnapshot(identity, name, name, Instant.now()))
        } ?: ConnectorReadResult.Unavailable
    }

    private fun calendarEvent(source: ConnectorSource): ConnectorReadResult {
        if (!source.id.startsWith(CALENDAR_PREFIX)) return ConnectorReadResult.Unavailable
        val parts = source.id.removePrefix(CALENDAR_PREFIX).split(':', limit = 2)
        val id = parts[0].toLongOrNull()?.takeIf { it > 0 } ?: return ConnectorReadResult.Unavailable
        val eventUri = ContentUris.withAppendedId(Events.CONTENT_URI, id)
        val projection = arrayOf(Events.TITLE, Events.DTSTART, Events.ALL_DAY, Events.DELETED, Events.STATUS)
        val master = resolver.query(eventUri, projection, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) eventResult(source, cursor) else ConnectorReadResult.Deleted
        } ?: ConnectorReadResult.Unavailable
        if (parts.size == 1 || master !is ConnectorReadResult.Found) return master

        val original = parts[1].toLongOrNull()?.takeIf { it < Long.MAX_VALUE } ?: return ConnectorReadResult.Unavailable
        val exception = resolver.query(Events.CONTENT_URI, projection,
            "${Events.ORIGINAL_ID}=? AND ${Events.ORIGINAL_INSTANCE_TIME}=?",
            arrayOf(id.toString(), original.toString()), null)?.use { cursor ->
            if (cursor.moveToFirst()) eventResult(source, cursor) else ConnectorReadResult.Empty
        } ?: ConnectorReadResult.Unavailable
        if (exception != ConnectorReadResult.Empty) return exception

        val fields = arrayOf(Events.TITLE, Instances.BEGIN, Events.ALL_DAY, Events.DELETED, Events.STATUS)
        return resolver.query(instancesUri(original, original + 1), fields,
            "${Instances.EVENT_ID}=? AND ${Instances.BEGIN}=?", arrayOf(id.toString(), original.toString()), null)
            ?.use { cursor ->
                // A missing instance alone cannot distinguish a hidden calendar from a changed rule.
                if (cursor.moveToFirst()) eventResult(source, cursor) else ConnectorReadResult.Unavailable
            } ?: ConnectorReadResult.Unavailable
    }

    private fun eventResult(source: ConnectorSource, cursor: Cursor): ConnectorReadResult {
        if (cursor.getInt(3) != 0 || cursor.getInt(4) == Events.STATUS_CANCELED) return ConnectorReadResult.Deleted
        if (cursor.isNull(1)) return ConnectorReadResult.Unavailable
        val label = eventLabel(cursor.getString(0))
        val time = Instant.ofEpochMilli(cursor.getLong(1))
        val date = eventDate(time, cursor.getInt(2) != 0, ZoneId.systemDefault())
        val text = context.getString(R.string.memory_connector_event_text, label, date)
        return ConnectorReadResult.Found(ConnectorSnapshot(source, label, text, Instant.now(), timestamp = time))
    }

    private fun eventLabel(title: String?) =
        title?.takeIf(String::isNotBlank) ?: context.getString(R.string.memory_connector_untitled)

    private fun eventDate(time: Instant, allDay: Boolean, zone: ZoneId): String {
        val locale = context.resources.configuration.locales[0]
        if (allDay) {
            return DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
                .format(time.atZone(ZoneOffset.UTC).toLocalDate())
        }
        return DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
            .withLocale(locale).format(time.atZone(zone))
    }

    private suspend fun healthTotal(source: ConnectorSource): ConnectorReadResult {
        val prefix = healthPrefix(source.kind)
        if (!source.id.startsWith(prefix)) return ConnectorReadResult.Unavailable
        val parts = source.id.removePrefix(prefix).split('/', limit = 2)
        if (parts.size != 2) return ConnectorReadResult.Unavailable
        val day = LocalDate.parse(parts[0])
        val zone = ZoneId.of(parts[1])
        val start = day.atStartOfDay(zone).toInstant()
        val end = day.plusDays(1).atStartOfDay(zone).toInstant()
        val service = context.getSystemService(HealthConnectManager::class.java) ?: return ConnectorReadResult.Unavailable
        val steps = source.kind == ConnectorKind.STEPS
        val metric = if (steps) StepsRecord.STEPS_COUNT_TOTAL else SleepSessionRecord.SLEEP_DURATION_TOTAL
        val range = TimeInstantRangeFilter.Builder().setStartTime(start).setEndTime(end).build()
        val request = AggregateRecordsRequest.Builder<Long>(range).addAggregationType(metric).build()
        val response = suspendCancellableCoroutine<AggregateRecordsResponse<Long>> { continuation ->
            service.aggregate(request, context.mainExecutor,
                object : OutcomeReceiver<AggregateRecordsResponse<Long>, HealthConnectException> {
                    override fun onResult(result: AggregateRecordsResponse<Long>) =
                        continuation.resume(result)

                    override fun onError(error: HealthConnectException) = continuation.resumeWithException(error)
                })
        }
        val total = response.get(metric) ?: return ConnectorReadResult.Empty
        val label = context.getString(if (steps) R.string.health_steps else R.string.health_sleep)
        val unit = if (steps) ConnectorUnit.STEPS else ConnectorUnit.MILLISECONDS
        val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
            .withLocale(context.resources.configuration.locales[0]).format(day)
        val text = if (steps) context.getString(R.string.memory_connector_steps_total, date, total)
            else context.getString(R.string.memory_connector_sleep_total, date, total / 60_000)
        return ConnectorReadResult.Found(ConnectorSnapshot(source, label, text, Instant.now(), total, unit, start))
    }

    private suspend fun read(
        kind: ConnectorKind? = null,
        operation: suspend () -> ConnectorReadResult,
    ): ConnectorReadResult = withContext(Dispatchers.IO) {
        if (kind != null && !hasAccess(kind)) return@withContext ConnectorReadResult.Denied
        try {
            val result = operation()
            if (kind != null && !hasAccess(kind)) ConnectorReadResult.Denied else result
        } catch (error: CancellationException) {
            throw error
        } catch (_: SecurityException) {
            ConnectorReadResult.Denied
        } catch (_: Exception) {
            if (kind != null && !hasAccess(kind)) ConnectorReadResult.Denied else ConnectorReadResult.Unavailable
        }
    }
}

private fun calendarSource(id: Long, originalBegin: Long?): ConnectorSource =
    ConnectorSource(ConnectorKind.CALENDAR_EVENT, "$CALENDAR_PREFIX$id" + (originalBegin?.let { ":$it" } ?: ""))

private fun instancesUri(start: Long, end: Long) =
    Instances.CONTENT_URI.buildUpon().appendPath(start.toString()).appendPath(end.toString()).build()

private fun healthPrefix(kind: ConnectorKind) =
    HEALTH_PREFIX + when (kind) {
        ConnectorKind.STEPS -> "steps:"
        ConnectorKind.SLEEP -> "sleep:"
        else -> error("Expected a health metric")
    }
