package com.alpha.assistant.cloud

import android.content.Context
import com.alpha.assistant.R
import com.alpha.assistant.data.SecureKeyStore

/** The only account read for a cloud request. Call it in an IO context. A failed read comes first, so it is never reported as a missing key. */
internal fun SecureKeyStore.cloudAccount(context: Context): AiAccount {
    val result = account()
    if (result.isFailure) throw CloudFailure("key_read", context.getString(R.string.cloud_key_read))
    val account = result.getOrNull() ?: throw CloudFailure("key_missing", context.getString(R.string.cloud_key_missing))
    if (account.key.any { it.isWhitespace() || it.isISOControl() }) throw CloudFailure("key_format", context.getString(R.string.cloud_key_format))
    if (!consented()) throw CloudFailure("consent", context.getString(R.string.cloud_consent))
    return account
}

internal fun SecureKeyStore.cloudKey(context: Context): String = cloudAccount(context).key

/**
 * The Exa key of a store of [SecureKeyStore.exa], or null with no key (spec 7.7). A failed read and a key with spaces fail with their own
 * codes, so a broken key is never reported as a missing one. The messages are for logs: the person sees the text of the code (FailureText.kt).
 */
internal fun SecureKeyStore.exaKey(): String? {
    val result = read()
    if (result.isFailure) throw CloudFailure("exa_key_read", "The Exa key cannot be read.")
    val key = result.getOrNull() ?: return null
    if (key.any { it.isWhitespace() || it.isISOControl() }) throw CloudFailure("exa_key_format", "The Exa key has spaces or line breaks.")
    return key.takeIf { consented() }
}

/** The key of a service store such as [SecureKeyStore.typesafe], or null with no key, an unreadable key, a key with spaces, or no consent. */
internal fun SecureKeyStore.serviceKey(): String? =
    read().getOrNull()?.takeIf { key -> consented() && key.none { it.isWhitespace() || it.isISOControl() } }

/**
 * The account of voice input and cloud voice. The consent gate of every cloud request also covers the recording and the
 * reply text (spec 14.7). Only a missing key or consent means no account. Other failures reach the caller.
 */
internal fun SecureKeyStore.voiceAccount(context: Context): AiAccount? = try { cloudAccount(context) }
    catch (failure: CloudFailure) { if (failure.code == "key_missing" || failure.code == "consent") null else throw failure }

/** «Открыть настройки» fixes the failures with these codes. */
internal val KEY_ERRORS = setOf("key_read", "key_missing", "key_format", "consent", "auth", "exa_key_missing", "exa_key_link", "exa_key_read",
    "exa_key_format")
