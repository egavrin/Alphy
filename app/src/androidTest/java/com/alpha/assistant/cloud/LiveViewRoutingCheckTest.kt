package com.alpha.assistant.cloud

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.data.MessageProvenance
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.semantic.LibraryFound
import com.alpha.assistant.semantic.LibrarySearch
import com.alpha.assistant.tools.liveChatModel
import com.alpha.assistant.tools.liveCheck
import com.alpha.assistant.ui.viewLines
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

/**
 * The paid check of the routing text of the stored views (views plan R5 and the routing time of R9). Each request goes through the product path:
 * the search of the content base of the app lists its views, and `CloudChatProvider` sends the routing call of a voice screen with them.
 * [views] runs 20 requests that a listed view fits and 20 that no view fits, two runs each. [routingTime] sends 15 questions with and with no
 * views, in pairs, and records the time of each call. It records and does not judge: the controller reads the table.
 * `run.py live-check` starts each method with the one-use account.
 */
class LiveViewRoutingCheckTest {
    /** Two requests of each group, one run: a check of the method before the paid batch. */
    @Test fun smoke() = check(FIT.take(2) + NONE.take(2), 1)
    @Test fun views() = check(FIT + NONE, 2)
    /** The last requests of [NONE]: the run of [views] on 2026-12-02 reached its cap before them. */
    @Test fun rest() = check(NONE.takeLast(3), 2)

    @Test fun routingTime() = liveCheck("LiveViewRoutingCheckTest", missing = { null }, model = { it.liveChatModel() }) { account, model ->
        var calls = 0
        val provider = CloudChatProvider({ account }, Endpoints.PRODUCTION, chatModel = { checkNotNull(model) }, onHttpCall = { calls++ })
        val search = search()
        val rows = JSONArray()
        // Questions with listed views: with no view listed, the two requests are the same.
        for ((index, case) in TIMED.withIndex()) {
            val views = views(search, case.user)
            // The order changes from pair to pair, so a slow minute of the provider falls on both sides.
            val order = if (index % 2 == 0) listOf(false, true) else listOf(true, false)
            for (withViews in order) {
                if (calls >= TIME_CAP - 1) break
                val shown = if (withViews) views.second else emptyList()
                val start = SystemClock.elapsedRealtime()
                val (decision, failure) = route(provider, account, case.user, shown)
                rows.put(JSONObject().put("case", case.user).put("views", withViews).put("listed", shown.size)
                    .put("ms", SystemClock.elapsedRealtime() - start).put("kind", decision?.kind ?: JSONObject.NULL)
                    .put("view", decision?.view ?: JSONObject.NULL).put("failure", failure ?: JSONObject.NULL))
            }
        }
        JSONObject().put("httpCalls", calls).put("rows", rows).toString()
    }

    /** [fits] are the ids that fit the request. An empty set means that no view fits it. */
    private class Case(val user: String, val fits: Set<String> = emptySet())

    private fun search(): LibrarySearch {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        return LibrarySearch.get(context).also { runBlocking { it.warm() } }
    }

    /** The views of [user] as the shell lists them: the search of the request, its views, and their host lines. */
    private fun views(search: LibrarySearch, user: String): Pair<LibraryFound, List<ChatToolReply.StoredView>> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val found = runBlocking { search.found(user, scenes = true) }
        return found to found.viewLines(ContentBase.get(context))
    }

    /** One routing call of a spoken request as ShellViewModel sends it with no shown screen, and its decision or its failure code. */
    private fun route(provider: CloudChatProvider, account: com.alpha.assistant.cloud.AiAccount, user: String,
        views: List<ChatToolReply.StoredView>): Pair<ChatToolReply.Decision?, String?> {
        val turn = CloudTurn("user", user)
        val instructions = ChatToolReply.instructions(available = true)
        val request = CloudRequest(listOf(turn), false, instructions, chatDecision = true, voiceScreen = true, views = views,
            spokenContext = emptyList(), allowChatImage = true, allowDevicePlan = true, allowMemoryFact = true,
            decisionContext = ChatDecisionContext(turn, emptyList(), instructions, MessageProvenance.CLEAN))
        val events = mutableListOf<CloudEvent>()
        val failure = runCatching { runBlocking { provider.respond(account.key, request, CloudSession()) { events += it } } }.exceptionOrNull()
        val decision = (events.lastOrNull { it is CloudEvent.RoundComplete } as? CloudEvent.RoundComplete)?.let {
            runCatching { ChatToolReply.decode(it.text, allowScreen = true, views = views.mapTo(HashSet()) { view -> view.id }) }.getOrNull()
        }
        return decision to ((failure as? CloudFailure)?.code ?: failure?.javaClass?.simpleName)
    }

    private fun check(cases: List<Case>, runs: Int) = liveCheck("LiveViewRoutingCheckTest", missing = { null }, model = { it.liveChatModel() }) { account, model ->
        var calls = 0
        val provider = CloudChatProvider({ account }, Endpoints.PRODUCTION, chatModel = { checkNotNull(model) }, onHttpCall = { calls++ })
        val search = search()
        val rows = JSONArray()
        var fitPass = 0
        var fitListed = 0
        var fitRows = 0
        var noneNamed = 0
        var unlisted = 0
        var source = ""
        for (case in cases) {
            val (found, views) = views(search, case.user)
            source = found.source
            val listed = views.map { it.id }
            repeat(runs) { run ->
                // A run can take a correction call, so the check stops one call before the cap.
                if (calls >= CAP - 1) return@repeat
                val before = ChatToolReply.unlistedViews.get()
                val (decision, failure) = route(provider, account, case.user, views)
                val named = ChatToolReply.unlistedViews.get() - before
                unlisted += named
                val view = decision?.view.orEmpty()
                val pass = if (case.fits.isEmpty()) named == 0 else decision?.kind == "screen" && view in case.fits && named == 0
                if (case.fits.isNotEmpty()) {
                    fitRows++
                    if (case.fits.any(listed::contains)) fitListed++
                    if (pass) fitPass++
                } else if (view.isNotEmpty()) noneNamed++
                rows.put(JSONObject().put("case", case.user).put("run", run + 1).put("fits", JSONArray(case.fits.toList()))
                    .put("listed", JSONArray(listed)).put("kind", decision?.kind ?: JSONObject.NULL).put("view", view)
                    .put("family", decision?.family ?: JSONObject.NULL).put("text", decision?.text ?: JSONObject.NULL)
                    .put("unlisted", named).put("pass", pass).put("failure", failure ?: JSONObject.NULL))
            }
        }
        JSONObject().put("httpCalls", calls).put("search", source).put("fitRows", fitRows).put("fitListed", fitListed)
            .put("fitPass", fitPass).put("noneNamedAView", noneNamed).put("unlisted", unlisted).put("rows", rows).toString()
    }

    private companion object {
        const val CAP = 90
        const val TIME_CAP = 36
        const val EARTH = "space.scenes.earth"
        const val MOON = "space.scenes.moon"
        const val SOLAR = "space.scenes.solar_system"
        const val ORDER = "space.sky.planets_order"
        /** Direct requests that a view fits: ten for the scenes and ten for the ready screens. */
        val FIT = listOf(
            Case("Покажи Землю в 3D", setOf(EARTH)),
            Case("Покрути глобус", setOf(EARTH)),
            Case("Хочу посмотреть на Землю со всех сторон", setOf(EARTH)),
            Case("Покажи ночную сторону Земли", setOf(EARTH)),
            Case("Покажи Луну в 3D", setOf(MOON)),
            Case("Покажи обратную сторону Луны", setOf(MOON)),
            Case("Хочу покрутить Луну пальцем", setOf(MOON)),
            Case("Покажи Солнечную систему", setOf(SOLAR, ORDER)),
            Case("Покажи, как планеты летают вокруг Солнца", setOf(SOLAR)),
            Case("Покажи планеты в 3D", setOf(SOLAR)),
            Case("Покажи фазы Луны", setOf("space.sky.moon_phases")),
            Case("Как сменяются день и ночь?", setOf("space.sky.day_night_turn", EARTH)),
            Case("Покажи круговорот воды", setOf("world.weather.water_cycle")),
            Case("Как растёт лягушка?", setOf("world.animals.frog_growth")),
            Case("Как растёт бабочка?", setOf("world.animals.butterfly_growth")),
            Case("Покажи путь хлеба от поля до магазина", setOf("world.food.bread_path")),
            Case("Как дышат лёгкие?", setOf("body.human.breath_lungs")),
            Case("Покажи, как правильно мыть руки", setOf("body.outside.wash_hands")),
            Case("Покажи сказку про репку", setOf("ru.tales.turnip_pull")),
            Case("Покажи планеты по порядку", setOf(ORDER, SOLAR)),
        )
        /** Requests that the search can list views for, while no view fits: a real look, a fact, a chart, a picture, or another subject. */
        val NONE = listOf(
            Case("Как выглядит Земля на фото из космоса?"),
            Case("Сколько лет Луне?"),
            Case("Почему Луна не падает на Землю?"),
            Case("Покажи график температуры на Марсе по месяцам"),
            Case("Нарисуй ракету, которая летит к Луне"),
            Case("Сравни размеры Земли и Юпитера таблицей"),
            Case("Как выглядит лягушка?"),
            Case("Сколько ног у бабочки?"),
            Case("Кто такой Колобок?"),
            Case("Покажи фото свежего хлеба"),
            Case("Почему небо голубое?"),
            Case("Как работает сердце?"),
            Case("Сколько будет семь умножить на восемь?"),
            Case("Нарисуй кота-космонавта"),
            Case("Какая погода завтра в Москве?"),
            Case("Покажи, как извергается вулкан"),
            Case("Сколько планет в Солнечной системе?"),
            Case("Как выглядит Сатурн на снимках телескопа?"),
            Case("Покажи, как устроен компьютер"),
            Case("Почему у жирафа длинная шея?"),
        )
        /**
         * The questions of the routing time: 8 that a view fits and 7 that no view fits. Each had a decision with no failure in both runs of
         * [views] on 2026-12-02, so no question takes a search call.
         */
        val TIMED get() = FIT.take(8) + NONE.subList(1, 8)
    }
}
