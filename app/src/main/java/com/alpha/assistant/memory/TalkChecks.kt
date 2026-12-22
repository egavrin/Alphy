package com.alpha.assistant.memory

import java.time.LocalDate
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale

private val dayForms = Regex("""\b(?:\d{4}-\d{2}-\d{2}|\d{1,2}[./]\d{1,2}[./]\d{4}|\d{1,2}:\d{2})\b""")
/** Ten digits together are a card, an account, or a telephone number. */
private val longNumber = Regex("""\d(?:[ .()-]{0,3}\d){9,}""")
private val access = Regex(
    """https?://|www\.|[\p{L}\d._%+-]+@[\p{L}\d-]|(?:^|\W)(?:sk|ghp|xoxb)[_-][\w-]{8,}|[A-Za-z0-9_/-]{34,}|""" +
        """(?:^|\W)(?:password|passphrase|passcode|secret|pin|otp|api[ _-]?key|private key|token|cvv|cvc|verification code|парол[ья]?|паролем|секрет|токен|ключ(?: api)?|пин(?:-?код)?|кодовое слово|код (?:подтверждения|из смс|доступа|от \p{L}+))""" +
        """(?:\s*[:=]\s*\S|\s+is\s+\S|(?:\s+\p{L}+){0,2}?\s+(?:\d{3,}(?![\d.])|\S*(?:\p{L}\d|\d\p{L})\S*))""",
    RegexOption.IGNORE_CASE)

/** A password, a key, a link, an address, or the number of a card, an account or a telephone. A date and a sum of money pass. */
internal fun hasSecret(text: String) = access.containsMatchIn(text) || longNumber.containsMatchIn(dayForms.replace(text, " "))

private const val NOUN_ENDING = "(?:ами|ями|ой|ом|ем|ём|ам|ям|ах|ях|а|я|у|ю|ы|е|ь|й)?"
private val russian = Locale.forLanguageTag("ru")
/** The Russian names in each case, and the English names with their capital letter, because "may" is also a verb. */
private fun name(full: String, english: String) = "(?:(?i:${full.trimEnd('а', 'я', 'е', 'ь', 'й')}$NOUN_ENDING)|${english}s?)(?!\\p{L})"
private val months = java.time.Month.entries.associateWith { name(it.getDisplayName(TextStyle.FULL, russian), it.getDisplayName(TextStyle.FULL, Locale.ENGLISH)) }
private val weekdays = java.time.DayOfWeek.entries.associateWith {
    Regex("(?<!\\p{L})" + name(it.getDisplayName(TextStyle.FULL, russian), it.getDisplayName(TextStyle.FULL, Locale.ENGLISH)))
}
private const val DAY = """(\d{1,2})(?:-?(?:го|е|му|st|nd|rd|th))?"""
private val monthDays = months.mapValues { (_, name) -> Regex("""(?:(?<!\d)$DAY(?:\s+of)?\s+)?(?<!\p{L})$name(?:\s+$DAY(?![\d:.]))?""") }
private val numericDay = Regex("""(?<![\d.])(\d{1,2})([./])(\d{1,2})(?:[./](\d{4}|\d{2}))?(?![\d.]*\d)""")
private val isoDay = Regex("""\d{4}-\d{2}-\d{2}""")
private val monthDay = Regex("""(?<![\d.:])(\d{1,2})(?:-?го|\s+числа|st|nd|rd|th)(?!\p{L})""")

/**
 * The days that the words name agree with [date]. Each form can occur more than one time, as in "from 10 to 14 May": one of them must agree.
 * Words with no number, month, or weekday, such as "tomorrow", are not checked.
 */
internal fun agrees(words: String, date: LocalDate, time: LocalTime?): Boolean {
    fun checks(seen: List<Boolean>) = seen.isEmpty() || seen.any { it }
    val named = months.keys.flatMap { month ->
        monthDays.getValue(month).findAll(words).map { match ->
            val days = listOf(1, 2).mapNotNull { match.groupValues[it].toIntOrNull() }
            month == date.month && (days.isEmpty() || date.dayOfMonth in days)
        }
    }
    val numeric = numericDay.findAll(words).mapNotNull { match ->
        val (first, mark, second, year) = match.destructured
        val day = first.toInt()
        val month = second.toInt()
        // "10.30" is a time, "3.5" a number, and an American date starts with its month.
        val pairs = listOf(day to month) + if (mark == "/") listOf(month to day) else emptyList()
        when {
            pairs.none { it.first in 1..31 && it.second in 1..12 } || year.isEmpty() && (second.length < 2 ||
                time != null && time.hour == day && time.minute == month) -> null
            else -> pairs.any { it.first == date.dayOfMonth && it.second == date.monthValue } &&
                (year.isEmpty() || date.year % (if (year.length == 2) 100 else 10_000) == year.toInt())
        }
    }.toList()
    return checks(named) && checks(numeric) && checks(isoDay.findAll(words).map { it.value == date.toString() }.toList()) &&
        (named.isNotEmpty() || checks(monthDay.findAll(words).map { it.groupValues[1].toInt() == date.dayOfMonth }.toList())) &&
        checks(weekdays.flatMap { (day, name) -> name.findAll(words).map { day == date.dayOfWeek } })
}
