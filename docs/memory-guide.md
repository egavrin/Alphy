# Use Memory on Android

Open **Memory** in the bottom bar or the side rail. The seven areas stay empty until you add something. A private question works without an AI account. Ordinary Assistant chat can use the provider you connect.

## Remember a detail from chat

Open **Memory → ⋯ → Remember from chat**. All seven areas start in **Suggest**. You can turn on **Automatic** for Learning while keeping **Suggest** for Work and **Manual** for Health. You can also enable either model separately. Use **Try on device** for a private test without an account. See [Remember from chat](remember-from-chat.md) for examples, correction and undo.

## Save something now

1. Tap **+** in Memory or choose **Save privately on this device** from the Assistant attachment menu.
2. Write a note, record up to one minute, take a photo or select a document. Save the note, stop and keep the recording, or keep the photo. The file picker accepts UTF-8 text and PDFs.
3. You can leave the screen after Alphy saves the source. When processing finishes, open the record to check the text, original recording, photo or PDF page. If the device cannot extract text, you can retry or remove the source.

**Review a document before saving** is a separate choice in Assistant. That path waits for your approval before it saves anything. A provider can revoke a link to an external document. A newly saved private copy stays in Memory until you delete it.

Unclassified material stays in **Inbox**. Open **Memory options → Memory settings** to enable **Suggest areas automatically**. Alphy can recognize a statement such as “My goal is to draw a map. First step is to sketch the shore.” Check the text and details in **Edit** before tracking a suggested step. A suggestion cannot schedule a task.

## Find the right record

| Area | Useful starting point |
| --- | --- |
| Me | Keep a priority, preference or goal. Add one agreed step per line or choose **Suggest steps** for an editable outline. |
| Health | Record the measurement name, amount, unit and date. Open an appointment to review relevant records before your visit. |
| People | Make separate entries for people with the same name. Link a promise to the specific person. |
| Learning | Select the learner before saving a skill or an assessment. Open an existing personal course or practise against a saved note. |
| Work | Select a workspace, create a project, then link decisions and dependencies to it. |
| Finances | Enter amounts with a currency code. Tap a month to inspect the expense records behind that total. |
| Life | Save travel, home and document plans. Add a date if you want to see an event in Coming up. |

In Learning or Work, use **Switch profile or workspace**. The personal profile owns existing courses. A separate learner has a separate set of records. Anyone who can open the same unlocked app can switch profiles. Keep separate accounts or devices when people need independent authentication.

Search in an area for a name, phrase or date. Try “decision six weeks ago” or “решение четыре месяца назад”. A week begins on Monday. A month refers to a calendar month. To ask a private question, choose **Ask Alphy about this** on a record. In a project, person or skill, enable **Ask about these records** to include linked records. For a broader question, check **Search in** before typing. The answer shows matching excerpts and opens their sources. An empty answer means Alphy did not find evidence in the selected scope.

Use **Edit** to correct text, move a record to another allowed area or change dates and permission. **Delete** removes the local record and its stored original. Alphy asks before importing the same source again. Files you previously exported and copies on another device need separate attention. Deleting a note cannot recall information a recipient already received.

## Plan a goal and practise a skill

For a goal with no steps yet, choose **Edit → Suggest steps**. Review the outline and change any line before you save it. A checked step keeps its status when you move it. Changing its wording starts a new unchecked step. Set a date separately if you want a reminder. In **Coming up**, choose **Review changes** to open recent records.

In **Learning**, give a skill a short question as the first line and put the explanation below. Link an assessment to that skill. **Practice** starts with the lowest of the latest linked scores. Choose a different skill at any time. Type your answer and choose **Show my note**. Your answer stays in the exercise. To keep evidence of progress, choose **Record practice result**, enter your own percentage and save it. The app does not grade the answer or certify mastery.

## Save a view

Open an area and choose **Save a view**. Describe the view in English or Russian, for example “Sleep and activity over the past month.” Review the proposed view, time range and area. You can also choose these directly. A saved view reads current records when you reopen it. It cannot run commands. Changing a source changes the next view. In a **Skill map** or **Project overview**, choose **Show linked records** to inspect the evidence. A label that happens to match a project name does not create a link.

## Choose when to hear from Alphy

**Coming up** lists dated commitments, including appointments, renewals and promises. Open a source to complete, dismiss, snooze or reopen it. Check the owner and date before you save a commitment. Confirm recurring payments yourself.

- **Private reminders** requires Android notification permission. The notification hides personal details. Alphy limits delivery to three due items a day, between 08:00 and 21:00 local time. Android can delay background work. Use an alarm when exact timing matters.
- **Suggest follow-ups** applies to the selected profile. It can surface an unfinished goal or skill after a week, or a project with no recorded activity for two weeks. Each suggestion links to its evidence. Defer it for a week or dismiss it. This feature creates no notifications and takes no action on your behalf.
- **Block screenshots** asks Android to protect Memory and chats with private replies. The app also hides these screens in Recents and excludes them from its own assistant capture.

## Decide what leaves the device

Private capture, local recall, views and follow-ups need no provider. A source may be on a cloud-backed file provider you selected. The local app cannot control that provider or a third-party keyboard.

New records start on this device. **Memory → ⋯ → Cloud memory** sets the default for an area, including future typed records. Open a note and choose **Cloud access** to make an exception. **Use area setting** removes that exception.

- **Only on device** keeps matching records out of cloud chat. Choosing it for an area revokes sharing exceptions in that area.
- **Ask every time** shows matching excerpts and the service before sending any saved text. A request from the model follows your initial chat question. Clear any unwanted checkboxes. Choose **Send once** or **Cancel**.
- **Allow personalized answers** lets the named service receive relevant excerpts without another prompt. A replacement credential pauses the automatic rule. Review the record and service before you enable it again.

The label above the chat input shows which service can use Memory. **Pause** starts **Chat without Memory**. **Resume** uses the saved choices again. To revoke access permanently, set the record or area to **Only on device**. To revoke all automatic and manual cloud access at once, choose **Turn off cloud memory** and confirm **Turn off for all areas**. This also works while paused and keeps your notes.

For a manual preview, type a question in Assistant, open the attachment menu and choose **Review Memory for this reply**. Check the records and service before choosing **Send once**. Previously approved Me notes retain this manual option until you change their settings. A service can keep information it has received. See [Cloud memory](cloud-memory.md) for examples and exclusions.

The optional home model uses a separate question, host and model name. Use a private HTTPS endpoint with a certificate trusted by Android and an OpenAI-compatible chat endpoint. Confirm each transfer. Leaving the app disconnects the session. A home server is another recipient and can log requests.

## Move or recover a private library

Use **Memory options → Backup and recovery** for an encrypted file of the selected profile. Keep the passphrase separate. There is no password reset. Restore adds eligible records, keeps existing conflicts and respects local deletion markers. It cannot restore chat history, provider credentials, saved views or pairing keys. A fresh device does not know what you deleted after creating an old backup. Remove outdated backups separately. A plain-text export is readable by anyone who receives it.

For two devices, open **Paired devices** on both. Choose the same area and profile. For a separate learner or workspace, restore that profile on the other device first. Create and exchange the public cards. Compare the code on the other screen before trusting each card. Verify both directions.

Use **Save encrypted changes** on the sending device. Transfer the resulting file through a channel you choose, then select **Review incoming changes** on the recipient. Inspect removals and conflicting versions before applying. Repeat in the other direction for changes made there. A link covers the whole selected area, including originals. Pair only when you have authority to share that area.

Transfer is manual. Alphy operates no relay or background sync service. Revoking a link on this device stops future exchange through that link. It cannot take back old files, exports or copies already opened elsewhere.
