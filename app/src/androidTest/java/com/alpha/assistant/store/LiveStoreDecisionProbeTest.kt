package com.alpha.assistant.store

import android.util.Base64
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.ChatDecisionContext
import com.alpha.assistant.cloud.ChatToolReply
import com.alpha.assistant.cloud.CloudChatProvider
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudFailure
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.cloud.CloudTurn
import com.alpha.assistant.cloud.Endpoints
import com.alpha.assistant.data.MessageProvenance
import com.alpha.assistant.tools.liveChatModel
import com.alpha.assistant.tools.liveCheck
import com.alpha.assistant.ui.StoreWalk
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

/**
 * The paid probe of the store decisions (A5, A8): each question gets its pack from the store, then the routing call of a spoken request with
 * the store views, through the product path, with the chat model of the account and no voice. A subject decision gets its retell call, and a
 * lesson its route call (with its repair). The result is a table of the decisions; the probe records and does not judge.
 *
 * Arguments: `storeQuestions`, the questions as base64url of UTF-8 lines (default: the bridge questions), and `storeAddress`, the base of a real
 * store (default: the fake store of the bridges on loopback), with `storeKey`, its access key. `run.py live-check --extra KEY=VALUE` passes them. It stops at [CAP] HTTP calls.
 */
class LiveStoreDecisionProbeTest {
    @Test fun decisions() = liveCheck("LiveStoreDecisionProbeTest", missing = { null }, model = { it.liveChatModel() }) { account, model ->
        val arguments = InstrumentationRegistry.getArguments()
        val questions = arguments.getString("storeQuestions")?.let { String(Base64.decode(it, Base64.URL_SAFE or Base64.NO_WRAP)) }
            ?.lines()?.map(String::trim)?.filter(String::isNotEmpty) ?: QUESTIONS
        val fake = if (arguments.getString("storeAddress") == null) StoreFixtures.FakeStore() else null
        try {
            val base = checkNotNull(StoreAddress.base(arguments.getString("storeAddress") ?: checkNotNull(fake).base)) { "The store address is refused" }
            val cache = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "store-probe")
            val client = ContentStoreClient(base, cache) { arguments.getString("storeKey") }
            var calls = 0
            val provider = CloudChatProvider({ account }, Endpoints.PRODUCTION, chatModel = { checkNotNull(model) }, onHttpCall = { calls++ })
            val rows = JSONArray()
            for (question in questions) {
                val row = JSONObject().put("question", question)
                rows.put(row)
                // A question can take a routing call, two route calls, and one retell call.
                if (calls > CAP - 4) { row.put("failure", "cap"); continue }
                val language = if (question.any { Character.UnicodeBlock.of(it) == Character.UnicodeBlock.CYRILLIC }) "ru" else "en"
                val started = System.currentTimeMillis()
                val checked = runBlocking { client.pack(question, language) }?.let(PackCheck::check)
                row.put("packMs", System.currentTimeMillis() - started).put("packFailure", client.lastFailure ?: JSONObject.NULL)
                val pack = checked?.first ?: StorePack.EMPTY
                val views = StoreCalls.views(pack)
                row.put("listed", JSONArray(views.map { it.id })).put("dropped", checked?.second?.toString() ?: JSONObject.NULL)
                // The request of a spoken turn as ShellViewModel sends it, with the store views and no search.
                val turn = CloudTurn("user", question)
                val instructions = ChatToolReply.instructions(available = true)
                val request = CloudRequest(listOf(turn), false, instructions, chatDecision = true, voiceScreen = true, views = views,
                    spokenContext = emptyList(), allowChatImage = true, allowDevicePlan = true, allowMemoryFact = true,
                    decisionContext = ChatDecisionContext(turn, emptyList(), instructions, MessageProvenance.CLEAN))
                val events = mutableListOf<CloudEvent>()
                val failure = runCatching { runBlocking { provider.respond(account.key, request, CloudSession(priority = true)) { events += it } } }.exceptionOrNull()
                val decision = (events.lastOrNull { it is CloudEvent.RoundComplete } as? CloudEvent.RoundComplete)?.let {
                    runCatching { ChatToolReply.decode(it.text, allowScreen = true, views = views.mapTo(HashSet()) { view -> view.id }) }.getOrNull()
                }
                row.put("kind", decision?.kind ?: JSONObject.NULL).put("view", decision?.view ?: JSONObject.NULL).put("text", decision?.text ?: JSONObject.NULL)
                    .put("failure", (failure as? CloudFailure)?.code ?: failure?.javaClass?.simpleName ?: JSONObject.NULL)
                val view = decision?.view.orEmpty()
                if (pack.subjects.isEmpty() || !(view.startsWith(ChatToolReply.STORE) || view == ChatToolReply.LESSON)) continue
                var routeCalls = 0
                val route = if (view == ChatToolReply.LESSON) runBlocking {
                    StoreCalls.route(provider, account.key, question, pack, CloudSession(priority = true), calls = { routeCalls = it })
                } else null
                row.put("routeCalls", routeCalls).put("route", route?.first?.let { JSONArray(it.map { item -> "${item.subject}<${item.via}" }) } ?: JSONObject.NULL)
                    .put("routeFaults", route?.second ?: if (view == ChatToolReply.LESSON) 2 else 0)
                val subject = view.removePrefix(ChatToolReply.STORE).takeIf { pack.subject(it) != null } ?: pack.subjects.first().id
                val items = StoreWalk.items(pack, route?.first ?: listOf(RouteCheck.Item(subject, null)))
                val told = runBlocking { StoreCalls.retell(provider, account.key, items.map { it.sentence }, "", language, CloudSession(priority = true)) }
                row.put("retold", told != null).put("told", told?.let(::JSONArray) ?: JSONObject.NULL)
            }
            JSONObject().put("httpCalls", calls).put("rows", rows).toString()
        } finally { fake?.close() }
    }

    private companion object {
        const val CAP = 40
        val QUESTIONS = listOf("Почему арочный мост не падает?", "Научи меня по шагам, как устроены мосты", "Как держится вантовый мост?",
            "Какая сегодня погода?")
    }
}
