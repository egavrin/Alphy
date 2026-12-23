package com.alpha.assistant.ui

import com.alpha.assistant.memory.*
import com.alpha.assistant.sandbox.SandboxClient
import com.alpha.assistant.tools.ToolRecord
import com.alpha.assistant.tools.appfile.AppFileCompiler
import com.alpha.assistant.tools.appfile.plan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

/** Goals from the talk in the real store of a fixture, with synthetic results in place of the provider. Each goal needs its own area. */
internal class GoalSeed(val store: MemoryStore, val account: MemoryRecipient) {
    /** Undo of a goal prevents its first request for two minutes. */
    private val start = System.currentTimeMillis() - 3 * 60_000
    private val run = start + 2 * 60_000 + 1_000

    init { store.connectedAccount = { account } }

    fun agree(vararg areas: MemoryArea, at: Long = start - MemoryAgenda.DAY) = areas.forEach { store.agree(it, account, false, at) }
    fun record(text: String, area: MemoryArea, type: RecordType = RecordType.FACT) = store.writeTalk(text, area, start, type)
    fun goal(text: String, area: MemoryArea, day: LocalDate? = null, time: LocalTime? = null): AgentGoal =
        store.startGoal(record(text, area, RecordType.GOAL), setOf(area), day, time, start)
    fun now(goal: AgentGoal) = store.agentGoals().single { it.fact.id == goal.fact.id }

    fun reserve(goal: AgentGoal, at: Long = run): Reservation =
        checkNotNull(runBlocking { store.reserveRun(at) }).also { check(it.goal.fact.id == goal.fact.id); check(store.markSending(it)) }
    fun complete(goal: AgentGoal, result: AgentResult, at: Long = run): AgentGoal {
        check(store.completeRun(reserve(goal, at), result, at))
        return now(goal)
    }
    fun fail(goal: AgentGoal, failure: RunFailure, step: RunStep? = null, at: Long = run) = store.failRun(reserve(goal, at), failure, step, at)
    fun open(goal: AgentGoal) = store.openResult(goal.fact.id, checkNotNull(now(goal).result).id, System.currentTimeMillis())

    /** The run of [goal] stays at [step] during [block], with no provider. A stop ends it, as it ends a run with a request. */
    fun <T> running(goal: AgentGoal, step: RunStep, requests: Int, at: Long = run, block: (Reservation) -> T): T {
        val open = reserve(goal, at)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        scope.launch { AgentRuns.track(open) { awaitCancellation() } }
        AgentRuns.report(open.occurrence, step, requests)
        try { return block(open) } finally { scope.cancel() }
    }

    /** Completes [goal] with the mini-app of a [plan] of the test files. */
    fun app(goal: AgentGoal, title: String, plan: String): AgentResult {
        val result = result(ResultKind.APP, title, "Synthetic reason of the app.")
        val spec = checkNotNull(runBlocking { AppFileCompiler(store.app, SandboxClient(store.app)).compile(plan(plan)) }.frame).spec
        check(store.completeRun(reserve(goal), result, run) {
            store.openTools().use { it.saveOwnerTool(ToolRecord(result.id, 1, 1, spec.json, spec.initialState, spec.ui.toString(), null, true)) }
        })
        return result
    }

    fun result(kind: ResultKind, title: String, why: String = "", sources: List<MemoryFact> = emptyList(), next: String = "Повторить подготовку",
        question: String? = null, lesson: String? = null, afterDate: String? = null, urgent: Boolean = false,
    ) = AgentResult(UUID.randomUUID().toString(), kind, title, why, sources.map { it.id }, BRIEF.takeIf { kind == ResultKind.SCREEN },
        """{"asked":false,"note":""}""".takeIf { kind == ResultKind.SCREEN }, lesson, question, NextStep(NextStep.Kind.PREPARE, next), afterDate, urgent, run)

    private companion object {
        const val BRIEF = """{"type":"column","children":[
            {"type":"text","text":"Сказать врачу","style":"title"},
            {"type":"text","text":"Плохой сон две недели. Кофе после обеда. Нет боли и температуры."},
            {"type":"checkbox","text":"Спросить про анализы","bind":"asked","action":"asked"},
            {"type":"input","text":"Моя заметка","bind":"note","action":"note","maxLength":200}]}"""
    }
}
