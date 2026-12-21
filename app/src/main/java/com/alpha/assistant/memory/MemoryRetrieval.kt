package com.alpha.assistant.memory

import com.alpha.assistant.semantic.SemanticUnavailable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Fast offline recall also works when the model cannot load. The dictionary only expands retrieval terms. */
private val terms = Regex("""[\p{L}\p{N}]+""")
private val stop = setOf("the", "what", "which", "who", "where", "when", "how", "with", "and", "does", "was",
    "are", "for", "that", "from", "did", "can", "show", "about", "что", "как", "когда", "где", "кто", "какой", "какие",
    "мне", "для", "это", "или", "мой", "моя", "был", "наши", "покажи", "была",
    "latest", "last", "recent", "make", "made", "have", "our", "please", "tell", "your", "there", "state",
    "какое", "какую", "каким", "приняли", "сделали", "последнее", "последний", "последняя", "последние", "наше", "наша", "мои", "было", "расскажи")
private val concepts = listOf(
    listOf("travel", "trip", "поездк", "путешеств"), listOf("train", "railway", "поезд", "электричк"),
    listOf("decision", "decid", "решени", "решил"), listOf("project", "проект"),
    listOf("health", "здоров"), listOf("sleep", "сон", "сна", "спал"),
    listOf("appointment", "прием", "визит"), listOf("doctor", "врач", "доктор"),
    listOf("goal", "цель", "цели", "целей"), listOf("lesson", "урок", "заняти"),
    listOf("music", "музык"), listOf("friday", "пятниц"), listOf("passport", "паспорт", "загранпаспорт"),
    listOf("bill", "payment", "счет", "платеж", "оплат"), listOf("budget", "бюджет"),
    listOf("subscription", "подписк"), listOf("work", "работ"), listOf("family", "семья", "семьи"),
    listOf("prefer", "предпочита"), listOf("birthday", "рождения"), listOf("meeting", "встреч"),
    listOf("deadline", "срок"), listOf("exercise", "упражнен"), listOf("renew", "продл", "обнов"),
    listOf("skill", "навык", "умени"), listOf("assessment", "score", "оценк"),
    listOf("expense", "spent", "spending", "потрат", "расход", "трат"),
    listOf("event", "событи"), listOf("task", "commitment", "обязательств", "задание", "задач"),
    listOf("measurement", "измерен", "показател"), listOf("document", "документ"),
    listOf("print", "печат"), listOf("blue", "синяя", "синий", "синюю", "синих"),
    listOf("activity", "активнос"), listOf("journal", "дневник"), listOf("first", "первый"),
    listOf("step", "шаг"), listOf("map", "карты", "карту"), listOf("offline", "офлайн", "автономн"),
    listOf("flight", "рейс"), listOf("promise", "обещ"), listOf("garden", "садов", "саду"),
)

private val prefixes = concepts.flatMap { group -> group.map { it to group.first() } }
    .groupBy { it.first.first() }.mapValues { (_, entries) -> entries.sortedByDescending { it.first.length } }

private fun tokenSet(text: String): Set<String> = terms.findAll(text.lowercase(Locale.ROOT).replace('ё', 'е'))
    .map { it.value }.filter { (it.length > 2 || it.any(Char::isDigit)) && it !in stop }
    .map { word -> prefixes[word.first()]?.firstOrNull { word.startsWith(it.first) }?.second ?: word }.toSet()

private data class ScoredPassage(val hit: MemoryPassage, val score: Int)

private val typeTerms = mapOf(
    RecordType.DECISION to "decision", RecordType.PREFERENCE to "prefer", RecordType.COMMITMENT to "task",
    RecordType.PROJECT to "project", RecordType.GOAL to "goal", RecordType.APPOINTMENT to "appointment",
    RecordType.EVENT to "event", RecordType.SKILL to "skill", RecordType.ASSESSMENT to "assessment",
    RecordType.OBSERVATION to "measurement", RecordType.EXPENSE to "expense", RecordType.BUDGET to "budget",
    RecordType.BILL to "bill", RecordType.SUBSCRIPTION to "subscription", RecordType.DOCUMENT to "document",
)

private data class RelativePeriod(val phrase: Regex, val start: (LocalDate) -> LocalDate, val end: (LocalDate) -> LocalDate)
private val periods = listOf(
    RelativePeriod(Regex("""\b(today|сегодня)\b"""), { it }, { it.plusDays(1) }),
    RelativePeriod(Regex("""\b(yesterday|вчера)\b"""), { it.minusDays(1) }, { it }),
    RelativePeriod(Regex("""\b(last month|в прошлом месяце|(?:за )?прошлый месяц)\b"""),
        { it.withDayOfMonth(1).minusMonths(1) }, { it.withDayOfMonth(1) }),
    RelativePeriod(Regex("""\b(this month|в этом месяце|за этот месяц)\b"""),
        { it.withDayOfMonth(1) }, { it.plusDays(1) }),
    RelativePeriod(Regex("""\b(last week|на прошлой неделе|(?:за )?прошлую неделю)\b"""),
        { it.with(java.time.DayOfWeek.MONDAY).minusWeeks(1) }, { it.with(java.time.DayOfWeek.MONDAY) }),
    RelativePeriod(Regex("""\b(this week|на этой неделе|за эту неделю)\b"""),
        { it.with(java.time.DayOfWeek.MONDAY) }, { it.plusDays(1) }),
)

private val datePattern = Regex("""\b\d{4}-\d{2}-\d{2}\b""")
private val quantities = listOf(
    "a an one один одна одну", "two два две", "three три", "four четыре", "five пять", "six шесть",
    "seven семь", "eight восемь", "nine девять", "ten десять", "eleven одиннадцать", "twelve двенадцать",
).flatMapIndexed { index, words -> words.split(" ").map { it to index + 1L } }.toMap()
private val ago = Regex("""\b(\d+|${quantities.keys.joinToString("|")})\s+(days?|день|дня|дней|weeks?|недел[яиюь]|months?|месяц(?:а|ев)?|years?|год|года|лет)\s+(?:ago|назад)\b""")

// Use local calendar boundaries. Daylight saving and month lengths make fixed millisecond offsets unreliable.
private fun previousPeriod(match: MatchResult, today: LocalDate): Pair<LocalDate, LocalDate>? {
    val amount = match.groupValues[1].let { quantities[it] ?: it.toLongOrNull() }
        ?.takeIf { it in 1..36_500 } ?: return null
    return when (match.groupValues[2].first()) {
        'd', 'д' -> today.minusDays(amount).let { it to it.plusDays(1) }
        'w', 'н' -> today.with(java.time.DayOfWeek.MONDAY).minusWeeks(amount).let { it to it.plusWeeks(1) }
        'm', 'м' -> today.withDayOfMonth(1).minusMonths(amount).let { it to it.plusMonths(1) }
        else -> today.withDayOfYear(1).minusYears(amount).let { it to it.plusYears(1) }
    }
}

// Keep the full code before stemming. KJ-47, BA-47, KJ-470 and Flight47 are distinct.
private val identifier = Regex("""[\p{L}\p{N}]+(?:[-_][\p{L}\p{N}]+)*""")
private fun MemoryFact.searchFields() = sequenceOf(text, details.subject, attachment?.name.orEmpty(),
    attachment?.text.orEmpty(), details.commitment?.condition.orEmpty(), details.value?.amount.orEmpty())

internal fun List<MemoryFact>.matchingIdentifiers(query: String): List<MemoryFact> {
    if (query.none(Char::isDigit)) return this
    val intent = SearchIntent.parse(query)
    return filter(intent::hasIdentifiers)
}

private data class SearchIntent(val text: String, val period: LongRange?) {
    val words = tokenSet(text)
    private val codes = if (text.none(Char::isDigit)) emptySet() else identifier.findAll(text)
        .map { it.value }.filter { it.any(Char::isDigit) }.toSet()
    private val topics = if (words.any { it in typeTerms.values }) words - typeTerms.values.toSet() else emptySet()

    fun hasIdentifiers(row: MemoryFact) = codes.all { code ->
        row.searchFields().any { field ->
            field.contains(code, ignoreCase = true) && identifier.findAll(field).any { it.value.equals(code, ignoreCase = true) }
        }
    }

    fun accepts(row: MemoryFact): Boolean {
        if (period != null && row.eventTime !in period) return false
        if (!hasIdentifiers(row)) return false
        // A category alone is weak evidence when the question also names a topic.
        return topics.isEmpty() || row.searchFields().any { field -> tokenSet(field).any(topics::contains) }
    }

    companion object {
        fun parse(query: String, now: Long = System.currentTimeMillis()): SearchIntent {
            val lower = query.lowercase(Locale.ROOT)
            val date = datePattern.find(lower)
            val zone = ZoneId.systemDefault()
            fun range(start: LocalDate, end: LocalDate) = start.atStartOfDay(zone).toInstant().toEpochMilli() until
                end.atStartOfDay(zone).toInstant().toEpochMilli()
            if (date != null) {
                val at = runCatching { LocalDate.parse(date.value) }.getOrNull()
                if (at != null) return SearchIntent(lower.removeRange(date.range).trim(), range(at, at.plusDays(1)))
            }
            val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            ago.find(lower)?.let { match ->
                val (start, end) = previousPeriod(match, today) ?: return SearchIntent("", LongRange.EMPTY)
                return SearchIntent(lower.removeRange(match.range).trim(), range(start, end))
            }
            val period = periods.firstOrNull { it.phrase.containsMatchIn(lower) } ?: return SearchIntent(query, null)
            return SearchIntent(lower.replace(period.phrase, "").trim(), range(period.start(today), period.end(today)))
        }
    }
}

private fun String.passages() = lineSequence().map { it.trim() }.filter { it.isNotBlank() }
    .flatMap { it.chunked(440).asSequence() }

/** A cloud excerpt must come from the matching line, even when it doubles as the local display title. */
internal fun MemoryFact.cloudPassage(question: String, anchor: String?): String {
    val context = SearchIntent.parse(question).words
    val focus = anchor?.let { SearchIntent.parse(it).words }.orEmpty()
    return text.passages().maxBy { passage ->
        val words = tokenSet(passage)
        // Prefer coverage of the approved phrase. Resolve ties with the full question.
        focus.count(words::contains) * (context.size + 1) + context.count(words::contains)
    }.trimStart { it.isLowSurrogate() }.trimEnd { it.isHighSurrogate() }
}

private fun lexicalScores(intent: SearchIntent, candidates: List<MemoryFact>): List<ScoredPassage> {
    val words = intent.words
    val query = intent.text
    return candidates.mapNotNull { fact ->
        val d = fact.details
        val subject = d.subject
        val entity = if (subject.isNotBlank() && query.contains(subject, true)) 4 else 0
        val type = if (typeTerms[d.type] in words || d.type == RecordType.COMMITMENT && "promise" in words) 7 else 0
        // A summary may start with a localized page label. Prefer the actual page on equal scores.
        val file = fact.attachment
        val sources = sequence {
            file?.pages?.forEachIndexed { index, text -> yield(index + 1 to text) }
            if (file != null && file.pages.isEmpty()) yield(null to file.text)
            for (field in listOf(fact.text, file?.name.orEmpty(), subject, d.commitment?.condition.orEmpty(),
                d.value?.let { it.amount + " " + it.unit }.orEmpty())) yield(null to field)
        }
        val best = sources.flatMap { (page, text) ->
            text.passages().map { line ->
                    val literal = query.isNotBlank() && line.contains(query, true)
                    val score = if (literal) 100 else words.count(tokenSet(line)::contains) * 5
                    ScoredPassage(MemoryPassage(fact, line, page), score)
                }
        }.maxByOrNull { it.score } ?: return@mapNotNull null
        val periodOnly = words.isEmpty() && intent.period != null
        if (best.score == 0 && entity == 0 && type == 0 && !periodOnly) return@mapNotNull null
        val hit = best.hit
        val excerpt = if (hit.page == null && (hit.passage == fact.title || hit.passage == subject))
            hit.copy(passage = fact.body.trim().take(440).ifBlank { hit.passage }) else hit
        ScoredPassage(excerpt, best.score + entity + type)
    }.sortedWith(compareByDescending<ScoredPassage> { it.score }.thenByDescending { it.hit.record.eventTime })
}

internal val MemoryFact.eventTime get() = details.observedAt ?: details.editedAt ?: savedAt
/** Give the library an immediate first page from the already scoped rows. Keep document parsing off the UI thread. */
internal fun literalPage(query: String, records: List<MemoryFact>): List<MemoryFact>? {
    if (query.length !in 2..80 || records.size > 512) return null
    val intent = SearchIntent.parse(query)
    if (intent.period != null) return null
    var remaining = 32_768
    val found = ArrayList<MemoryFact>()
    for (row in records) {
        remaining -= row.text.length
        if (remaining < 0) break
        if (row.attachment == null && row.text.contains(query, true) && intent.accepts(row)) found.add(row)
        if (found.size == 12) break
    }
    return found.takeIf { it.isNotEmpty() }?.sortedByDescending { it.eventTime }
}

internal fun lexicalPassages(query: String, candidates: List<MemoryFact>, limit: Int): List<MemoryPassage> =
    if (query.isBlank()) emptyList() else SearchIntent.parse(query.trim()).let { intent ->
        lexicalScores(intent, candidates.filter(intent::accepts)).take(limit).map { it.hit }
    }

internal suspend fun MemoryStore.recall(
    query: String, access: MemoryAccess, source: MemoryFact? = null, semantic: Boolean = true, limit: Int = 3,
): List<MemoryPassage> = withContext(Dispatchers.IO) {
    require(limit in 1..25)
    val prompt = query.trim().take(2_000)
    if (prompt.none(Char::isLetterOrDigit)) return@withContext emptyList()
    val scope = access.copy(purpose = LocalPurpose.RECALL)
    val now = System.currentTimeMillis()
    val permitted = if (source != null) {
        require(scope.permits(source))
        listOf(current(source))
    } else records(scope.copy(areas = scope.areas - MemoryArea.INBOX))
    val intent = SearchIntent.parse(prompt, now)
    val candidates = permitted.filter { it.details.validAt(now) && intent.accepts(it) }
    val lexical = lexicalScores(intent, candidates)
    val vector = if (!semantic || source != null || lexical.firstOrNull()?.score?.let { it >= 100 } == true)
        emptyList() else try {
        // Bound each turn, even if a large document or several years of notes are available.
        val window = (lexical.map { it.hit.record } + candidates).distinctBy { it.id }
        rankPrivate(prompt.take(220), window)
            .filter { it.score >= 0.82f }.take(limit)
    } catch (_: SemanticUnavailable) { emptyList() }
    val scores = vector.associate { it.item.id to it.score }
    val merged = (lexical + vector.map { ScoredPassage(MemoryPassage(it.item, it.item.text.take(440)), 0) })
        .distinctBy { it.hit.record.id }
        .sortedWith(compareByDescending<ScoredPassage> { it.score + (scores[it.hit.record.id] ?: 0f) * 4 }
            .thenByDescending { it.hit.record.eventTime })
    read {
        merged.take(limit).map { match ->
            val fact = match.hit.record
            val verified = requireRevision(fact.id, fact.revision)
            check(scope.permits(verified) && verified.details.validAt(System.currentTimeMillis()))
            match.hit
        }
    }
}
/** Model text can only narrow the user's request. Require local lexical evidence for automatic disclosure. */
internal fun cloudMatches(question: String, anchor: String, candidates: List<MemoryFact>): List<MemoryFact> {
    if (anchor.isBlank() || !question.contains(anchor, ignoreCase = true)) return emptyList()
    val request = SearchIntent.parse(question.trim())
    val terms = SearchIntent.parse(anchor.trim())
    if (terms.words.isEmpty() || request.words.isEmpty()) return emptyList()
    // Rank against the complete typed question first. A model cannot substitute a weaker subject
    // or match a substring of an unrelated word. The quoted phrase can only remove candidates.
    val evidence = candidates.mapNotNull { fact ->
        if (!request.accepts(fact) || !terms.accepts(fact)) return@mapNotNull null
        val tokens = fact.searchFields().flatMap { tokenSet(it) }.toMutableSet()
        typeTerms[fact.details.type]?.let { tokens.add(it) }
        val score = request.words.count(tokens::contains)
        if (score == 0) null else Triple(fact, score, tokens.containsAll(terms.words))
    }
    val coverage = evidence.maxOfOrNull { it.second } ?: return emptyList()
    val scope = evidence.filter { it.second == coverage && it.third }.map { it.first }
    val ranked = lexicalScores(terms, scope).filter { it.score > 0 }
    val best = ranked.firstOrNull()?.score ?: return emptyList()
    return ranked.asSequence().takeWhile { it.score == best }.map { it.hit.record }
        .distinctBy { it.text.trim().lowercase() }.take(5).toList()
}
