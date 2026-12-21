package com.alpha.assistant.agent

import android.content.ContentUris
import android.content.ContentValues
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Reminders
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.R
import com.alpha.assistant.capabilities.SyntheticOwnedCalendar
import com.alpha.assistant.memory.MemoryStore
import com.alpha.assistant.tools.ToolStore
import com.alpha.assistant.tools.ToolRecord
import com.alpha.assistant.tools.ToolSpec
import com.alpha.assistant.tools.ArtifactCoordinator
import com.alpha.assistant.ui.removeSemanticIndexes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import com.alpha.assistant.ui.VisibleSemanticRuntime
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AgentWorkflowTest {
    @get:Rule val semantic = VisibleSemanticRuntime()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val initialTime = 1893485700000L

    @Test fun notificationPostsOnceForEachAuthorizedCaller() = verifyNotificationCallers(true)

    @Test fun revokedNotificationPermissionBlocksBothCallers() = verifyNotificationCallers(false)

    /**
     * Each case sets its own permission state (plan 2026-12-01, S0): the allowed case grants the permission, and the revoked case reads a
     * denial through a context wrapper, because a real revocation stops the test process.
     */
    private fun verifyNotificationCallers(allowed: Boolean) = runBlocking {
        val permission = android.Manifest.permission.POST_NOTIFICATIONS
        if (allowed) InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(this@AgentWorkflowTest.context.packageName, permission)
        val context = if (allowed) this@AgentWorkflowTest.context else object : android.content.ContextWrapper(this@AgentWorkflowTest.context) {
            override fun checkSelfPermission(name: String) =
                if (name == permission) android.content.pm.PackageManager.PERMISSION_DENIED else super.checkSelfPermission(name)
        }
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        val titles = listOf("Alphy phone fixture ${UUID.randomUUID()}", "Alphy mini-app fixture ${UUID.randomUUID()}")
        fun posted() = manager.activeNotifications.filter {
            it.notification.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString() in titles
        }
        fun request(title: String) = com.alpha.assistant.capabilities.CapabilityRequest("notify", "notification.post",
            org.json.JSONObject().put("title", title).put("text", "Android acceptance"))
        try {
            withAgent(context) { agent, _, tools ->
                val adapter = com.alpha.assistant.capabilities.AndroidCapabilities(context)
                assertEquals(if (allowed) "available" else "permissionRequired", adapter.availability("notification.post").getString("state"))
                val plan = agent.prepare("chat", "Post the fixture notification", """
                    {"steps":[{"function":"notification.post","args":${request(titles[0]).args}}]}
                """.trimIndent())
                assertTrue(posted().isEmpty())
                if (allowed) {
                    val run = checkNotNull(agent.approve(plan.id, plan.revision))
                    val finished = agent.execute(run, { true }, {})
                    assertEquals("Notification outcome: ${finished.lastOutcome}", AgentPhase.COMPLETED, finished.phase)
                    assertEquals("succeeded", finished.lastOutcome)
                    assertEquals(1, posted().size)
                } else {
                    assertEquals(AgentPhase.NEEDS_PERMISSION, plan.phase)
                    assertNull(agent.approve(plan.id, plan.revision))
                }
                val spec = com.alpha.assistant.tools.ToolSpec.parse("""
                    {"formatVersion":3,"title":"Notifier","description":"","capabilities":["notification.post"],
                    "capabilityResults":true,"stateSchema":{"ready":"boolean"},"initialState":{"ready":true},
                    "ui":{"type":"button","text":"Notify","action":"notify"},"source":"return {state:input.state};"}
                """.trimIndent())
                val tool = com.alpha.assistant.tools.ToolRecord("notification-owner", 1, 1, spec.json,
                    spec.initialState, spec.ui.toString(), null, true)
                tools.commitTool(tool, null, true, effects = listOf(request(titles[1])))
                val key = tools.effects(tool.id).single().key
                val broker = com.alpha.assistant.capabilities.CapabilityBroker(context, tools)
                val expected = if (allowed) "succeeded" else "denied"
                assertEquals(expected, broker.executeNative(key, { true }) { _, _ -> error("Unexpected launch") }.status)
                assertEquals(expected, broker.executeNative(key, { true }) { _, _ -> error("Duplicate launch") }.status)
                assertEquals(if (allowed) 2 else 0, posted().size)
            }
        } finally {
            posted().forEach { manager.cancel(it.id) }
        }
    }

    @Test fun approvedPhoneHandoffsCarryOnlyTheirReviewedArguments(): Unit = runBlocking {
        val semantic = com.alpha.assistant.semantic.SemanticRuntime.get(context)
        val cases = listOf(
            Triple("Open the camera.", "app.open", org.json.JSONObject().put("app", "camera")),
            Triple("Play the song Blue Train.", "music.playSearch", org.json.JSONObject().put("query", "Blue Train")),
            Triple("Dial +12025550101.", "phone.dial", org.json.JSONObject().put("number", "+12025550101")))
        withAgent { agent, _, _ ->
            for ((index, case) in cases.withIndex()) {
                val (instruction, function, args) = case
                assertTrue("Ranker missed $function", function in AgentCommand.shortlist(instruction, semantic))
                val raw = """{"steps":[{"function":"$function","args":$args}]}"""
                val plan = agent.prepare("handoff-$index", instruction, raw)
                val intents = mutableListOf<android.content.Intent>()
                assertEquals(AgentPhase.REVIEW, plan.phase)
                val run = checkNotNull(agent.approve(plan.id, plan.revision))
                val finished = agent.execute(run, { true }, { intents += it })
                assertEquals(AgentPhase.COMPLETED, finished.phase)
                assertEquals(R.string.agent_launched, finished.completionMessage)
                assertEquals("launched", agent.latest("handoff-$index")?.lastOutcome)
                val intent = intents.single()
                when (function) {
                    "app.open" -> assertEquals(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA, intent.action)
                    "music.playSearch" -> {
                        assertEquals(android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH, intent.action)
                        assertEquals("Blue Train", intent.getStringExtra(android.app.SearchManager.QUERY))
                    }
                    "phone.dial" -> {
                        assertEquals(android.content.Intent.ACTION_DIAL, intent.action)
                        assertEquals("+12025550101", intent.data?.schemeSpecificPart)
                    }
                }
            }
        }
    }

    @Test fun oneApprovalMovesOnlyTheSelectedOccurrenceAndAddsItsAlert(): Unit = runBlocking {
        SyntheticOwnedCalendar(context).use { calendar ->
            val resolver = context.contentResolver
            val account = resolver.query(ContentUris.withAppendedId(Calendars.CONTENT_URI, calendar.id),
                arrayOf(Calendars.OWNER_ACCOUNT), null, null, null)!!.use { assertTrue(it.moveToFirst()); it.getString(0) }
            val master = ContentUris.parseId(checkNotNull(resolver.insert(Events.CONTENT_URI, ContentValues().apply {
                put(Events.CALENDAR_ID, calendar.id)
                put(Events.ORGANIZER, account)
                put(Events.TITLE, "Alphy agent recurring visit")
                put(Events.DTSTART, initialTime)
                put(Events.EVENT_TIMEZONE, "UTC")
                put(Events.DURATION, "PT30M")
                put(Events.RRULE, "FREQ=DAILY;COUNT=2")
            })))
            val occurrence = initialTime + 86_400_000
            val proposed = occurrence + 3_600_000
            withAgent { agent, _, _ ->
                val review = agent.prepare("chat", "Move the second calendar visit and add a reminder", """
                    {"steps":[{"function":"calendar.updateEvent","args":{"title":"Alphy agent recurring visit",
                    "from":$occurrence,"to":${occurrence + 3_600_000},"start":$proposed,"reminderMinutes":15}}]}
                """.trimIndent())
                assertEquals(AgentPhase.REVIEW, review.phase)
                assertEquals(initialTime, eventStarts(master).single())
                val run = checkNotNull(agent.approve(review.id, review.revision))
                assertNull(agent.approve(review.id, review.revision))
                val completed = agent.execute(run, { true }, {})
                assertEquals(completed.results.toString(), AgentPhase.COMPLETED, completed.phase)
                assertEquals(initialTime, eventStarts(master).single())
                val exception = resolver.query(Events.CONTENT_URI, arrayOf(Events._ID, Events.DTSTART),
                    "${Events.ORIGINAL_ID}=? AND ${Events.ORIGINAL_INSTANCE_TIME}=?", arrayOf(master.toString(), occurrence.toString()), null)!!.use {
                    assertTrue(it.moveToFirst()); assertEquals(proposed, it.getLong(1)); it.getLong(0).also { _ -> assertFalse(it.moveToNext()) }
                }
                resolver.query(Reminders.CONTENT_URI, arrayOf(Reminders.MINUTES), "${Reminders.EVENT_ID}=?",
                    arrayOf(exception.toString()), null)!!.use { assertTrue(it.moveToFirst()); assertEquals(15, it.getInt(0)); assertFalse(it.moveToNext()) }
            }
        }
    }

    @Test fun invitationFromAnotherOrganizerCannotBeApproved(): Unit = runBlocking {
        SyntheticOwnedCalendar(context).use { calendar ->
            val resolver = context.contentResolver
            val event = ContentUris.parseId(checkNotNull(resolver.insert(Events.CONTENT_URI, ContentValues().apply {
                put(Events.CALENDAR_ID, calendar.id)
                put(Events.ORGANIZER, "other-organizer@example.com")
                put(Events.TITLE, "A read-only invitation")
                put(Events.DTSTART, initialTime)
                put(Events.DTEND, initialTime + 1_800_000)
                put(Events.EVENT_TIMEZONE, "UTC")
            })))
            withAgent { agent, _, _ ->
                val plan = agent.prepare("chat", "Move the calendar invitation", """
                    {"steps":[{"function":"calendar.updateEvent","args":{"title":"A read-only invitation",
                    "from":$initialTime,"to":${initialTime + 3_600_000},"start":${initialTime + 7_200_000}}}]}
                """.trimIndent())
                assertEquals(AgentPhase.UNAVAILABLE, plan.phase)
                assertTrue(plan.steps.single().options.isEmpty())
                assertNull(agent.approve(plan.id, plan.revision))
                assertEquals(listOf(initialTime), eventStarts(event))
            }
        }
    }

    @Test fun phoneActionCanNeverResolveAPrivateOrCrossProfileRecord(): Unit = runBlocking {
        withAgent { agent, memory, _ ->
            val owner = memory.saveExplicitFact("I prefer a blue bottle.")
            val project = memory.createSpace(com.alpha.assistant.memory.SpaceKind.WORKSPACE, "Workshop")
            val local = com.alpha.assistant.memory.MemoryDetails(com.alpha.assistant.memory.MemoryArea.ME)
            val text = "I prefer a blue bottle. DO_NOT_PROJECT"
            val protected = listOf(
                memory.saveExplicitFact(text, com.alpha.assistant.memory.MemoryKind.HEALTH),
                memory.saveExplicitFact(text, details = local),
                memory.saveExplicitFact(text, details = local.copy(area = com.alpha.assistant.memory.MemoryArea.INBOX)),
                memory.saveExplicitFact(text, details = local.copy(area = com.alpha.assistant.memory.MemoryArea.FINANCES)),
                memory.saveExplicitFact(text, details = local.copy(area = com.alpha.assistant.memory.MemoryArea.WORK, space = project.id)),
            )
            val read = """{"steps":[{"function":"memory.read","args":{"match":"I prefer a blue bottle."}}]}"""
            val plan = agent.prepare("chat", "Read my bottle preference", read)
            assertFalse(plan.toString().contains("DO_NOT_PROJECT"))
            assertTrue(protected.none { plan.toString().contains(it.id) })
            assertEquals(owner.text, plan.steps.single().target?.after)
            val approved = checkNotNull(agent.approve(plan.id, plan.revision))
            assertEquals(listOf(owner.text), agent.execute(approved, { true }, {}).results)
            val journal = agent.latest("chat")
            assertFalse(journal.toString().contains("DO_NOT_PROJECT"))
            memory.edit(owner.id, owner.revision, "Actually I prefer glass.")
            agent.reconcileMemory(memory.actionRevisions())
            assertFalse(agent.latest("chat").toString().contains(owner.text))
        }
    }

    @Test fun switchingToNoMemoryExpiresAnApprovedWriteAndItsReview(): Unit = runBlocking {
        withAgent { agent, memory, _ ->
            val command = """{"steps":[{"function":"memory.write","args":{"text":"Save this fact"}}]}"""
            val review = agent.prepare("chat", "Save this fact", command)
            val approved = checkNotNull(agent.approve(review.id, review.revision))
            val waiting = agent.prepare("waiting", "Save this fact", command)
            val page = com.alpha.assistant.memory.MemoryPageState(memory, this)
            page.changeTemporary(true)
            assertNull(agent.latest("waiting"))
            assertNull(agent.approve(waiting.id, waiting.revision))
            val blocked = agent.prepare("paused", "Save this fact", command)
            assertEquals(AgentPhase.UNAVAILABLE, blocked.phase)
            page.changeTemporary(false)
            assertNull(agent.approve(waiting.id, waiting.revision))
            assertNotEquals(AgentPhase.COMPLETED, agent.execute(approved, { true }, {}).phase)
            assertTrue(memory.list().isEmpty())
            val fresh = agent.prepare("fresh", "Save this fact", command)
            val run = checkNotNull(agent.approve(fresh.id, fresh.revision))
            assertEquals(AgentPhase.COMPLETED, agent.execute(run, { true }, {}).phase)
            val fact = memory.list().single()
            assertEquals(com.alpha.assistant.memory.Disclosure.LOCAL_ONLY, fact.details.disclosure)
            assertEquals(com.alpha.assistant.memory.Origin.MESSAGE, fact.details.origin)
        }
    }

    @Test fun aCorrectedPhoneNoteNeedsANewDisclosureDecision(): Unit = runBlocking {
        withAgent { agent, memory, _ ->
            val old = memory.saveExplicitFact("I prefer waterproof ink")
            val edit = agent.prepare("chat", "Change my ink preference", """
                {"steps":[{"function":"memory.write","args":{"match":"I prefer waterproof ink","text":"I prefer pencil"}}]}
            """.trimIndent())
            val run = checkNotNull(agent.approve(edit.id, edit.revision))
            assertEquals(AgentPhase.COMPLETED, agent.execute(run, { true }, {}).phase)
            val record = memory.list().single()
            assertEquals(old.id, record.id)
            assertEquals(old.revision + 1, record.revision)
            assertEquals("I prefer pencil", record.text)
            assertEquals(com.alpha.assistant.memory.Disclosure.LOCAL_ONLY, record.details.disclosure)
            assertTrue(memory.actionRevisions().isEmpty())
            agent.reconcileMemory(memory.actionRevisions())
            assertFalse(agent.latest("chat").toString().contains(old.text))
        }
    }

    @Test fun staleTargetCannotWriteMemory(): Unit = runBlocking {
        withAgent { agent, memory, _ ->
            val fact = memory.saveExplicitFact("Old preference")
            val edit = agent.prepare("chat", "Change my memory preference", """
                {"steps":[{"function":"memory.write","args":{"match":"Old preference","text":"New preference"}}]}
            """.trimIndent())
            memory.edit(fact.id, fact.revision, "Edited outside the agent")
            val run = checkNotNull(agent.approve(edit.id, edit.revision))
            assertEquals(AgentPhase.FAILED, agent.execute(run, { true }, {}).phase)
            assertEquals("Edited outside the agent", memory.list().single().text)
            assertNull(agent.approve(edit.id, edit.revision))
        }
    }

    @Test fun ambiguousTargetRequiresLocalSelectionAndForbiddenOperationsAreRejected(): Unit = runBlocking {
        withAgent { agent, memory, _ ->
            memory.saveExplicitFact("Favorite color is blue")
            memory.saveExplicitFact("Favorite color is green")
            val plan = agent.prepare("chat", "Edit my memory of my favorite color", """
                {"steps":[{"function":"memory.write","args":{"match":"Favorite color","text":"Favorite color is orange"}}]}
            """.trimIndent())
            assertEquals(AgentPhase.NEEDS_SELECTION, plan.phase)
            assertNull(agent.approve(plan.id, plan.revision))
            val selected = agent.select(plan.id, plan.revision, 0, 1)
            assertEquals(AgentPhase.REVIEW, selected.phase)
            assertEquals(2, memory.list().size)
            assertThrows(IllegalArgumentException::class.java) {
                AgentCommand.parse("""{"steps":[{"function":"sms.send","args":{}}]}""")
            }
        }
    }

    @Test fun stoppingBetweenStepsPreservesTheFirstAndSkipsTheSecond(): Unit = runBlocking {
        withAgent { agent, memory, _ ->
            val plan = twoMemoryWrites(agent)
            val run = checkNotNull(agent.approve(plan.id, plan.revision))
            val stopped = agent.execute(run, { true }, {}, onUpdate = { state ->
                if (state.results.size == 1) agent.stop(run.id)
            })
            assertEquals(AgentPhase.STOPPED, stopped.phase)
            assertEquals(listOf("First approved fact"), memory.list().map { it.text })
            assertNull(agent.approve(plan.id, plan.revision))
        }
    }

    @Test fun interruptedClaimStaysInTheJournalAndCannotReplay(): Unit = runBlocking {
        withAgent { agent, memory, _ ->
            val plan = twoMemoryWrites(agent)
            val run = checkNotNull(agent.approve(plan.id, plan.revision))
            val result = runCatching {
                agent.execute(run, { true }, {}, onUpdate = { state ->
                    if (state.claimed == 0) throw kotlinx.coroutines.CancellationException("Interrupted claim fixture")
                })
            }
            assertTrue(result.exceptionOrNull() is kotlinx.coroutines.CancellationException)
            assertEquals(AgentPhase.INTERRUPTED, agent.latest("chat")?.phase)
            assertEquals(AgentPhase.INTERRUPTED, agent.execute(run, { true }, {}).phase)
            assertTrue(memory.list().isEmpty())
        }
    }

    @Test fun stopWhileArtifactResolutionWaitsPreventsItsWrite(): Unit = runBlocking {
        withAgent { agent, _, tools ->
            val spec = ToolSpec.parse("""{"formatVersion":3,"title":"Counter","description":"","capabilities":[],
                "stateSchema":{"count":"number"},"initialState":{"count":0},"ui":{"type":"text","text":"Count","bind":"count"},
                "source":"return {state:input.state};"}""")
            val item = ToolRecord("counter", 1, 1, spec.json, spec.initialState, spec.ui.toString(), null, true)
            tools.saveTool(item, true)
            val plan = agent.prepare("chat", "Change the mini-app Counter", """
                {"steps":[{"function":"artifact.setState","args":{"app":"Counter","field":"count","value":2}}]}
            """.trimIndent())
            val run = checkNotNull(agent.approve(plan.id, plan.revision))
            val held = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val lock = async {
                ArtifactCoordinator.get(tools, item.id).ordered { held.complete(Unit); release.await() }
            }
            held.await()
            val checking = CompletableDeferred<Unit>()
            val executing = async {
                var activeChecks = 0
                agent.execute(run, { if (++activeChecks == 2) checking.complete(Unit); true }, {})
            }
            checking.await()
            agent.stop(run.id)
            release.complete(Unit)
            lock.await()
            assertEquals(AgentPhase.STOPPED, executing.await().phase)
            assertEquals(item, tools.tool(item.id))
        }
    }

    @Test fun dailyCalendarReviewListsTheRepeatZoneAndLocationBeforeSaving(): Unit = runBlocking {
        SyntheticOwnedCalendar(context).use {
            withAgent { agent, _, _ ->
                val plan = agent.prepare("chat", "Create a daily calendar visit", """
                    {"steps":[{"function":"calendar.createOwned","args":{"calendar":"Alphy synthetic calendar",
                    "title":"Daily reviewed visit","start":$initialTime,"end":${initialTime + 1_800_000},
                    "timeZone":"America/New_York","reminderMinutes":15,"location":"Test clinic","repeatDaily":true}}]}
                """.trimIndent())
                val after = checkNotNull(plan.steps.single().target).after
                assertTrue(after.contains("01.01.2030 03:15 – 01.01.2030 03:45"))
                assertTrue(after.contains("America/New_York"))
                assertTrue(after.contains("Test clinic"))
                assertTrue(after.contains(context.getString(com.alpha.assistant.R.string.agent_calendar_daily)))
                val run = checkNotNull(agent.approve(plan.id, plan.revision))
                assertEquals(AgentPhase.COMPLETED, agent.execute(run, { true }, {}).phase)
                context.contentResolver.query(Events.CONTENT_URI, arrayOf(Events.RRULE, Events.EVENT_LOCATION),
                    "${Events.TITLE}=? AND ${Events.CALENDAR_ID}=?", arrayOf("Daily reviewed visit", it.id.toString()), null)!!.use { rows ->
                    assertTrue(rows.moveToFirst())
                    assertEquals("FREQ=DAILY", rows.getString(0))
                    assertEquals("Test clinic", rows.getString(1))
                    assertFalse(rows.moveToNext())
                }
            }
        }
    }

    @Test fun previousPlanSurvivesEncryptionAndDeletionRemovesTheRecordedResult(): Unit = runBlocking {
        val name = "plan-upgrade-${UUID.randomUUID()}"
        val marker = "PRIVATE_OUTCOME_298"
        val body = """{"id":"plan","conversation":"chat","instruction":"Check my preferences","revision":4,
            "phase":"COMPLETED","stop":false,"permissions":[],"results":["$marker"],
            "steps":[{"function":"memory.read","args":{"match":"color"},"selected":0,
            "options":[["Preference","","$marker","[\"source:3\"]",true]]}]}"""
        try {
            context.openOrCreateDatabase(name, 0, null).use { db ->
                db.execSQL("CREATE TABLE plans (id TEXT PRIMARY KEY, conversation TEXT NOT NULL, process TEXT NOT NULL, body TEXT NOT NULL)")
                db.execSQL("INSERT INTO plans VALUES('plan','chat','previous',?)", arrayOf(body))
                db.version = 1
            }
            MemoryStore(context, "$name-memory").use { memory ->
                ToolStore(context, "$name-tools").use { tools ->
                    AgentRuntime(context, name, memory, tools).use { runtime ->
                        assertEquals(listOf(marker), runtime.latest("chat")?.results)
                        assertFalse(context.getDatabasePath(name).readBytes().toString(Charsets.ISO_8859_1).contains(marker))
                        runtime.forgetRecord("other")
                        assertEquals(listOf(marker), runtime.latest("chat")?.results)
                        // The process closed between deleting the source and retiring the result.
                    }
                    AgentRuntime(context, name, memory, tools).use { runtime ->
                        runtime.reconcileMemory(emptyMap())
                    }
                    AgentRuntime(context, name, memory, tools).use { runtime ->
                        val plan = checkNotNull(runtime.latest("chat"))
                        assertFalse(plan.toString().contains(marker))
                        assertEquals(AgentPhase.COMPLETED, plan.phase)
                        assertNull(runtime.approve(plan.id, plan.revision))
                    }
                }
            }
        } finally {
            listOf(name, "$name-memory", "$name-tools").forEach(context::deleteDatabase)
        }
    }

    private suspend fun twoMemoryWrites(agent: AgentRuntime) = agent.prepare("chat", "Save two memory facts", """
        {"steps":[{"function":"memory.write","args":{"text":"First approved fact"}},
        {"function":"memory.write","args":{"text":"Second approved fact"}}]}
    """.trimIndent())

    private fun eventStarts(id: Long): List<Long> = context.contentResolver.query(ContentUris.withAppendedId(Events.CONTENT_URI, id),
        arrayOf(Events.DTSTART), null, null, null)!!.use { rows -> buildList { while (rows.moveToNext()) add(rows.getLong(0)) } }

    private suspend fun withAgent(context: android.content.Context = this.context, test: suspend (AgentRuntime, MemoryStore, ToolStore) -> Unit) {
        val prefix = "phone-agent-${UUID.randomUUID()}"
        try {
            MemoryStore(context, "$prefix-memory.db").use { memory ->
                ToolStore(context, "$prefix-tools.db").use { tools ->
                    AgentRuntime(context, "$prefix.db", memory, tools).use { agent -> test(agent, memory, tools) }
                }
            }
        } finally {
            listOf("$prefix.db", "$prefix-memory.db", "$prefix-tools.db").forEach(context::deleteDatabase)
            removeSemanticIndexes(context, "memory:$prefix-memory.db")
        }
    }
}
