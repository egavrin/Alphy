# Proactive work with a cloud agent

The design is in [the initiative design](superpowers/specs/2026-12-22-proactive-initiative-design.md). This page describes stage 1 as it is built.

## Product decision

The person talks to Alphy and fills no form. The talk gives the goals. After one agreement for an area, Alphy works on the goals of this area while the app is closed. The cloud model decides what helps with a goal and designs the screen of the result. The phone keeps the data, makes the schedule, checks each permission and each answer, and shows the saved result.

A screen that opens never starts a request. When a request fails, the app shows the state of the goal and no prepared text.

## From a sentence to ready work

| Step | Code | Rule |
| --- | --- | --- |
| 1. Read | `cloud/TalkReader.kt` | One request for each new message of the person, beside the answer. It has the message, the day, the time zone, and the open goals of agreed areas. It has no tools and no other record. If the last words of a spoken message come during the request, the complete message gets one more request. |
| 2. Admit | `memory/TalkAdmission.kt`, `memory/TalkChecks.kt` | The phone checks the source words, secrets, the date, repeated items, and the area. It saves the item with Undo, asks one question, or drops the item. If a child is the listener, the question whose words they are waits for the end of the voice talk. |
| 3. Agree | `memory/CloudMemoryPolicy.kt` | The first goal of an area asks one time for the agreement. The agreement names the service and the credential generation. "Not now" stops the question for this area for some time. |
| 4. Reserve | `memory/AgentGoals.kt` | One attempt for one occurrence of a goal. Its digest has the revision of each permitted fact. No lock is held during the request. |
| 5. Ask | `cloud/AgentRun.kt`, `memory/AgentJobs.kt` | One request with no tools and no search. The answer is one JSON object: a native screen, a lesson that the phone has, one question, or nothing. |
| 6. Save | `cloud/AgentRun.kt`, `memory/AgentGoals.kt` | The phone checks the complete answer again and saves it only if no permitted fact, agreement, or account changed. |
| 7. Tell | `memory/Attention.kt`, `memory/MemoryJobs.kt` | A notice has no private text. Three offers in a day are the limit. A time that the person said, and an urgent health sign, do not use this limit. An exact alarm brings the named time if Android permits it. Without this permission the reminder can be late, and the page of the goal says so. |
| 8. Continue | `memory/AgentGoals.kt` | Each goal has a next step, or a visible reason why it waits. The next request gets the entries of the person in the earlier result. |

## What the agent controls

The agent chooses the form of the result, the components, their order, the texts, the fields, and the first values. The host accepts the types of `tools/ToolUiCatalog.kt` and shows them with `ToolContent`. A saved screen has no script, so only a control that writes its own value can have an action. About the person, it uses only the given facts. It can use general knowledge of the subject, so that the result helps before the person writes a word. The host refuses unknown and double keys, images, video, links, sources that are not in the request, and lessons that the phone does not have.

The agent does not control permission, schedule, notices, or the end of a goal. It cannot say that it sent, bought, or measured something.

## Health

`cloud/HealthRules.kt` has the rules. In the chat and in the voice, Alphy can give hypotheses, name a specialist, and give advice about food. It gives no diagnosis and no change of a medicine. In the background, the agent only puts records in order and prepares questions for the doctor. An urgent sign is the exception: the result opens with the advice to call the emergency services, and the notice comes at any hour.

## When a request fails

| Event | Outcome |
| --- | --- |
| No network, or a failure before the connection | Not sent. The goal waits for the network. |
| Error status, refusal, or an answer that the host refuses | Invalid. One more attempt after 30 minutes. |
| Lost connection or a stopped job after the start of the transfer | Unknown. No automatic repetition. The page of the goal offers "Try again". |

The key of the provider stays in `SecureKeyStore`. The job reads it at the start of the run, before it reserves the goal.

## Checks

| Check | What it shows |
| --- | --- |
| `cloud.TalkReaderProtocolTest`, `ui.TalkReaderWorkflowTest`, `memory.TalkAdmissionWorkflowTest` | The request of the reader and each decision of the phone |
| `ui.SentenceToWorkJourneyTest`, `ui.GoalPageWorkflowTest`, `ui.OpenResultJourneyTest`, `ui.TalkCardsLookTest` | The path from a sentence to an opened result, the page of a goal, the notice, and pictures of each screen |
| `cloud.AgentRunWorkflowTest`, `memory.GoalLifeCycleWorkflowTest`, `memory.AreaAgreementWorkflowTest` | The request body, refused answers, no double request, and the life of a goal |
| `tools/proactive/job_check.sh` | Android starts the job with no process of the app, with and without a network |
| `memory.MemoryScheduleDeviceTest` | A real alarm of Android brings a reminder at its named time |
| `cloud.LiveTalkReaderCheckTest`, `cloud.LiveAgentRunCheckTest`, `cloud.LiveHealthCheckTest`, `ui.LiveSpokenGoalTest` | Paid checks of the real model with synthetic data, also with recorded speech in both voice engines and with one real job of Android. `tools/compose_acceptance/run.py live-check` starts them. |

Not in stage 1: a public search for a goal, files and connector data in the background, and a weekly review of the new goals.
