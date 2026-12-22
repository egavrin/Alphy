# Remember from chat

Open **Memory → ⋯ → Remember from chat**. Choose each area independently. Alphy starts all seven areas in **Suggest**, even after an upgrade.

| Choice | What happens to a new personal statement |
| --- | --- |
| **Manual** | Alphy stops proposing notes for this area and clears its pending suggestions. You can still add a note or explicitly ask Alphy to remember something. |
| **Suggest** | A card shows the sentence, proposed area and source. Choose **Review** to edit it, change the area and save. Choose **Dismiss** to remove the suggestion. |
| **Automatic** | A clear new fact can be saved on this device. The card shows **Saved automatically** and **Undo**. Uncertain classification or a possible change to an existing value still needs review. |

For example, set **Learning** to **Automatic** and leave **Work** in **Suggest**. “I started learning Spanish” can go straight into Learning. “We decided to use two reviews for the Harbor project” waits for review in Work. Changing a rule never accepts an older draft.

## Choose a model

Both switches start on. **On-device model** uses the bundled EmbeddingGemma model. **Cloud model** sends each new message of yours to the connected provider one more time, in a separate request beside the reply. The provider returns goals, dates, promises, facts and preferences that it finds in your words. While this switch is on, the on-device model does not read the chat. If you turn it off, the on-device model reads the chat, and the separate request runs only for areas that you permitted Alphy to prepare without a question. After you permit the first area, the switch that stops all goal work also stops the separate request. Ordinary provider chat still sends your message to the selected service.

To try the on-device model without a service account, select **Try on device**, enter a personal statement and tap **Find suggestions**. This creates no conversation. It always asks for review, including for areas set to Automatic. Alphy can miss a statement or choose the wrong area. You can always add a note by hand.

Turning off a source clears pending items suggested only by that source. A joint suggestion remains if the other source is enabled. Suggestions come from new typed and spoken messages in the personal profile. Temporary chats, screen captures, attachments, text shared from another app, automation and repeated answers do not start this flow. A message that asks Alphy not to remember it also does not. **Chat without Memory** belongs to one chat. Another chat keeps its own choice. An explicit request to remember something keeps its separate review step.

## Inspect or undo

- Pending suggestions appear in the conversation and at the top of **Remember from chat**. Memory search, model lookup, views, export and reminders cannot see them. Deleting the chat clears its pending suggestions.
- Alphy keeps up to 24 pending items and up to 24 automatic save receipts for seven days on this device. A newer automatic save shows **Undo** before an older pending suggestion. A save from a message shows one line with **Undo** in the chat. **Recent automatic saves** still offers **Undo** until the note changes or the receipt expires. An expired receipt leaves the note intact.
- **Undo** removes the saved note. Your original chat message remains. Deleting a chat leaves notes that you already saved. You can always edit or delete a saved note in its area.
- An automatic save stays unconfirmed. It cannot schedule an action. A correction that matches a previously learned home city, name, birthday or employer can show the current note beside the proposed replacement. Only **Save** replaces the displayed revision. Corrections outside these patterns can need manual editing.
- The device suppresses repeating the same normalized wording after dismissal, deletion or undo. Different wording can lead to another suggestion.

## Saving and sharing

[Cloud memory](cloud-memory.md) controls access to stored facts. A provider can propose text from your current chat while access to your saved facts is off. A note from this flow stays excluded from cloud recall, including when its area allows personalized answers. Recovery and peer transfer of saved records still require their own explicit steps. The source message follows ordinary chat storage rules.

## Implementation and checks

The talk reader (`cloud/TalkReader.kt`) gets one request for each new eligible message. The request has the message, the day, the time zone and the open goals of permitted areas. It has no tools and no other saved record. No reply waits for it. The provider has no write operation. `TalkAdmission.kt` checks on the phone that the quote is in the message, that the dates agree with the quote, and that the text has no secret. A failed request leaves the message unread, and `OpenTurns.kt` reads it later if an area is permitted.

`MemoryProposals.kt` filters English and Russian first-person statements. It excludes common secrets, private instructions, quoted speech, transient events and hypotheticals. These filters are conservative heuristics. The on-device model ranks seven bilingual topic descriptions. Only those fixed descriptions use the shared vector cache. The classifier can abstain. A model-only category always requires review.

`SuggestionJournal.kt` rechecks admission in the same encrypted store transaction that changes a fact. Pending excerpts are separate from accepted records. Receipts store the record ID and revision. A keyed digest suppresses previously declined wording. The v7 upgrade checks the original schema, decrypts prior records and verifies the new defaults. It preserves v6 cloud permissions. Failed upgrades roll back.

Run these Android instrumentation workflows on an isolated test device with the bundled model and loopback fixtures.

| Workflow | Expected result |
| --- | --- |
| `ui.MemorySuggestionsJourneyTest` | Independent switches, seven rules, review, correction, undo, no-account input and interrupted replies |
| `ui.TalkReaderWorkflowTest` | One reader request for each turn, open turns, temporary chats and text that the person did not write |
| `memory.TalkAdmissionWorkflowTest` | Each kind of item, date, secret, agreement, repeated item and undo |
| `memory.MemorySuggestionPolicyWorkflowTest` | Real bilingual embeddings, encrypted reopens, duplicate suppression, conflicts and stale revisions |
| `cloud.CloudMemoryTransportWorkflowTest` | Provider payloads, strict arguments |
| `memory.SuggestionRestartTest#crossProcessReview` | Run with `suggestionPhase` set to `stage`, `review` and `undo` in separate processes. Check retention, redaction and undo. |
| `memory.MemoryContinuityTest#packageUpdate` | Seed a signed earlier APK, install the new APK in place, verify preserved records twice and check all seven defaults. For v6, configure the synthetic area and record rules with `CloudPolicySeedTest#configureV6` before upgrading. |
