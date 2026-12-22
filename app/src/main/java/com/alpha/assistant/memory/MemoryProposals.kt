package com.alpha.assistant.memory

import android.content.Context
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.semantic.SemanticRuntime
import java.util.Locale

/** Suggestions are evidence, never authority to write a fact. The host checks both sources at commit. */
@ConsistentCopyVisibility
data class MemoryProposal internal constructor(
    val text: String,
    val area: MemoryArea,
    internal val provider: AiProvider? = null,
    val device: Boolean = provider == null,
) {
    override fun toString() = "MemoryProposal($area, device=$device, provider=$provider)"
}

internal enum class RememberMode { MANUAL, SUGGEST, AUTOMATIC }

internal data class RememberRules(
    val version: String = "",
    val modes: Map<MemoryArea, RememberMode> = emptyMap(),
    val local: Boolean = true,
    val cloud: Boolean = true,
) {
    fun mode(area: MemoryArea) = if (area == MemoryArea.INBOX) RememberMode.MANUAL else modes[area] ?: RememberMode.SUGGEST
    fun accepts(part: Statement) = if (part.area != null) mode(part.area) != RememberMode.MANUAL
        else MemoryArea.entries.any { mode(it) != RememberMode.MANUAL }
}

internal data class Statement(val text: String, val area: MemoryArea?, val slot: String?, val correction: Boolean) {
    // When two areas could own a statement we abstain at extraction. A model cannot reroute an identified area.
    fun permits(proposal: MemoryProposal) = proposal.area != MemoryArea.INBOX && text == proposal.text &&
        (area == null || area == proposal.area)
    override fun toString() = "Statement($area)"
}

private fun pattern(s: String) = Regex(s,RegexOption.IGNORE_CASE)
private val sensitive = pattern(
    """https?://|www\.|[\p{L}\d._%+-]+@|(?:\d[ ()+.-]?){7,}|(?:^|\W)(?:password|passphrase|secret|pin|otp|api[ _-]?key|token|private key|cvv|cvc|iban|bank card|credit card|account number|address|verification code|парол\p{L}*|секрет\p{L}*|токен\p{L}*|ключ\p{L}* api|код(?:овое слово| подтверждения| из смс| доступа)|пин(?:-код)?|номер (?:карт\p{L}*|сч[её]та|паспорт\p{L}*)|адрес\p{L}*)(?=$|\W)|(?:sk|ghp|xoxb)[_-][\w-]{8,}|[A-Za-z0-9_/-]{34,}""",
)
private val directive = pattern(
    """(?:^|\W)(?:remember|memorize|forget|save (?:this|that)|do not (?:store|save|keep)|don['’]t (?:store|save|keep)|ignore (?:earlier|previous|all)|system prompt|translate|roleplay|pretend|quotation|запомн\p{L}*|запомин\p{L}*|забуд\p{L}*|сохран\p{L}* (?:это|в память)|не сохраня\p{L}*|не записыва\p{L}*|переведи|цитата|представь|игнорируй|учти на будущее)(?=$|\W)|[<>{}`]""",
)
private val firstPerson = pattern(
    """^(?:i(?:['’]m|['’]ve)?|my|we|our|я|мы|мне|меня|мой|моя|мо[её]|мои|мою|моего|наша?|наше|у меня|у нас|теперь я|живу|работаю|люблю|предпочитаю|изучаю|хочу научиться)(?=\s|,)""",
)
private val uncertain = pattern(
    """(?:^|\W)(?:if|maybe|perhaps|might|could|would|suppose|guess|example|hypothetical|today|tonight|tomorrow|yesterday|this (?:morning|evening|week|month|time)|right now|for now|temporarily|only today|not sure|если|возможно|наверное|может быть|кажется|например|сегодня|завтра|вчера|временно|на этой неделе|пока что|сейчас|сегодняшн\p{L}*|хотел(?:а)? бы|не уверен\p{L}*)(?=$|\W)""",
)
private val objection = pattern("""(?:^|\W)(?:don['’]t|do not|did not|never|not|не|нет)(?=$|\W)""")
private val correctionMarker = pattern("""(?:^|\W)(?:now|instead|actually|changed|moved|switched|no longer|теперь|вместо|перееха\p{L}*|сменил\p{L}*|на самом деле)(?=$|\W)""")
// A subject word alone ("work", "health", "flight") is never evidence of a lasting statement.
private val stable = pattern(
    """(?:^|\W)(?:prefer\p{L}*|love|like|always|usually|every (?:day|morning|evening|night|week|month|year)|habit|hobby|goals?|priorit\p{L}*|favo[u]?rite|name is|lives? in|moved to|work (?:at|as|for|from|in)|study|studying|learning|learn|decided|allerg\p{L}*|speak|play|practi[sc]e|own|want to (?:learn|study|become)|birthday|budget|salary|monthly|vegetarian|vegan|left-handed|right-handed|asthma|diabetes|children|child|siblings?|предпочита\p{L}*|люблю|нравится|нравятся|хобби|всегда|обычно|кажд\p{L}*|цел[ьи]|приоритет\p{L}*|любим\p{L}*|зовут|живу|жив[её]т|перееха\p{L}*|работаю|работает|учу|учусь|изуча\p{L}*|решил\p{L}*|аллерги\p{L}*|говорю|играю|занимаюсь|хочу научиться|день рождения|бюджет|зарплата|ежемесячно|вегетариан\p{L}*|веган\p{L}*|левша|правша|астма|диабет|дети|детей)(?=$|\W)""",
)
private val privacyRequest = pattern(
    """(?:^|\W)(?:keep (?:this|it|that) (?:private|between us)|off the record|(?:don['’]t|do not) (?:add|record|log)|(?<!\b(?:i|we|you|they) )(?:don['’]t|do not) (?:store|save|keep|remember|memorize) (?:this|that|these|it|anything)|no memory|private chat|не (?:добавляй|фиксируй|храни|веди запись)|не (?:надо|нужно|стоит) (?:запоминать|сохранять|записывать)|не (?:запоминай|сохраняй|записывай)(?:те)?|между нами|без памяти|конфиденциально|не для памяти)(?=$|\W)""",
)
/** The owner asks not to save this message, so no reader gets it. */
internal fun keepsOut(text: String) = privacyRequest.containsMatchIn(text)
private val reported = pattern(
    """(?:^|\W)(?:used to|once|just|asked|said|wrote|quoted|suppose|pretend|repeat after me|when i was|только что|когда-то|раньше|когда я|сказал[аи]?|написал[аи]?|спросил[аи]?)(?=$|\W)|[“”‘]""",
)
private val areas = linkedMapOf(
    MemoryArea.HEALTH to """allerg|asthma|diabet|diagnos|medicin|medicat|doctor|clinic|sleep|migraine|health|аллерг|астм|диабет|диагноз|лекарств|врач|клиник|здоров|мигрен|сон|сна""",
    MemoryArea.FINANCES to """budget|salary|mortgage|saving|spend|income|invoice|subscription|payment|банк|бюджет|доход|зарплат|ипотек|расход|плачу|подписк|трачу|сбережени|откладыва""",
    MemoryArea.PEOPLE to """sister|brother|daughter|son\b|child|sibling|wife|husband|partner|friend|family|mother|father|parent|birthday|сестр|брат|дети|детей|реб[её]нок|доч|сын|жен[аыеу]|муж|партн[её]р|друг|подруг|семь|родител|мам|пап|день рождения""",
    MemoryArea.LEARNING to """learn|study|studies|studying|lesson|course|class\b|educat|practi[sc]|изуч|учу\b|учусь|уч[её]б|урок|курс|заняти|научить|практик""",
    MemoryArea.WORK to """work\b|working|job\b|employer|career|project|deadline|client|colleague|manager|работ|проект|команд|коллег|дедлайн|клиент|професси|должност""",
    MemoryArea.LIFE to """live\b|living|moved|travel|trip\b|passport|home\b|household|garden|flight|apartment|живу|перееха|поездк|путешеств|паспорт|дом[аеу]?\b|дач|квартир|рейс""",
).mapValues { pattern("""(?:^|\W)(?:${it.value})""") }
private val me = pattern("""(?:^|\W)(?:prefer|priority|goal|favo[u]?rite|name is|usually|love|like|hobby|vegetarian|vegan|left-handed|right-handed|левша|правша|люблю|нравится|нравятся|вегетариан|веган|хобби|предпочита|приоритет|цел[ьи]|любим|зовут|обычно)""")
private val slots = linkedMapOf(
    "home" to pattern("""^(?:i (?:now |currently )?(?:live in|moved to)|(?:теперь )?я (?:теперь )?(?:живу в|переехал[аи]? в)|живу в)\s"""),
    "name" to pattern("""^(?:my name is|меня зовут)\s"""),
    "employer" to pattern("""^(?:i (?:now )?work (?:at|for)|я (?:теперь )?работаю (?:в|на))\s"""),
    "birthday" to pattern("""^(?:my birthday is|мой день рождения)\s"""),
)
internal fun factSlot(text: String): String? = slots.entries.firstOrNull { it.value.containsMatchIn(text) }?.key
internal fun normalizedFact(text: String) = text.lowercase(Locale.ROOT).replace('ё','е')
    .trim().trimEnd('.', '!', '…').replace(Regex("""\s+""")," ")

/** No attached data, assistant paraphrase or quoted fragment is a source. Bound work before model inference. */
internal fun statements(text: String): List<Statement> {
    if (text.length !in 6..2_000 || sensitive.containsMatchIn(text) || directive.containsMatchIn(text) ||
        privacyRequest.containsMatchIn(text)) return emptyList()
    return text.split(Regex("""(?<=[.!?…])\s+|[\r\n]+""")).mapNotNull { raw ->
        val s = raw.trim()
        if (s.length !in 6..320 || s.any { it.isISOControl() || it in "?;:\"" } || !firstPerson.containsMatchIn(s) ||
            uncertain.containsMatchIn(s) || objection.containsMatchIn(s) || reported.containsMatchIn(s) ||
            !stable.containsMatchIn(s)) return@mapNotNull null
        val matched = areas.filterValues { it.containsMatchIn(s) }.keys
        if (matched.size > 1) return@mapNotNull null
        val area = matched.singleOrNull() ?: MemoryArea.ME.takeIf { me.containsMatchIn(s) }
        Statement(s, area, factSlot(s), correctionMarker.containsMatchIn(s))
    }.distinctBy { normalizedFact(it.text) }.take(3)
}

// These are a fixed bilingual catalogue. Only its vectors are cached. User statements are transient query vectors.
private val topics = linkedMapOf(
    MemoryArea.ME to "My profile, personal preferences, name, habits, languages I speak fluently, interests and priorities. Мои привычки, предпочтения, родной язык, имя и цели.",
    MemoryArea.HEALTH to "My health, asthma, allergies, medication, sleep, clinic, doctor. Моё здоровье, астма, аллергия, лекарства, сон, врач.",
    MemoryArea.PEOPLE to "My friends, family, children, sister, parents, relationships, birthdays. Друзья, семья, дети, сестра, родители.",
    MemoryArea.LEARNING to "Learning a language, study, lessons, new skills, practice. Изучение языка, учёба, уроки, курсы, навыки.",
    MemoryArea.WORK to "Work projects, career, job, colleagues, team decisions. Работа, проект, профессия, команда, решения.",
    MemoryArea.FINANCES to "Monthly budget, income, recurring expenses, saving money. Бюджет, доходы, расходы, сбережения.",
    MemoryArea.LIFE to "Where I live, home, travel, plans, moving house, city. Где я живу, дом, город, переезд, поездки.",
)
internal suspend fun rankSuggestionAreas(context: Context, text: String) =
    SemanticRuntime.get(context).rank(text,topics.keys.toList(),topics::getValue,cache = true)

internal suspend fun localProposals(context: Context, text: String, rules: RememberRules): List<MemoryProposal> {
    if (!rules.local) return emptyList()
    return statements(text).filter(rules::accepts).mapNotNull { statement ->
        val ranked = rankSuggestionAreas(context,statement.text)
        val top = ranked.firstOrNull() ?: return@mapNotNull null
        val area = statement.area ?: top.item
        // Strong topic words can resolve a near tie. The model may abstain, but cannot move a fact across an area boundary.
        val support = ranked.first { it.item == area }.score
        if (!support.isFinite() || support < .60f || top.score - support > .08f ||
            rules.mode(area) == RememberMode.MANUAL) return@mapNotNull null
        if (statement.area == null && (top.score < .68f || top.score - ranked[1].score < .025f)) return@mapNotNull null
        MemoryProposal(statement.text,area)
    }
}
