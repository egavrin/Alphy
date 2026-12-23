package com.alpha.assistant.memory

import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.AiProvider
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Only synthetic, independently named stores. No credentials, real profile, or system jobs. */
class ProactiveConsentWorkflowTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val words = "I want to understand how AI models work. LocalOnly398720"
    private val scope = MemoryAccess(areas = setOf(MemoryArea.LEARNING))

    private fun isolated(test: MemoryStore.() -> Unit) {
        val name = "test-goals-" + UUID.randomUUID() + ".db"
        try {
            MemoryStore(context, name).use(test)
        } finally {
            context.deleteDatabase(name)
            context.deleteSharedPreferences("private-settings-$name")
        }
    }

    @Test fun onlyAnExplicitAgreementCanScheduleWork() = isolated {
        // The switch of a new profile is on, but it is not an agreement.
        assertTrue(goalsEnabled())
        assertTrue(goalViews().isEmpty())
        assertNull(nextGoalDelay())
        setGoalsEnabled(false)
        runCatching { saveGoal(words) }
        assertTrue(list().isEmpty())
        val pupil = createSpace(SpaceKind.LEARNER, "Synthetic learner")
        val unmatched = MemoryDetails(MemoryArea.LEARNING, RecordType.GOAL, inferred = true)
        saveExplicitFact(words, details = unmatched)
        saveExplicitFact(words, details = unmatched.copy(space = pupil.id, inferred = false, confirmed = true))
        setGoalsEnabled(true)
        assertTrue(goalViews().isEmpty())
        saveGoal(words)
        val proposal = goalViews().single()
        assertTrue(proposal.fact.details.privateHistory)
        assertEquals(SELF, proposal.fact.details.space)
        assertEquals(GoalStatus.PENDING, proposal.status)
        allowPersonalActions(false)
        try {
            assertTrue(runCatching { goalViews().isEmpty() }.getOrDefault(true))
            runCatching { changeGoal(proposal, GoalAction.EDIT, "No personal access") }
            runCatching { saveGoal("A different plan") }
        } finally {
            allowPersonalActions(true)
        }
        assertEquals(3, list().size + records(scope.copy(space = pupil.id)).size)
        assertEquals(words, goalViews().single().fact.text)
        setGoalsEnabled(false)
        assertFalse(goalsEnabled())
        setGoalsEnabled(true)
        assertFalse(goalViews().any { it.status == GoalStatus.PENDING || it.status == GoalStatus.READY })
        runCatching { changeGoal(proposal, GoalAction.RESUME) }
        assertFalse(goalViews().any { it.status == GoalStatus.PENDING })
    }

    @Test fun editsPausesAndRemovalInvalidateEarlierReceipts() = isolated {
        setGoalsEnabled(true)
        saveGoal(words)
        val initial = goalViews().single()
        changeGoal(initial, GoalAction.PAUSE)
        val paused = goalViews().single()
        assertEquals(GoalStatus.PAUSED, paused.status)
        runCatching { changeGoal(initial, GoalAction.EDIT, "Stale edit") }
        assertEquals(paused.token, goalViews().single().token)
        changeGoal(paused, GoalAction.RESUME)
        val resumed = goalViews().single()
        changeGoal(resumed, GoalAction.EDIT, "I want to understand mixture of experts")
        val edited = goalViews().single()
        assertTrue(edited.fact.revision > initial.fact.revision)
        assertEquals(GoalStatus.PENDING, edited.status)
        val updated = edit(edited.fact.id, edited.fact.revision, "Unrelated new note")
        assertFalse(goalViews().any { it.status == GoalStatus.PENDING || it.status == GoalStatus.READY })
        delete(updated.id, updated.revision)
        runCatching { changeGoal(edited, GoalAction.RESUME) }
        assertTrue(goalViews().isEmpty())
        assertTrue(list().isEmpty())
    }

    @Test fun localGoalsDoNotInheritAnExistingCloudOrDeviceGrant() = isolated {
        val original = this
        val recipient = MemoryRecipient(AiProvider.OPENAI, "synthetic-generation")
        changeCloudRule(cloudRules().version, MemoryArea.LEARNING, null, CloudRule(CloudMode.AUTOMATIC, recipient), recipient)
        isolated {
            val left = original.newPeer(scope, "One")
            val right = newPeer(scope, "Two")
            setGoalsEnabled(false)
            original.pairPeer(left.id, peerCard(right.id), right.code)
            pairPeer(right.id, original.peerCard(left.id), left.code)
            original.setGoalsEnabled(true)
            original.saveGoal(words)
            val goal = original.goalViews().single().fact
            assertEquals(CloudMode.DEVICE, original.cloudRules().mode(goal, recipient))
            runBlocking {
                for (tool in listOf(false, true)) {
                    assertTrue(original.selectCloudRecords(words, recipient, tool).recordIds.isEmpty())
                }
            }
            val publicNote = original.saveExplicitFact("Shared book title", details = MemoryDetails(MemoryArea.LEARNING))
            val preview = previewChanges(right.id, original.sendChanges(left.id))
            applyChanges(preview, emptySet())
            assertEquals(listOf(publicNote.id), list().map { it.id })
            assertFalse(goalsEnabled())
        }
    }

    @Test fun failedSaveDoesNotAuthorizeOrLeaveAnOrphan() = isolated {
        setGoalsEnabled(true)
        read { db.execSQL("CREATE TEMP TRIGGER reject_note BEFORE INSERT ON memory_facts BEGIN SELECT RAISE(ABORT, 'fixture'); END") }
        try {
            runCatching { saveGoal(words) }
            assertTrue(list().isEmpty())
            assertTrue(goalViews().isEmpty())
        } finally {
            read { db.execSQL("DROP TRIGGER reject_note") }
        }
        saveGoal(words)
        assertEquals(1, list().size)
        assertEquals(1, goalViews().size)
    }
}
