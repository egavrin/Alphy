package com.alpha.assistant.capabilities

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.CalendarContract
import android.provider.MediaStore
import android.provider.Settings
import com.alpha.assistant.R
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

/** Public Android APIs only. The sandbox has no reference to this executor. */
class AndroidCapabilities internal constructor(private val context: Context,private val medicineAccess: ()->MedicineReminderAccess={MedicineRuntime.access(context)}) {
    fun permission(id: String) = CapabilityCatalog.definition(id).permission
    fun permissionGranted(id: String) = when(id) {
        DeviceReadContract.LOCATION -> DeviceReadContract.locationPermission(context)
        in MedicineContract.reminderIds -> medicineAccess().permissionGranted
        in OwnedCalendarContract.ids -> OwnedCalendarCapabilities.hasPermissions(context)
        else -> permission(id)?.let { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED } ?: true
    }
    /** Reads only platform availability metadata. It never requests permission or launches an action. */
    fun availability(id: String): JSONObject {
        val definition = CapabilityCatalog.definition(id)
        if(id in MedicineContract.reminderIds) {
            val access=medicineAccess()
            return JSONObject().put("state",access.state).put("permissionGranted",access.permissionGranted)
                .put("prerequisites",access.json()).put("activityHandler","checkedAtExecution")
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        val lenses = if (id == PHOTO_CAPTURE) PhotoLens.present(context) else null
        val sensors = if (id == DeviceReadContract.SENSOR || id == TiltContract.ID) {
            val sensorManager = context.getSystemService(SensorManager::class.java)
            val supported = mapOf("accelerometer" to Sensor.TYPE_ACCELEROMETER,
                "gyroscope" to Sensor.TYPE_GYROSCOPE, "ambientLight" to Sensor.TYPE_LIGHT)
            supported.filterKeys { id == DeviceReadContract.SENSOR || it == "accelerometer" }
                .mapValues { (_, type) -> sensorManager?.getDefaultSensor(type) != null }
        } else emptyMap()
        val state = when {
            Build.VERSION.SDK_INT < definition.minApi -> "unsupportedApi"
            definition.feature != null && !context.packageManager.hasSystemFeature(definition.feature) -> "missingHardware"
            id == PHOTO_CAPTURE && lenses?.isEmpty() == true -> "missingHardware"
            sensors.isNotEmpty() && sensors.values.none { it } -> "missingHardware"
            definition.action == CapabilityAction.VIBRATION_PLAY && !context.getSystemService(Vibrator::class.java).hasVibrator() -> "missingHardware"
            !permissionGranted(id) -> "permissionRequired"
            definition.action == CapabilityAction.NOTIFICATION_POST && (!manager.areNotificationsEnabled() ||
                manager.getNotificationChannel("alpha-tools")?.importance == NotificationManager.IMPORTANCE_NONE) -> "disabled"
            else -> "available"
        }
        return JSONObject().put("state",state).put("permissionGranted",permissionGranted(id))
            .put("activityHandler", if (id != PHOTO_CAPTURE && (definition.selection ||
                definition.action in setOf(CapabilityAction.CALENDAR_CREATE, CapabilityAction.CALENDAR_OWNED,
                    CapabilityAction.LINK_OPEN, CapabilityAction.APP_OPEN, CapabilityAction.MAPS_OPEN,
                    CapabilityAction.MAPS_ROUTE, CapabilityAction.PHONE_DIAL, CapabilityAction.SHARE_TEXT)))
                "checkedAtExecution" else "notRequired")
            .apply {
                if (id == PHOTO_CAPTURE) put("lenses", JSONObject().apply {
                    PhotoLens.entries.forEach { lens ->
                        put(lens.wireName, if (lenses == null) JSONObject.NULL else lens in lenses)
                    }
                })
                if (sensors.isNotEmpty()) put("sensors", JSONObject(sensors))
                if (id == NetworkEffectContract.ID) put("miniAppGrantAndDestination", "checkedAtExecution")
                if (id in setOf(MiniAppAi.ID, MiniAppImage.ID)) put("providerConsent", "checkedAtExecution")
            }
    }
    internal fun discover(caller: CapabilityCaller = CapabilityCaller.MINI_APP, eligible: Set<String>? = null): JSONObject =
        CapabilityCatalog.discovery(caller, eligible).apply {
            val entries = getJSONArray("implemented")
            repeat(entries.length()) { index ->
                val entry = entries.getJSONObject(index)
                val id = entry.getString("id")
                val phone = PhoneCapabilities.definitions[id]
                val platform = if (phone != null && (caller == CapabilityCaller.PHONE || id !in CapabilityCatalog.ids)) {
                    val granted = phone.permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
                    JSONObject().put("state", if (granted) "available" else "permissionRequired")
                        .put("permissionGranted", granted)
                        .put("activityHandler", if (phone.handoff) "checkedAtExecution" else "notRequired")
                } else availability(id)
                entry.put("availability", platform)
            }
        }
    fun calendars(): List<Pair<Long,String>> {
        if(context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return emptyList()
        return context.contentResolver.query(CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID,CalendarContract.Calendars.CALENDAR_DISPLAY_NAME),null,null,null)?.use { c ->
            buildList { while(c.moveToNext() && size < 50) add(c.getLong(0) to c.getString(1).orEmpty()) }
        }.orEmpty()
    }
    // Android queues notify(). Only read back the original ID. Retrying the post can duplicate an alert.
    private suspend fun NotificationManager.confirmPosted(id: Int): Boolean {
        fun visible() = activeNotifications.any {
            it.id == id && it.tag == null && it.notification.channelId == "alpha-tools"
        }
        if (visible()) return true
        for (pause in longArrayOf(25, 50, 100, 200, 400)) {
            delay(pause)
            if (visible()) return true
        }
        return false
    }

    suspend fun execute(request: CapabilityRequest, foreground: Boolean, launch: suspend (Intent) -> Unit): CapabilityResult {
        val r = CapabilityCatalog.request(request.json())
        val definition = CapabilityCatalog.definition(r.capability)
        val available = availability(r.capability).getString("state")
        if(available in setOf("unsupportedApi","missingHardware"))
            return CapabilityResult("unavailable", if (available == "unsupportedApi") context.getString(R.string.res_action_android) else context.getString(R.string.res_action_hardware))
        if(!permissionGranted(r.capability)) return CapabilityResult("denied",context.getString(R.string.capability_permission_required))
        val args = r.args
        suspend fun open(intent: Intent, selection: Boolean = false): CapabilityResult {
            if(!foreground) return CapabilityResult("awaitingUser",context.getString(R.string.res_action_continue))
            return try {
                launch(intent)
                if(selection) CapabilityResult("awaitingUser",context.getString(R.string.res_action_picker),JSONObject().put("launched",true))
                else CapabilityResult("launched",context.getString(R.string.agent_launched))
            } catch(_: android.content.ActivityNotFoundException) { CapabilityResult("unavailable",context.getString(R.string.agent_no_handler)) }
        }
        return when(definition.action) {
            CapabilityAction.TILT_STREAM, CapabilityAction.DEVICE_READ, CapabilityAction.NETWORK_REQUEST,
            CapabilityAction.IMAGE_GENERATE, CapabilityAction.AI_ASK, CapabilityAction.AUDIO_PLAYBACK,
            CapabilityAction.VIDEO_PLAYBACK -> CapabilityResult("unavailable", context.getString(R.string.res_action_miniapp))
            CapabilityAction.NOTIFICATION_POST -> {
                val manager = context.getSystemService(NotificationManager::class.java)
                manager.createNotificationChannel(NotificationChannel("alpha-tools",context.getString(R.string.res_action_notifications),NotificationManager.IMPORTANCE_DEFAULT))
                if(!manager.areNotificationsEnabled() || manager.getNotificationChannel("alpha-tools").importance == NotificationManager.IMPORTANCE_NONE)
                    CapabilityResult("denied",context.getString(R.string.res_action_notifications_off))
                else {
                    val notificationId = java.util.UUID.randomUUID().hashCode()
                    manager.notify(notificationId,Notification.Builder(context,"alpha-tools")
                        .setSmallIcon(R.drawable.ic_alpha).setContentTitle(args.getString("title"))
                        .setContentText(args.getString("text")).setAutoCancel(true).build())
                    if (manager.confirmPosted(notificationId))
                        CapabilityResult("succeeded",context.getString(R.string.res_action_posted))
                    else CapabilityResult("unknownOutcome",context.getString(R.string.res_action_post_uncertain))
                }
            }
            CapabilityAction.MEDICINE -> CapabilityResult("denied","Medicine actions require a claimed native owner context.")
            CapabilityAction.CALENDAR_OWNED -> CapabilityResult("denied","Owned calendar actions require a claimed native owner context.")
            CapabilityAction.CALENDAR_READ -> readCalendar(args,includeIds=false)
            CapabilityAction.CALENDAR_CREATE -> open(Intent(Intent.ACTION_INSERT,CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.Events.TITLE,args.getString("title"))
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME,args.getLong("start"))
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME,args.getLong("end"))
                .putExtra(CalendarContract.Events.EVENT_LOCATION,args.optString("location")))
            CapabilityAction.PHONE_DIAL -> open(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", args.getString("number"), null)))
            CapabilityAction.SHARE_TEXT -> open(Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, args.getString("text")), null))
            CapabilityAction.LINK_OPEN -> open(Intent(Intent.ACTION_VIEW,Uri.parse(args.getString("url"))).addCategory(Intent.CATEGORY_BROWSABLE))
            CapabilityAction.MAPS_MARK_REACHED, CapabilityAction.MAPS_ROUTE -> CapabilityResult("denied","Navigation requires a claimed native owner context.")
            CapabilityAction.MAPS_OPEN -> open(Intent(Intent.ACTION_VIEW,Uri.parse("geo:0,0?q=${Uri.encode(args.getString("query"))}")))
            CapabilityAction.APP_OPEN -> open(when(args.getString("app")) {
                "settings" -> Intent(Settings.ACTION_SETTINGS)
                "camera" -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
                "browser" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN,Intent.CATEGORY_APP_BROWSER)
                else -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN,Intent.CATEGORY_APP_CALENDAR)
            })
            CapabilityAction.VIBRATION_PLAY -> {
                val vibrator = context.getSystemService(Vibrator::class.java)
                if(!vibrator.hasVibrator()) CapabilityResult("unavailable",context.getString(R.string.res_action_vibrate_unavailable))
                else { vibrator.vibrate(VibrationEffect.createOneShot(args.getLong("milliseconds"),VibrationEffect.DEFAULT_AMPLITUDE)); CapabilityResult("unknownOutcome",context.getString(R.string.res_action_vibrate_uncertain)) }
            }
            CapabilityAction.FLASHLIGHT_SET -> {
                val manager = context.getSystemService(CameraManager::class.java)
                val id = manager.cameraIdList.firstOrNull { manager.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
                if(id == null) CapabilityResult("unavailable",context.getString(R.string.res_action_flashlight_unavailable))
                else try { manager.setTorchMode(id,args.getBoolean("enabled")); CapabilityResult("unknownOutcome",context.getString(R.string.res_action_flashlight_uncertain)) }
                catch(_: android.hardware.camera2.CameraAccessException) { CapabilityResult("unavailable",context.getString(R.string.res_action_camera_busy)) }
            }
            CapabilityAction.PHOTO_PICK -> open(if(Build.VERSION.SDK_INT >= 33) Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*")
                else Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),true)
            CapabilityAction.FILE_PICK -> open(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(args.getString("mime"))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),true)
            CapabilityAction.AUDIO_PICK -> open(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),true)
            CapabilityAction.VIDEO_PICK -> open(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("video/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),true)
            CapabilityAction.VIDEO_CAPTURE -> open(Intent(MediaStore.ACTION_VIDEO_CAPTURE), true)
            CapabilityAction.CAMERA_CAPTURE -> CapabilityResult("unavailable", "Photo capture requires an active Alphy camera host.")
        }
    }
    /** Stable provider IDs are for the local automation import only. */
    internal fun readAutomationCalendar(request: CapabilityRequest): CapabilityResult {
        val valid=CapabilityCatalog.request(request.json())
        require(valid.capability=="calendar.read")
        if(permissionGranted(valid.capability)) {
            try {return readCalendar(valid.args,includeIds=true)} catch(_: SecurityException) { /* Android can revoke access during the query. */ }
        }
        return CapabilityResult("denied",context.getString(R.string.capability_permission_required))
    }

    private fun readCalendar(args: JSONObject,includeIds: Boolean): CapabilityResult {
        val events=JSONArray()
        val uri=CalendarContract.Instances.CONTENT_URI.buildUpon().appendPath(args.getLong("from").toString()).appendPath(args.getLong("to").toString()).build()
        val cursor=context.contentResolver.query(uri,arrayOf(CalendarContract.Instances.EVENT_ID,CalendarContract.Instances.TITLE,CalendarContract.Instances.BEGIN,CalendarContract.Instances.END),
            "${CalendarContract.Instances.CALENDAR_ID}=?",arrayOf(args.getLong("calendarId").toString()),"${CalendarContract.Instances.BEGIN} ASC")
            ?: return CapabilityResult("unavailable",context.getString(R.string.res_action_calendar_missing))
        cursor.use { c ->
            while(events.length()<50 && c.moveToNext()) {
                events.put(JSONObject().put("title",c.getString(1).orEmpty().take(500)).put("start",c.getLong(2)).put("end",c.getLong(3)).apply {
                    if(includeIds) put("id",c.getLong(0))
                })
            }
        }
        return CapabilityResult("succeeded",context.getString(R.string.res_action_calendar_read),JSONObject().put("events",events).put("limit",50))
    }

    companion object {
        fun selectionResult(context: Context, resultCode: Int, intent: Intent?): CapabilityResult {
            if(resultCode == Activity.RESULT_CANCELED) return CapabilityResult("cancelled",context.getString(R.string.res_action_pick_cancel))
            if(resultCode != Activity.RESULT_OK) return CapabilityResult("unknownOutcome",context.getString(R.string.res_action_pick_unknown))
            val uri = intent?.data
            return if(uri?.scheme == "content") CapabilityResult("succeeded",context.getString(R.string.res_action_pick_saved),JSONObject().put("uri",uri.toString()))
                else CapabilityResult("unknownOutcome",context.getString(R.string.res_action_pick_invalid))
        }
    }
}
