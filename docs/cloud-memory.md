# Cloud memory in Alphy

**AI access to memory** controls model access on one page. Open it from the status line under the title of Memory, from the line above the chat input, or from **Settings → Data and services**. The phone keeps the original records. You can search them offline. Connecting a service, saving a note or pairing another device grants no model access.

To control which details Alphy may learn from new messages, open [Remember from chat](remember-from-chat.md). The two sets of rules are independent. An area that allows personalized answers still excludes notes learned from chat.

## Choose a rule

The first line of the page says what the connected service can see now. One switch opens the memory. A sheet names the service and the included areas, and its button gives access to all seven areas. The same switch removes all access with one tap, also in a pause and without a key.

While the switch is on, one choice applies to all open areas. Each area has its own switch. An area shows its rule only when the open areas differ. To keep one record away from the service, open the record and choose **⋯ → Do not show to AI**. **Records with their own rule** lists these records. The mark of a private record stays when you turn the access off and on again.

| Rule | What happens when you ask a question in Assistant |
| --- | --- |
| Area switch off | The records of the area stay out of cloud chat, including the attachment menu. This is the initial setting. |
| **Ask each time** | The model can ask for relevant information. The question has already reached the chat provider. Alphy shows the service and exact excerpts. Clear any unwanted items. **Send once** releases the checked items for this answer. **Cancel** sends no excerpts. |
| **Use in answers** | The named provider can receive relevant excerpts automatically when it requests them. A new credential pauses this permission, even for the same provider. |
| **Prepare in advance** | It includes **Use in answers**. Alphy can also send permitted records of this area for a goal while the app is closed. The records from before the agreement take part only if you select them. Files, documents, and recordings do not take part. A new credential pauses this permission. |

Area rules cover existing and future eligible records. Clearing **Do not show to AI** gives the record the rule of its area again. Closing an area removes all broader sharing permissions. Setting it to Ask also revokes automatic exceptions. More restrictive exceptions stay in place when you enable an area.

For example, set Work to automatic and choose **Do not show to AI** for a confidential project note. Ask which location you chose for the Harbor project. Alphy can use the permitted decision and omit the confidential note. If any match requires review, you see the entire proposed selection first.

Above the main chat input, **Pause** starts **Chat without Memory**. **Resume** uses the saved choices again. A pause belongs to the open chat and lasts until you resume. Prepared work for goals continues in a pause. To revoke access to every record, turn off the main switch. This option works while paused. It clears automatic sharing and manual review permissions, including record exceptions. It keeps your notes and separate permissions for phone and home tools. Use **Ask Alphy about this** inside Memory for a private local question. Any separately configured home model has its own confirmation.

**Privacy limit.** A cloud service receives the question you type into Assistant. A service can keep information it receives. Changing a rule prevents future sharing. It cannot retract a previous request. Share information about other people only when you have authority to do so.

## What qualifies

Only direct, current, typed records in the owner's Me, Health, People, Learning, Work, Finances and Life areas qualify. Files, document text, recordings, Inbox items, connector data, inferred records, imported chat messages, restricted origins, expired records, learners and separate workspaces cannot qualify through a broad rule. Restored, moved or received records start with a local exception. An eligible record can be reviewed again on the receiving device.

Previously approved Me notes retain manual review in the attachment menu. This alone never enables the model tool. A new permission for phone actions or a home model cannot enable cloud chat. Automatic consent does not grant those tools access.

## How a lookup works

1. A new message in the regular chat input can offer `search_memory` to the selected provider. The declaration contains a query schema. It contains no records, area list, local identifiers or credentials. Existing chat and provider settings still apply to the normal request.
2. The model can ask for one specific phrase from the current question. For example, it can send `{"query":"Harbor project"}`. The app rejects multiple calls, extra fields, duplicate keys, partial words and terms outside the question. A model cannot choose the database, profile, area, record, provider or grant.
3. The phone checks the active profile and permissions before ranking. Local ranking uses lexical evidence, record types, identifiers and time limits. It compares eligible records with the full question first. The model's phrase can narrow the results. A question with no qualifying match gets a local no-match message.
4. Alphy selects up to five matches. Each result contains one passage of up to 440 characters, with an optional amount, unit, observation time or due date. A review can only remove matches. The manual path for earlier Me notes still shows the original text and rejects over-budget submissions.
5. The host records the protected question, source identifiers, revisions and service before releasing the result. It checks the current credential generation, policy version, session, record revisions and deadlines again at HTTP admission and on completion. The lookup and its single-use grant each have a 120-second limit. The earlier deadline applies.
6. The answer request contains the current question and authorized excerpts. The provider adapter preserves the call protocol. The app disables further tools and accepts only a text answer. It excludes the private exchange from later context, actions, web searches, lessons, generated apps and automations. Use the source links under the answer to check it. Editing, deleting or expiring a source retires its dependent answer.

The model can decide that no lookup is necessary. A brief, ambiguous question may miss a record. Use a project name, identifier or date, or review the matches yourself from the attachment menu. Voice sessions, screen invocations, retries, attached files and background jobs cannot start this lookup. A background run for a goal has its own request, which [Proactive work](proactive-cloud-agent.md) describes. **What Alphy sent** on the page **AI access to memory** shows each of them.

## Verification

The Android workflows use isolated databases, Android Keystore and local HTTP fixtures. They require no paid provider or user data.

| Workflow | Evidence to inspect |
| --- | --- |
| `memory.CloudPolicyWorkflowTest` | All seven areas, exceptions, policy changes, a second store, key rotation, restoration and stale selections |
| `memory.MemoryPeerWorkflowTest` | A new transfer and a later incoming edit both lose automatic permission |
| `cloud.CloudMemoryTransportWorkflowTest` | Actual OpenAI, Anthropic, OpenRouter and DeepSeek request formats, rejected arguments, missing matches, revocation and terminal tool rejection |
| `ui.CloudMemoryJourneyTest` | The main switch, area switches, cold start, pause, review, deselection, cancellation, private exceptions, profile change, source links and later chat history |
| `ui.MemoryAccessPageWorkflowTest` | The status sentence, tap counts, mixed rules, private records, an old page, a new key and the ways to the page |
| `memory.MemoryContinuityTest#packageUpdate` | Upgrade a seeded older APK in place. Pass `-e phase seed` to the older runner and `-e phase verify` to the new runner. Add `-e fromVault 5` for the previous Memory preview. |

Prefix class names with `com.alpha.assistant.`. Use the Android test runner for the application ID under test. The tests exercise the local application and provider protocols. They do not measure a hosted model's choice to call a tool or its retention behavior.
