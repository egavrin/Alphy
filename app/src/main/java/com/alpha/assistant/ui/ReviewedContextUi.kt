package com.alpha.assistant.ui

import android.Manifest
import android.content.ContentResolver
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.capabilities.AndroidPermissionControl
import com.alpha.assistant.capabilities.ContactActions
import com.alpha.assistant.data.Attachment
import com.alpha.assistant.surfaces.AssistContext
import com.alpha.assistant.surfaces.ReviewedCalendar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStreamReader

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun ReviewedContextDialog(
    model: ShellViewModel,
    anchor: ContextMenuAnchor? = null,
    paneTop: Float = 0f,
    destination: ComposerState? = null,
    importMemory: ((Uri?) -> Unit)? = null,
    openCapture: (() -> Unit)? = null,
    dismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val origin = rememberSaveable { model.composerContextKey(destination).orEmpty() }
    var page by rememberSaveable { mutableStateOf("sources") }
    var error by rememberSaveable { mutableStateOf<Int?>(null) }
    var pasted by rememberSaveable { mutableStateOf("") }
    var pickedText by rememberSaveable { mutableStateOf("") }
    var pickerSource by rememberSaveable { mutableStateOf<String?>(null) }
    var pickedUri by rememberSaveable { mutableStateOf<String?>(null) }
    var document by rememberSaveable { mutableStateOf<String?>(null) }
    var cameraUri by rememberSaveable { mutableStateOf<String?>(null) }
    var cameraReady by rememberSaveable { mutableStateOf(false) }
    var cameraPending by rememberSaveable { mutableStateOf(false) }
    val cameraCaptureName = stringResource(R.string.context_camera_capture_name)
    val pastedTextName = stringResource(R.string.context_pasted_text_name)
    val imageName = stringResource(R.string.context_image_name)
    val textFileName = stringResource(R.string.context_text_file_name)
    fun checkOrigin(): Boolean {
        if (origin == model.composerContextKey(destination)) return true
        error = R.string.context_draft_changed
        return false
    }
    fun discardCapture() {
        cameraUri?.let { runCatching { AssistContext.cameraFile(context, Uri.parse(it)).delete() } }
        cameraUri = null
        cameraReady = false
    }
    fun close() {
        if (!cameraPending && !model.attachmentBusy) {
            discardCapture()
            destination?.contextError = null
            dismiss()
        }
    }
    fun receivePick(uri: Uri?) {
        if (pickerSource == null) return
        if (uri == null || !checkOrigin()) pickerSource = null
        else pickedUri = uri.toString()
    }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia(), ::receivePick)
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), ::receivePick)
    fun launchPicker(source: String, launch: () -> Unit) {
        if (pickerSource != null || !checkOrigin()) return
        error = null
        pickerSource = source
        model.expectAlphyScreen()
        runCatching(launch).onFailure { pickerSource = null; error = R.string.context_picker_unavailable }
    }
    LaunchedEffect(pickedUri) {
        val uri = pickedUri?.let(Uri::parse) ?: return@LaunchedEffect
        val resolver = context.contentResolver
        if (checkOrigin()) {
            val mime = withContext(Dispatchers.IO) {
                runCatching { if (uri.scheme == "content") resolver.getType(uri) else null }.getOrNull()
            }
            suspend fun displayName(fallback: String) = withContext(Dispatchers.IO) {
                runCatching {
                    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }
                }.getOrNull() ?: fallback
            }
            if (pickerSource == "three") {
                val name = displayName("3D asset")
                if (checkOrigin() && model.attachThreeSceneAsset(uri, name, mime.orEmpty(), origin)) close()
            } else when (mime) {
                "image/jpeg", "image/png", "image/gif", "image/webp" -> {
                    val name = displayName(imageName)
                    if (checkOrigin() && model.attachImage(Attachment(uri.toString(), name, mime), origin, persistReadAccess = true, destination = destination)) close()
                }
                "application/pdf", "text/markdown", "text/x-markdown" ->
                    if (pickerSource == "file" && destination == null && importMemory != null && !model.memoryPage.temporary && checkOrigin()) {
                        document = uri.toString()
                        page = "document"
                    } else error = R.string.context_file_limit
                "text/plain" -> if (pickerSource == "file") {
                    val text = withContext(Dispatchers.IO) { runCatching { readTextContext(resolver, uri) }.getOrNull() }
                    if (checkOrigin()) {
                        if (text == null) error = R.string.context_file_limit
                        else { pickedText = text; page = "file-text" }
                    }
                } else error = R.string.context_file_limit
                else -> error = R.string.context_file_limit
            }
        }
        pickedUri = null
        pickerSource = null
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        cameraPending = false
        if (!checkOrigin()) discardCapture()
        else if (!success) { discardCapture(); error = R.string.context_camera_cancelled }
    }
    LaunchedEffect(cameraUri, cameraPending) {
        val uri = cameraUri
        if (uri != null && !cameraPending) {
            val result = withContext(Dispatchers.IO) { runCatching { AssistContext.validatedCapture(context, Uri.parse(uri)) } }
            if (checkOrigin()) {
                cameraReady = result.isSuccess
                error = if (result.isSuccess) null else R.string.context_camera_invalid_capture
            } else discardCapture()
        }
    }

    fun takePicture() {
        if (!checkOrigin()) return
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) { error = R.string.context_camera_missing; return }
        if (context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) { error = R.string.context_camera_permission; return }
        if (Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).resolveActivity(context.packageManager) == null) { error = R.string.context_camera_app_missing; return }
        discardCapture()
        runCatching {
            val uri = AssistContext.cameraUri(context)
            cameraUri = uri.toString()
            cameraPending = true
            model.expectAlphyScreen()
            camera.launch(uri)
        }.onFailure { cameraPending = false; discardCapture(); error = R.string.context_camera_open_failed }
    }
    val canClose = !cameraPending && !model.attachmentBusy
    @Composable fun Sources() {
        ContextSourceMenu(
            tiles = listOf(
                ContextSourceAction(R.string.context_camera, Glyph.Camera) { if (checkOrigin()) page = "camera" },
                ContextSourceAction(R.string.context_photo, Glyph.Photo) {
                    launchPicker("photo") { photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                },
                ContextSourceAction(R.string.context_file, Glyph.File) { launchPicker("file") { files.launch(arrayOf("*/*")) } },
            ),
            rows = buildList {
                if (destination == null && openCapture != null && !model.memoryPage.temporary) {
                    add(ContextSourceAction(R.string.vault_save_local, Glyph.Lock) {
                        if (!model.memoryPage.canOpenEditor) error = R.string.res_memory_in_use
                        else { close(); openCapture() }
                    })
                }
                if (destination == null && importMemory != null && !model.memoryPage.temporary) {
                    if (model.canReviewMemory) add(ContextSourceAction(R.string.res_review_memory, Glyph.Layers) {
                        close()
                        model.reviewMemory()
                    })
                    add(ContextSourceAction(R.string.res_import_doc, Glyph.File) {
                        if (!model.memoryPage.canOpenEditor) error = R.string.res_memory_in_use
                        else { close(); importMemory(null) }
                    })
                }
                add(ContextSourceAction(R.string.context_calendar, Glyph.Calendar) { if (checkOrigin()) page = "calendar" })
                add(ContextSourceAction(R.string.context_paste, Glyph.Clipboard) { if (checkOrigin()) page = "paste" })
                if (destination == null) add(ContextSourceAction(R.string.context_three_asset, Glyph.File) {
                    launchPicker("three") { files.launch(arrayOf("*/*")) }
                })
                if (destination == null) add(ContextSourceAction(R.string.contact_title, Glyph.Profile) { page = "contact" })
            },
            enabled = pickerSource == null && !model.attachmentBusy,
            canClose = canClose,
            close = ::close,
        )
    }
    @Composable fun Feedback() {
        error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
        destination?.contextError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (model.attachmentBusy || pickedUri != null) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    val density = LocalDensity.current
    val top = maxOf(paneTop.toInt(), WindowInsets.safeDrawing.getTop(density))
    val wide = with(density) { LocalWindowInfo.current.containerSize.width.toDp() >= 600.dp }
    if (page == "sources" && wide && anchor != null && anchor.row.width > 0 &&
        with(density) { (anchor.button.top - top).toDp() >= 96.dp }
    ) {
        AnchoredContextSourceMenu(anchor, top, ::close) {
            Sources()
            Feedback()
        }
        return
    }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = ::close, sheetState = sheet,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = false)) {
        SheetBackHandler(sheet, scope, canClose = { !cameraPending && !model.attachmentBusy }, close = ::close)
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (page != "sources") {
                    Text(stringResource(if (page == "document") R.string.res_file_preview else R.string.context_title),
                        style = MaterialTheme.typography.titleLarge)
                    Text(stringResource(when (page) {
                        "contact" -> R.string.contact_privacy
                        "document" -> R.string.res_private_file
                        else -> R.string.context_privacy
                    }))
                    TextButton(onClick = { page = "sources"; error = null; document = null }, enabled = canClose) {
                        Text(stringResource(R.string.context_back_to_sources))
                    }
                }
                when (page) {
                    "sources" -> Sources()
                    "contact" -> ContactActions { model.expectAlphyScreen() }
                    "camera" -> {
                        AndroidPermissionControl(stringResource(R.string.context_camera), listOf(Manifest.permission.CAMERA), PackageManager.FEATURE_CAMERA_ANY)
                        if (cameraReady && cameraUri != null) {
                            ImagePreview(Attachment(cameraUri!!, cameraCaptureName, "image/jpeg"), Modifier.fillMaxWidth().height(260.dp))
                            Text(stringResource(R.string.context_camera_review))
                            AlphaButton(onClick = {
                                val attachment = Attachment(cameraUri!!, cameraCaptureName, "image/jpeg")
                                scope.launch {
                                    if (checkOrigin() && model.attachImage(attachment, origin, destination = destination)) {
                                        cameraUri = null
                                        cameraReady = false
                                        dismiss()
                                    }
                                }
                            }, enabled = !model.attachmentBusy) { Text(stringResource(R.string.context_camera_attach)) }
                        }
                        TextButton(onClick = ::takePicture, enabled = !cameraPending && !model.attachmentBusy) { Text(if (cameraUri == null) stringResource(R.string.context_camera_open) else stringResource(R.string.context_camera_retake)) }
                        Text(stringResource(R.string.context_camera_cancel_info), style = MaterialTheme.typography.bodySmall)
                    }
                    "document" -> document?.let { uri ->
                        AlphaButton(onClick = {
                            if (!model.memoryPage.canOpenEditor) error = R.string.res_memory_in_use
                            else if (checkOrigin() && importMemory != null) { close(); importMemory(Uri.parse(uri)) }
                        }) { Text(stringResource(R.string.res_review_file)) }
                    }
                    "calendar" -> CalendarContextReview(model, origin, destination, ::close)
                    "paste", "file-text" -> {
                        val fromFile = page == "file-text"
                        val text = if (fromFile) pickedText else pasted
                        AlphaField(text, {
                            if (it.length > TEXT_CONTEXT_LIMIT) error = R.string.context_text_paste_limit
                            else if (fromFile) pickedText = it else pasted = it
                        }, label = { Text(stringResource(R.string.context_text_label)) }, modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp))
                        Text(stringResource(R.string.context_text_count_review, text.length))
                        AlphaButton(onClick = {
                            if (checkOrigin() && model.addReviewedComposerText(text, if (fromFile) textFileName else pastedTextName, origin, destination)) close()
                        }, enabled = text.isNotBlank() && !model.loading && !model.loadFailed && !model.attachmentBusy) { Text(stringResource(R.string.context_text_attach)) }
                    }
                }
            }
            Feedback()
            if (page != "sources") TextButton(onClick = ::close, enabled = canClose) { Text(stringResource(R.string.cancel)) }
        }
    }
}

private const val TEXT_CONTEXT_LIMIT = 8000

private fun readTextContext(resolver: ContentResolver, uri: Uri): String {
    val input = checkNotNull(resolver.openInputStream(uri))
    return InputStreamReader(input, Charsets.UTF_8.newDecoder()).use { reader ->
        val chars = CharArray(TEXT_CONTEXT_LIMIT + 1)
        var length = 0
        while (length < chars.size) {
            val count = reader.read(chars, length, chars.size - length)
            if (count < 0) break
            length += count
        }
        require(length <= TEXT_CONTEXT_LIMIT)
        String(chars, 0, length).also { require(it.isNotBlank()) }
    }
}

@Composable private fun CalendarContextReview(model: ShellViewModel, origin: String, destination: ComposerState?, attached: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var calendars by remember { mutableStateOf<List<Pair<Long, String>>>(emptyList()) }
    var calendarId by rememberSaveable { mutableStateOf<Long?>(null) }
    var date by rememberSaveable { mutableStateOf(java.time.LocalDate.now().toString()) }
    var days by rememberSaveable { mutableStateOf("7") }
    var eventsJson by rememberSaveable { mutableStateOf("[]") }
    var selection by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var truncatedEvents by rememberSaveable { mutableStateOf(false) }
    var review by rememberSaveable { mutableStateOf<String?>(null) }
    var truncatedText by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<Int?>(null) }
    val calendarSelectionName = stringResource(R.string.context_calendar_selection_name)
    val events = remember(eventsJson) { ReviewedCalendar.decode(eventsJson) }
    fun permitted() = context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
    AndroidPermissionControl(stringResource(R.string.context_calendar_read_only), listOf(Manifest.permission.READ_CALENDAR))
    Text(stringResource(R.string.context_calendar_privacy))
    if (review == null) {
        TextButton(onClick = {
            if (!permitted()) { error = R.string.context_calendar_permission; return@TextButton }
            busy = true
            scope.launch {
                runCatching { withContext(Dispatchers.IO) { ReviewedCalendar.calendars(context) } }
                    .onSuccess { calendars = it; error = if (it.isEmpty()) R.string.context_calendar_missing else null }
                    .onFailure { error = R.string.context_calendar_unavailable }
                busy = false
            }
        }, enabled = !busy) { Text(stringResource(R.string.context_calendar_list)) }
        calendars.forEach { (id, name) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                RadioButton(calendarId == id, { calendarId = id; eventsJson = "[]"; selection = emptyList(); truncatedEvents = false }, enabled = !busy)
                Text(name)
            }
        }
        AlphaField(date, { if (it.length <= 10) { date = it; eventsJson = "[]"; selection = emptyList(); truncatedEvents = false } else error = R.string.context_calendar_invalid_date }, label = { Text(stringResource(R.string.context_calendar_start_label)) }, modifier = Modifier.fillMaxWidth(), enabled = !busy)
        AlphaField(days, { if (it.length <= 2) { days = it; eventsJson = "[]"; selection = emptyList(); truncatedEvents = false } else error = R.string.context_calendar_invalid_days }, label = { Text(stringResource(R.string.context_calendar_days_label)) }, modifier = Modifier.fillMaxWidth(), enabled = !busy)
        TextButton(onClick = {
            val from = runCatching { java.time.LocalDate.parse(date).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull()
            val count = days.toIntOrNull()
            if (!permitted()) { error = R.string.context_calendar_permission_lost; return@TextButton }
            if (from == null || count == null || count !in 1..31) { error = R.string.context_calendar_invalid_window; return@TextButton }
            val id = calendarId ?: return@TextButton
            busy = true; review = null; error = null
            scope.launch {
                runCatching { withContext(Dispatchers.IO) { ReviewedCalendar.instances(context, id, from, count) } }
                    .onSuccess { (found, truncated) -> eventsJson = ReviewedCalendar.encode(found); selection = emptyList(); truncatedEvents = truncated; error = if (found.isEmpty()) R.string.context_calendar_empty else null }
                    .onFailure { eventsJson = "[]"; selection = emptyList(); error = R.string.context_calendar_events_unavailable }
                busy = false
            }
        }, enabled = !busy && calendarId != null) { Text(stringResource(R.string.context_calendar_read)) }
        if (truncatedEvents) Text(stringResource(R.string.context_calendar_event_limit))
        events.forEach { event ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(event.key in selection, { checked -> selection = if (checked) selection + event.key else selection - event.key })
                Text(AssistContext.calendarText(listOf(event), truncate = true).take(600), modifier = Modifier.weight(1f))
            }
        }
        AlphaButton(onClick = {
            val chosen = events.filter { it.key in selection }
            truncatedText = runCatching { AssistContext.calendarText(chosen) }.isFailure
            review = AssistContext.calendarText(chosen, truncate = true)
        }, enabled = selection.isNotEmpty() && !busy) { Text(stringResource(R.string.context_calendar_review)) }
    } else {
        if (truncatedText) Text(stringResource(R.string.context_calendar_text_limit))
        AlphaField(review.orEmpty(), { if (it.length <= 8000) review = it else error = R.string.context_calendar_text_edit_limit }, label = { Text(stringResource(R.string.context_calendar_text_label)) }, modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp), isError = review.orEmpty().length > 8000)
        Text(stringResource(R.string.context_text_count, review.orEmpty().length))
        AlphaButton(onClick = {
            if (!permitted()) error = R.string.context_calendar_review_permission_lost
            else if (model.addReviewedComposerText(review.orEmpty(), calendarSelectionName, origin, destination)) attached()
        }, enabled = review.orEmpty().isNotBlank() && review.orEmpty().length <= 8000) { Text(stringResource(R.string.context_calendar_attach)) }
        TextButton(onClick = { review = null }) { Text(stringResource(R.string.context_calendar_change_selection)) }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
}

@Composable internal fun ShareTextToNotes(text: String, dismiss: () -> Unit) {
    val context = LocalContext.current
    val chooser = stringResource(R.string.res_share_note_chooser)
    var value by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(text.take(8000), TextRange(0, minOf(text.length, 8000)))) }
    var message by rememberSaveable { mutableStateOf<Int?>(null) }
    AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(R.string.res_share_note_title)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.res_share_note_help))
            if (text.length > 8000) Text(stringResource(R.string.res_share_note_cut))
            AlphaField(value, { if (it.text.length <= 8000) value = it else message = R.string.res_share_note_limit }, modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp), label = { Text(stringResource(R.string.res_share_note_input)) })
            Text(stringResource(R.string.res_share_note_status), style = MaterialTheme.typography.bodySmall)
            message?.let {
                Text(stringResource(it), PoliteLiveRegion,
                    color = if (it == R.string.res_share_note_opened) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
            }
        }
    }, confirmButton = { TextButton(onClick = {
        val chosen = if (value.selection.collapsed) value.text else value.text.substring(value.selection.min, value.selection.max)
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, chosen)
        if (context.packageManager.queryIntentActivities(send, PackageManager.MATCH_DEFAULT_ONLY).isEmpty()) message = R.string.res_share_note_unavailable
        else runCatching { context.startActivity(Intent.createChooser(send, chooser)) }
            .onSuccess { message = R.string.res_share_note_opened }
            .onFailure { message = R.string.res_share_note_failed }
    }, enabled = value.text.isNotBlank() && value.text.length <= 8000) { Text(stringResource(R.string.res_share_note_send)) } }, dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.tool_dialog_close)) } })
}
