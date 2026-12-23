# Alphy interaction guide

## Audit before implementation

The baseline is `cf5253b4`, the current remote main revision on December 21, 2026. Graphify links `AlphaShell` and `Composer` to `ShellViewModel` and `ShellStore`. The source and baseline Android captures confirm these gaps.

| Journey | Existing behavior and gap | Acceptance check |
| --- | --- | --- |
| First question | A three-step wizard precedes the desktop. It emphasizes credentials. The activity forces Russian and 1.0 font scale. | Launch into Assistant. Type or dictate without a setup tour. Explain which answers need a provider. |
| Text and voice | The chat and voice bridge already share a conversation. The mascot pulses on a timer during speech. | Match motion to recorded input or played samples. Stop and return to the same draft. |
| Narrated lesson | The dialogue stage already hosts interactive content and narration. | Keep that stage mounted. Open a lesson, interact and interrupt the speaker. |
| Device action | Agent plans, access gates and results already exist. | See the proposed effect. Decline or cancel. Show the real result or an actionable failure. |
| Document | The composer reviews context but has no private document import. | Import a synthetic document locally, review the extract and open its original. Reject unreadable input without a blank record. |
| Memory question | Settings lists undated facts. The store writes plain text. The provider and agent can retrieve matches automatically. | Encrypt records. Require a deliberate choice of source. Show matching evidence and keep private content out of unrelated requests. |
| Reuse | Desktop tiles, app library, saved courses and automations have different entry points. | Reach these tools from Workspace. Reopen, revise and save through the original host. |
| Resize | Navigation 3 and the window library already handle app previews and hinges. | Preserve selection, draft, voice and detail on resize. Keep important controls clear of the hinge. |
| Failure | The shell has retry and permission handlers. Offline capabilities are hard to find. | Deny microphone access and disconnect the network. Offer text, local Memory and recovery. |

## Ordered work

1. Preserve the data contracts and write failure checks first. Update semantic roles, native Resonance and adaptive navigation.
2. Connect real input and playback, simplify the conversation, and retain interruption and staged lesson behavior.
3. Secure Memory and its derived data. Add document import, provenance, search, correction, export and deletion. Connect Workspace to the existing libraries.
4. Remove the first-run barrier. Restore system typography, English and Russian. Explain context, permissions and offline recovery at the point of use.
5. Exercise the journeys on Android with synthetic data. Review phone and Fold captures at normal size, record limitations, and prioritize remaining work.

## Research and observable requirements

[Amershi and colleagues, CHI 2019, table 1](https://www.microsoft.com/en-us/research/publication/guidelines-for-human-ai-interaction/) provide design guidance. Their practitioner study does not demonstrate a benefit for this product. Each row gives a check for Alphy.

| Guideline | What a person can verify |
| --- | --- |
| 1 | The first screen gives concrete examples of supported tasks. |
| 2 | A missing service, an uncertain extract or an incomplete reply has an explicit label. |
| 3 | Permission requests appear when a person invokes the relevant action. |
| 4 | The current task and source stay beside the result. |
| 5 | The app respects system language, text size, quiet use and turn boundaries. |
| 6 | No name, demographic trait or medical conclusion comes from a default profile. |
| 7 | One composer accepts text, speech and context. |
| 8 | Stop, Back and Cancel end their stated action. No pulse continues after interruption. |
| 9 | A person can correct a draft, a saved record or a generated application. |
| 10 | When the target is ambiguous, ask for a choice before an action. |
| 11 | A source or a proposed action explains what led to a result. |
| 12 | A change of input or window size retains the current conversation. |
| 13 | Explicit preferences and chosen records supply context. No silent collection is necessary. |
| 14 | An edit invalidates stale references. Existing user data survives an update. |
| 15 | A person can change one record or retry one reply independently. |
| 16 | Before export, deletion or provider access, show which data the action affects. |
| 17 | Settings retains provider, voice, appearance and device access controls. |
| 18 | Update notes and current service status disclose changes in availability. |

[Jonauskaite and Mohr](https://link.springer.com/article/10.3758/s13423-024-02615-z) reviewed 132 articles with 42,266 participants in 64 countries. The review links some cool hues and white with low arousal and positive associations. Many associations overlap. Use restrained accents. Do not promise health, trust or learning effects.

[The voice feedback studies](https://scholarx.skku.edu/item/d6a82d48-f856-469e-88d4-a51aaba6e96b) compared feedback patterns and explicit turn cues in two small samples. Perceived attention does not establish recognition accuracy. Show the microphone separately from the reply state. Never simulate attention.

[Bar and Neta](https://pubmed.ncbi.nlm.nih.gov/16913943/) studied contour preferences. Use rounded strokes and controls. Keep the stop symbol distinct. [WCAG non-text contrast](https://www.w3.org/WAI/WCAG22/Understanding/non-text-contrast.html) requires at least 3:1 for essential graphics against adjacent colors. [WCAG use of color](https://www.w3.org/WAI/WCAG22/Understanding/use-of-color.html) also requires a visible cue beyond hue. Test active controls, selected tabs, focus, errors and privacy labels without hue.

## Design system

`app/src/main/java/com/alpha/assistant/ui/AlphaTheme.kt` defines the semantic roles. Use `AlphaStyle`, `MaterialTheme.colorScheme` and `ResonanceContext` in the UI. Keep raw colors, font sizes and corner radii in that file. `StyleSheetTest` checks the palette and contrast.

| Role | Light | Dark | Use |
| --- | --- | --- | --- |
| Canvas | `#F7F6F2` | `#15171D` | Page and navigation background |
| Card | `#FFFFFF` | `#20232C` | Fields, output previews, detail surface |
| Ink | `#20232B` | `#F1F1F5` | Titles, text, controls |
| Muted | `#626670` | `#BCBCCA` | Supporting text, input outlines |
| Accent | `#555AD7` | `#B0B3FF` | Primary action |
| Bubble | `#E5E4F7` | `#34355B` | A message from the person |
| Voice glow | `#A7A8F5` | `#7479D5` | Decoration at a nonzero audio level |

| Context | Mark in light mode | Small text in light mode | Dark mode |
| --- | --- | --- | --- |
| Chat | `#555AD7` | `#494EC4` | `#B0B3FF` |
| Learning | `#A86A20` | `#885211` | `#F0BB75` |
| Health | `#287D69` | `#1E6957` | `#80D6BD` |
| Device control | `#397EAB` | `#28648C` | `#8FCAF5` |
| Creation | `#9C639E` | `#844D87` | `#DEAAE0` |

Use Inter at 16/24 sp for conversation text, 26/32 sp for the app title and 13/18 sp for auxiliary labels. Source Serif 4 at 28/34 sp and 18/27 sp separates reading titles and long-form reading from controls. The diagram renderer retains the font used for its layout measurements. The composer has a 28 dp radius. Output surfaces use 16 dp corners. Round actions have 48 dp touch targets. The small blue glow never carries status.

### Mark and motion

The [vector](resonance.svg) and [Android drawable](../app/src/main/res/drawable/ic_alpha.xml) share a 120 by 112 viewport. Preserve the order, taper, slant, spacing and unequal lengths of the first four paths. The fifth path is the detached particle. The adaptive icon uses the white inset foreground on indigo and reuses the silhouette for the monochrome layer. The static launcher includes the particle. The idle in-app mark omits it.

`ui/Resonance.kt` parses the paths once per vector. Its draw callback reads normalized signal levels. The supplied motion study has 112 frames at 40 ms per frame. Only outstanding tasks use its 4.48 s loop. The app does not bundle the motion study. A system animation scale of zero leaves a static mark in each state.

| State | Evidence in the app | Rendering and control |
| --- | --- | --- |
| Ready | No request, input or output in progress | Four still strokes |
| Listening | Microphone open, with input level and voice activity | Input moves the strokes. Silence is still. Mic on or off remains visible. |
| Preparing | A reply or connection is pending | Small coordinated motion and particle. Say what is pending. |
| Speaking | Audio above the voice threshold at the playback head | The mark follows played samples. A pause, flush, lost focus or interruption stops motion. |
| Working | A named operation is outstanding | Moving particle and a specific task or step. Keep Stop available where the operation can stop. |
| Waiting | A choice, review or permission is necessary | Calm mark and the next available action |
| Unavailable | Offline state, failed operation or denied permission | Explain the limit in text and offer retry, settings or local work. |

`AndroidLiveAudio` measures played PCM in 25 ms windows. The meter retains levels and playback positions. It does not keep a second copy of audio. The playback head does not measure sound at the listener’s ear. Hardware mute, output routing and acoustic echo require separate checks. Spoken approval stays gated by the existing device echo policy. Ordinary phone actions require on-screen review on unqualified devices.

### Reusable surfaces

- `AlphaShell` and `HomeNavigation` own Assistant, Memory and Workspace. At 660 by 400 dp or larger, use the side rail. The phone tab row yields to the keyboard. Use tab semantics and a visible underline or selected surface and weight.
- `AssistantWelcome` uses current provider availability. The optional guide is under the lock. A suggestion fills a draft. It performs no action.
- `Composer` routes text and dictation to the current draft. `ComposerState` scopes Memory questions, course input and action corrections. Closing a scoped draft restores ordinary chat. Editing a plan cancels its voice approval. Execute requires the current revision.
- `ChatMessageCard`, `AgentPlanCard` and `DialogueStage` keep the source, preview, permission or result beside the relevant request. A successful handoff means that Android accepted an intent. Only the destination app can confirm an external effect.
- `MemoryLibrary` displays list and detail together with at least 510 by 360 dp of content area and font scale up to 1.3. Short or large-text windows use one pane. Selection, search, draft and import work live outside the pane layout.
- `DesktopPane` presents Workspace. It opens the existing app, course and automation libraries. Recent apps and pinned outputs use their saved IDs and original hosts.
- Android selects English or Russian for the shell. Keep translations under `app/src/main/res/values-en` and `values`. The resource-only `:generated-controls` module supplies generated apps with their own language choices. Run `MiniAppHostLanguageWorkflowTest` after changing those mappings.

## Data and service boundaries

| User choice | Processing and retention |
| --- | --- |
| Dictate | GigaAM recognizes English and Russian on the device. Review a draft before sending it. Listening for the name is opt-in. |
| Talk | OpenAI handles live AI replies. Phone mode sends transcripts. GPT-Live sends microphone audio. Silero speaks Russian. Optional external speech or decision services receive the content described in voice settings. |
| Save in Memory | The private SQLite store encrypts the content, category, timestamps, extracted source and source URI using AES-GCM with an Android Keystore key. Row ID, origin type and revision remain visible to the store. A known version 2 store upgrades transactionally. A failed migration retains the original records. |
| Import | Android’s document picker requests a local source. Alphy reads UTF-8 text, Markdown or a text PDF up to 8 MiB and 32 pages. Extracted text is limited to 64,000 characters. The reader runs off the UI thread. PDF parsing uses a fresh isolated Android service. Review the labeled extracts before saving. There is no OCR or medical inference. |
| Ask in Memory | Local search shows up to three passages with source links. A question scoped to one record stays in that record. Local questions stay out of chat history. Search embeddings for private records do not enter a persistent index. |
| Cloud memory | One page has one switch, one rule for all areas, and a switch for each area. A record can stay private. The chat input shows what the service can see, and a pause control. For model-requested review, the question has already gone to the service. Saved text waits for approval. Automatic access requires a separate choice. See [Cloud memory](cloud-memory.md). |
| Send once | The review names the service and shows the draft and matched record text. The request checks the consent identity and record revisions again. Search is off. The answer is encrypted and private exchanges stay out of later provider context. See [cloud integration](cloud-integration.md). |
| Export or open a source | A plain-text export leaves the encrypted store. The user selects its destination. Opening the original grants the viewer read access. The original remains under the source provider’s control. |
| Delete | Delete the selected revision, release the last owned document grant, retire linked answers and redact linked action data. Startup reconciles missing record IDs after interruption. Alphy cannot delete previously exported copies, provider-side data or independent user messages. Older replies without source IDs cannot be associated reliably. |

[Android Keystore](https://developer.android.com/privacy-and-security/keystore), [Android document access](https://developer.android.com/training/data-storage/shared/documents-files) and the [PdfRenderer security guidance](https://developer.android.com/reference/android/graphics/pdf/PdfRenderer) inform these boundaries. The encrypted store does not cover ordinary conversations, generated apps or exported files. Retain the existing secure credential store. Avoid logging records, credential values and microphone data.

## Review and release checks

A new user can search or save a record before connecting an AI service. The lock opens service and permission details. The landscape button opens chat history and settings. The composer always belongs to the displayed conversation or review. Check that the ordinary draft returns when a review closes. Review [the phone and Fold captures](../evidence/resonance/index.html) at their intended display size.

- **What is active?** Read the turn label and microphone state without color. Start a reply, play speech, insert silence and interrupt. The movement must stop with the played signal. An active session can remain open while the speaker is quiet. Reduced motion keeps the labels and controls.
- **What changed?** Correct a five-minute timer to ten minutes, cancel, then approve a fresh request. Only the approved handoff may reach Clock. A handoff does not verify that a timer started. Android [queues a notification](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/services/core/java/com/android/server/notification/NotificationManagerService.java). Check [active notifications](https://developer.android.com/reference/android/app/NotificationManager#getActiveNotifications()) for the same ID before reporting success. If it never appears, report an uncertain result. Never repeat the post to obtain a receipt.
- **Where is the source?** Attach a text PDF, inspect the extract and choose Save. Search for text on page two. Ask locally with the network off. Open the source, edit the record, export it and delete it. The original file must survive. Review and dismiss a separate one-reply cloud request. Assert that dismissal makes no provider call.
- **Can I continue?** Open a lesson during speech and change a control after interruption. Open an app from Workspace and check its saved result. Fold and unfold with a selected record, an unsent draft and an active voice turn. Check the same tasks at large text sizes.

The input, flat reply, right-aligned user bubble and bottom destinations follow the phone reference. The voice mark replaces its waveform. The same four strokes replace the older emblem on the wide rail. At wide widths the Memory list and source remain visible together. A record with no original document names its actual origin. Lesson imagery comes from the saved interactive scene. The app does not insert a stock preview or calendar result.

Android can treat transfers separately from backup. The app keeps backup disabled and explicitly excludes all app data domains in the [transfer policy](../app/src/main/res/xml/data_extraction_rules.xml). The app cannot move the private Keystore keys to another device. Export the records you want to move before changing phones. See [Android backup and transfer rules](https://developer.android.com/identity/data/autobackup).

On a Fold, test the change from one pane to a saved app and its preview, then back to the filtered library. Navigation 3 can keep the shared library entry in a previous scene when both transitions end immediately. For paired scenes, remove the old content and let the incoming scene appear over 100 ms. The system’s motion setting governs this transition. Test the return path after both Discard and Apply with animations enabled and disabled.

### Reproduce a representative run

Use the repository Android SDK and Java 17. Start a dedicated API 36 Google APIs Pixel 9 Pro Fold emulator in its folded state with English, normal type and animations. The suite installs both debug APKs. Use an isolated emulator with synthetic data. The live checks use the repository credential relay and can incur provider charges.

```sh
export ANDROID_SERIAL=emulator-5582
./gradlew :app:verifyModels :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug :generated-controls:lintDebug
python3 -m unittest discover -s tools/compose_acceptance -p test_harness.py
python3 tools/compose_acceptance/run.py suite --serial "$ANDROID_SERIAL" --output evidence/resonance --label first-review \
  com.alpha.assistant.ui.ResonanceJourneyTest \
  com.alpha.assistant.ui.ResonanceDeviceWorkflowTest#navigateAConversationAndReopenItsSource \
  com.alpha.assistant.ui.ResonanceDeviceWorkflowTest#paperclipToAndroidPickerToSearchAndRemoval \
  com.alpha.assistant.ui.ResonanceDeviceWorkflowTest#foldAndUnfoldKeepTheSelectionAndUnsentText \
  com.alpha.assistant.ui.ResonanceDeviceWorkflowTest#unfoldWhileSpeakingThenInterruptAndReturnToTheSameChat \
  com.alpha.assistant.ui.StageTemplateWorkflowTest#aLessonRemainsInteractiveAcrossNativePlaybackAndAnInterruption \
  com.alpha.assistant.agent.AgentChatWorkflowTest#cancellingSendsNothingAndOpeningClockDoesNotClaimATimerWasSet \
  com.alpha.assistant.tools.AppFileChatWorkflowTest#createUseAndReopenFromWorkspace
```

[Verification record](../evidence/resonance/verification.md) includes run identities, permission setup, live cases, expected and observed behavior, and unverified items. The local evidence directory is ignored by Git. Each new run needs a fresh label.

### Observed service interruptions

The live Moon dialogue lost its connection during the second spoken turn on one run. Alphy showed the connection loss and kept the generated illustration in the conversation. The trace does not identify which network component closed the connection. In a separate course run, a request failed while the next slide was being prepared. The first slide remained available. Keep both failure captures with the successful runs in the [verification record](../evidence/resonance/verification.md).

### Remaining work in priority order

1. **Before release**, check an upgrade with a disposable copy of representative older data. Simulate key loss, storage exhaustion and cancellation during migration. Review all places where private content can leave the device, including manual exports. Recheck backup exclusions on the target OEM. Verify release signing and the production package separately.
2. **Before a broad voice rollout**, reproduce the disconnect across networks. Check that the user can reconnect without repeating the request or replaying a completed action. Test a physical microphone, earpiece, speaker, Bluetooth, audio focus and an incoming call with a consenting speaker. Check TalkBack traversal in both languages and touch access on narrow and unfolded hardware. Automated accessibility nodes and playback-head measurements cannot validate those experiences.
3. **Improve reliability and language coverage.** Track provider delays and failed generation on weak connections. Keep the last usable slide and retry available. Review legacy and generated-tool strings in context with native speakers. Prioritize user-visible lint findings and accessible input for embedded 3D views.
4. **Only with a supported service**, add remote computer control with explicit pairing, per-target permissions and outcome receipts. Today the action surface covers the Android device. Add OCR only after choosing an offline reader and a way to review uncertainty.
