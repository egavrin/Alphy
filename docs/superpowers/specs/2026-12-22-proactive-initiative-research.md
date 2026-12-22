# Proactive initiative in Alphy: research and approaches

Date: 2026-12-22. Status: research with approaches. This is not an approved design.

Reference code: `origin/main` at `da99f4af`. The local `main` checkout was 122 commits behind at that time.
Source paths are relative to `app/src/main/java/com/alpha/assistant/`.
The mark (P) shows a primary source. The mark (S) shows a secondary source.

## 1. Result

`origin/main` already has the engine: goals, background wakes, encrypted results, and one card in Assistant.
It does not have initiative. Each goal starts with a manual form, and fixed rules write each result.

The plan in `docs/proactive-cloud-agent.md` corrects the second part. A cloud model decides the content and the screen.
No document corrects the first part. This note is about the first part.

## 2. What the code does today

| Step from the mockups | Behavior at `da99f4af` | Evidence |
| --- | --- | --- |
| The user writes "I want to understand how AI models work" in the chat. | The normal chat does not make a goal. The user switches on goal assistance, taps New goal, selects a type, writes, and saves. | `ui/GoalDesk.kt`, `MemoryStore.saveGoal` |
| Alphy finds an opportunity in memory. | A goal must have the source `EXPLICIT_SAVE_COMMAND`. It must be confirmed and must not be inferred. | `MemoryFact.granted` in `memory/GoalLedger.kt` |
| Alphy prepares a lesson. | A keyword match selects one of two bundled lessons. | `chooseGoalLesson` in `memory/GoalPreparation.kt` |
| Alphy uses cloud models for private work. | All nine capabilities have `local = true` and `cloud = false`. Goal facts are `LOCAL_ONLY`. | `GoalCapability` in `memory/GoalLedger.kt` |
| Alphy tells the user that a result is ready. | Goal delivery is `IN_APP` only. The user must open the app. | `freshGoal` in `memory/GoalLedger.kt` |
| Alphy sees a new calendar event or new sleep data. | No calendar change trigger and no background health permission exist. | No `addTriggerContentUri` in the source. No background health permission in `AndroidManifest.xml` |

`docs/proactive-coverage.md` is a matrix from `15f187ae`. Later commits added promises, bills, trips, the weekly review,
course practice, and a lesson time from the calendar. Its status column is out of date for these rows.

**Unresolved decision:** computer control. The repository has no branch with this work, local or remote.
The project documents say that no adapter exists. This note does not design on it.

## 3. What other products do

| Product | What starts the work | What it does alone | What we can use |
| --- | --- | --- | --- |
| [OpenAI Dots](https://help.openai.com/en/articles/20001530-getting-started-with-your-dot) (P) | Background research in connected apps, reminders, recurring tasks. A goal is recommended, not mandatory. | It reads and saves private notes. The [research tools](https://help.openai.com/en/articles/20001529-dots-privacy-security-and-safety-faqs) (P) cannot send, change, or control a computer. | Read-only background work is free of approval. Effects need approval. |
| [Grok Bot](https://docs.grok.com/grok-bot/initiative) (P) | Periodic check-ins over connected apps, chats, memory, and routines. | It offers first. It never makes a routine alone. It shows a card with Add and Dismiss. | It moves a timer to an event trigger. It is quiet when nothing is useful. |
| [Hermes Agent](https://github.com/NousResearch/hermes-agent/blob/main/apps/docs/content/en/user-guide/features/cron.md) (P) | Schedules, webhooks, and monitor jobs. | It runs the job and delivers the result. | A monitor compares data before the model runs. The reply `[SILENT]` stops delivery. |
| [OpenClaw](https://docs.openclaw.ai/gateway/heartbeat) (P) | Scheduled jobs. The 30-minute "Proactive check" is off in a new install. | It runs the job. | The reply `NO_REPLY` stops delivery. See the removals below. |
| ChatGPT Pulse (S) | A daily set of cards. | It made the cards. | [OpenAI announced its end on 2026-06-17](https://www.digit.in/news/general/openai-is-retiring-chatgpt-pulse-and-replacing-it-with-scheduled-tasks-here-is-why.html). The article quotes OpenAI: proactive work is most useful when it is personal, actionable, and controlled by the user. |

### Two removals that matter for this design

1. OpenClaw merged the removal of Dreaming on 2026-12-17. Releases up to 2026.12.15 still contain it. In one workspace, 2,974 candidates in 30 nights gave no saved memory
   ([pull request](https://github.com/openclaw/openclaw/pull/222218), P). The author calls this one workspace, not a general estimate.
   A user then [asked for a small replacement](https://github.com/openclaw/openclaw/issues/228058) (P): a short list of proposed memory changes with sources and approval.
2. OpenClaw removed follow-ups that the model inferred from chats ([pull request](https://github.com/openclaw/openclaw/pull/121479), P).
   The stated reason is maintenance. The pull request gives no failure data.

### What the health studies show

- [Just-in-Time Adaptive Interventions](https://pmc.ncbi.nlm.nih.gov/articles/PMC5364076/) (P) treat "provide nothing" as a normal choice.
- [HeartSteps](https://pmc.ncbi.nlm.nih.gov/articles/PMC6401341/) (P) had 37 persons in the analysis and sent about 2.4 suggestions each day.
  On day 1, a suggestion gave 66% more steps than no suggestion. The effect was not detectable by day 28.

Assumption: a prepared result keeps its value longer than a repeated prompt. Basis: the HeartSteps decay is for prompts only.
Test: compare the use of results in week 1 and week 4.

### Is the Alphy set of functions unique?

Not fully. Grok Bot makes [pages](https://docs.grok.com/grok-bot/pages) with charts, filters, and buttons, and it makes hosted [apps](https://docs.grok.com/grok-bot/apps) (P).
The sources that I read describe no lessons with a voice, no learning progress, and no private storage on the phone.
That combination is the difference: Alphy can teach, make a tool, and keep the evidence on the phone.

## 4. What Alphy can use for each request

These rows come from the notebook and the mockups. No row is a new idea.

| User need | Signal | Prepared result | Existing part | Missing part |
| --- | --- | --- | --- | --- |
| Learn a subject | A goal in the chat or by voice | A lesson for the level of the user, then a review | Lessons, voice walk, `ui/GoalLesson.kt`, `memory/LessonCalendar.kt` | A lesson for any subject in a background run |
| Prepare for a visit | A calendar event, a file, a voice memo | A visit brief with sources and questions | `memory/GoalHealth.kt`, `ui/VisitGoal.kt` | The calendar signal, cloud preparation |
| Follow the advice of a doctor | A sentence after the visit | A sleep journal for 14 days | Sleep journal | Start from the sentence |
| Checkup reminders from personal history | A date in a record | A reminder with the reason and the source | `memory/MemoryAgenda.kt` | The agent that finds the date |
| Change the diet | Health records, preferences | A weekly meal plan with a shopping list | `tools/ToolUiCatalog.kt`, `tools/NativeToolUi.kt` | The agent path, the limit in section 7 |
| Guided meditation | A goal such as "feel more rested", sleep data | A personal session with a voice | Voice engine | Session format, sleep signal |
| Test an idea | A voice memo | A plan and an editable tracker | `memory/GoalBenchmark.kt`, `ui/WorkGoal.kt` | A design by the model |
| See personal growth | Completed results | The page Me: directions, progress, one next step | Goal receipts, `store/MyMap.kt` | One page that joins them |

## 5. The missing layer

The five components of the proposal stay. This list shows what is new in each one.

1. **Goal Engine.** Reuse `memory/GoalLedger.kt`. New: a goal starts from a normal chat or voice sentence, with Undo.
   A new goal waits a short time before the first cloud call. Undo in that time sends nothing. Later, Undo cannot remove sent data.
2. **Event Engine.** Reuse `memory/MemoryJobs.kt`. New signals: end of a talk, new file, calendar change, and later health data.
   Plain code compares the state. No change causes no model call.
3. **Dreaming.** Make it one review call for each set of changes, at night or after a large event. It is not a scoring pipeline.
   Input: the changed facts, the active goals, and the last refusals.
   Output: at most a few proposed memory changes, each with a source, and at most one next action.
4. **Capability Router.** Give the same call a list of the available result types. It selects one, asks one question, or does nothing.
   `docs/proactive-cloud-agent.md` already defines the result format and the checks.
5. **Attention Manager.** Reuse `memory/MemoryAgenda.kt` (three each day, quiet hours) and the feedback in the goal ledger
   (`rateGoal`, less, snooze, dismiss). The weights in `next/Interests.kt` are a pattern for topics, not the store.
   New: one shared limit for goals and reminders, and a notification without private text.

The seven areas are a data scope in this layer. A goal names the areas that it can read. A goal does not read other areas.

### Safety rule for cloud runs

One run must not have private data and open web access together. A text in a file or a web page can contain a hidden instruction.
That instruction can then send private data out. A run with private data has no search.
A separate run can search with a query that the phone examined.

### Android limits

- A calendar change can start a job. The job must be scheduled again after each run.
  Some Android releases do not keep it after a restart ([JobInfo.Builder](https://developer.android.com/reference/android/app/job/JobInfo.Builder), P).
- Background health data needs the permission `READ_HEALTH_DATA_IN_BACKGROUND` and a supported device
  ([Health Connect](https://developer.android.com/health-and-fitness/health-connect/read-data), P).
- Android can delay a job. Alphy must not promise an exact time for prepared work.

## 6. Approaches: what lets Alphy start

| | A. One agreement for each goal | B. One agreement for each area | C. Offer first |
| --- | --- | --- | --- |
| Source | `docs/proactive-cloud-agent.md` | This note | Grok Bot |
| First setup | None | The user switches on areas one time and sees the cloud provider | The user switches on check-ins one time |
| The user says a goal in the chat | The user opens a form and approves sources, model, and limit | Alphy saves the goal, shows Undo, and starts | Alphy shows Add and Dismiss. Work starts after Add. |
| Review of memory without a goal (Dreaming) | Not possible in the cloud, because no agreement covers it | Possible in the areas that are on | Possible, and it needs the same area agreement as B |
| Alphy guesses a need | Nothing | One short question. No work before the answer. | One card |
| Next morning | The result is ready | The result is ready | The result is ready only after Add |
| Actions for each goal | Most | Fewest | One |
| Risk | The user does not start goals | Private data of an area goes to the cloud without a new question | Many cards. The check-ins also send area data to the cloud. |

**Recommendation: B.** It agrees with the notebook: "application decides for user" and fewer actions.
It also agrees with the mockup "Ready without asking".
The rule for the start is simple. A stated goal or a dated fact starts private work. A guess starts one question only.
Sending, buying, deleting, and changes in other apps always need approval.

B is a new permission. It is not the present area switch. It changes these rules:

- `docs/proactive-cloud-agent.md` and its prompt require an agreement for each goal, model, source set, and call limit.
- `docs/cloud-memory.md` excludes files, recordings, connector data, inferred records, and background jobs from the area rule.
- `docs/remember-from-chat.md` says that an automatic save cannot schedule an action and stays out of cloud recall.
- `MemoryFact.granted` accepts only a confirmed manual save with `LOCAL_ONLY`.

The agreement of B stays limited: one provider and account, the selected areas, a daily call limit, and a stop switch.

## 7. Decisions of the user, 2026-12-22

1. The start rule is B. There are no forms. Goals come from the chat and the talk.
2. Food advice, hypotheses, and the name of a doctor to visit are allowed. A diagnosis is not.
3. Still open: the location of the computer control branch and its actions.

## 8. Order of delivery

See section 7 of [the design](2026-12-22-proactive-initiative-design.md). It replaces the first order of this note.

## 9. Limits of this research

- I read the documents of Dots, Grok Bot, Hermes, and OpenClaw. I did not use the products.
- Data for Muse and Instinct came from secondary pages only. I did not use it for a decision.
- I read code and did not run the app. I did not measure the cost of a cloud review.
- A Codex process was open on this computer. The branch `feature/proactive-intelligence` got its last commit at 14:44 today.
  Before a build, one owner of that branch is necessary.
