package com.alpha.assistant.ui

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.alpha.assistant.R
import com.alpha.assistant.memory.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.TimeZone

/** One calendar choice for a new lesson. It stays in memory and is never saved as UI state. */
internal class LessonTimeChoice {
    var permitted by mutableStateOf(false)
        private set
    var calendars by mutableStateOf<List<TimeCalendar>?>(null)
        private set
    var window by mutableStateOf<LessonWindow?>(null)
        private set
    var offered by mutableStateOf<LocalDate?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    private var zone = ""
    private var reader: Job? = null

    fun check(app: Context) {
        permitted = LessonCalendar.allowed(app)
        if (!permitted) clear()
    }

    fun open(scope: CoroutineScope, app: Context, current: () -> Boolean) {
        if (loading || !current()) return
        clear()
        check(app)
        if (!permitted) return
        // The date the owner sees stays fixed. A later date or zone change expires it.
        offered = LocalDate.now().plusDays(1)
        zone = ZoneId.systemDefault().id
        loading = true
        reader = scope.launch {
            val found = withContext(Dispatchers.IO) { LessonCalendar.choices(app) }
            loading = false
            if (!current()) return@launch clear()
            check(app)
            if (permitted) calendars = found
        }
    }

    fun choose(app: Context, calendar: TimeCalendar): Boolean {
        val day = offered ?: return false
        val next = LessonWindow(calendar.id, day, zone)
        if (!usable(app, next)) {
            clear()
            check(app)
            return false
        }
        calendars = null
        window = next
        return true
    }

    fun usable(app: Context, chosen: LessonWindow) = LessonCalendar.allowed(app) &&
        chosen.day == LocalDate.now().plusDays(1) && chosen.zone == ZoneId.systemDefault().id

    fun close() {
        reader?.cancel()
        reader = null
        loading = false
        calendars = null
    }

    fun clear() {
        close()
        window = null
        offered = null
    }
}

@Composable internal fun LessonTimeCapture(model: ShellViewModel, desk: GoalDesk, composer: ComposerState) {
    val time = desk.lessonTime
    if (!time.permitted || desk.editing != null || desk.capability != GoalCapability.LESSON) return
    val window = time.window
    val calendars = time.calendars
    val day = window?.day ?: time.offered?.takeIf { calendars != null }
    Column(Modifier.fillMaxWidth()) {
        if (day == null) {
            TextButton(onClick = { desk.suggestTime(model, composer) }, enabled = !composer.busy && !time.loading) {
                Text(stringResource(R.string.lesson_time_suggest))
            }
        } else {
            Text(stringResource(R.string.lesson_time_scope, goalDate(day)), style = AlphaStyle.small)
            if (window != null) Text(stringResource(R.string.lesson_time_selected), style = AlphaStyle.label)
            else if (calendars.isNullOrEmpty()) Text(stringResource(R.string.lesson_time_empty), style = AlphaStyle.small)
            else {
                Text(stringResource(R.string.lesson_time_choose), style = AlphaStyle.label)
                calendars.forEach { calendar ->
                    TextButton(onClick = { desk.chooseTime(model, composer, calendar) }, enabled = !composer.busy) {
                        Text(calendar.title.ifBlank { stringResource(R.string.lesson_time_untitled) })
                    }
                }
            }
            TextButton(onClick = { desk.removeCalendar(composer) }, enabled = !composer.busy) {
                Text(stringResource(if (window != null) R.string.lesson_time_remove else R.string.lesson_time_none))
            }
        }
    }
}

@Composable internal fun LessonTimeOffer(view: GoalView) {
    val slot = view.slot ?: return
    if (view.status != GoalStatus.READY) return
    val format = DateFormat.getTimeFormat(LocalContext.current).apply { timeZone = TimeZone.getTimeZone(slot.zone) }
    val day = Instant.ofEpochMilli(slot.start).atZone(ZoneId.of(slot.zone)).toLocalDate()
    Text(stringResource(R.string.lesson_time_offer, goalDate(day), format.format(Date(slot.start)), format.format(Date(slot.end))),
        style = AlphaStyle.small)
    Text(stringResource(R.string.lesson_time_selected), style = AlphaStyle.small)
}
