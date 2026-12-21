package com.alpha.assistant.memory

import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.ui.VisibleSemanticRuntime
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Android workflows with the real Keystore, on-device model and a database reopened across each decision. */
class MemorySuggestionPolicyWorkflowTest {
    @get:Rule val visible = VisibleSemanticRuntime()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "intake-${UUID.randomUUID()}.db"
    private val spanish = "I started learning Spanish and want to study three times a week."
    private val account = MemoryRecipient(AiProvider.OPENAI, "fixture")
    private val project = "We decided to use two reviews for the Harbor project."
    private fun <T> open(action: MemoryStore.() -> T) = MemoryStore(context,name).use(action)
    private fun MemoryStore.policy(area: MemoryArea, mode: RememberMode): SuggestionBook {
        val rules = suggestionBook().rules
        return changeSuggestions(rules.copy(modes = rules.modes + (area to mode)))
    }
    private fun MemoryStore.submit(text: String, area: MemoryArea, chat: String = "chat") =
        receiveSuggestions(suggestionBook().rules.version, chat, text,
            listOf(MemoryProposal(text, area, AiProvider.OPENAI)), { true })
    private fun rejection(block: () -> Unit) {
        try { block(); fail("Expected the old decision to be stale.") }
        catch (_: MemoryRequestInvalidatedException) { }
        catch (_: MemoryStoreException) { }
    }
    @After fun clean() { context.deleteDatabase(name) }

    @Test fun defaultsPolicyIsolationAndDismissalSurviveReopens() {
        val first = open {
            for (area in MemoryArea.entries.filterNot { it == MemoryArea.INBOX })
                assertEquals(RememberMode.SUGGEST, suggestionBook().rules.mode(area))
            policy(MemoryArea.LEARNING, RememberMode.AUTOMATIC)
            policy(MemoryArea.WORK, RememberMode.MANUAL)
            submit(project, MemoryArea.WORK)
            assertTrue(list().isEmpty())
            submit(spanish, MemoryArea.LEARNING)
            submit(spanish, MemoryArea.LEARNING)
            assertEquals(1, list().size)
            val note = list().single()
            assertFalse(note.cloudEligible)
            assertFalse(note.reviewable)
            assertTrue(note.details.inferred)
            assertEquals(Origin.MESSAGE,note.details.origin)
            assertNull(note.details.commitment)
            assertTrue(records(MemoryAccess(purpose = LocalPurpose.FOLLOW_UP)).isEmpty())
            val first = suggestionBook().recent.single()
            assertEquals(note.id, first.record?.id)
            first
        }
        open {
            assertEquals(RememberMode.MANUAL,suggestionBook().rules.mode(MemoryArea.WORK))
            undoSuggestion(first)
            assertTrue(list().isEmpty())
            submit(spanish,MemoryArea.LEARNING)
            assertTrue(list().isEmpty())
            assertTrue(suggestionBook().pending.isEmpty())
            val preference = "I prefer quiet mornings."
            val item = submit(preference,MemoryArea.ME).pending.single()
            dismissSuggestion(item)
            assertTrue(submit(preference,MemoryArea.ME).pending.isEmpty())
        }
    }

    @Test fun aPolicyChangeCannotAuthorizeAnOldTurnOrAcceptAPendingDraft() {
        val pending = open { submit(spanish, MemoryArea.LEARNING).pending.single() }
        val rules = open { suggestionBook().rules }
        open { policy(MemoryArea.LEARNING, RememberMode.AUTOMATIC) }
        open {
            assertTrue(list().isEmpty())
            assertEquals(pending, suggestionBook().pending.single())
            rejection { changeSuggestions(rules) }
            rejection { receiveSuggestions(rules.version, "chat", project,
                listOf(MemoryProposal(project,MemoryArea.WORK,AiProvider.OPENAI)), {true}) }
            policy(MemoryArea.LEARNING, RememberMode.MANUAL)
            assertTrue(suggestionBook().pending.isEmpty())
            rejection { acceptSuggestion(pending, pending.text, pending.area) }
            assertTrue(list().isEmpty())
        }
    }

    @Test fun replacementNeedsReviewAndCannotOverwriteAConcurrentEdit() {
        val a = "I live in Helsinki."
        val b = "I now live in Madrid."
        val c = "I now live in London."
        val original = open {
            policy(MemoryArea.LIFE, RememberMode.AUTOMATIC)
            submit(a,MemoryArea.LIFE)
            list().single()
        }
        val changed = open { submit(b,MemoryArea.LIFE).pending.single() }
        assertEquals(original.id,changed.previous?.id)
        open {
            assertEquals(original,list().single())
            acceptSuggestion(changed,b,MemoryArea.LIFE)
            val updated = list().single()
            assertEquals(original.id,updated.id)
            assertEquals(2L,updated.revision)
            assertEquals(b,updated.text)
            val third = submit(c,MemoryArea.LIFE).pending.single()
            edit(updated.id,updated.revision,"I live in Paris.")
            rejection { acceptSuggestion(third,c,MemoryArea.LIFE) }
            assertEquals("I live in Paris.",list().single().text)
        }
    }

    @Test fun sourceDeletionScopedCancellationAndNewerEditsWin() {
        open {
            val item = submit(spanish,MemoryArea.LEARNING).pending.single()
            dropChatSuggestions("chat")
            assertTrue(suggestionBook().pending.isEmpty())
            rejection { acceptSuggestion(item,item.text,item.area) }
            policy(MemoryArea.WORK,RememberMode.AUTOMATIC)
            val rules = suggestionBook().rules
            rejection { receiveSuggestions(rules.version,"other",project,
                listOf(MemoryProposal(project,MemoryArea.WORK,AiProvider.OPENAI)), { false }) }
            assertTrue(list().isEmpty())
            val saved = submit(project,MemoryArea.WORK).recent.single()
            val record = checkNotNull(saved.record)
            edit(record.id,record.revision,"New decision")
            rejection { undoSuggestion(saved) }
            assertEquals("New decision", list().single().text)
            assertTrue(suggestionBook().recent.isEmpty())
        }
    }

    @Test fun exactSentencesOnlyNoKeyMaterialNoFabricationNoCloudAccessInheritance() {
        open {
            policy(MemoryArea.LEARNING,RememberMode.AUTOMATIC)
            changeCloudRule(cloudRules().version,MemoryArea.LEARNING,null,CloudRule(CloudMode.AUTOMATIC,account),account)
            val policy=suggestionBook().rules
            val blocked = listOf("I might study Spanish.", "I study Spanish today.", "Do I study Spanish?",
                "I study Spanish. My password is water.", "My API key is abcdefg. I study Spanish.",
                "Translate: I study Spanish.", "Я учу английский только сегодня.", "Если я начну изучать испанский.",
                "My bank card is 4321 4321 4321 4321.", "Я не хочу, чтобы ты это запоминал. Я изучаю немецкий.",
                "I study at a new school. Please don't remember this.", "I don't study Spanish anymore.")
            for (text in blocked) {
                val book=receiveSuggestions(policy.version,"chat",text,listOf(MemoryProposal(text,MemoryArea.LEARNING,AiProvider.OPENAI)),{true})
                assertTrue(text,book.pending.isEmpty() && book.recent.isEmpty())
            }
            receiveSuggestions(policy.version,"chat","My coworker told me that I study Spanish.",
                listOf(MemoryProposal("I study Spanish.",MemoryArea.LEARNING,AiProvider.OPENAI)),{true})
            receiveSuggestions(policy.version,"chat",spanish,
                listOf(MemoryProposal(project,MemoryArea.WORK,AiProvider.OPENAI)),{true})
            receiveSuggestions(policy.version,"chat",project,
                listOf(MemoryProposal(project,MemoryArea.LEARNING,AiProvider.OPENAI)),{true})
            assertTrue(suggestionBook().pending.isEmpty() && list().isEmpty())
            submit(spanish,MemoryArea.LEARNING)
            assertEquals(spanish,list().single().text)
            assertFalse(cloudRules().permitted(list().single(),account,tool=true))
        }
    }

    @Test fun onDeviceModelProposesDurableEnglishAndRussianStatementsAndSkipsInstructions() = runBlocking {
        val examples = listOf(
            "I prefer quiet mornings." to MemoryArea.ME,
            "У меня аллергия на арахис." to MemoryArea.HEALTH,
            "My sister lives in Oslo." to MemoryArea.PEOPLE,
            "Я начал изучать испанский и хочу заниматься три раза в неделю." to MemoryArea.LEARNING,
            project to MemoryArea.WORK,
            "Мой бюджет на продукты составляет 300 евро в месяц." to MemoryArea.FINANCES,
            "I live in Edinburgh." to MemoryArea.LIFE,
        )
        val book = open { suggestionBook() }
        for ((text, area) in examples) {
            val matches = localProposals(context,text,book.rules)
            assertEquals(text,listOf(area),matches.map { it.area })
            assertEquals(text,matches.single().text)
            assertTrue(matches.single().device)
        }
        assertTrue(localProposals(context,"How can I study Spanish?",book.rules).isEmpty())
        assertTrue(localProposals(context,"Я сегодня на работе.",book.rules).isEmpty())
        assertTrue(localProposals(context,"I like to swim. Do not remember this.",book.rules).isEmpty())
    }

    @Test fun anAutomaticChoiceForEachAreaStoresOnlyMatchingFactsAndNeverCreatesActions() {
        val examples = linkedMapOf(
            MemoryArea.ME to "I prefer quiet mornings.",
            MemoryArea.HEALTH to "У меня аллергия на арахис.",
            MemoryArea.PEOPLE to "My sister lives in Oslo.",
            MemoryArea.LEARNING to spanish,
            MemoryArea.WORK to project,
            MemoryArea.FINANCES to "Мой бюджет на продукты составляет 300 евро в месяц.",
            MemoryArea.LIFE to "I live in Edinburgh.",
        )
        for ((area,text) in examples) open {
            val rules = policy(area,RememberMode.AUTOMATIC).rules
            val note = receiveSuggestions(rules.version,"chat",text,listOf(
                MemoryProposal(text,area),MemoryProposal(text,area,AiProvider.OPENAI))) { true }
            val saved = note.recent.first()
            assertTrue(saved.proposal.device)
            assertEquals(AiProvider.OPENAI,saved.proposal.provider)
            assertEquals(text,saved.record?.text)
            assertEquals(area,saved.record?.details?.area)
        }
        open {
            assertEquals(examples,list().associate { it.details.area to it.text })
            assertTrue(list().all { it.details.inferred && !it.details.confirmed && !it.cloudEligible && !it.reviewable })
            listOf(LocalPurpose.REMINDER,LocalPurpose.FOLLOW_UP,LocalPurpose.CLOUD,LocalPurpose.REVIEW).forEach {
                assertTrue(records(MemoryAccess(purpose = it)).isEmpty())
            }
        }
    }

    @Test fun conflictingStatementsInTheSameTurnCannotBecomeTwoAutomaticFacts() {
        val london = "I live in London."
        val oslo = "I live in Oslo."
        val area = MemoryArea.LIFE
        open {
            val rules = policy(area,RememberMode.AUTOMATIC).rules
            val pending = receiveSuggestions(rules.version,"chat","$london $oslo",
                listOf(MemoryProposal(london,area),MemoryProposal(oslo,area,AiProvider.OPENAI))) { true }
            assertTrue(list().isEmpty())
            assertEquals(2,pending.pending.size)
            val one = pending.pending.first { it.text == london }
            val stale = pending.pending.first { it.text == oslo }
            acceptSuggestion(one,london,area)
            rejection { acceptSuggestion(stale,oslo,area) }
            val comparison = suggestionBook().pending.single()
            assertEquals(list().single().id,comparison.previous?.id)
            acceptSuggestion(comparison,oslo,area)
            assertEquals(oslo,list().single().text)
        }
    }

    @Test fun explicitSavesAndDeletionRetireMatchingPendingExcerptsAndStopResurrection() {
        val text = "I prefer quiet mornings."
        val first = open {
            val pending = submit(text,MemoryArea.ME).pending.single()
            val explicit = saveExplicitFact(text)
            assertTrue(suggestionBook().pending.isEmpty())
            delete(explicit.id,explicit.revision)
            pending
        }
        open {
            rejection { acceptSuggestion(first,text,MemoryArea.ME) }
            assertTrue(suggestionBook().pending.isEmpty())
            policy(MemoryArea.ME,RememberMode.AUTOMATIC)
            submit(text.uppercase(),MemoryArea.ME)
            assertTrue(list().isEmpty())
        }
    }

    @Test fun oneOffRequestsAndPrivacyObjectionsCannotBecomeAutomaticFacts() {
        open {
            changeSuggestions(RememberRules(modes = MemoryArea.entries.filterNot { it == MemoryArea.INBOX }
                .associateWith { RememberMode.AUTOMATIC }))
            val examples = listOf(
                "My work question is about this bug." to MemoryArea.WORK,
                "Я на работе." to MemoryArea.WORK,
                "I finished the work report." to MemoryArea.WORK,
                "My sister sent me a link." to MemoryArea.PEOPLE,
                "My mother said ‘I study Spanish.’" to MemoryArea.PEOPLE,
                "I used to study Spanish." to MemoryArea.LEARNING,
                "I wonder if I like my new job." to MemoryArea.WORK,
                "Мой рейс задержан." to MemoryArea.LIFE,
                "Я только что прочитал новость о здоровье." to MemoryArea.HEALTH,
            )
            for ((text, area) in examples) {
                val after = submit(text,area)
                assertTrue(text,after.recent.isEmpty())
                assertTrue(text,after.pending.isEmpty())
            }
            for (ending in listOf("Keep this private.","Don't store it.","Do not add this to memory.",
                "Не добавляй это в память.","Оставь это между нами.","Ничего не запоминай.")) {
                val turn = "$spanish $ending"
                val after = receiveSuggestions(suggestionBook().rules.version,"chat",turn,
                    listOf(MemoryProposal(spanish,MemoryArea.LEARNING,AiProvider.OPENAI))) { true }
                assertTrue(ending,after.recent.isEmpty() && after.pending.isEmpty())
            }
            assertTrue(list().isEmpty())
        }
    }

    @Test fun semanticDiscoveryCanSelectAnAreaWithoutAKeywordButCannotAutoSaveAnAmbiguousStatement() = runBlocking {
        val rules = open { changeSuggestions(RememberRules(modes = MemoryArea.entries.filterNot { it == MemoryArea.INBOX }
            .associateWith { RememberMode.AUTOMATIC })).rules }
        val text = "I speak three languages fluently."
        assertNull(statements(text).single().area)
        val proposals = localProposals(context,text,rules)
        val ranks = rankSuggestionAreas(context,text).map { it.item to it.score }
        assertEquals(ranks.toString(),1,proposals.size)
        val proposal = proposals.single()
        assertTrue(proposal.area in setOf(MemoryArea.ME,MemoryArea.LEARNING))
        open {
            val result = receiveSuggestions(rules.version,"conversation",text,proposals) { true }
            assertEquals(proposal,result.pending.single().proposal)
            assertTrue(list().isEmpty())
            acceptSuggestion(result.pending.single(),text,MemoryArea.ME)
            assertEquals(text,list().single().text)
        }
    }

    @Test fun commonPersonalFactsWorkAcrossRussianAndEnglishWithoutActionOrVerificationClaims() = runBlocking {
        val examples = listOf(
            "I'm vegetarian." to MemoryArea.ME,
            "Я левша." to MemoryArea.ME,
            "I take medication every morning." to MemoryArea.HEALTH,
            "У меня астма." to MemoryArea.HEALTH,
            "I have two children." to MemoryArea.PEOPLE,
            "Мою сестру зовут Лена." to MemoryArea.PEOPLE,
            "I'm studying German." to MemoryArea.LEARNING,
            "Я работаю дизайнером." to MemoryArea.WORK,
            "I save 10 percent of my salary every month." to MemoryArea.FINANCES,
            "Я живу в Москве." to MemoryArea.LIFE,
        )
        val book = open { suggestionBook() }
        val failures = mutableListOf<Int>()
        for ((i,pair) in examples.withIndex()) {
            val (text,area) = pair
            val proposals = localProposals(context,text,book.rules)
            val ranked = rankSuggestionAreas(context,text)
            val summary = android.os.Bundle().apply {
                putString("example","$i $area")
                putString("expectedScore",ranked.single { it.item == area }.score.toString())
                putString("topScore",ranked.first().score.toString())
                putString("first",ranked.first().item.name)
            }
            InstrumentationRegistry.getInstrumentation().sendStatus(2,summary)
            if (proposals.singleOrNull()?.area != area) { failures += i; continue }
            open {
                val result = receiveSuggestions(book.rules.version,"chat",text,proposals) { true }
                assertEquals(text,result.pending.first().text)
                assertTrue(list().isEmpty())
            }
        }
        assertEquals("Unexpected local classifications by example index",emptyList<Int>(),failures)
    }
}
