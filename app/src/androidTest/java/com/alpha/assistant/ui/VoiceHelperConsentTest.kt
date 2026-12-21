package com.alpha.assistant.ui

import androidx.test.core.app.ActivityScenario
import com.alpha.assistant.CloudTestActivity
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.NextIdeas
import com.alpha.assistant.cloud.NextStepDecider
import com.alpha.assistant.next.Candidate
import com.alpha.assistant.next.EventKind
import com.alpha.assistant.next.InterestProfile
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.semantic.LibraryEntry
import com.alpha.assistant.semantic.LibrarySearch
import com.alpha.assistant.semantic.testContentBase
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class VoiceHelperConsentTest {
    private val fixture = ShellFixture("voice-helper-consent")
    private val robot = ShellRobot("voice-helper-consent")
    private val ask = NextIdeas.ask
    private val decide = NextStepDecider.decide
    private val vectors = InterestProfile.vectors
    private val ideaKeys = CopyOnWriteArrayList<String>()
    private val decisionKeys = CopyOnWriteArrayList<String>()

    @Before fun script() {
        val base = testContentBase()
        ContentBase.use(base)
        LibrarySearch.use(LibrarySearch(base.entries.map(LibraryEntry::of), null, null, scenesRun = { true }))
        InterestProfile.vectors = { _, texts -> texts.map { floatArrayOf(1f, 0f) } }
        NextIdeas.ask = { key, _, _ -> ideaKeys += key; IDEAS }
        NextStepDecider.decide = { key, _, ids, _ -> decisionKeys += key; ids.take(1) }
    }

    @After fun remove() {
        try {
            fixture.remove()
            fixture.context.deleteDatabase("${fixture.store.databaseName}-interests.db")
        } finally {
            NextIdeas.ask = ask
            NextStepDecider.decide = decide
            InterestProfile.vectors = vectors
            ContentBase.use(null)
            LibrarySearch.use(null)
        }
    }

    @Test fun nonOpenAiAccountSkipsBothOfferCalls() = withAccount(AiProvider.ANTHROPIC, ANTHROPIC_KEY) { scenario, model ->
        assertTrue(await(ideas(scenario, model)).isEmpty())
        assertTrue(runBlocking { withContext(Dispatchers.Main) { model.nextOffer(WORDS, null, 0L, listOf(LINK)) } }.isEmpty())
        assertEquals(emptyList<String>(), ideaKeys)
        assertEquals(emptyList<String>(), decisionKeys)
    }

    @Test fun currentOpenAiAccountCanDispatchBothOfferCalls() = withAccount(AiProvider.OPENAI, OPENAI_KEY) { scenario, model ->
        assertEquals(listOf("Sky colors"), await(ideas(scenario, model)).map { it.first.topic })
        assertEquals(listOf(LINK), runBlocking { withContext(Dispatchers.Main) { model.nextOffer(WORDS, null, 0L, listOf(LINK)) } })
        assertEquals(listOf(OPENAI_KEY), ideaKeys)
        assertEquals(listOf(OPENAI_KEY), decisionKeys)
    }

    @Test fun accountRemovalCancelsIdeasBeforeDispatch() = withAccount(AiProvider.OPENAI, OPENAI_KEY) { scenario, model ->
        runBlocking {
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            InterestProfile.vectors = { _, texts ->
                entered.complete(Unit)
                release.await()
                texts.map { floatArrayOf(1f, 0f) }
            }
            val writer = launch { model.interests.record(EventKind.VIEW, "Color") }
            try {
                withTimeout(5_000) { entered.await() }
                val pending = ideas(scenario, model)
                scenario.onActivity { model.clearKey() }
                withTimeout(5_000) { pending.join() }
                assertTrue(pending.isCancelled)
                assertEquals(emptyList<String>(), ideaKeys)
            } finally {
                release.complete(Unit)
                writer.join()
            }
        }
        robot.waitUntil { model.keyStatus == KeyStatus.Missing }
    }

    @Test fun providerRotationCancelsDecisionThatWaitsForIdeas() = withAccount(AiProvider.OPENAI, OPENAI_KEY) { scenario, model ->
        runBlocking {
            val result = CompletableDeferred<List<Pair<NextIdeas.Idea, String?>>>()
            val entered = CompletableDeferred<Unit>()
            val pendingIdeas = async(start = CoroutineStart.LAZY) {
                entered.complete(Unit)
                result.await()
            }
            val pending = async(Dispatchers.Main) { model.nextOffer(WORDS, pendingIdeas, 0L) }
            try {
                withTimeout(5_000) { entered.await() }
                rotate(scenario, AiProvider.ANTHROPIC, ANTHROPIC_KEY)
                result.complete(listOf(NextIdeas.Idea("Sky colors", "A rainbow splits light.", "Show a rainbow.") to null))
                withTimeout(5_000) { pending.join() }
                assertTrue(pending.isCancelled)
                assertEquals(emptyList<String>(), decisionKeys)
            } finally {
                result.cancel()
                pendingIdeas.cancel()
                pending.cancel()
            }
        }
    }

    @Test fun savingSameKeyDiscardsLateIdeaReply() = withAccount(AiProvider.OPENAI, OPENAI_KEY) { scenario, model ->
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        NextIdeas.ask = { key, _, _ ->
            ideaKeys += key
            withContext(NonCancellable) {
                entered.complete(Unit)
                release.await()
                IDEAS
            }
        }
        val pending = ideas(scenario, model)
        try {
            await(entered)
            rotate(scenario, AiProvider.OPENAI, OPENAI_KEY)
        } finally {
            release.complete(Unit)
        }
        runBlocking { withTimeout(5_000) { pending.join() } }
        assertTrue(pending.isCancelled || await(pending).isEmpty())
        assertEquals(listOf("Sky colors"), await(ideas(scenario, model)).map { it.first.topic })
        assertEquals(listOf(OPENAI_KEY, OPENAI_KEY), ideaKeys)
    }

    private fun withAccount(provider: AiProvider, key: String, test: (ActivityScenario<CloudTestActivity>, ShellViewModel) -> Unit) {
        check(fixture.keys.save(key, provider).isSuccess)
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            val model = checkNotNull(fixture.model)
            robot.waitUntil { model.accountProvider == provider }
            test(scenario, model)
        }
    }

    private fun ideas(scenario: ActivityScenario<CloudTestActivity>, model: ShellViewModel): Deferred<List<Pair<NextIdeas.Idea, String?>>> {
        lateinit var pending: Deferred<List<Pair<NextIdeas.Idea, String?>>>
        scenario.onActivity { pending = model.startIdeas(WORDS, null, false, 0L) }
        return pending
    }

    private fun rotate(scenario: ActivityScenario<CloudTestActivity>, provider: AiProvider, key: String) {
        val saved = CompletableDeferred<Boolean>()
        scenario.onActivity { checkNotNull(fixture.model).saveKey(key, provider) { saved.complete(it) } }
        assertTrue(await(saved))
    }

    private fun <T> await(result: Deferred<T>): T = runBlocking { withTimeout(10_000) { result.await() } }

    private companion object {
        const val WORDS = "Why is the sky blue?"
        const val OPENAI_KEY = "sk-alpha-test-only"
        const val ANTHROPIC_KEY = "sk-ant-api03-alpha-test-only"
        const val IDEAS = """{"ideas":[{"topic":"Sky colors","sentence":"A rainbow splits light.","request":"Show a rainbow."}]}"""
        val LINK = Candidate("link", "Sky colors", "A rainbow splits light.", "Show a rainbow.", null)
    }
}
