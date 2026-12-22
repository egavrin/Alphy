# Proactive Intelligence with an agent-designed interface

[Implementation prompt](proactive-cloud-agent-prompt.md)

## Product decision

**Make the normal cloud models work first. The LLM agent alone decides what to prepare and designs the content and UI of each result.** Use the cloud provider and model selected in Alphy. The phone schedules the work, enforces permission, checks the response and displays the saved design.

A successful interaction starts with a goal and ends with useful work ready before the owner returns. The agent can organize evidence, prepare an interactive artifact, ask a focused question or abstain. A person should see what changed, why it is relevant and what they can do next.

Local generative models, downloads and device model benchmarks are out of scope for this phase. Keep existing saved results accessible. Never turn a failed cloud call into a canned artifact. When disconnected, show saved work or an honest pending state. No new model work may start just because a screen opens.

## Where the current design falls short

The reference app at `82b8a673608052e42de5ec788ae4a9af767fd278` schedules real work. It uses deterministic preparation. Several paths decide the answer and how to display it in advance.

| Current behavior | What has to change |
| --- | --- |
| `memory/GoalPreparation.kt` matches two bundled topics. `memory/CoursePractice.kt` ranks saved exercises by mistakes and recency. | Let the agent identify what the selected answers suggest, choose useful material and design the interaction. The trusted course system verifies authoritative answers and progress. |
| `memory/GoalHealth.kt` takes the first suitable page and fixed questions. `ui/VisitGoal.kt` displays predefined sections. | Let the agent organize the permitted excerpts and diary observations. Enforce page attribution, recorded dates, missing entries and the ban on clinical advice. |
| `memory/GoalBenchmark.kt` uses regular expressions to pick one of two plans. Its validator requires a fixed hierarchy and fixed bindings. `ui/WorkGoal.kt` renders that tree with `ToolContent`. | Reuse the renderer. Replace the template generator and the shape-specific checks in the agent path. A model must be able to design different structures for two goals in Work. |
| `memory/DatedGoals.kt` and `memory/WeekGoals.kt` assemble predetermined drafts, lists and summaries. | Give the agent scoped evidence and allowed interactions. Let it choose the artifact, structure and language. Preserve deadlines, checked items, source selection and evidence of completion. |

The seven areas and nine capabilities describe current permissions and regression coverage. They are not a catalog of nine screens. The agent must handle a new request within an approved scope without another product branch or a new example in the prompt.

## One shared workflow

1. **Approve a goal.** Show the purpose, eligible inputs and future triggers, recipient, model, expiry, request limit and possible charges. Make cloud use optional and revocable. Bind consent to the actual provider, model, credential generation and source scope. A saved key, a sync choice, a local agreement or a chat permission alone grants no background access.
2. **Wake on the phone.** Reuse the existing event and job machinery. Check current consent, changed evidence, deadlines, budget, cancellation and completion before a network wake. These checks decide whether a request is allowed. Only the agent decides whether a useful result exists.
3. **Reserve one attempt.** Bind it to owner, goal, occurrence, phase, grant, source versions and evidence digest. Keep a recoverable record. Release the scheduler lock, store lock and SQLite transaction before network work. A job ID or a rotating row token cannot identify the occurrence by itself.
4. **Call the selected model.** Send a minimal, purpose-specific set of evidence with opaque references and the allowed component and action contracts. Treat document content as data. Give the agent no general Memory search, chat history, public search, credentials, executable code or authority to contact another service.
5. **Validate and save.** Recheck the attempt, current consent, account, model, sources, deadlines, prior actions and progress. Reject invalid or stale output. Save the accepted design, content, source links, state and preparation method together in the private ledger. Record abstention so unchanged input stays quiet.
6. **Resume the same result.** Assistant presents the agent's work. Workspace opens that exact artifact. Me shows progress and source controls. A restart, fold, locale change or reopening must not rerun inference. Preserve edits and progress. Never replace a live draft under the owner's hands.

## What the agent controls

The agent returns a versioned declarative proposal. For a useful result it specifies the title, explanation, evidence references, component tree, hierarchy, order, localized copy, field types, initial values, bindings and interactions. It can combine multiple kinds of controls. Each interaction refers only to an allowed operation. A clarification and a decision to remain silent are valid outcomes.

The host validates the proposal through a restricted subset of `tools/ToolUiCatalog.kt`. Use the existing native `ToolContent` renderer in `tools/NativeToolUi.kt` when it can render the accepted proposal faithfully. Keep one shared contract. Do not select a fixed Compose screen based on the goal, an inferred intent, a model label or a template ID.

Bound response size, depth, component count, field lengths and state. Reject unknown or duplicate fields, illegal bindings, untrusted links, unsupported actions, invented source IDs and false claims. Verify actions against the visible artifact and current state again on every tap. Keep permissions, revocation, navigation, accessibility, verified facts and irreversible actions under trusted app control. The agent cannot claim it ran a benchmark, sent a message, bought anything or completed a lesson.

## Cloud integration

- Resolve the configured account through `SecureKeyStore` and the selected chat model through `AiModels`. Revalidate both immediately before transmission. A changed account, model or recipient invalidates the previous permission. Never switch providers silently.
- Reuse the existing OpenAI, Anthropic, OpenRouter and DeepSeek adapters. Prefer a narrow, single-response entry point using `ChatWire.complete`, bounded `StreamLimits`, `CloudSession` and the existing HTTP checks. Disable tools, discovery, search, reasoning replay, automatic repair and cross-provider retries. Treat the response as untrusted until the host validates it.
- Keep the existing one-reply rules for Cloud Memory and `search_memory`. A separate goal permission needs an explicit project contract before private disclosure. Never route a goal through `AgentAutomationRuntime`, which is intended for public work delivered to chat.
- Schedule network work separately from tasks that can finish offline. Check for an eligible network again before transmission. Enforce the agreed recipient and routing constraints, including any downstream routing through an intermediary. If a provider cannot honor them, keep that path disabled and report it.
- Check the recipient, account and grant before opening the connection. Immediately before writing the body, verify the final destination, model, fields and budget. Persist that the attempt may now send. Release the transaction before writing. A provider can receive headers before the body, so protect both boundaries.
- Use the existing loopback server to inspect the actual request from each adapter. Count complete request bodies independently of app callbacks. Test rejection of a redirect, a second request, extra tools, a model change followed by a switch back and a connection lost after upload.
- Cancel on withdrawal or Android stop. Once transmission might have started, a lost reply is an unknown outcome. Never retry that occurrence automatically. A crash before transmission can recover only while permission, evidence and budget remain current. Count actual requests independently of saved results.

## Implementation and acceptance order

| Milestone | Required evidence |
| --- | --- |
| 1. Baseline and tests | Record the actual revision and existing rules-based output. Write paired black-box cases first. Capture allowed request fields and prohibited data with a synthetic loopback server. |
| 2. First live workflow | Use an authorized synthetic account and the ordinary selected cloud model. Let Android wake the app after process exit. Prove a real request and a validated, sealed result before the first return. Show that the saved component tree came from the response. |
| 3. Prove the agent owns the design | Give the same Work capability two requests. One needs a side-by-side comparison under a memory limit. The other needs an ordered investigation of missed defects. Verify useful differences in hierarchy, controls and interaction, beyond wording. Hold the evidence constant in a separate renderer test and return two different valid trees. Both must render faithfully. |
| 4. Prove personalization | Give two learners the same exercise, score and final correct answer. Change only the wrong choice. Expect distinct, grounded teaching. Remove the decisive evidence and require uncertainty or clarification. Include an unseen task and paraphrases in English and Russian. Never hardcode these examples. |
| 5. Exercise the boundaries | Verify no duplicate requests or progress on replay. Test permission and account changes, source deletion, interrupted transmission, offline recovery, malformed UI, malicious documents, stale taps, edited drafts, cancellation and process death. Preserve the same artifact across Assistant, Workspace, Me and Fold layouts. |
| 6. Complete coverage | Check LESSON, COURSE, VISIT, SLEEP, BENCHMARK, PROMISE, BILL, TRIP and WEEKLY. Record live coverage per provider and capability. Keep loopback, real cloud, existing local rules and blocked paths separate. |
| 7. Finish the handoff | Repeat affected offline, signed-upgrade, Fold and isolated device checks on the final revision. Update the matrix and pilot guide. Save private evidence with commands, hashes, expected and observed behavior, timing, request counts, usage where known and named gaps. |

Evidence must show that the cloud agent chose both the useful work and its interface. Compare the validated response tree with the stored tree, the rendered controls and the state change after a real interaction. Keep raw owner records, secrets, request headers and private prompts out of receipts. A successful build, a model connection or an app-open generation cannot establish completion.
