package com.alpha.assistant.capabilities

import android.content.Context
import androidx.annotation.StringRes
import com.alpha.assistant.R
import java.text.DateFormat
import java.util.Date

/** The catalog also goes to models. Only the user-facing titles follow the system language. */
@StringRes
internal fun actionLabel(id: String): Int = when (id) {
    "notification.post" -> R.string.res_action_notification
    "calendar.read" -> R.string.res_action_calendar_range
    "calendar.create" -> R.string.res_action_calendar
    "calendar.select" -> R.string.res_action_calendar_select
    "calendar.createOwned" -> R.string.res_action_calendar_create
    "calendar.readOwned" -> R.string.res_action_calendar_event
    "calendar.deleteOwned" -> R.string.res_action_calendar_remove
    "calendar.deleteAllOwned" -> R.string.res_action_calendar_clear
    "calendar.open" -> R.string.agent_calendar_open
    "link.open" -> R.string.res_action_link
    "app.open" -> R.string.agent_launch
    "maps.open" -> R.string.res_action_maps
    "maps.markReached" -> R.string.res_action_arrived
    "maps.route" -> R.string.res_action_route
    "vibration.play" -> R.string.res_action_vibration
    "flashlight.set" -> R.string.res_action_flashlight
    "photo.pick" -> R.string.res_action_choose_photo
    "file.pick" -> R.string.res_action_choose_file
    MiniAppAi.ID -> R.string.res_action_ask
    MiniAppImage.ID -> R.string.res_action_image
    PHOTO_CAPTURE -> R.string.res_action_photo
    "phone.dial" -> R.string.res_action_dial
    "share.text" -> R.string.res_action_share
    "medicine.recordMeal" -> R.string.res_action_meal
    "medicine.recordIntake" -> R.string.res_action_intake
    "medicine.remindMeal" -> R.string.res_action_after_meal
    "medicine.remindDaily" -> R.string.res_action_daily_med
    "medicine.cancelReminder" -> R.string.res_action_cancel_med
    "medicine.history" -> R.string.res_action_history_med
    "medicine.report" -> R.string.res_action_report_med
    DeviceReadContract.FORMAT -> R.string.res_action_time_format
    DeviceReadContract.STATUS -> R.string.res_action_device
    DeviceReadContract.LOCATION -> R.string.res_action_location
    DeviceReadContract.SENSOR -> R.string.res_action_sensor
    AudioContract.PICK -> R.string.res_action_audio_pick
    AudioContract.PLAY -> R.string.res_action_audio_play
    AudioContract.TONE -> R.string.res_action_tone
    TorchSequence.ID -> R.string.res_action_flash_sequence
    NetworkEffectContract.ID -> R.string.res_action_network
    VideoContract.PICK -> R.string.res_action_video_pick
    VideoContract.CAPTURE -> R.string.res_action_video_record
    VideoContract.PLAY -> R.string.res_action_video_play
    TiltContract.ID -> R.string.res_action_tilt
    else -> R.string.tool_device_actions
}

@StringRes
internal fun resultLabel(status: String) = when (status) {
    "succeeded" -> R.string.res_effect_succeeded
    "denied" -> R.string.res_effect_denied
    "revoked" -> R.string.res_effect_revoked
    "unavailable" -> R.string.res_effect_unavailable
    "failed" -> R.string.res_effect_failed
    "cancelled" -> R.string.res_effect_cancelled
    "awaitingUser" -> R.string.res_effect_waiting
    "launched" -> R.string.res_effect_launched
    else -> R.string.res_effect_unknown
}

internal fun eventTime(value: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(value))

internal fun Context.actionSummary(request: CapabilityRequest) =
    listOf(getString(actionLabel(request.capability)), actionDetails(request)).filter(String::isNotBlank).joinToString("\n")

internal fun Context.actionDetails(request: CapabilityRequest): String {
    val args = request.args
    fun range(from: String, to: String) = eventTime(args.getLong(from)) + " – " + eventTime(args.getLong(to))
    return when (request.capability) {
        "notification.post" -> args.getString("title") + "\n" + args.getString("text")
        "calendar.read" -> getString(R.string.res_range_calendar, args.getLong("calendarId")) + "\n" + range("from", "to")
        "calendar.create" -> (args.getString("title") + " · " + range("start", "end") + "\n" + args.optString("location")).trimEnd()
        "link.open" -> args.getString("url")
        "app.open" -> getString(when (args.getString("app")) {
            "settings" -> R.string.res_action_settings
            "browser" -> R.string.res_action_browser
            "calendar" -> R.string.res_action_calendar_app
            else -> R.string.res_action_camera
        })
        in MedicineContract.ids -> MedicineContract.details(this, request)
        in OwnedCalendarContract.ids -> OwnedCalendarContract.details(this, request)
        in NavigationContract.ids -> NavigationContract.details(this, request)
        "maps.open" -> args.getString("query")
        "vibration.play" -> getString(R.string.agent_vibration, args.getInt("milliseconds"))
        "flashlight.set" -> getString(if (args.getBoolean("enabled")) R.string.agent_enabled else R.string.agent_disabled)
        "file.pick" -> args.getString("mime")
        NetworkEffectContract.ID -> args.getString("method")
        PHOTO_CAPTURE -> getString(PhotoLens.requested(args).label)
        "phone.dial" -> args.getString("number")
        "share.text" -> args.getString("text")
        else -> ""
    }
}
