package com.alpha.assistant.memory

import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.ui.VisibleSemanticRuntime
import java.util.UUID
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class MemoryLifecycleWorkflowTest {
    @get:Rule val visible = VisibleSemanticRuntime()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun vault(action: (MemoryStore) -> Unit) {
        val name = "synthetic-life-${UUID.randomUUID()}.db"
        try { MemoryStore(context, name).use(action) } finally { context.deleteDatabase(name) }
    }

    @Test fun earlierDecisionsUseTheRequestedCalendarPeriodAfterRestart() {
        val name = "synthetic-period-${UUID.randomUUID()}.db"
        val today = java.time.LocalDate.now()
        val monday = today.with(java.time.DayOfWeek.MONDAY)
        val work = MemoryAccess(areas = setOf(MemoryArea.WORK))
        try {
            val earlier = MemoryStore(context, name).use { store ->
                fun decision(day: java.time.LocalDate, text: String) = store.saveExplicitFact(text,
                    details = MemoryDetails(MemoryArea.WORK, RecordType.DECISION,
                        observedAt = day.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()))
                decision(today, "Use a ferry this time")
                decision(monday.minusWeeks(7).plusDays(6), "Choose a road")
                decision(monday.minusWeeks(5), "Choose a canal")
                decision(today.minusMonths(4).withDayOfMonth(7), "Select a stone bridge")
                decision(monday.minusWeeks(6).plusDays(2), "Едем на электричке")
            }
            MemoryStore(context, name).use { store ->
                fun find(query: String) = runBlocking { store.recall(query, work, semantic = false) }.map { it.record }
                assertEquals(listOf(earlier), find("What decision did we make six weeks ago?"))
                assertEquals(listOf(earlier), find("Какое решение мы приняли 6 недель назад?"))
                assertEquals("Select a stone bridge", find("решение четыре месяца назад").single().text)
                assertTrue(find("decision 23 days ago").isEmpty())
                assertTrue(find("decision 999999999999999 months ago").isEmpty())
                store.delete(earlier.id, earlier.revision)
                assertTrue(find("decision 6 weeks ago").isEmpty())
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun returningFromNoMemoryDoesNotReactivateAnOldPreview() = vault { store ->
        val marker = "Hearthstone notes"
        val first = store.saveExplicitFact(marker, MemoryKind.PREFERENCE)
        val purpose = MemoryPurpose.CHAT_ANSWER
        val preview = runBlocking { store.selectForRequest(marker, purpose) }
        val single = store.reviewOne(first, marker)
        val grant = store.approve(preview, marker, "fixture", "session")
        val sent = mutableListOf<String>()
        store.allowPersonalActions(false)
        store.allowPersonalActions(true)
        assertThrows(MemoryRequestInvalidatedException::class.java) {
            store.withGrant(grant, marker, "fixture", "session") { sent.addAll(it.texts) }
        }
        for (old in listOf(preview, single)) {
            assertThrows(MemoryRequestInvalidatedException::class.java) {
                val approval = store.approve(old, marker, "fixture", "session")
                store.withGrant(approval, marker, "fixture", "session") { sent.addAll(it.texts) }
            }
            assertThrows(MemoryRequestInvalidatedException::class.java) {
                store.withRequestFacts(old, purpose, MemoryProvenance.CLEAN) { sent.addAll(it.texts) }
            }
        }
        assertTrue(sent.isEmpty())
        val fresh = runBlocking { store.selectForRequest(marker, purpose) }
        val replacement = store.approve(fresh, marker, "fixture", "session")
        store.withGrant(replacement, marker, "fixture", "session") { sent.addAll(it.texts) }
        assertEquals(listOf(marker), sent)
    }

    @Test fun reviewCanRemoveAnUnrelatedRecordButCannotInsertPrivateContext() = vault { store ->
        val query = "inkstone"
        val first = store.saveExplicitFact("I draw with an inkstone.")
        val other = store.saveExplicitFact("My inkstone always stays at home.")
        val local = store.saveExplicitFact("Inkstone, private.", MemoryKind.HEALTH)
        val purpose = MemoryPurpose.CHAT_ANSWER
        val preview = runBlocking { store.selectForRequest(query, purpose) }
        assertEquals(setOf(first.id, other.id), preview.recordIds.toSet())
        assertThrows(IllegalArgumentException::class.java) { store.narrow(preview, setOf(first.id, local.id)) }
        assertThrows(IllegalArgumentException::class.java) { store.narrow(preview, emptySet()) }
        val checked = store.narrow(preview, setOf(other.id))
        val approved = store.approve(checked, query, "fixture", "session")
        assertEquals(listOf(other.text), store.withGrant(approved, query, "fixture", "session") { it.texts })
        assertEquals(mapOf(other.id to other.revision), approved.selection.revisions)
    }

    @Test fun aPhotographedNoticeKeepsItsOriginalAndRecognizedTextOffline() = vault { store ->
        val bitmap = android.graphics.Bitmap.createBitmap(1250, 620, android.graphics.Bitmap.Config.ARGB_8888)
        val paper = android.graphics.Canvas(bitmap)
        paper.drawColor(android.graphics.Color.WHITE)
        val ink = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 74f
            color = android.graphics.Color.BLACK
        }
        paper.drawText("NOTICE", 80f, 130f, ink)
        paper.drawText("Workshop at noon", 80f, 280f, ink)
        paper.drawText("Bring a green notebook", 80f, 410f, ink)
        val image = java.io.ByteArrayOutputStream().use {
            assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, it))
            it.toByteArray()
        }
        bitmap.recycle()
        val pending = store.capture("notice.jpg", "image/jpeg", image, MemoryAccess(areas = setOf(MemoryArea.LIFE)))
        val saved = runBlocking { store.processSource(pending) }
        assertEquals(Processing.READY, saved.details.processing)
        assertTrue(saved.details.inferred)
        assertTrue(saved.text.contains("Workshop at noon", true))
        assertEquals(saved.id, runBlocking { store.recall("green notebook", MemoryAccess(), semantic = false) }.single().record.id)
        assertArrayEquals(image, store.original(saved))
        assertFalse(saved.reviewable)
        store.delete(saved.id, saved.revision)
        assertThrows(MemoryStoreException::class.java) { store.original(saved) }
    }

    @Test fun mixedScopesStayExplicitAndPeopleWithTheSameNameRemainSeparate() = vault { store ->
        val contacts = MemoryAccess(areas = setOf(MemoryArea.PEOPLE))
        fun person() = store.saveExplicitFact("Arin", details = MemoryDetails(MemoryArea.PEOPLE,
            RecordType.RELATIONSHIP, subject = "Friend", entityId = UUID.randomUUID().toString()))
        val first = person()
        val second = person()
        fun linked(who: MemoryFact, text: String) = store.saveExplicitFact(text, details = MemoryDetails(
            MemoryArea.PEOPLE, RecordType.EVENT, subject = "Arin", entityId = who.details.entityId))
        val firstEvent = linked(first, "Tea at the cafe")
        linked(second, "Tea at the garden")
        val life = store.saveExplicitFact("Tea at the station", details = MemoryDetails(MemoryArea.LIFE))
        store.saveExplicitFact("Tea before the clinic", MemoryKind.HEALTH)
        val restricted = contacts.copy(entityId = first.details.entityId)
        assertEquals(setOf(first, firstEvent), store.records(restricted).toSet())
        val combined = contacts.copy(areas = contacts.areas + MemoryArea.LIFE)
        val hits = runBlocking { store.recall("Tea", combined, semantic = false) }.map { it.record }
        assertEquals(3, hits.size)
        assertTrue(life in hits)
        assertEquals(listOf(firstEvent), runBlocking { store.recall("Tea", restricted, semantic = false) }.map { it.record })
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { store.recall("Arin", restricted, source = second) }
        }
        store.delete(first.id, first.revision)
        assertTrue(runBlocking { store.recall("Tea", restricted, semantic = false) }.isEmpty())
    }

    @Test fun changingAreaDoesNotGrantDisclosureOrAnEscapeFromProtectedOrigins() = vault { store ->
        val marker = "Hearth canary"
        val plain = MemoryDetails(MemoryArea.ME, disclosure = Disclosure.REVIEW_EACH_TIME)
        for (area in listOf(MemoryArea.HEALTH, MemoryArea.FINANCES, MemoryArea.WORK, MemoryArea.LEARNING, MemoryArea.PEOPLE)) {
            val row = store.saveExplicitFact(marker, details = MemoryDetails(area))
            val moved = store.edit(row.id, 1, marker, details = plain)
            assertFalse(moved.reviewable)
            assertFalse(MemoryDraft(moved).reviewable)
            val repeated = store.edit(row.id, 2, "${marker} edited", details = plain)
            assertFalse(repeated.reviewable)
        }
        assertTrue(runBlocking { store.selectForRequest(marker, MemoryPurpose.CHAT_ANSWER) }.recordIds.isEmpty())
        val valid = store.saveExplicitFact(marker, details = plain)
        assertEquals(listOf(valid.id), runBlocking { store.selectForRequest(marker, MemoryPurpose.CHAT_ANSWER) }.recordIds)
    }

    @Test fun reviewAFirstStepBeforeItCanAppearInTheAgenda() = vault { store ->
        val line = "Моя цель — научиться рисовать карты. Первый шаг — нарисовать берег озера."
        val pending = store.capture("plan.txt", "text/plain", line.toByteArray(), MemoryAccess())
        val saved = runBlocking { store.processSource(pending, classify = true) }
        assertEquals(RecordType.GOAL, saved.details.type)
        assertEquals(listOf(GoalStep("нарисовать берег озера")), saved.details.steps)
        assertTrue(saved.details.inferred)
        assertNull(saved.details.commitment)
        val now = Instant.parse("2026-03-13T10:00:00Z").toEpochMilli()
        val suggested = store.edit(saved.id, saved.revision, saved.text, details = saved.details.copy(commitment = Commitment(now)))
        assertTrue(MemoryAgenda.due(store.list(), now, ZoneId.of("UTC")).isEmpty())
        val confirmed = MemoryDraft(suggested, acceptExtract = true).details(false, now)
        store.edit(suggested.id, suggested.revision, suggested.text, details = confirmed)
        assertEquals(saved.id, MemoryAgenda.due(store.list(), now, ZoneId.of("UTC")).single().id)
        assertEquals(line, store.list().single().attachment?.text)
    }

    @Test fun inactiveOrUnclassifiedRecordsNeedDirectUserSelection() = vault { store ->
        val life = MemoryDetails(MemoryArea.LIFE)
        val pendingReview = store.saveExplicitFact("Bicycle code 815", details = MemoryDetails(MemoryArea.INBOX))
        store.saveExplicitFact("Bicycle code 432", details = life.copy(validUntil = 100L))
        store.saveExplicitFact("Bicycle code 123", details = life)
        val hits = runBlocking { store.recall("Bicycle", MemoryAccess(), semantic = false) }
        assertEquals("Bicycle code 123", hits.single().record.text)
        val single = runBlocking { store.recall("Bicycle", MemoryAccess(areas = setOf(MemoryArea.INBOX)), pendingReview, false) }
        assertEquals(pendingReview, single.single().record)
    }

    @Test fun calendarDatesRemainAnchoredAcrossShortMonthsAndLeapYears() = vault { store ->
        val zone = ZoneId.of("UTC")
        fun at(day: String) = Instant.parse(day + "T10:00:00Z").toEpochMilli()
        val info = MemoryDetails(MemoryArea.FINANCES, RecordType.SUBSCRIPTION, value = Measure("8.50", "EUR"),
            commitment = Commitment(at("2026-01-31"), repeat = Recurrence.MONTHLY))
        val row = store.saveExplicitFact("Transit pass", details = info)
        val feb = store.respond(row, AgendaResponse.COMPLETE, at("2026-01-30"), zone)
        assertEquals(at("2026-02-28"), feb.details.commitment?.dueAt)
        val march = store.respond(feb, AgendaResponse.COMPLETE, at("2026-02-28"), zone)
        assertEquals(at("2026-03-31"), march.details.commitment?.dueAt)
        val late = store.respond(march, AgendaResponse.COMPLETE, at("2026-07-14"), zone)
        assertEquals(at("2026-07-31"), late.details.commitment?.dueAt)
        val yearly = store.saveExplicitFact("Annual pass", details = info.copy(
            commitment = Commitment(at("2024-02-29"), repeat = Recurrence.YEARLY)))
        val next = store.respond(yearly, AgendaResponse.COMPLETE, at("2024-02-29"), zone)
        val leap = store.respond(next, AgendaResponse.COMPLETE, at("2027-03-01"), zone)
        assertEquals(at("2028-02-29"), leap.details.commitment?.dueAt)
    }
}
