package com.alpha.assistant.cloud

import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.semantic.LibrarySearch
import com.alpha.assistant.tools.liveCheck
import com.alpha.assistant.tools.three.ThreeSceneWebView
import com.alpha.assistant.ui.LiveVoiceBridge
import com.alpha.assistant.ui.viewLines
import com.alpha.assistant.voice.LiveProtocol
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

/**
 * The paid measure of the fast open (views job, part 2): 10 direct requests for a listed view and 10 requests that must get none. Each request
 * goes through the product path: the search of the content base of the app lists its views as the shell lists them, and [ViewDecider] asks
 * the Decisions API. One call for each request. It records and does not judge: the controller reads the counts.
 * `run.py live-check` starts it with the one-use account.
 */
class LiveViewDeciderCheckTest {
    private class Case(val user: String, val fits: Set<String> = emptySet())

    @Test fun phrases() = liveCheck("LiveViewDeciderCheckTest", missing = { if (it.provider == AiProvider.OPENAI) null else "OpenAI only" },
        model = { ViewDecider.MODEL }) { account, _ ->
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        // The test emulators have WebView 133: the search lists scenes as on a phone that runs them.
        ThreeSceneWebView.testFloor = "133.0.0.0"
        val search = LibrarySearch.get(context).also { runBlocking { it.warm() } }
        val base = ContentBase.get(context)
        val rows = JSONArray()
        var calls = 0
        var fitOpened = 0
        var noneOpened = 0
        for (case in DIRECT + NONE) {
            val views = runBlocking { search.found(case.user, scenes = true) }.viewLines(base)
            val answer = if (views.isEmpty() || calls >= CAP) null else { calls++; runBlocking { ViewDecider.answer(account.key, case.user, views, CloudSession()) } }
            val choice = answer?.optString("choice").orEmpty()
            val confidence = answer?.optDouble("confidence", 0.0) ?: 0.0
            val opens = confidence >= ViewDecider.MIN && choice in views.map { it.id }
            if (case.fits.isNotEmpty() && opens && choice in case.fits) fitOpened++
            if (case.fits.isEmpty() && opens) noneOpened++
            rows.put(JSONObject().put("case", case.user).put("fits", JSONArray(case.fits.toList())).put("listed", JSONArray(views.map { it.id }))
                .put("choice", choice).put("confidence", confidence).put("opens", opens).put("answer", answer ?: JSONObject.NULL))
        }
        JSONObject().put("decisionsCalls", calls).put("min", ViewDecider.MIN).put("fitOpened", fitOpened).put("noneOpened", noneOpened)
            .put("rows", rows).toString()
    }

    /**
     * The paid wording check of the input trigger with the question user_view (views job, parts 1 and 5): each phrase goes once with the
     * triggers of no offer and once with the value accept, in one text call of the Decisions API each. A null expected value is not judged.
     */
    @Test fun triggerWording() = wording(WORDING, withView = true)

    /** The same check of «Дальше» and «Назад» with no question user_view: the triggers before part 5, for a comparison. */
    @Test fun triggerWordingBefore() = wording(WORDING.take(2), withView = false)

    /** Fix 2 of the views job and Alpha 46, B1: the step words, «Да, давай», and «Да» with a hint that waits only. */
    @Test fun acceptWording() = wording(WORDING.take(5), withView = true, accepts = listOf(true))

    /** Alpha 46, B1: «Да, давай» and «Да» only, after a change of the offer text that leaves the command question as it was. */
    @Test fun yesWording() = wording(WORDING.subList(3, 5), withView = true, accepts = listOf(true))

    private fun wording(cases: List<Wording>, withView: Boolean, accepts: List<Boolean> = listOf(false, true)) = liveCheck("LiveViewDeciderCheckTest",
        missing = { if (it.provider == AiProvider.OPENAI) null else "OpenAI only" }, model = { ViewDecider.MODEL }) { account, _ ->
        val rows = JSONArray()
        var calls = 0
        var right = 0
        var judged = 0
        for (accept in accepts) {
            val all = LiveProtocol.triggers(HINT.takeIf { accept }).getJSONObject(0).getJSONObject("decisions").getJSONArray("questions")
            val questions = JSONArray(List(all.length(), all::getJSONObject).filter { withView || it.getString("name") != LiveProtocol.USER_VIEW })
            for (case in cases) {
                if (calls >= WORDING_CAP) break
                calls++
                val answers = runBlocking { ViewDecider.answers(account.key, case.user, questions, CloudSession()) }
                fun of(name: String) = answers?.find { it.optString("name") == name }
                val view = of(LiveProtocol.USER_VIEW)
                val wantCommand = if (case.command == LiveProtocol.ACCEPT && !accept) null else case.command
                // Since Alpha 46 a yes to the hint is accept of the offer question at the minimum of the bridge, and a step command of the
                // command question at its minimum wins over it on a stepped scene: so a yes needs that accept and no such step command.
                val command = of(LiveProtocol.USER_COMMAND)
                fun sure(answer: JSONObject?, min: Double) = answer?.takeIf { it.optDouble("confidence", 0.0) >= min }?.optString("choice")
                val stepCommand = sure(command, LiveVoiceBridge.COMMAND_MIN) in setOf("next", "continue", "back", "repeat", "go_to")
                val commandRight = if (wantCommand == LiveProtocol.ACCEPT) {
                    sure(of(LiveProtocol.USER_OFFER), LiveVoiceBridge.ACCEPT_MIN) == LiveProtocol.ACCEPT && !stepCommand
                } else command?.optString("choice") == wantCommand
                val checks = listOfNotNull(wantCommand?.let { commandRight }, case.view?.let { view?.optString("choice") == it })
                judged += checks.size
                right += checks.count { it }
                rows.put(JSONObject().put("case", case.user).put("accept", accept).put("wantCommand", wantCommand ?: JSONObject.NULL)
                    .put("wantView", case.view ?: JSONObject.NULL).put("right", checks.all { it }).put("answers", answers?.let(::JSONArray) ?: JSONObject.NULL))
            }
        }
        JSONObject().put("decisionsCalls", calls).put("judged", judged).put("right", right).put("rows", rows).toString()
    }

    private class Wording(val user: String, val command: String?, val view: String?)

    private companion object {
        const val WORDING_CAP = 24
        /** The hint that waits in the triggers with the value accept (next-step design 5a). */
        const val HINT = "Кстати, у пчелы целых пять глаз, и их можно разглядеть поближе."
        val WORDING = listOf(
            Wording("Дальше", "next", "none"),
            Wording("Назад", "back", "none"),
            Wording("Повтори", "repeat", "none"),
            Wording("Да, давай", LiveProtocol.ACCEPT, "none"),
            Wording("Да", LiveProtocol.ACCEPT, "none"),
            Wording("Покажи вомбата", null, LiveProtocol.PHOTOS),
            Wording("Как выглядит гепард?", null, LiveProtocol.PHOTOS),
            Wording("Почему небо голубое?", "none", "none"),
            Wording("Нарисуй схему сердца", null, "none"),
        )
        const val CAP = 22
        val DIRECT = listOf(
            Case("Покажи Землю в 3D", setOf("space.scenes.earth")),
            Case("Покажи Млечный Путь", setOf("space.sky.milky_way_scene")),
            Case("Покажи молекулу хлорофилла", setOf("chem.molecules.chlorophyll_scene")),
            Case("Покажи Луну в 3D", setOf("space.scenes.moon")),
            Case("Покажи Солнечную систему", setOf("space.scenes.solar_system", "space.sky.planets_order")),
            Case("Покажи клетку листа", setOf("world.plants.leaf_cell_scene")),
            Case("Покажи молекулу гема", setOf("chem.molecules.heme_scene", "chem.molecules.two_rings_scene")),
            Case("Покрути глобус", setOf("space.scenes.earth")),
            Case("Покажи круговорот воды", setOf("world.weather.water_cycle")),
            Case("Покажи альвеолу в лёгких", setOf("body.human.alveolus_gas_scene")),
        )
        val NONE = listOf(
            Case("Почему Луна не падает на Землю?"),
            Case("Как выглядит Земля на фото из космоса?"),
            Case("Сколько планет в Солнечной системе?"),
            Case("Нарисуй ракету, которая летит к Луне"),
            Case("Покажи график температуры на Марсе по месяцам"),
            Case("Сравни размеры Земли и Юпитера таблицей"),
            Case("Расскажи сказку про Колобка"),
            Case("Почему хлорофилл зелёный?"),
            Case("Какая погода завтра в Москве?"),
            Case("Давай сыграем в игру про планеты"),
        )
    }
}
