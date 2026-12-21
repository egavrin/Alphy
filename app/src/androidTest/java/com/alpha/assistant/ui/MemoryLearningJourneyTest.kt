package com.alpha.assistant.ui

import com.alpha.assistant.R
import com.alpha.assistant.memory.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class MemoryLearningJourneyTest {
    private val fixture = ShellFixture("private-learning")
    private val robot = ShellRobot("private-learning")
    private val database get() = "${fixture.store.databaseName}-memory.db"
    private val page get() = checkNotNull(fixture.model).memoryPage
    private fun click(id: Int) = robot.click(robot.text(id))
    private fun reveal(id: Int) = robot.reveal(robot.text(id), forward = null)

    @After fun remove() {
        fixture.remove()
        fixture.context.deleteDatabase(database)
        fixture.context.deleteDatabase(SavedCourseShellWorkflowTest.databaseName(fixture))
        fixture.context.deleteSharedPreferences("private-settings-$database")
    }

    @Test fun savedSkillMapsAndProjectsShowOnlyExplicitLinks() {
        MemoryStore(fixture.context, database).use { store ->
            val skill = MemoryDetails(MemoryArea.LEARNING, RecordType.SKILL, confirmed = true,
                entityId = java.util.UUID.randomUUID().toString())
            store.saveExplicitFact("Read a map scale", details = skill)
            store.saveExplicitFact("Scale quiz", details = skill.copy(type = RecordType.ASSESSMENT, value = Measure("85", "%")))
            val project = MemoryDetails(MemoryArea.WORK, RecordType.PROJECT, confirmed = true,
                entityId = java.util.UUID.randomUUID().toString())
            store.saveExplicitFact("Field guide", details = project)
            store.saveExplicitFact("Use a pocket format", details = project.copy(type = RecordType.DECISION))
            store.saveExplicitFact("Ask for a print proof", details = project.copy(type = RecordType.COMMITMENT,
                commitment = Commitment(condition = "When the layout is ready")))
            store.saveExplicitFact("Field guide", details = project.copy(type = RecordType.DECISION,
                entityId = java.util.UUID.randomUUID().toString()))
            for (spec in listOf(ViewBinding(MemoryArea.LEARNING, MemoryComponent.KnowledgeMap),
                ViewBinding(MemoryArea.WORK, MemoryComponent.ProjectCard))) store.saveView(spec.json(), MemoryAccess())
        }
        fixture.install(saveKey = false)
        fixture.launch().use {
            click(R.string.res_memory)
            click(R.string.vault_options)
            click(R.string.vault_views)
            click(R.string.vault_component_skills)
            robot.waitFor("Read a map scale")
            assertTrue(robot.texts().any { "85 %" in it })
            click(R.string.vault_map_show_links)
            robot.waitFor("Scale quiz")
            robot.captureStep("skill-map")
            robot.back()
            click(R.string.vault_component_projects)
            robot.waitFor(fixture.context.getString(R.string.vault_project_status, 1, 1))
            click(R.string.vault_map_show_links)
            robot.reveal("Use a pocket format", forward = null)
            robot.reveal("Ask for a print proof", forward = null)
            robot.captureStep("project-overview")
            assertEquals(0, fixture.provider.calls)
        }
    }

    @Test fun practiceUsesCurrentLinkedEvidenceAndStoresOnlyMyChosenScore() {
        val subject = "Contour lines"
        val prompt = "How do you recognise a steep slope?"
        val response = "MY_PRIVATE_UNSAVED_EXERCISE_8314"
        val skill = MemoryStore(fixture.context, database).use { store ->
            val yesterday = System.currentTimeMillis() - MemoryAgenda.DAY
            fun add(text: String, areaName: String, score: String): MemoryFact {
                val key = java.util.UUID.randomUUID().toString()
                val details = MemoryDetails(MemoryArea.LEARNING, RecordType.SKILL, subject = areaName,
                    entityId = key, confirmed = true)
                val result = store.saveExplicitFact(text, details = details)
                store.saveExplicitFact("Practice for $areaName", details = details.copy(type = RecordType.ASSESSMENT,
                    observedAt = yesterday, value = Measure(score, "%")))
                return result
            }
            val first = add("$prompt\nClose lines indicate a steeper slope.", subject, "45")
            add("Read a map scale", "Map scales", "80")
            val other = store.createSpace(SpaceKind.LEARNER, "Other learner")
            store.saveExplicitFact("ISOLATED_PRACTICE", details = first.details.copy(space = other.id,
                type = RecordType.ASSESSMENT, observedAt = yesterday, value = Measure("1", "%")))
            first
        }
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            fun tap(id: Int) { reveal(id); click(id) }
            click(R.string.res_memory)
            tap(R.string.vault_learning)
            tap(R.string.vault_practise)
            robot.waitFor(robot.text(R.string.vault_practice_rule))
            robot.waitFor(prompt)
            assertFalse(robot.texts().any { "ISOLATED_PRACTICE" in it || "Close lines" in it })
            robot.captureStep("practice-evidence")
            reveal(R.string.vault_exercise_answer)
            robot.edit(robot.text(R.string.vault_exercise_answer), response)
            robot.hideKeyboard(scenario)
            tap(R.string.vault_exercise_check)
            robot.reveal("Close lines indicate a steeper slope.", forward = null)
            tap(R.string.vault_log_practice)
            reveal(R.string.vault_amount)
            robot.edit(robot.text(R.string.vault_amount), "92")
            robot.hideKeyboard(scenario)
            tap(R.string.memory_save)
            robot.waitUntil { !page.busy && page.facts?.size == 5 && page.draft == null }
            val saved = page.facts!!.single { it.details.value == Measure("92", "%") }
            assertEquals(skill.details.entityId, saved.details.entityId)
            assertEquals(RecordType.ASSESSMENT, saved.details.type)
            assertTrue(page.facts!!.none { response in it.text || "ISOLATED_PRACTICE" in it.text })
            robot.back()
            robot.waitUntil { page.selectedId == null }
            robot.waitFor("Read a map scale")
            assertFalse(robot.texts().any { response in it })
            robot.captureStep("practice-next")
            assertEquals(0, fixture.provider.calls)
        }
    }

    @Test fun savedCourseStaysWithTheOwnerAndResumesWithoutAPromptOrNetwork() {
        SavedCourseShellWorkflowTest.seedCourse(fixture)
        val learner = MemoryStore(fixture.context, database).use { store ->
            store.createSpace(SpaceKind.LEARNER, "Learner Jun").also {
                store.saveExplicitFact("Private watercolor study", details = MemoryDetails(MemoryArea.LEARNING, RecordType.SKILL, it.id))
            }
        }
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            click(R.string.res_memory)
            reveal(R.string.vault_learning)
            click(R.string.vault_learning)
            val topic = SavedCourseShellWorkflowTest.COURSE_TITLE
            robot.waitFor(topic)
            assertNull(robot.find("Private watercolor study"))
            robot.captureStep("study-courses")
            robot.click(topic)
            robot.waitFor(SavedCourseShellWorkflowTest.SLIDE_TEXT)
            robot.captureStep("study-lesson")
            scenario.recreate()
            robot.waitFor(SavedCourseShellWorkflowTest.SLIDE_TEXT)
            robot.back()
            robot.waitFor(topic)
            click(R.string.vault_spaces)
            robot.click(learner.label)
            robot.waitFor("Private watercolor study")
            robot.waitUntil { page.space.id == learner.id }
            assertNull(robot.find(topic))
            assertNull(robot.find(robot.text(R.string.vault_saved_courses)))
            robot.captureStep("study-profile")
            assertEquals(0, fixture.provider.calls)
        }
    }

    @Test fun aNaturalLanguageViewRefreshesAndCanBeRemovedOffline() {
        MemoryStore(fixture.context, database).use { store ->
            val metric = MemoryDetails(MemoryArea.HEALTH, RecordType.OBSERVATION, subject = "Sleep", value = Measure("7.5", "h"))
            store.saveExplicitFact("Night by the lake", MemoryKind.HEALTH, details = metric)
            store.saveExplicitFact("Unrelated reading", MemoryKind.HEALTH, details = metric.copy(subject = "Distance", value = Measure("4", "km")))
        }
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            click(R.string.res_memory)
            click(R.string.vault_health)
            reveal(R.string.vault_view)
            click(R.string.vault_view)
            robot.edit(robot.text(R.string.vault_view_describe), "График сна за месяц")
            reveal(R.string.vault_view_suggest)
            click(R.string.vault_view_suggest)
            reveal(R.string.vault_focus_sleep)
            robot.waitFor(robot.text(R.string.vault_focus_sleep))
            robot.captureStep("view-proposal")
            click(R.string.memory_save)
            robot.waitUntil { page.openedView?.records?.size == 1 }
            robot.waitFor("Night by the lake")
            assertNull(robot.find("Unrelated reading"))
            robot.captureStep("view-chart")
            scenario.recreate()
            robot.waitFor("Night by the lake")
            robot.click("Night by the lake")
            click(R.string.memory_delete)
            robot.waitFor(robot.text(R.string.memory_delete_title))
            click(R.string.memory_delete)
            robot.waitFor(robot.text(R.string.vault_empty_view))
            click(R.string.vault_remove_view)
            robot.waitFor(robot.text(R.string.vault_view_empty))
            assertEquals(0, fixture.provider.calls)
        }
    }
}
