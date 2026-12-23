package com.alpha.assistant.automations

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.capabilities.AndroidCapabilities
import com.alpha.assistant.capabilities.CapabilityRequest
import com.alpha.assistant.tools.ToolController
import com.alpha.assistant.tools.ToolRecord
import com.alpha.assistant.tools.ToolSpec
import com.alpha.assistant.ui.AlphaCard
import com.alpha.assistant.ui.AlphaIcon
import com.alpha.assistant.ui.Glyph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

internal data class AutomationActionDraft(val request: CapabilityRequest, val stateValue: String? = null, val targetChanged: Boolean = false) {
    val id get() = request.id
    val capability get() = request.capability
    val args get() = request.args
    fun edit(block: JSONObject.()->Unit) = copy(request=request.copy(args=JSONObject(args.toString()).apply(block)))

    fun output(tools: List<ToolRecord>, staleTargetMessage: String): JSONObject {
        val next=JSONObject(args.toString())
        when(capability) {
            "calendar.read.rolling" -> (next.opt("days") as? String)?.let { next.put("days",it.toInt()) }
            "tool.state.set" -> if(targetChanged || stateValue!=null) {
                val target=tools.find { it.id==next.optString("toolId") && it.revision==next.optInt("revision") && !it.archived }
                requireNotNull(target) { staleTargetMessage }
                val spec=ToolSpec.parsePersisted(target.spec)
                val field=next.getString("field")
                val input=checkNotNull(stateValue)
                val value=when(spec.schema.get(field)) {
                    "boolean" -> input.toBooleanStrict()
                    "number" -> input.toDouble()
                    "string" -> input
                    else -> error(staleTargetMessage)
                }
                spec.validateState(JSONObject(target.state).put(field,value).toString())
                next.put("value",value)
            }
        }
        return request.copy(args=next).json()
    }
}

// Draft fields can be incomplete until Save validates the final definition.
internal val automationActionDraftsSaver = listSaver<List<AutomationActionDraft>, String>(
    save = { actions ->
        actions.map { action ->
            action.request.json().put("stateValue", action.stateValue).put("targetChanged", action.targetChanged).toString()
        }
    },
    restore = { values ->
        values.map { value ->
            val action = JSONObject(value)
            AutomationActionDraft(
                CapabilityRequest(action.getString("id"), action.getString("capability"), action.getJSONObject("args")),
                action.optString("stateValue").takeIf { action.has("stateValue") },
                action.getBoolean("targetChanged"),
            )
        }
    },
)

internal fun newAutomationAction(capability: String, notice: String,
    id: String = "a" + UUID.randomUUID().toString().replace("-","")): AutomationActionDraft {
    val now=System.currentTimeMillis()
    val args=when(capability) {
        "notification.post" -> JSONObject().put("title",notice).put("text",notice)
        "calendar.read" -> JSONObject().put("from",now).put("to",now+86_400_000L)
        "calendar.read.rolling" -> JSONObject().put("days",1).put("zone","device")
        "calendar.create" -> JSONObject().put("start",now).put("end",now+3_600_000L)
        "app.open" -> JSONObject().put("app","settings")
        else -> JSONObject()
    }
    return AutomationActionDraft(CapabilityRequest(id,capability,args))
}

internal val automationActionLabels=linkedMapOf(
    AGENT_ACTION to R.string.automation_agent_action,
    "notification.post" to R.string.automation_editor_action_notice,
    "calendar.read" to R.string.automation_editor_action_read,
    "calendar.read.rolling" to R.string.automation_editor_action_rolling,
    "tool.state.set" to R.string.automation_editor_action_state,
    "app.open" to R.string.automation_editor_action_app,
    "link.open" to R.string.automation_editor_action_link,
    "maps.open" to R.string.automation_editor_action_maps,
    "calendar.create" to R.string.automation_editor_action_calendar_form,
)

@Composable internal fun AutomationActions(
    actions: List<AutomationActionDraft>, tools: ToolController, notice: String,
    changed: (List<AutomationActionDraft>)->Unit
) {
    actions.singleOrNull()?.takeIf { it.capability == AGENT_ACTION }?.let { task ->
        AutomationActionFields(task, tools) { changed(listOf(it)) }
        return
    }
    val labels=automationActionLabels.mapValues { stringResource(it.value) }
    var selectedId by rememberSaveable { mutableStateOf(actions.singleOrNull()?.id) }
    fun move(index: Int,direction: Int) {
        changed(actions.toMutableList().apply { add(index+direction,removeAt(index)) })
    }
    actions.forEachIndexed { index, action ->
        key(action.id) {
            AlphaCard(Modifier.fillMaxWidth()) {
                val expanded = selectedId == action.id
                val title = labels.getValue(action.capability)
                val number = stringResource(R.string.automation_editor_action_number, index + 1)
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(role = Role.Button) { selectedId = if (expanded) null else action.id }
                        .semantics { contentDescription = number }
                        .heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AutomationNumber(index + 1)
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    AlphaIcon(Glyph.Down, Modifier.size(18.dp).rotate(if (expanded) 180f else 0f))
                }
                if (expanded) {
                    Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val update: (AutomationActionDraft) -> Unit = { next ->
                            changed(actions.map { if (it.id == next.id) next else it })
                        }
                        AutomationChoice(action.capability, labels - AGENT_ACTION) { capability ->
                            if (capability != action.capability) update(newAutomationAction(capability, notice, action.id))
                        }
                        AutomationActionFields(action, tools, update)
                    }
                }
                if (actions.size > 1) {
                    FlowRow(Modifier.padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (index > 0) TextButton(onClick = { move(index, -1) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.automation_editor_move_up, index + 1))
                        }
                        if (index < actions.lastIndex) TextButton(onClick = { move(index, 1) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.automation_editor_move_down, index + 1))
                        }
                        TextButton(onClick = { changed(actions.filter { it.id != action.id }) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.automation_editor_remove_action, index + 1))
                        }
                    }
                }
            }
        }
    }
    FilledTonalButton(
        enabled = actions.size < 3,
        onClick = {
            val next = newAutomationAction("notification.post", notice)
            selectedId = next.id
            changed(actions + next)
        },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = MaterialTheme.shapes.small,
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    ) {
        AlphaIcon(Glyph.Plus, Modifier.size(18.dp), color = LocalContentColor.current)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.automation_editor_add_action))
    }

}

@Composable private fun AutomationActionFields(
    draft: AutomationActionDraft, tools: ToolController,
    changed: (AutomationActionDraft)->Unit
) {
    val context=LocalContext.current
    val args=draft.args
    fun set(key: String,value: Any) { changed(draft.edit { put(key,value) }) }
    when(draft.capability) {
        AGENT_ACTION -> AutomationField(stringResource(R.string.automation_agent_action), args.getString("instruction"), long = true) { set("instruction", it) }
        "notification.post" -> {
            AutomationField(stringResource(R.string.automation_editor_notice_title),args.optString("title")) {set("title",it)}
            AutomationField(stringResource(R.string.automation_editor_notice_text),args.optString("text"),long=true) {set("text",it)}
        }
        "calendar.read","calendar.read.rolling" -> {
            val calendars by produceState<Map<String,String>?>(null,context) {
                value=withContext(Dispatchers.IO) {
                    try { AndroidCapabilities(context).calendars().associate {it.first.toString() to it.second} }
                    catch(_: SecurityException) {emptyMap()}
                }
            }
            Text(stringResource(R.string.automation_editor_calendar))
            AutomationChoice(args.optString("calendarId"),calendars.orEmpty()) {set("calendarId",it.toLong())}
            if(calendars?.isEmpty()==true) Text(stringResource(R.string.automation_editor_calendar_permission))
            if(draft.capability=="calendar.read") {
                AutomationInstant(stringResource(R.string.automation_editor_calendar_from),args.getLong("from")) {set("from",it)}
                AutomationInstant(stringResource(R.string.automation_editor_calendar_to),args.getLong("to")) {set("to",it)}
            } else {
                AutomationField(stringResource(R.string.automation_editor_rolling_days),args.optString("days")) {set("days",it)}
                AutomationZone(args.getString("zone")) {set("zone",it)}
            }
        }
        "tool.state.set" -> AutomationTargetFields(draft,tools,changed)
        "app.open" -> AutomationChoice(args.getString("app"),mapOf(
            "settings" to stringResource(R.string.automation_editor_app_settings),
            "browser" to stringResource(R.string.automation_editor_app_browser),
            "calendar" to stringResource(R.string.automation_editor_app_calendar),
            "camera" to stringResource(R.string.automation_editor_app_camera),
        )) {set("app",it)}
        "link.open" -> AutomationField(stringResource(R.string.automation_editor_url),args.optString("url")) {set("url",it)}
        "maps.open" -> AutomationField(stringResource(R.string.automation_editor_map_query),args.optString("query")) {set("query",it)}
        "calendar.create" -> {
            AutomationField(stringResource(R.string.automation_editor_event_title),args.optString("title")) {set("title",it)}
            AutomationInstant(stringResource(R.string.automation_editor_event_start),args.getLong("start")) {set("start",it)}
            AutomationInstant(stringResource(R.string.automation_editor_event_end),args.getLong("end")) {set("end",it)}
            AutomationField(stringResource(R.string.automation_editor_event_location),args.optString("location")) {
                changed(draft.edit { if(it.isBlank()) remove("location") else put("location",it) })
            }
            Text(stringResource(R.string.automation_editor_calendar_form_help),style=MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable private fun AutomationInstant(label: String,millis: Long,changed: (Long)->Unit) {
    val dateTime=Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
    Text(label,style=MaterialTheme.typography.labelLarge)
    AutomationDate(stringResource(R.string.automation_editor_date),dateTime.toLocalDate()) { date ->
        changed(date.atTime(dateTime.toLocalTime()).atZone(dateTime.zone).toInstant().toEpochMilli())
    }
    AutomationTime(stringResource(R.string.automation_editor_time),dateTime.toLocalTime()) { time ->
        changed(dateTime.toLocalDate().atTime(time).atZone(dateTime.zone).toInstant().toEpochMilli())
    }
}

@Composable private fun AutomationTargetFields(
    draft: AutomationActionDraft,tools: ToolController,
    changed: (AutomationActionDraft)->Unit
) {
    val args=draft.args
    val targets=tools.tools.filter { !it.archived && ToolSpec.availablePersisted(it.spec)!=null }
    val current=targets.find { it.id==args.optString("toolId") && it.revision==args.optInt("revision") }
    val spec=current?.let {ToolSpec.availablePersisted(it.spec)}
    val value=draft.stateValue ?: args.optString("value")
    Text(stringResource(R.string.automation_editor_target))
    AutomationChoice(args.optString("toolId"),targets.associate { it.id to ToolSpec.storedTitle(it.spec) }) { id ->
        val next=targets.first {it.id==id}
        if(next.id!=args.optString("toolId") || next.revision!=args.optInt("revision")) {
            changed(draft.edit {
                put("toolId",next.id)
                put("revision",next.revision)
                if(next.id!=args.optString("toolId")) remove("field")
            }.copy(stateValue=value,targetChanged=true))
        }
    }
    if(args.has("revision")) Text(stringResource(R.string.automation_editor_target_version,args.getInt("revision")))
    Text(stringResource(R.string.automation_editor_target_field))
    val fields=spec?.schema?.keys()?.asSequence()?.filter { field ->
        spec.schema.get(field) is String
    }?.associateWith { it }.orEmpty()
    AutomationChoice(args.optString("field"),fields) { field ->
        if(field!=args.optString("field")) changed(draft.edit { put("field",field) }.copy(stateValue=value,targetChanged=true))
    }
    AutomationField(stringResource(R.string.automation_editor_target_value),value) {changed(draft.copy(stateValue=it))}
}
