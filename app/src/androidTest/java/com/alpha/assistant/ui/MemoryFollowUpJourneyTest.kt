package com.alpha.assistant.ui

import com.alpha.assistant.R
import com.alpha.assistant.memory.*
import java.util.UUID
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** Only a private review can change the user's record. A suggestion must never create a task. */
class MemoryFollowUpJourneyTest {
    private val fixture = ShellFixture("private-followup")
    private val robot = ShellRobot("private-followup")
    private val database get() = "${fixture.store.databaseName}-memory.db"
    private val page get() = checkNotNull(fixture.model).memoryPage
    private fun tap(id: Int) {
        robot.reveal(robot.text(id), forward = null)
        robot.click(robot.text(id))
    }

    @After fun remove() {
        fixture.remove()
        fixture.context.deleteDatabase(database)
        fixture.context.deleteSharedPreferences("private-settings-$database")
    }

    @Test fun aDraftPlanIsOptionalAndReorderingKeepsCompletedWork() {
        val goal = "Learn to make a field sketch"
        val id = MemoryStore(fixture.context, database).use { store ->
            store.saveExplicitFact(goal, details = MemoryDetails(MemoryArea.ME, RecordType.GOAL, confirmed = true)).id
        }
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            tap(R.string.res_memory)
            robot.click(goal)
            tap(R.string.memory_edit)
            tap(R.string.vault_draft_steps)
            val suggested = robot.text(R.string.vault_plan_learn).lines()
            robot.waitUntil { page.draft?.steps?.lines() == suggested }
            robot.captureStep("goal-draft")
            assertTrue(page.facts!!.single().details.steps.isEmpty())
            tap(R.string.memory_save)
            robot.waitUntil { !page.busy && page.facts?.singleOrNull()?.details?.steps?.size == 3 }
            robot.reveal(suggested.first(), forward = null)
            robot.click(suggested.first())
            robot.waitUntil { page.facts?.singleOrNull()?.details?.steps?.firstOrNull()?.done == true && !page.busy }
            tap(R.string.memory_edit)
            robot.reveal(robot.text(R.string.vault_steps), forward = null)
            robot.edit(robot.text(R.string.vault_steps), "Choose a quiet place\n" + suggested.first())
            robot.hideKeyboard(scenario)
            tap(R.string.memory_save)
            robot.waitUntil { page.facts?.singleOrNull()?.details?.steps?.size == 2 && !page.busy }
            scenario.recreate()
            robot.waitFor(goal)
            val result = checkNotNull(page.facts).single()
            assertEquals(id, result.id)
            assertEquals(listOf(GoalStep("Choose a quiet place"), GoalStep(suggested.first(), true)), result.details.steps)
            assertNull(result.details.commitment)
            assertEquals(0, fixture.provider.calls)
            robot.captureStep("goal-progress")
        }
    }

    @Test fun anOldProjectNeedsOptInAndItsDismissalSurvivesReopening() {
        val project = "Coastal station map"
        val id = MemoryStore(fixture.context, database).use { store ->
            store.saveExplicitFact(project, details = MemoryDetails(MemoryArea.WORK, RecordType.PROJECT,
                entityId = UUID.randomUUID().toString(), confirmed = true,
                observedAt = System.currentTimeMillis() - 24 * MemoryAgenda.DAY)).id
        }
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            tap(R.string.res_memory)
            tap(R.string.vault_coming)
            robot.waitFor(robot.text(R.string.vault_none_due))
            assertNull(robot.find(robot.text(R.string.vault_stalled_project)))
            robot.back()
            tap(R.string.vault_options)
            tap(R.string.vault_preferences)
            robot.waitFor(robot.text(R.string.suggest_title))
            tap(R.string.vault_followups)
            robot.waitUntil { page.followUpsEnabled }
            robot.back()
            tap(R.string.vault_coming)
            robot.waitFor(robot.text(R.string.vault_stalled_project))
            robot.waitFor(project)
            robot.captureStep("follow-up")
            robot.click(project)
            robot.waitUntil { page.selectedId == id }
            robot.back()
            tap(R.string.vault_dismiss)
            robot.waitUntil { robot.find(robot.text(R.string.vault_stalled_project)) == null && !page.busy }
            scenario.recreate()
            robot.waitFor(robot.text(R.string.vault_none_due))
            assertNull(robot.find(project))
            assertEquals(0, fixture.provider.calls)
            assertFalse(page.reminders)
        }
        MemoryStore(fixture.context, database).use { store ->
            assertTrue(store.followUps(MemoryAccess()).isEmpty())
            assertEquals(1L, store.list().single().revision)
            assertNull(store.list().single().details.commitment)
        }
    }

    @Test fun scopeEvidenceCorrectionsAndCooldownPersistWithoutNotifications() {
        val now = System.currentTimeMillis()
        val day = MemoryAgenda.DAY
        val access = MemoryAccess()
        lateinit var skill: MemoryFact
        lateinit var goal: MemoryFact
        lateinit var project: MemoryFact
        MemoryStore(fixture.context, database).use { store ->
            val past = MemoryDetails(MemoryArea.WORK, RecordType.PROJECT, confirmed = true,
                observedAt = now - 20 * day, entityId = UUID.randomUUID().toString())
            project = store.saveExplicitFact("Coastal survey", details = past)
            val learner = store.createSpace(SpaceKind.LEARNER, "Learner")
            val other = store.createSpace(SpaceKind.WORKSPACE, "Other team")
            store.saveExplicitFact("Coastal survey", details = past.copy(space = other.id))
            val topic = past.copy(area = MemoryArea.LEARNING, type = RecordType.SKILL, entityId = UUID.randomUUID().toString())
            skill = store.saveExplicitFact("Measure a contour interval", details = topic)
            store.saveExplicitFact("Private learner", details = topic.copy(space = learner.id))
            goal = store.saveExplicitFact("Draw a map", details = MemoryDetails(MemoryArea.ME, RecordType.GOAL,
                confirmed = true, steps = listOf(GoalStep("Spot a landmark")), observedAt = now - 12 * day))
            store.saveExplicitFact("Not yet accepted", details = past.copy(confirmed = false, inferred = true))
            store.saveExplicitFact("Expired", details = past.copy(validUntil = now - day))
            store.saveExplicitFact("Recent project", details = past.copy(observedAt = now - day, entityId = null))
            store.saveExplicitFact("No next step", details = goal.details.copy(steps = listOf(GoalStep("Done", true))))
            assertTrue(store.followUps(access, now).isEmpty())
            store.enableFollowUps(SELF, true)
            val first = store.followUps(access, now)
            assertEquals(setOf(project.id, goal.id, skill.id), first.map { it.source.id }.toSet())
            assertTrue(store.followUps(MemoryAccess(learner.id), now).isEmpty())
            assertTrue(store.followUps(MemoryAccess(other.id), now).isEmpty())
            assertEquals(skill.id, store.followUps(MemoryAccess(areas = setOf(MemoryArea.LEARNING)), now).single().source.id)
            val stalled = first.single { it.source.id == project.id }
            val change = store.saveExplicitFact("New plan", details = past.copy(type = RecordType.DECISION,
                observedAt = now - day))
            assertTrue(store.followUps(access, now).none { it.source.id == project.id })
            assertTrue(runCatching { store.hideFollowUp(access, stalled, once = false, now = now) }.isFailure)
            store.hideFollowUp(access, first.single { it.source.id == skill.id }, once = true, now = now)
            store.hideFollowUp(access, first.single { it.source.id == goal.id }, once = false, now = now)
            assertTrue(store.followUps(access, now).isEmpty())
            store.delete(change.id, change.revision)
            assertEquals(project.id, store.followUps(access, now).single().source.id)
        }
        MemoryStore(fixture.context, database).use { store ->
            val next = store.followUps(access, now + 8 * day)
            assertEquals(setOf(skill.id, project.id), next.map { it.source.id }.toSet())
            store.delete(project.id, project.revision)
            assertEquals(skill.id, store.followUps(access, now + 8 * day).single().source.id)
            store.enableFollowUps(SELF, false)
            assertTrue(store.followUps(access, now + 8 * day).isEmpty())
            assertTrue(store.list().all { it.details.commitment == null })
            val prefs = store.preferences.all.toString()
            for (record in listOf(project, goal, skill)) {
                assertFalse(record.id in prefs)
                assertFalse(record.text in prefs)
            }
        }
    }
}
