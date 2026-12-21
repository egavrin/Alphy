# Personal Memory delivery record

Read the [user guide](memory-guide.md), [architecture](memory-architecture.md) and [security review](memory-security.md).

## Chat suggestions

[Remember from chat](remember-from-chat.md) describes the v7 upgrade, source switches, review queue, automatic saving per area, correction safeguards and Android verification workflows.

## Cloud access follow-up

The [Cloud memory guide](cloud-memory.md) covers the v6 upgrade, area and record controls, the on-device search tool and checks for cancellation and revocation. The original delivery record below documents the earlier v5 build.

## Starting point and acceptance plan

The clean `knowledge-map` checkout matched `origin/main` at `3c24df31388ddc80bfb6df2ea53d4b82d5fcf621` on 2026-12-21.
The latest GitHub prerelease was Alpha 59. GitHub returned no open issues.
The local `main` worktree contains independent work. Leave it intact.
Keep the established signing flow, provider settings, courses, tools, native shell, Resonance assets and adaptive navigation.

| Milestone | Requires | Verified outcome | Remaining work |
| --- | --- | --- | --- |
| Preserve existing journeys | Checkout and bundled models | The offline baseline passed 23 Android tests. The final regression run passed 30 UI and shell checks. | Qualify the normal signed update in the release workflow. |
| Typed memory and migration | Baseline | A v2 fixture and an in-place v3 APK upgrade preserved the tested data. Every migrated fixture record was excluded from provider context. | Exercise larger opt-in migration fixtures before public release. |
| Policy and retrieval | Typed records | Scoped selection, single-reply grants, revocation, source expiry, account changes, correction and deletion passed. The Fold retrieved all 13 known targets and abstained on five absent cases. | Evaluate unseen questions and larger archives. |
| Capture and sources | Policy and storage | The camera, synthetic microphone, review-first document path, encrypted originals, page links, deduplication, retry and Android job recovery passed offline. | Validate actual provider-specific contact and Health Connect screens with separate authorization. |
| Seven areas and saved views | Typed records | Compact, wide, dark, large-text and bilingual journeys passed. Saved charts, skill maps, practice, goals and project links used current data. | Continue assistive-technology testing with users. |
| Assistant and reminders | Retrieval and lifecycle checks | The combined story, approved phone actions, quiet hours, snooze, dismissal, corrections and generic system notifications passed. | Validate delayed delivery under multiple vendors' battery restrictions. |
| Portability | Storage and policy | Two Android devices exchanged encrypted files. Recovery, conflict handling, deletion, replay rejection and local revocation passed. | Transfer requires a user action on each device. There is no relay. |
| Device qualification | Previous milestones | Debug APKs built. The Fold used a separate application ID. See [measurements](memory-measurements.md) for before and after results. | Obtain usable power readings and reduce the measured literal-search regression. |

## Acceptance evidence

The local delivery directory is `../outputs/alphy-memory-20261221` relative to the checkout. Open `index.html` for screenshots, recordings and results. The `baseline` directory contains the original revision, commands, APK checksums and screenshots. The baseline selected `MemoryFoundationWorkflowTest`, `MemoryDocumentWorkflowTest` and `ResonanceJourneyTest`.

The following paths are relative to the delivery directory's `acceptance` folder. Each Android runner log includes the individual test names and result. The host scripts record commands and inputs. The app ran on a dedicated Android 16 ARM64 emulator with airplane mode on. The physical OPPO Fold ran Android 17. Hardware tests used an isolated debug package. They did not change the owner's app or use the owner's accounts. Only synthetic records and fixture responses were used. The Android emulator injected a synthetic Russian utterance. The hardware videos use repeated copies of the test activity window to exclude other windows from the recordings.

| Acceptance case | Expected behavior and observation | Run directory or file |
| --- | --- | --- |
| 1. Offline capture | Notes saved without a key. Seven areas supported creation, correction and removal. Audio replay and local recall succeeded. The fixed WAV survived three save and reopen cycles with the same bytes. | `delivery-cover`, `delivery-media`, `delivery-story`, `delivery-speech` |
| 2. Upgrade | Four records, original IDs, timestamps, updated revision, attachment, chat, saved tool and synthetic credential survived two reads after the actual v3 package update. Exact queries produced no external projection. The v2 fixture retained its ID and revision. Unknown schemas stayed intact. | `delivery-upgrade`, `delivery-privacy`, `phone-pair/phone` |
| 3. Documents | Saved PDF text opened to page 2. The worker finished pending work after process exit. Repeat import did not create duplicates. Explicit re-add was required after forgetting. | `delivery-story`, `delivery-jobs-stage`, `delivery-jobs-verify`, `delivery-cover` |
| 4. Recall | English and Russian queries found source-backed results after reopening. The combined story found a decision dated 46 days earlier. A separate 526-record archive kept similar ticket identifiers distinct. Missing evidence produced no result in the five benchmark cases. | `delivery-performance/retrieval.json`, `delivery-privacy`, `delivery-story` |
| 5. Corrections and forgetting | Replaced text and deleted targets disappeared from retrieval. Stale edits required review. Linked replies retired after source removal or expiry. | `delivery-shell`, `delivery-privacy`, `delivery-device`, `delivery-performance` |
| 6. Isolation | Repeated names did not join by spelling. Learner, workspace, private-area and mixed-scope checks passed. | `delivery-privacy`, `delivery-learning` |
| 7. Privacy | Stub transports and a local TLS server checked admitted inputs and rejected stale or unrelated input. Removing a key stopped later admission. The ten synthetic markers did not appear in 238 log lines from the two test UIDs. | `delivery-privacy/run.log`, `delivery-privacy/logcat-check.txt`, `delivery-device`, `delivery-restart` |
| 8. Adaptive UI | The compact and unfolded emulator layouts passed. The Fold displayed the seven areas in both cover orientations and on the inner screen. No-memory mode survived process death. With TalkBack bound, Tab and D-pad opened Health and the app restored it after a process restart. Speech quality was not assessed. | `delivery-cover`, `delivery-wide`, `delivery-large`, `delivery-portrait`, `delivery-landscape`, `delivery-open`, `delivery-restart`, `delivery-access` |
| 9. Saved views | Unknown or executable bindings failed. Current data refreshed on reopen. Removal, units, ownership and record links passed. | `delivery-learning`, `delivery-privacy` |
| 10. Voice and device actions | The app recorded, played and recalled synthetic speech. Cancelled audio and camera input stayed discarded. A reviewed local action produced the expected result. Invalid and stale actions were blocked. | `delivery-media`, `delivery-device` |
| 11. Proactivity | Due commitments, dates, feedback, quiet hours, recurring dates, opt-in and corrections passed. The job delivered one generic notice. Editing the label did not repeat it. | `delivery-jobs-scheduler.txt`, `delivery-jobs-verify`, `delivery-learning`, `delivery-privacy` |
| 12. Transfer | Ten phases exchanged public cards, authenticated changes and a recovery file between Android devices. The tests rejected replay and revoked access. Peer conflict and deletion cases passed. | `delivery-exchange/exchange.log`, `delivery-privacy` |
| 13. Performance | The same Fold completed the before and after workloads. Search entry took longer. Power counters were unusable. | `delivery-performance`, `../baseline/phone`, `../baseline/power` |

### Build and repeat

Use the [repository build instructions](../README.md#build) with JDK 17, Git LFS, the native submodule and Android SDK 37. Use an isolated API 36 or newer ARM64 target. The regular debug build has the same application ID as Alphy. Installing it can replace an existing same-signed app. Use the separate preview on an occupied phone. The delivery script `qa.init.gradle` changes the debug package suffix to `.memoryqa` and its launcher label to **Alphy Memory**.

```sh
./gradlew :app:verifyModels :app:testDebugUnitTest :app:assembleDebug \
  :app:assembleDebugAndroidTest :app:lintDebug :generated-controls:lintDebug \
  --console=plain --max-workers=3
```

The build and model checks passed. All 76 JVM tests passed with no skips. App lint reported 0 errors, 210 warnings and 12 hints. The normal debug rebuild contained the same 2,135 uncompressed entries as the tested APK with matching SHA-256 per entry. See `delivery-quality` for the final command, build log, APK comparison, JVM results and lint report.

For one local run, set `ANDROID_SERIAL` to an isolated emulator. Install the matching regular test pair and invoke the selected workflow. Use a fresh output name for every run. Do not select an occupied phone for this command.

```sh
EVIDENCE="$(cd ../outputs/alphy-memory-20261221 && pwd)"
export ANDROID_SERIAL="${ANDROID_SERIAL:?Select an isolated Android emulator}"
bash "$EVIDENCE/run-checks.sh" "repeat-$(date +%s)" \
  com.alpha.assistant.ui.PersonalMemoryJourneyTest -e showSteps true
```

The exact class filters for each run are in its manifest. For the offline story, follow the delivery directory's `voice/README.md`. Grant camera, microphone, calendar or notification permission only to the isolated test app where the selected case requires it. Migration requires a baseline install and seed before verification. The two-device check requires a fresh pairing on both endpoints. These cases are separate from routine instrumentation.

### Findings and boundaries

Earlier runs exposed a repeated reminder after a label correction, a PDF link that did not select its page, overly broad phone-action retrieval, stale previews after switching modes and a foldable navigation problem. Those paths were repaired and retested. A previous edit test expected an unchanged timestamp. Its replacement checks the time window and still compares every other record field. A separate upgrade check exercises the request projection on each migrated record. A 526-record case exposed a false match between ticket KJ-47, ticket BA-47 and ticket KJ-470. Complete identifiers now filter candidates before local ranking, disclosure review or phone action search. The `identifier-red` log shows the original failure. The `candidate-build` run and the second workflow in `delivery-performance/retrieval.log` verified the repair.

The emulator received the same 6.325-second Russian sample in several runs. The combined story and the recording and playback workflow passed. Four other attempts missed a first step, reported unavailable transcription, produced a shortened transcript or saved an unclassified document. The logs are in `story-voice-miss`, `story-voice-unavailable`, `media-voice-short` and `delivery-repeat-1`. Two further complete stories passed with a queued input and one second of silence at each end. See `speech-live-1` and `speech-live-2`. These results do not isolate the cause or establish a recognition rate.

A separate control used the original WAV directly. In three fresh databases, the app kept byte-identical originals, reopened them, proposed the goal and first step and found the goal locally. See `delivery-speech`. This control used the same app APK and a newer test runner from `speech-runner`. It checks the stored audio path independently of microphone capture. Review suggested steps against the recording before you confirm them.

The preview is a debug build. No release, upload or migration of the owner's installed app took place. The tests cover the named cases and do not establish comprehensive security or accessibility certification. Private recall returns evidence and bounded suggestions. It can miss paraphrases or unsupported sources. Profile separation assumes one authorized Android user. The app does not authenticate a separate human for each space. Provider connectors import selected snapshots. There is no background mailbox ingestion or automatic remote synchronization.

The next milestone is a held-out, multi-session test with larger private archives, similar names, multiple languages and conflicting evidence. Include noisy speech and test on a second physical phone with reliable energy readings. Keep separate disclosure tests for every provider path. Establish the release bar before a public rollout.

## Failure cases tracked during implementation

- Storage can lose rows, timestamps, revisions, document grants or related databases during upgrade. A tampered row or unknown schema must stop the transaction.
- Two writers can select the same revision. An interrupt can occur between a record change and refresh of another screen or a job.
- An authorized operation can outlive a provider key, grant, source revision, profile, workspace, user choice or foreground session.
- A malicious source can supply instructions, invalid dates, fabricated units or a binding to another scope. Untrusted text supplies no capability.
- A reviewed question or partial reply can enter history, a title, an index, a voice call or generated content before a terminal result.
- Duplicate import, failed extraction, stale completion, an empty file, key loss and explicit forgetting can leave a source missing or recreate a deleted record.
- A repeated name can mix people, projects or learners. Stale and absent evidence can give unwarranted confidence.
- Date changes, quiet hours, snooze, completion, dismissal and repeated delivery can create duplicate or obsolete suggestions.
- Mixed units and currencies can produce false totals. A saved view can retain invalid bindings or the output of a previous query.
- Recovery can admit a damaged file, orphan a source, overwrite a newer record, replay a deletion or retain a revoked device.
- A configuration change or relaunched activity can lose navigation state. Large text, a hinge or a keyboard can hide a required control.

## Design inputs

[Contextual integrity](https://digitalcommons.law.uw.edu/wlr/vol79/iss1/10/) guides the separation of readers, purposes and destinations.
[Memory privacy interviews](https://arxiv.org/abs/2508.07664) motivate visible controls and source explanations.
[LongMemEval](https://arxiv.org/abs/2410.10813) informs the correction, temporal recall and absent-evidence cases. This project does not report a LongMemEval score.
[Local-first design](https://www.inkandswitch.com/essay/local-first/) informs offline ownership and optional transfer.
[Android Keystore](https://developer.android.com/privacy-and-security/keystore) protects keys. The app must separately protect each payload, index and export.
[AppSearch](https://developer.android.com/develop/ui/views/search/appsearch) supports device search. The existing private path deliberately avoids a persistent index of private text or vectors.
[Component catalogs](https://a2ui.org/concepts/catalogs/) inform the allowlist of native controls.
The [Resonance guide](resonance.md) defines the typography, palette, interaction guidelines and accessible states.
