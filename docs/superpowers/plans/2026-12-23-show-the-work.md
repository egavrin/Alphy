# Show the Work Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The person sees each background run of a goal, its real step and its failure, and can stop and repeat it.

**Architecture:** `AgentRun` reports its step to an in-memory registry, and the same registry can cancel a run. The ledger learns one more end, `STOPPED`, and keeps the kind and the step of the last failure. The goal page, the Workspace list, and the job notification read these two sources.

**Tech Stack:** Kotlin, Compose, JobScheduler (`JobService.setNotification`), the sealed goal ledger, AndroidJUnit4 device tests with `LoopbackServer`. No new dependency.

**Spec:** [2026-12-23-show-the-work-design.md](../specs/2026-12-23-show-the-work-design.md) (approved)

Base: the commit of Alpha 61 on `origin/main`. Source paths are relative to `app/src/main/java/com/alpha/assistant/`, test paths to `app/src/androidTest/java/com/alpha/assistant/`.

## Global Constraints

- The steps are real events of the run. No percentage of time and no time estimate.
- The ledger is changed before the request is cancelled. A result that is already saved wins over a stop.
- After a stop, only «Повторить» or new words of the person about the goal start it.
- The notification has no text of the goal, no sound, and `VISIBILITY_SECRET`. Its intents carry only an opaque token.
- No new request, and no change of `RUN_LIMIT` (10) or `DAILY_LIMIT` (20).
- Each text exists in Russian and in English. Russian texts: «Работа Alphy», «Готовлю», «Нужен ответ», «Результат готов», «Не получилось», «Остановлено», «Остановить», «Повторить», «Повтор — это новые платные запросы.»
- The present ledger rows stay readable, and an upgrade changes none of them.
- Tests come first and are device workflows with synthetic data. No paid request.
- Colors, cards, and text styles come from `AlphaStyle`. The failure chip uses the error tone of the style sheet.

## Review Focus

1. Stop at the moment when the result is saved: the result stays, and the page shows it. (Task 1)
2. The process ends during a run: no list, page, or notification still says that work runs. (Tasks 1 and 2)
3. Stop for goal A while goal B is due: B still runs in the same job. (Task 1)
4. Notices are off or not permitted: the run continues, and the list still shows it. (Task 3)
5. Font size 2.0 and a long goal text: «Остановить» stays visible and can be pressed. (Task 2)

---

### Task 1: Steps, stop, and the reason of a failure

**Files:**
- Create: `memory/AgentRuns.kt`
- Modify: `cloud/AgentRun.kt` (`execute`, `build`), `memory/AgentGoals.kt` (`RunFailure`, `AgentGoal`, `Row.fail`, `Desk.wake`, `Desk.view`, `Desk.count`)
- Test: `cloud/AgentRunWorkflowTest.kt`, `memory/GoalLifeCycleWorkflowTest.kt`

**Interfaces (produced):**

```kotlin
internal enum class RunStep { RECORDS, DECIDE, BUILD, SAVE }
internal data class RunProgress(val goal: String, val occurrence: String, val step: RunStep, val facts: Int, val requests: Int, val startedAt: Long)
internal object AgentRuns {
    val current: StateFlow<RunProgress?>
    /** Runs [work] so that [cancel] ends only it. Null: it was cancelled. */
    suspend fun <T> track(run: Reservation, work: suspend () -> T): T?
    fun report(occurrence: String, step: RunStep? = null, requests: Int? = null)
    fun cancel(occurrence: String)
}
internal enum class RunFailure { NOT_SENT, UNKNOWN, INVALID, STOPPED }
internal data class RunFault(val kind: RunFailure, val step: RunStep?)
// AgentGoal gets: val fault: RunFault?
/** False: no run of this goal was open, so nothing changed. */
internal fun MemoryStore.stopRun(goal: String, now: Long): Boolean
```

`failRun` gets the parameter `step: RunStep?`. `Row.fail` saves `kind` and `step` in the present `failure` object. `STOPPED` always gives `Waits.RETRY`. A row without these two keys gives `fault = null`.

- [ ] **Step 1: Write the failing tests**

In `AgentRunWorkflowTest`:
- `aMiniAppReportsItsRealSteps`: collect `AgentRuns.current` during a brief run. The distinct steps are `[RECORDS, DECIDE, BUILD, SAVE]`, `requests` ends equal to the count of the server, and `current.value` is null at the end.
- `aScreenHasNoBuildStep`: the distinct steps are `[RECORDS, DECIDE, SAVE]`.
- `aStopDuringTheRequestEndsIt`: hold the reply, call `stopRun`. It returns true, the server sees the closed connection, `fault == RunFault(STOPPED, DECIDE)`, `state == WAITING`, `waits == RETRY`, and the run record has the outcome `STOPPED`.
- `aStopDuringTheBuildSavesNoApp`: hold the first generator reply. After `stopRun`, the library has no new app, and the server gets no later request.
- `aStopLetsTheNextGoalRun`: two due goals, stop the first. The next `execute` completes the second.
- `aStopAfterTheResultChangesNothing`: `stopRun` after `completeRun` returns false, and the result stays `READY`.

In `GoalLifeCycleWorkflowTest`:
- `aStoppedGoalWaitsForThePerson`: after `stopRun`, add a fact of the area, then move to the day before the date. `nextRunDelay` is null both times. After `resumeGoal`, it is 0.
- `aFailureKeepsItsKindAndStepAfterReopen`: `UNKNOWN` at `BUILD`, close and open the store, and read the same `RunFault`.
- `aFailureOfAnOlderVersionStaysReadable`: remove `kind` and `step` from the saved object. The goal reads, `fault` is null, and `waits == RETRY`.

- [ ] **Step 2: Run them.** Expected: they do not compile, because `AgentRuns` and `stopRun` do not exist.
- [ ] **Step 3: Implement the interfaces.** `track` starts the work with `async` in a `coroutineScope`. When the parent job itself is cancelled, it throws as today. `stopRun` changes the ledger in one transaction, then calls `cancel`. `Desk.wake` returns null for a `STOPPED` failure. `execute` returns false after a stop.
- [ ] **Step 4: Run both classes and `AgentJobDeviceTest` through `tools/proactive/job_check.sh SERIAL stopped`.** Expected: all pass.
- [ ] **Step 5: Commit** after the Slopo review and the architecture scan.

### Task 2: The page of the goal and the list «Работа Alphy»

**Files:**
- Modify: `ui/AgentGoalUi.kt` (`GoalChips`, `stateText`, `GoalBody`, `ReadyResults` becomes `WorkList`), `ui/GoalDesk.kt:776`, `res/values/talk_strings.xml`, `res/values-en/talk_strings.xml`
- Test: `ui/GoalPageWorkflowTest.kt`, `ui/OpenResultJourneyTest.kt`, `ui/TalkCardsLookTest.kt`

**Interfaces:**
- Consumes: `AgentRuns.current`, `AgentGoal.fault`, `MemoryStore.stopRun`, `MemoryStore.resumeGoal`.
- Produces: `@Composable internal fun WorkList(model: ShellViewModel, desk: GoalDesk)` with the test tag `work_list`, and `internal fun workOrder(goals: List<AgentGoal>, offline: Boolean): List<AgentGoal>`.

- [ ] **Step 1: Write the failing tests**
- `GoalPageWorkflowTest#theStepsOfARunAreOnThePage`: hold a run at `BUILD`. The page shows two done steps, «Собираю мини-приложение», the fourth step, and the number of requests sent.
- `GoalPageWorkflowTest#stopAndRetry`: press «Остановить». The page shows «Остановлено», «Повторить», and «Повтор — это новые платные запросы.» Press «Повторить». The goal is due at once.
- `GoalPageWorkflowTest#aLostConnectionNamesItself`: `UNKNOWN` shows «Связь прервалась» at its step. `INVALID` shows «Ответ не подошёл».
- `OpenResultJourneyTest#theListShowsEachKindOfWork`: five goals (running, question, new result, failed, opened result). The list has them in the order of the spec, and each card opens its goal. «Остановить» on the card stops the run.
- `OpenResultJourneyTest#fourOpenedResultsFoldAndNewWorkDoesNot`: with four opened results and four new results, all new results are visible, three opened results are visible, and «Ещё» shows the fourth.
- `TalkCardsLookTest`: pictures of the list and of the page while it runs, after a failure, and after a stop. Light, dark, font 1.5 and 2.0, phone and wide window, Russian and English.

- [ ] **Step 2: Run them.** Expected: they fail at the missing texts.
- [ ] **Step 3: Implement.** A `PREPARING` goal with no entry in `AgentRuns.current` shows the chip and no steps. The step row has a text state for TalkBack («готово», «идёт», «ещё не начато»), and the page announces a new step politely.
- [ ] **Step 4: Run the three classes.** Look at each picture beside the drawn target. Expected: all pass, and no text is cut.
- [ ] **Step 5: Commit** after the Slopo review and the architecture scan.

### Task 3: The silent notification

**Files:**
- Modify: `memory/AgentJobs.kt` (`AgentJobService`), `memory/MemoryJobs.kt` (share `noticesAllowed` and the open intent), `app/src/main/AndroidManifest.xml` (a receiver that is not exported)
- Create: `memory/AgentStopReceiver.kt`
- Test: `memory/AgentJobDeviceTest.kt`, `tools/proactive/job_check.sh` (new case `progress`), `docs/proactive-cloud-agent.md`

**Interfaces:**
- Consumes: `AgentRuns.current`, `MemoryStore.stopRun`.
- Produces: channel `alphy-work` with `IMPORTANCE_LOW`, notification ID `7201`, and `AgentStopReceiver` with the extra `occurrence`.

- [ ] **Step 1: Write the failing check.** Case `progress` starts the real job with the app closed and holds the generator reply. `dumpsys notification` shows one notification of `alphy-work` with the step and «Остановить», and without the goal text. Its action is sent. The run ends as `STOPPED`, the notification goes away, and the job ends. With notices off, the run completes and no notification appears.
- [ ] **Step 2: Run it.** Expected: it fails, because no such notification exists.
- [ ] **Step 3: Implement.** The service calls `setNotification(params, 7201, notification, JOB_END_NOTIFICATION_POLICY_REMOVE)` for each new `RunProgress`, as `updates/AppUpdateJobService.kt` does. The receiver ignores an old occurrence.
- [ ] **Step 4: Run the cases `progress`, `online`, `budget`, and `killed`.** Expected: all pass.
- [ ] **Step 5: Update `docs/proactive-cloud-agent.md`,** then commit after the Slopo review and the architecture scan.
