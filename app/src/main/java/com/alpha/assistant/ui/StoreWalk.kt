package com.alpha.assistant.ui

import com.alpha.assistant.next.Candidate
import com.alpha.assistant.store.LessonPlan
import com.alpha.assistant.store.StorePack
import com.alpha.assistant.store.RouteCheck
import com.alpha.assistant.store.StoreCalls
import com.alpha.assistant.store.StoreCourse
import com.alpha.assistant.store.StoreLog
import com.alpha.assistant.store.StoreRecord
import kotlinx.coroutines.Job
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The walk of a store answer (A5) or of a lesson (A8) on one code path: [items] are the stored steps of one subject, or of each subject of the
 * route, with one linking item at each move of a lesson. The bridge plays them with the narrator of the stepped scenes, in segments that end
 * at a step that waits or asks (A6). The cursor ([shown], [resumeAt]) stays here, so the present continue command returns to the same step.
 */
internal class StoreWalk(val messageId: String, val conversationId: String, val pack: StorePack, items: List<Item>, val language: String,
    var record: StoreRecord, val startedAt: Long, val series: Series? = null,
    /** The lesson that the agent of the phone made, or null. Its walk gives no star, because it tells parts of its subjects. */
    val made: LessonPlan? = null) {
    /**
     * The place of this walk in [course]: it tells [lesson] from the item [start] (from 1), or with no [lesson] one subject of the course.
     * [next] is the lesson after it.
     */
    class Series(val course: StoreCourse, val lesson: StoreCourse.Lesson?, val next: StoreCourse.Lesson?, val start: Int = 1)

    /** The first item that this walk tells. */
    val start get() = series?.start ?: 1


    /** The items in their fixed order. A retell batch changes only the sentences ([retold]). */
    var items: List<Item> = items
        private set

    /** The retold [texts] of the items from [from]: each text replaces the sentence of its own item, so the order never changes. A null keeps it. */
    fun retold(from: Int, texts: List<String?>) {
        items = items.mapIndexed { index, item -> texts.getOrNull(index + 1 - from)?.let { item.copy(sentence = it) } ?: item }
    }

    /** One told item: a [step] of [subject], or the [link] into [subject] at a move of a lesson. [sentence] is the text for the voice. */
    data class Item(val subject: String, val step: StorePack.Step?, val link: StorePack.Link?, val sentence: String)

    /** The narrator key of this walk, in place of the id of a stepped scene. */
    val key = "store:$messageId"
    /** The view of each opened view id, by its app id. */
    val views = HashMap<String, String>()
    /** The last shown item, from 1, or 0. */
    var shown = 0
    /** The first item of the segment that the narrator walks now. */
    var segment = 1
    /** A speech, a hand-off, or the end of the mode stopped the walk: the continue command goes on from [resumeAt]. */
    var paused = false
    var resumeAt = 1
    var done by mutableStateOf(false)
    /** The item that the person cut and passed with the next command: its point was not told. */
    var skipped = 0
    /** The app on the stage when the walk ended: a walk with no view ends with it. */
    var endStage: String? = null
    /** The next lesson that the end of the walk offered. */
    var offered: Candidate? = null
    /** The bridge began the walk: the message of its answer is complete. */
    var begun by mutableStateOf(false)
    /** The item that is told now or that comes next, for the step controls. */
    var at by mutableIntStateOf(0)
    /** The segment whose end the bridge handled: the end of the last sentence and the end of its press come in either order. */
    var ended = 0
    /** A speech stopped the wait of this item (A6): the continue command ends that wait. */
    var pendingWait: Int? = null
    /** The wait of a step (A6) that runs, and the item of a question that waits for its answer. */
    var hold: Job? = null
    var asking: Int? = null

    /** The last item of the segment that starts at [from]: the first item that waits or asks, else the last item. */
    fun segmentEnd(from: Int): Int = (from..items.size).firstOrNull { items[it - 1].step?.let { step -> step.wait || step.ask != null } == true } ?: items.size

    /** The subject of the last step: its links give the offer after the walk (A7). */
    val lastSubject: String get() = items.last().subject

    /**
     * A7: the options of the next step from the links of the told subjects in the pack, those of [lastSubject] first: each linked subject that
     * the walk did not tell, with the phrase of its link kind in the talk language. Each entry opens its subject from a new pack request for
     * its title. With no such subject the walk ends with no offer: a model idea never follows a store answer.
     */
    fun linkOptions(): List<Candidate> {
        val told = items.mapTo(LinkedHashSet()) { it.subject }
        return told.reversed().flatMap { from ->
            pack.linksOf(from).mapNotNull { link ->
                val forward = link.from == from
                val other = pack.subject(if (forward) link.to else link.from)?.takeIf { it.id !in told } ?: return@mapNotNull null
                Candidate("", other.title, phrase(link.kind, forward, other.title, language), other.title, ENTRY + other.id)
            }
        }.distinctBy { it.entry }.mapIndexed { index, option -> option.copy(id = "c${index + 1}") }
    }

    /** The offer of the next lesson of the course, or null. Its sentence is the hint after the done line. */
    fun nextLesson(): Candidate? = series?.run { next?.let { Candidate("c1", it.title, nextLine(it.title, language), it.title, StoreCalls.seriesEntry(course, it)) } }

    /** The words of the walk for its message in the chat. */
    fun text() = items.drop(start - 1).joinToString(" ") { it.sentence }

    /** The item [index] (from 1). */
    fun item(index: Int) = items[index - 1]

    /** The state field that the step [index] waits for, or null (A6). PackCheck keeps a wait only with a view that names it. */
    fun waits(index: Int): String? = item(index).step?.takeIf { it.wait }?.show?.let { pack.view(it.view)?.waits }

    /** The view that item [index] shows ([viewAt] of the companion). */
    fun viewAt(index: Int) = viewAt(pack, items, index)

    /** The record with one more told item, view, or link, written to the log (A9). */
    fun note(change: (StoreRecord) -> StoreRecord) { record = change(record); StoreLog.put(record) }

    companion object {
        /**
         * The items of [route] in [pack] (A5, A8): for each subject, the link item of its via (its claim card text), then its steps. Only ids of
         * the pack: a route of RouteCheck names no other id.
         */
        fun items(pack: StorePack, route: List<RouteCheck.Item>): List<Item> = route.flatMap { stop ->
            val subject = pack.subject(stop.subject) ?: return@flatMap emptyList()
            val link = stop.via?.let(pack::link)
            listOfNotNull(link?.let { Item(subject.id, null, it, pack.card(it.claimSubject, it.claim)?.text.orEmpty()) }) +
                subject.steps.map { Item(subject.id, it, null, it.text) }
        }

        /**
         * The items of the made lesson [plan] with the pictures and cards of [pack]. A sentence with no source belongs to the subject before it,
         * and a view that the pack does not hold is left out. The bet is the question of its step.
         */
        fun items(pack: StorePack, plan: LessonPlan, language: String): List<Item> {
            var subject = plan.steps.firstNotNullOfOrNull { it.subject }.orEmpty()
            return plan.steps.mapIndexed { index, step ->
                subject = step.subject ?: subject
                val view = step.view?.takeIf { pack.view(it) != null }
                val action = pack.subject(subject)?.steps?.find { it.id == step.step }?.show?.takeIf { it.view == view }?.action
                val ask = plan.bet?.takeIf { it.after == index + 1 }?.let { StorePack.Ask(it.spoken(language), it.right.text, "") }
                Item(subject, StorePack.Step(step.step.orEmpty(), step.say, step.say, step.cards.filter { pack.card(subject, it) != null },
                    view?.let { StorePack.Show(it, action) }, ask, wait = false), null, step.say)
            }
        }

        /**
         * The view that item [index] of [items] shows: the view of its step, else at the first item of a subject the first view of that subject
         * (its first step view, else its first view in the pack), so the picture and the title change with the subject. Else null: the stage keeps
         * the view before.
         */
        fun viewAt(pack: StorePack, items: List<Item>, index: Int): String? {
            val item = items[index - 1]
            item.step?.show?.view?.let { return it }
            if (index > 1 && items[index - 2].subject == item.subject) return null
            return firstView(pack, item.subject)
        }

        /** The view of the first step with a view of [subject], else the first view of the subject, or null. */
        fun firstView(pack: StorePack, subject: String): String? =
            pack.subject(subject)?.steps?.firstNotNullOfOrNull { it.show?.view } ?: pack.views.firstOrNull { it.subject == subject }?.id

        /** The entry of a store subject in an offer and in the routing views: never a catalog id, because a catalog id has no colon. */
        const val ENTRY = com.alpha.assistant.cloud.ChatToolReply.STORE

        /** The hint of the next lesson of a course, and the line after the last lesson of one. */
        fun nextLine(title: String, language: String) = if (language == "ru") "Следующий урок: $title." else "The next lesson: $title."
        fun courseDoneLine(title: String, language: String) =
            if (language == "ru") "Это был последний урок. Курс пройден: $title." else "That was the last lesson. The course is finished: $title."

        /** The line for a lesson of a course that the store did not give now. */
        fun lostLine(language: String) = if (language == "ru") "Урок сейчас не открылся. Попроси меня ещё раз." else "The lesson did not open now. Ask me again."

        /** The line at the start of a new lesson, the line for a store with no material, and the line before a ready lesson in place of a new one. */
        fun makingLine(language: String) = if (language == "ru") "Сейчас соберу урок. Подожди немного." else "I am making the lesson now. Wait a moment."
        fun missLine(language: String) = if (language == "ru") "Про это у меня пока нет проверенного материала, а выдумывать я не буду. Можно выбрать другую тему."
            else "I have no checked material on this yet, and I will not make it up. You can choose another theme."
        fun readyLine(language: String) = if (language == "ru") "Новый урок не получился, поэтому расскажу готовый." else "The new lesson did not work out, so here is a ready one."

        /** The line that ends a walk, and the answer to a continue command after its end, in [language]. */
        fun doneLine(language: String) = if (language == "ru") "На этом всё по этой теме." else "That is all on this topic."

        /** The offer phrase of a link of [kind] from the subject of the walk ([forward]) or to it, about [title], in [language] (A7). */
        fun phrase(kind: String, forward: Boolean, title: String, language: String): String {
            val ru = language == "ru"
            val text = when (kind) {
                "inside" -> if (ru) (if (forward) "Кстати, это находится внутри другого: %s." else "Кстати, внутри этого есть ещё кое-что: %s.")
                    else (if (forward) "By the way, this is inside something bigger: %s." else "By the way, there is something inside this: %s.")
                "explains" -> if (ru) (if (forward) "Кстати, это объясняет и другое: %s." else "Кстати, это объясняется вот чем: %s.")
                    else (if (forward) "By the way, this explains something else too: %s." else "By the way, this is explained by: %s.")
                "feeds" -> if (ru) (if (forward) "Кстати, от этого зависит другое: %s." else "Кстати, это зависит вот от чего: %s.")
                    else (if (forward) "By the way, something else depends on this: %s." else "By the way, this depends on: %s.")
                else -> if (ru) (if (forward) "Кстати, для этого нужно вот что: %s." else "Кстати, это нужно для другого: %s.")
                    else (if (forward) "By the way, this needs something: %s." else "By the way, something else needs this: %s.")
            }
            return text.format(title)
        }
    }
}
