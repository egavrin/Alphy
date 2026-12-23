# Proactive work with a cloud agent

The design is in [the initiative design](superpowers/specs/2026-12-22-proactive-initiative-design.md). This page describes stage 1 as it is built.

## Product decision

The person talks to Alphy and fills no form. The talk gives the goals. After one agreement for an area, Alphy works on the goals of this area while the app is closed. The cloud model decides what helps with a goal and designs the screen of the result. The phone keeps the data, makes the schedule, checks each permission and each answer, and shows the saved result.

A screen that opens never starts a request. When a request fails, the app shows the state of the goal and no prepared text.

## From a sentence to ready work

| Step | Code | Rule |
| --- | --- | --- |
| 1. Read | `cloud/TalkReader.kt` | One request for each new message of the person, beside the answer. The switch "Goal assistance" stops it, and a new profile has this switch on. It has the message, the day, the time zone, and the open goals of agreed areas. It has no tools and no other record. If the last words of a spoken message come during the request, the complete message gets one more request. |
| 2. Admit | `memory/TalkAdmission.kt`, `memory/TalkChecks.kt` | The phone checks the source words, secrets, the date, repeated items, and the area. It saves the item with Undo, asks one question, or drops the item. If a child is the listener, the question whose words they are waits for the end of the voice talk. |
| 3. Agree | `memory/CloudMemoryPolicy.kt` | The first goal of an area asks one time for the agreement. The agreement names the service and the credential generation. "Not now" stops the question for this area for some time. |
| 4. Reserve | `memory/AgentGoals.kt` | One attempt for one occurrence of a goal. Its digest has the revision of each permitted fact. No lock is held during the request. |
| 5. Ask | `cloud/AgentRun.kt`, `memory/AgentJobs.kt` | One request with no tools and no search. The answer is one JSON object: the brief of a mini-app, a native screen, a lesson that the phone has, one question, or nothing. |
| 5a. Build | `cloud/AgentRun.kt`, `tools/ToolGenerationService.kt` | Only for a mini-app. The generator of the chat builds the app from the brief, in the same job. The agreement, the facts, and the limits are checked before each request. |
| 6. Save | `cloud/AgentRun.kt`, `memory/AgentGoals.kt` | The phone checks the complete answer again and saves it only if no permitted fact, agreement, or account changed. A mini-app is saved in this same step. |
| 7. Tell | `memory/Attention.kt`, `memory/MemoryJobs.kt` | A notice has no private text. Three offers in a day are the limit. A time that the person said, and an urgent health sign, do not use this limit. An exact alarm brings the named time if Android permits it. Without this permission the reminder can be late, and the page of the goal says so. |
| 7a. Show the work | `memory/AgentRuns.kt`, `ui/AgentGoalUi.kt`, `memory/AgentStopReceiver.kt` | The page of the goal, the list "Alphy's work" in Workspace, and a silent notice show the real step of the open run. The step lives in the memory of the process, because the ledger repairs a run of a lost process. The notice follows the switch for notices and the permission of Android. |
| 8. Continue | `memory/AgentGoals.kt` | Each goal has a next step, or a visible reason why it waits. The next request gets the entries of the person in the earlier result, the values of a mini-app, and each question of a lesson that was answered wrong. |

## What the agent controls

The agent chooses the form of the result, the components, their order, the texts, the fields, and the first values. The host accepts the types of `tools/ToolUiCatalog.kt` and shows them with `ToolContent`. A saved screen has no script, so only a control that writes its own value can have an action. About the person, it uses only the given facts. It can use general knowledge of the subject, so that the result helps before the person writes a word. The host refuses unknown and double keys, images, video, links, sources that are not in the request, and lessons that the phone does not have.

The agent does not control permission, schedule, notices, or the end of a goal. It cannot say that it sent, bought, or measured something.

## A mini-app as a result

The agent chooses a mini-app when the values of the person must change what the phone shows, such as a comparison against a limit, a practice with checked answers, or an ordered investigation. It writes only a brief. The generator that makes the mini-apps of the chat makes the app, and the same checks of the kit and the sandbox accept it. There is no second generator, no list of ready screens, and no rule for one area.

- **One ID.** The ID of the result is the ID of the mini-app. The Assistant, the page of the goal, and Workspace open the same app with the same values, also with no network.
- **The brief is the only input of the generator.** It has the facts that the agent put in it. The other facts of the request do not go to the generator.
- **No health data.** The results of Memory are encrypted. The library of the mini-apps is not. So the host refuses a mini-app for each goal that reads the Health area, and the agent makes a native screen.
- **Only the owner.** The library is one for the phone. An app of the agent has a mark there. Another profile and a temporary chat do not list it, also after its goal is deleted. A copy or an export that the owner makes has no mark.
- **Requests.** One run has at most 10 requests, and each one counts in the limit of 20 for a day. A plan of the app usually needs one request. A build that fails its checks can use the others.
- **No second transfer.** The first lost request ends the build. The outcome is unknown, and nothing is sent again without the person.
- **No app without a result.** When the build fails, the goal shows its state and no other content.
- **Values.** The next run gets the values of the app, up to 16,000 characters. Private values of a device function stay on the phone.
- **Deletion.** The mini-app belongs to the person. It stays in the library when the goal is deleted, and the dialog says so.

## Health

`cloud/HealthRules.kt` has the rules. In the chat and in the voice, Alphy can give hypotheses, name a specialist, and give advice about food. It gives no diagnosis and no change of a medicine. In the background, the agent only puts records in order and prepares questions for the doctor. An urgent sign is the exception: the result opens with the advice to call the emergency services, and the notice comes at any hour.

## When a request fails

| Event | Outcome |
| --- | --- |
| No network, or a failure before the connection | Not sent. The goal waits for the network. |
| Error status, refusal, or an answer that the host refuses | Invalid. One more attempt after 30 minutes. |
| Lost connection or a stopped job after the start of the transfer, also during the build of a mini-app | Unknown. No automatic repetition. The page of the goal offers "Try again". |
| The person presses "Stop" | Stopped. The ledger closes the run first, and then the request ends. A result that is already saved stays. Only "Try again" or new words of the person about the goal start it again. |

The ledger keeps the kind of the last failure and its step, so the page names them after a restart. A failure with no known step has the general text.

The key of the provider stays in `SecureKeyStore`. The job reads it at the start of the run, before it reserves the goal.

## Checks

| Check | What it shows |
| --- | --- |
| `cloud.TalkReaderProtocolTest`, `ui.TalkReaderWorkflowTest`, `memory.TalkAdmissionWorkflowTest` | The request of the reader and each decision of the phone |
| `ui.SentenceToWorkJourneyTest`, `ui.GoalPageWorkflowTest`, `ui.OpenResultJourneyTest`, `ui.TalkCardsLookTest` | The path from a sentence to an opened result, the page of a goal, the notice, and pictures of each screen |
| `cloud.AgentRunWorkflowTest`, `memory.GoalLifeCycleWorkflowTest`, `memory.AreaAgreementWorkflowTest` | The request body, refused answers, no double request, and the life of a goal |
| `tools/proactive/job_check.sh` | Android starts the job with no process of the app, with and without a network. The cases `budget` and `defects` do the complete path of a mini-app: leave, the end of the process, the job, open, change, and open again with no network. The case `progress` reads the silent notice of the job, stops the run from it, and does a run with the notices off. The case `killed` is the control with a force stop |
| `memory.MemoryScheduleDeviceTest` | A real alarm of Android brings a reminder at its named time |
| `cloud.LiveTalkReaderCheckTest`, `cloud.LiveAgentRunCheckTest`, `cloud.LiveHealthCheckTest`, `ui.LiveSpokenGoalTest` | Paid checks of the real model with synthetic data, also with recorded speech in both voice engines and with one real job of Android. `tools/compose_acceptance/run.py live-check` starts them. `LiveAgentRunCheckTest#apps` runs only the two goals that need a mini-app, with 20 requests at most. |

Not in stage 1: a public search for a goal, files and connector data in the background, and a weekly review of the new goals.
