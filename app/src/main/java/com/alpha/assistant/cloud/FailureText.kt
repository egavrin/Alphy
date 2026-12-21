package com.alpha.assistant.cloud

import android.content.Context
import androidx.annotation.StringRes
import com.alpha.assistant.R

/**
 * The one text path of a failure that reaches the person (stage S1 of docs/superpowers/plans/2026-12-01-system-fixes.md): a string of
 * the app language, selected by the code of the failure. The message of a [CloudFailure] is for logs and the model only.
 */
private val texts: Map<String, Int> = mapOf(
    "key_read" to R.string.cloud_key_read, "key_missing" to R.string.cloud_key_missing, "key_format" to R.string.cloud_key_format,
    "consent" to R.string.cloud_consent, "auth" to R.string.failure_auth, "quota" to R.string.failure_quota,
    "rate_limit" to R.string.failure_rate_limit, "unavailable" to R.string.failure_unavailable, "refusal" to R.string.failure_refusal,
    "stale_account" to R.string.failure_stale_account,
    "tool_invalid" to R.string.res_invalid_action, "decision_changed" to R.string.res_invalid_action,
    "network" to R.string.failure_network, "pre_headers_io" to R.string.failure_network, "stream_io" to R.string.failure_network,
    "timeout" to R.string.failure_timeout, "pre_headers_timeout" to R.string.failure_timeout, "stream_timeout" to R.string.failure_timeout,
    "provider" to R.string.failure_broken, "empty_response" to R.string.failure_broken, "incomplete" to R.string.failure_broken,
    "stream_invalid" to R.string.failure_broken, "invalid_response" to R.string.failure_broken,
    "response_size" to R.string.failure_too_big, "response_length" to R.string.failure_too_big, "widget_size" to R.string.failure_too_big,
    "widget_response_size" to R.string.failure_too_big, "tool_limit" to R.string.failure_too_big,
    "decision_context" to R.string.failure_too_big, "memory_budget" to R.string.failure_too_big,
    "context_text" to R.string.failure_context_text,
    "search_no_usable_results" to R.string.failure_search_empty, "search_empty" to R.string.failure_search_empty,
    "search_required" to R.string.failure_search_empty, "search_unavailable" to R.string.failure_search_unavailable,
    "search_response" to R.string.failure_search_unavailable, "search_disabled" to R.string.failure_search_disabled,
    "search_query" to R.string.failure_search_query, "search_context" to R.string.failure_search_context,
    "exa_key_missing" to R.string.failure_exa_key_missing, "exa_key_link" to R.string.failure_exa_key_link,
    "exa_key_read" to R.string.failure_exa_key_read, "exa_key_format" to R.string.failure_exa_key_format,
    "exa_key_changed" to R.string.failure_exa_key_changed,
    "source_attribution" to R.string.chat_source_attribution, "weather_search" to R.string.failure_weather_search,
    "weather_location" to R.string.failure_weather_location,
    "image_access" to R.string.failure_image_access, "image_format" to R.string.failure_image_format, "image_size" to R.string.failure_image_size,
    "image_dimensions" to R.string.failure_image_dimensions, "image_count" to R.string.failure_image_count,
    "image_generation" to R.string.failure_image_generation,
    "memory_changed" to R.string.failure_memory_changed, "memory_unavailable" to R.string.failure_memory_unavailable,
    "storage" to R.string.failure_storage, "tool_storage" to R.string.tool_storage_request_unavailable,
    "tool_unavailable" to R.string.failure_tool_unavailable, "tool_delete_cleanup" to R.string.failure_tool_delete_cleanup,
    "tool_changed" to R.string.failure_tool_changed, "widget_busy" to R.string.failure_widget_busy,
    "ai_foreground_required" to R.string.failure_open_app, "image_foreground_required" to R.string.failure_open_app,
    "network_foreground_required" to R.string.failure_open_app, "widget_foreground_required" to R.string.failure_open_app,
    "agent_plan" to R.string.agent_plan_error, "automation_draft" to R.string.failure_automation_draft, "cancelled" to R.string.failure_cancelled,
    "widget_generation" to R.string.tool_generation_connection, "widget_state" to R.string.tool_generation_state,
    "app_file_edit" to R.string.tool_manual_edit_app_file,
    // A fault of a chat decision, not of an app build, so the prefix group below does not fit.
    "widget_request" to R.string.failure_general,
)

/** The text of [code]: its own, a group by prefix for codes that the app builds, or the general text with a retry. */
@StringRes internal fun failureText(code: String): Int = texts[code] ?: when {
    code.startsWith("http_") -> R.string.failure_refused
    code.startsWith("widget_") || code.startsWith("javascript_") || code.startsWith("three_") -> R.string.failure_app
    else -> R.string.failure_general
}

/** The text of this failure for the person. A text of a provider code names the provider (spec 13.1), never the server text. */
fun CloudFailure.text(context: Context): String =
    context.getString(failureText(code), provider.ifEmpty { context.getString(R.string.failure_service) })
