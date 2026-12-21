# Proactive Intelligence

## Reuse and gaps

The clean `knowledge-map` checkout matched `origin/main` at `988820331c7440b14132d516fba667028f1f443f`.
The research revision `3c24df31388ddc80bfb6df2ea53d4b82d5fcf621` is its parent.
The separate `main` worktree at `e460727c` contains independent work.
The paths below are relative to `app/src/main/java/com/alpha/assistant/` at `98882033`.

| Path | Reuse | Gap or boundary |
| --- | --- | --- |
| `memory/PersonalMemory.kt`, `memory/MemoryStore.kt`, `memory/MemoryVault.kt` | Owner, areas, typed facts, revisions, scoped reads, transactional writes and Keystore-wrapped content keys | A saved goal alone grants no background access. A separate local agreement must bind its revision and sources. |
| `memory/MemoryDocument.kt`, `memory/MemoryIngestion.kt`, `memory/PdfTextService.kt`, `memory/connectors/ConnectorReader.kt` | Local document selection, isolated PDF extraction, page text, encrypted originals and selected connector snapshots | An extract cannot confirm a date or issue a command. A snapshot grants no standing access. |
| `ui/Composer.kt`, `ui/ShellViewModel.kt`, `ui/MemoryWindowProtection.kt` | A scoped `ComposerState` already receives on-device dictation. The shell can protect private surfaces. | Ordinary `editDraft` persists each change before send. A private capture must start before the first keystroke. Live voice and regular chat have separate provider paths. |
| `automations/AutomationRuntime.kt`, `automations/AutomationStore.kt`, `automations/AgentAutomationRuntime.kt`, `data/ShellStore.kt` | Approval binds a revision. The run store claims an occurrence before effects. | `markAgentReady` serializes JSON into `agent_runs.result`. `publish` calls `appendAutomationMessage`, which serializes into `automation_messages.body`. Keep private output and inputs out of both paths. |
| `automations/AutomationComponents.kt`, `memory/MemoryJobs.kt`, `memory/MemoryAgenda.kt`, `memory/MemoryFollowUps.kt` | Reconcile boot, replacement and clock changes. Use persisted jobs, bounded retries and one next due time. | The existing reminder budget and follow-up prompts do not prepare artifacts. Claim private occurrences and publish references in the same encrypted transaction. |
| `store/ContentStoreClient.kt`, `store/StorePack.kt`, `ui/StoreWalk.kt`, `store/MyMap.kt`, `ui/world/MapState.kt` | Validate a pack, walk its checked steps and record each subject once. | A cached land or picture does not include a playable lesson. The trail currently needs a live session. Use packaged lessons offline. Keep public lesson data separate from owner progress. A star records completion only. |
| `ui/DesktopPane.kt`, `courses/CourseStore.kt`, `tools/ToolStore.kt`, `tools/ToolUiCatalog.kt`, `tools/NativeToolUi.kt`, `sandbox/SandboxClient.kt` | Workspace reopens stored IDs. The catalog validates a closed set of controls. | Keep one private artifact in Memory. Reuse the native renderer with host-owned events. Never give the sandbox access to private stores. |
| `agent/`, `capabilities/`, `automations/AutomationExecutor.kt` | Reviewed Android actions and explicit handoff results | No verified remote-computer adapter or outcome receipt was found. Computer execution stays unavailable. |

The audit also used [Automations](automations.md), [Cloud integration](cloud-integration.md), [Resonance](resonance.md) and [Personal Memory](personal-memory.md).

## Acceptance gates

1. On a disposable, offline owner install, opt into one scoped goal through Assistant. Leave the app. A real job must persist the result before the next screen opens.
2. Start the checked lesson in Assistant. Resume the same step from Workspace after process death. Complete it once. Verify one progress event, one map entry and a future review.
3. Replay wakes and completion. Exercise a stale revision, a pause, a stop, an external completion, deletion, a profile switch, unavailable content and a failed write. No obsolete result may open.
4. Bind an appointment to an explicit date and selected record. Check attribution and page access. Cancel or change the source before and after preparation. Keep the 14-day log and follow-up separate from appointment consent.
5. Delegate a comparison. Check the persisted plan, editable tracker, unavailable execution, unchanged measurement status, feedback and cancellation.
6. Inspect stores, provider calls, system notifications and logs for synthetic markers. Check English and Russian, cover and inner displays, rotation, larger text, keyboard navigation and reduced motion.
7. Test a signed upgrade in isolation. Alpha 59 (`d720d544`) used schema 2. Its `memory/MemoryStore.kt` rejects all other versions. The audited head uses schema 7 and validates old rows. Never downgrade a migrated store.

Before implementation, the Android 16 Fold emulator ran the two Memory foundation and document suites and the Resonance journey suite.
All 23 checks passed after the host dismissed the emulator lock screen. With the lock screen in front, five UI checks timed out.
