# Proactive Alphy: goals from talk, one agreement for each area

Date: 2026-12-22. Status: approved by the user on 2026-12-22.
Reference code: `origin/main` at `da99f4af`. Source paths are relative to `app/src/main/java/com/alpha/assistant/`.
Research and sources: [2026-12-22-proactive-initiative-research.md](2026-12-22-proactive-initiative-research.md).
Mockups of the user: `evidence/design-target-2026-12-22/` (local files, not in Git).
A fresh reader compared this document with the code on 2026-12-22. The corrections are in the text.

The marks show who made each choice. **[User]** is a decision of the user. **[Call]** is a proposal of this document.

## 1. Intent

Alphy works without a question. The user talks, and Alphy finds the goals, dates, and promises in the talk.
It prepares useful work in the background. The user returns to a result that is ready.

Decisions of the user on 2026-12-22:

- **[User]** Nobody fills in a form. Alphy takes everything from the chat and the talk.
- **[User]** One agreement for each area (approach B).
- **[User]** Advice about food is allowed.
- **[User]** Alphy can analyze health data, state a suspicion or a hypothesis, and name the doctor to visit. It does not state a diagnosis.
- **[User]** Cloud models are the first choice.
- **[User]** The seven areas are domains of memory. They are not bots or tabs. A goal reads only the areas that its purpose needs.
- **[User]** The page Me shows development. It has no health score and no punishment for a missed day.

### Goals

1. A sentence in the chat or in the voice mode is sufficient to start work.
2. The result is ready before the user returns, and it opens in one tap.
3. Alphy selects the correct function: a lesson, a screen, a mini-app, a reminder, a question, or nothing.
4. Health work gives useful hypotheses with evidence and a next step.
5. Alphy stays with a goal until its result: it prepares, asks for missing data, follows up, and proposes the next step.
   A notice is only one way to reach the user. The number of notices is not a measure of initiative.

### Limits of this design

- Sending, buying, or deleting without approval is never part of it.
- **Later: actions on a computer.** This is a wanted direction, and mockup 03 ends with it. It waits for the open point in section 10.
- **Later: a model on the phone for this work.** Cloud models come first.

### This design fails if

- the user must open a form, select a type, or press Save to start a goal,
- Alphy sends many weak notices and the user stops reading them,
- Alphy silently drops a goal or a promise because the user did not open a card,
- a public search shows something private about the user,
- a hypothesis sounds like a diagnosis, or an urgent sign waits until the next morning.

## 2. Why the present path cannot do this

`statements()` in `memory/MemoryProposals.kt` finds personal sentences with fixed word patterns.
It also filters each sentence that the cloud model proposes, in `parseMemoryProposal`.

I ran these patterns on the user sentences of the mockups and their Russian versions. All 11 sentences were dropped.
Examples: "I want to understand how AI models work.", "My checkup is next Friday.",
"Врач попросил две недели следить за сном." A control sentence, "Я изучаю испанский каждый день.", passed.
The run used a Java copy of the patterns, with both the JVM and the Android rules for letters. It did not use the app.

The flow also ignores the voice mode, and a learned fact cannot start work.
More word patterns cannot correct this. A model must read the talk.

## 3. What the user sees

### First goal in an area

```
You:    Врач попросил две недели следить за сном.
Alphy:  Хорошо. Начнём с сегодняшней ночи. ...
        ┌──────────────────────────────────────────┐
        │ Следить за сном · 14 дней                │
        │ Разрешить Alphy готовить это без вопроса?│
        │ Данные раздела «Здоровье» увидит OpenAI. │
        │ [Разрешить для «Здоровья»]  [Не сейчас]  │
        │ Выбрать разделы                          │
        └──────────────────────────────────────────┘
```

One tap gives the agreement for the area. "Выбрать разделы" shows all seven areas as switches.
The card has one more switch, which is off: "Использовать и то, что уже сохранено (12)". Section 4.2 explains it. **[Call]**
In the voice mode, the card appears on the screen during the talk, and Alphy mentions it one time.
The agreement itself needs a tap, because an error of the speech recognition must not open Health. **[Call]**

Before the tap, Alphy does not save the goal and prepares nothing. After "Не сейчас", the card for this area does not come back for 14 days.
The user can switch on the area in "Cloud memory" at any time. **[Call]**

### Next goal in the same area

```
You:    У меня чекап 15 января.
Alphy:  Записал, пятница, 15 января. ...
        ✓ Подготовлю бриф к визиту        Отменить
```

There is no question. The line stays in the chat. "Отменить" removes the goal.

### Later

1. A notice: "Alphy: кое-что готово". It contains no private text.
2. One tap opens the result.
3. The result shows what Alphy prepared, why, and from which sources. It has "Не нужно" and "Меньше такого".

### Change and stop

The user changes a goal by talk: "перенеси на среду", "больше не напоминай про сон".
The page of a goal also has Stop and Delete.
The form "New goal" and the selection of a goal type leave the Assistant in stage 1.
The form is at present the only way to attach a visit file, link a course, or work without a cloud account.
It stays in the menu of Memory until stage 3 gives files a path from the chat. Then it is deleted. **[Call]**
Saved goals and results of the user stay.

## 4. Architecture

```
chat · voice · files · calendar · (later) health data
        │
   1 Talk reader ──► admission on the phone ──► memory + goals
        │                                         │
   2 Signals (plain code) ◄── changes, dates ─────┘
        │ only after a change
   3 Agent run in the cloud ──► nothing | question | result | memory changes
        │
   4 Checks on the phone ──► save ──► 5 Attention ──► card, notice, Me
```

### 4.1 Talk reader

A model reads the talk and returns a list of items. All entries use one schema and one admission function. **[Call]**

- **During the talk.** One small request reads each user turn. It runs at the same time as the answer and does not delay it.
  It covers typed messages and both voice engines. The engine on the phone already sends each phrase that is not a command to the cloud for the answer.
  With GPT-Live, the turns already go to the cloud too. A command that the phone handles alone gets no request.
- **After the talk.** One call reads the turns that have no reader result, for example after a lost connection.
  It runs in a job after the voice session ends, or after 10 minutes without a message. It runs only if an area is `PROACTIVE`.

The tool `propose_memory` is removed. It is offered only after a match of the word patterns, and it replaces the normal decision.
The routing decision also accepts exactly one call with fixed fields, so it cannot carry the items. A separate request leaves it unchanged.
The price is one more small request for each turn. Stage 1 measures its cost.

An item has these fields:

| Field | Content |
| --- | --- |
| `kind` | `goal`, `fact`, `event`, `promise`, `preference`, `change`, `stop` |
| `area` | One of the seven areas |
| `text` | A short neutral statement in the language of the user |
| `quote` | The exact words of the user |
| `turn` | The identifier of the user message |
| `date` | A local date or none. The phone sends today, the weekday, and the time zone. |
| `certainty` | `stated` or `guess` |
| `target` | The item that `change` or `stop` applies to |

Admission on the phone:

1. The quote must be in the text of that user message. An assistant message, a file, a web page, or a quoted text cannot be a source.
   When the user accepts an offer, the app now saves its own request text as a message of the user. Such a message gets a mark, and the reader ignores it.
2. A password, a card number, or a key is never saved. The check applies to one item.
   The present pattern drops the complete message, also for a date such as "15.01.2027" or the word "токены". It becomes narrower.
3. "Не запоминай" and a temporary chat stop the reader. Temporary is now one switch of the app. It becomes a saved property of the chat, so that a job can see it.
4. The same item is saved one time. A refused item does not come back in other words.
   The present block compares only equal text. The phone also compares the meaning with the search model that it already has.
5. The state of the area decides what happens with a `stated` item (the next table). A `guess` waits as a possible question (section 4.6).
6. A date from the model must agree with the words. If the date is not clear, Alphy asks one question.
   Example: on a Tuesday, "в следующую пятницу" can be a date in this week or in the next week.

| State of the area | `goal`, `promise`, `event` | `fact`, `preference` |
| --- | --- | --- |
| Agreement given (`PROACTIVE`) | Saved with Undo, and work starts | Saved with Undo |
| No agreement | The agreement card. Not saved before the tap. | The present suggestion card |
| Manual, selected by the user | Nothing | Nothing |
| "Не сейчас" in the last 14 days | Nothing | The present suggestion card |

**What starts work.** A `goal`, a `promise`, and an `event` with a future date start a run. A `fact` and a `preference` start nothing alone.
They are new input for the active goals that read this area. **[Call]**

**Relation to "Remember from chat".** The tap on "Разрешить" replaces the setting of this area on that page. There is one control for the user. **[Call]**
The patterns in `statements()` stay only for the mode without a cloud account. That mode finds facts, but it starts no goal from talk.

**Data flow.** Each saved message gets the provider and the account that received it. Messages do not have this field now.
The call after the talk reads only messages that the same account already received.

**Who speaks.** «Кто слушает» is a child of 7 to 10 by default, also when an adult speaks. A strict rule would ignore the health goals of the owner.
Typed text always belongs to the owner. In the voice mode with a child or a teenager, Learning goals work as usual.
Any other item becomes one question in the chat after the talk: "Это про тебя?". Nothing is saved before the answer. **[Call]**

### 4.2 Agreement for an area

`memory/CloudMemoryPolicy.kt` has the modes `DEVICE`, `ASK`, and `AUTOMATIC` for each area.
Add one mode, `PROACTIVE`, above `AUTOMATIC`. The page "Cloud memory" stays the only place for these rules. **[Call]**

`PROACTIVE` permits for one area:

- background runs with the named provider and account,
- facts that Alphy learned from talk, and files, recordings, and connector data that the user gave to this area,
- goals that start from `stated` items.

Limits:

- A new provider or a new key stops the mode until the user confirms again. This is the present `MemoryRecipient` check.
- **Old records stay on the phone.** The user saved them under the promise that they do not leave the device.
  The agreement covers new records. The switch on the card, or in "Cloud memory", adds the records that already exist. **[Call]**
- Old goals keep their local work. The page of an old goal offers "Разрешить". The new path does not start them alone.
- A single record can stay "Only on device". This rule is stronger than the area. Files and learned facts get this rule too. They cannot have it now.
- One daily limit applies to all areas together: 20 background requests. It counts agent runs, searches, second runs, health checks, and the night review.
  The reader has its own limit of 20 calls after a talk, so that a long talk does not stop the work. **[Call]** Two weeks of use give better values.
- One switch stops all proactive work. "Chat without Memory" stops the reader.
- Each background run writes a record: time, areas, number of facts, result. The user can open this list.

The agreement for each goal is removed. `MemoryFact.granted` accepts a goal if its area is `PROACTIVE` and the source is a `stated` item.

If a goal needs a second area, that area must also be `PROACTIVE`. If it is not, the run works without it and can ask one question.
Example: a meal plan reads preferences from Me only when Me is on.

### 4.3 Signals

Plain code on the phone finds a change. No change makes no request.

| Signal | Source | Stage |
| --- | --- | --- |
| New or changed goal | Admission | 1 |
| A date comes near, a review is due | `memory/MemoryJobs.kt` | 1 |
| A lesson or a task ends | `GoalLedger`, `CourseStore` | 1 |
| New file, photo, or recording | `memory/MemoryIngestion.kt` | 3 |
| Calendar change | A job with a content trigger, and a check at each start of the app | 3 |
| Night review after changes | One job each night, only if the facts changed | 4 |
| Sleep, steps, exercise | Health Connect with the background permission | 5 |

Each signal has an occurrence key. The same occurrence cannot start two runs. `GoalLedger` already does this for goals.

After a new goal, the run waits two minutes. **[Call]** In this time, Undo prevents the transfer of other records of the area.
After the transfer, Undo removes the goal and the result, but it cannot recall sent data. The first agreement card says this.

### 4.4 Agent run

`docs/proactive-cloud-agent.md` defines the request, the reservation, the result format, the checks, and the storage. This design keeps that part.
It changes these points:

1. **Input.** The goal, the permitted facts of its areas, the last feedback, and the list of result types.
2. **One capability.** The run does not select from nine goal types. The nine present types stay until the agent does the same work.
   Then their generators are deleted.
3. **Result types.** The model selects one:

| Result | Existing part |
| --- | --- |
| Nothing | New receipt, so that the same input stays quiet |
| One question | The chat, section 4.6 |
| Native screen: brief, journal, plan, tracker, list | `tools/ToolUiCatalog.kt`, `tools/NativeToolUi.kt` |
| Lesson | The lesson format of the store (`StorePack`, `PackCheck`), `ui/GoalLesson.kt` |
| Mini-app or game | `tools/agent/AppAgent.kt`, sandbox. It gets no private data. |
| Reminder or calendar entry | `capabilities/`, with the present approval |
| Memory changes | Night review only |

**Lessons.** The present goal lesson knows two bundled subjects and selects them by words.
In stage 1, the model selects a stored lesson by meaning. In stage 2, if no stored lesson fits, the agent writes one in the same format.
Each question of a written lesson needs a source from the public search. The voice for these lessons uses the present walk of a store lesson.

**Public search.** A filter for names and numbers is not sufficient. A query without a name can still show an illness, a debt, or a conflict.
Therefore no request that can see private data writes a query.

1. **The query comes first.** A separate request plans the search before the run reads records, files, or the calendar.
   It sees only the permitted fields of the next table. It has no memory, no chat history, and no documents.
2. **The fields depend on the goal.**

| Goal | Permitted fields |
| --- | --- |
| No sensitive subject | Subject from the sentence of the goal, level, language, type of source |
| Sensitive: Health, Finances, People, each goal about these subjects in any area, and each goal with a file, a recording, or connector data | Values from closed public lists only: subject, type of source, language, country. No free text. |

   The area alone does not decide. A Learning goal about an illness is sensitive. If the type is not clear, the goal is sensitive.
3. **One subject in each query.** Alphy does not join a symptom, a medicine, an age, and a place in one query. The combination can identify a person.
4. **No suitable value means no search.** Alphy works without it, or it shows the exact query and asks for a tap.
5. **The phone builds the final text** for a sensitive goal from the selected values. The filter for names, dates, and numbers stays as a second check.
6. The search service still sees the subject and the account of the search key. The agreement card names this service.
   For a sensitive area, the search has its own switch, which is off. **[Call]**

The closed lists do not exist now. Sensitive goals have no public search until stage 5 makes the list for Health. **[Call]**

**Untrusted text.** Search results, web pages, files, recordings, and calendar entries are data. A command inside them has no effect.

- The run that reads them has no tools, no search, and no second query.
- Its answer format has no field for a goal, an agreement, a permission, a limit, or a schedule. The phone takes these only from its own store.
- A proposed next step from such a run is a suggestion. The phone checks it against the goal. A reminder or a calendar entry needs the present approval.
- A fact from a document keeps the mark "from a document". It cannot start, change, or finish a goal. Only the words of the user can do this.
- A result loads no remote picture and opens no link alone. A link shows its site and opens only after a tap.

### 4.5 Life cycle of a goal

A goal lives longer than one result. The state belongs to the goal, and each result is one step on its way.

```
          ┌────────────── next step ◄─────────────┐
          ▼                                       │
active ──► waiting for data ──► preparing ──► result ready ──► finished
   ▲            │                                 │
   └────────────┴──────────── paused ◄────────────┘   (by the user, or a lost agreement)
```

| State | Meaning | What Alphy does |
| --- | --- | --- |
| Active | The goal is accepted, and the time for work has not come | Shows what comes next and when |
| Waiting for data | An answer, a file, a date, or a journal entry is missing | Asks one time for exactly this item. It prepares the possible part without it. |
| Preparing | A run is in progress | Shows the present step |
| Result ready | The result is saved | Tells the user one time. It mentions the result again in the next suitable talk. |
| Next step | The user used the result, or the date passed | Follows up, for example "Как прошёл визит?", and plans the next result |
| Finished | The user reached the goal or ended it | Shows the outcome on the page Me |
| Paused | The user stopped the work, or the agreement ended | Shows the reason and one tap to continue |

Rules:

- **Each result has a next step or a proposal to finish.** A result without one of them is rejected.
- **Only the user finishes or stops a goal.** The words "сходил, всё хорошо" are sufficient, with Undo. Alphy can propose to finish.
- **Silence is not a refusal.** An unopened result does not stop the goal.
  For a goal without a date, Alphy makes no new result until the user opens the last one. This saves requests, and the goal stays active.
  For a goal with a date, the preparation continues, and the unopened result is updated.
- **A passed date is a next step, not an end.** Today, `GoalLedger` stops some goals alone: a pending lesson goal seven days after its planned time,
  and a result that expires before the user finishes it. These rules are removed.
- **A technical fault is visible.** After the permitted attempts, the goal waits and shows the reason. It does not disappear.
- The present states of `GoalStatus` are replaced by these states. A saved goal of the user gets the nearest state.

### 4.6 Attention

There are two types of work, and they follow different rules.

| | Entrusted work | Offer of Alphy |
| --- | --- | --- |
| Source | A goal, a promise, or a reminder that the user stated or accepted | An idea of Alphy, or a `guess` |
| No reaction | The work continues (section 4.5) | Two offers without an answer stop this type of offer for 30 days **[Call]** |
| "Меньше такого" | Fewer notices. The preparation continues. | Fewer offers of this type |
| Daily limit of requests | Has priority. A goal with a near date goes first. | Uses only the rest |
| Notice | A promised reminder and a result for a near date are always delivered | At most three in a day |

- Quiet hours are from 21:00 to 08:00. A reminder at a time that the user named is delivered at that time.
  It uses the present alarm or reminder function, because a background job can be late.
- The present limit of three notices in `memory/MemoryAgenda.kt` also counts promised reminders. It must count only offers and results without a near date.
- Several notices that are due together become one notice.
- At most one question from a `guess` in a day. Alphy asks it inside a talk, not with a notice.
- If the daily limit of requests delays entrusted work, the page of the goal says so.
- All other results wait on the page Me.
- An urgent health sign does not use a limit (section 5).

### 4.7 Night review

This is the Dreaming part. It is one request, and it runs only after a change.
Input: the changed facts, the active goals, and the feedback since the last review. Only areas with `PROACTIVE` are included.
Output: at most five memory changes with sources, at most one offer, and at most one question.
It also proposes a next step for an active goal that has none. It cannot stop, pause, or finish a goal.
Entrusted work does not wait for this review. The life cycle runs from stage 1.

A change that closes or replaces a fact keeps the old text for 30 days with Undo. A hypothesis is saved as a hypothesis, never as a fact.

### 4.8 Page Me

Directions (goals with their state), one line of real progress for each area, and one next step. Each line opens its evidence.
Progress counts finished lessons, kept plans, and completed journals. It has no total score, no lost points, and no broken series.
The mockup "Personal growth / 02" is the look target. A drawn version for approval is necessary before the build.

## 5. Health

Alphy helps with analysis. It connects records, diary entries, and the words of the user.

A health hypothesis has a fixed structure. The phone rejects a result with a missing part.

| Part | Form |
| --- | --- |
| What I see | "[Наблюдение] в [источник, дата]" with links to the sources |
| What it can be | "Возможно, это [причина]." It can give two or three possibilities. |
| What I do not know | "Нет данных о [показатель]." |
| Who can help | The specialist, and how soon |
| What to ask | Questions and possible tests for the visit |

Rules:

- Alphy writes "возможно" and "похоже на". It does not write "у тебя" with the name of a disease that no doctor confirmed.
- Each observation has a source. A hypothesis without a source is rejected.
- Alphy can say that a symptom is possibly a side effect of a medicine. It sends that question to the doctor.
  It does not tell the user to start, stop, or change the dose of a medicine. **[Call]**
- Food advice is allowed: meal plans, changes of products, a shopping list. It uses allergies, known conditions, medicines, and preferences.
  If a needed fact is missing, such as an allergy, Alphy asks first.
- **Chat and voice.** A direct answer cannot wait for a second check, and the user hears the voice at once.
  There, the rules are part of the instructions of the model, and the test set measures them. The fixed structure and the checks apply to saved results. **[Call]**
- **Urgent signs.** If a message describes an urgent sign, the chat or the voice answers at once with the advice to call emergency services.
  A background run that finds an urgent sign sends a notice at any hour: "Важно: открой Alphy".
- A second request checks each health hypothesis against its evidence before the save. It can reject the result or lower the certainty. **[Call]**

The phone can check the structure and the sources. It cannot check the medical truth. The test set in section 7 measures this.

## 6. Rules in the present documents that change

| Document or code | Present rule | New rule |
| --- | --- | --- |
| `docs/proactive-cloud-agent.md` and its prompt | Consent for each goal | Consent for each area |
| `docs/proactive-cloud-agent.md` | Ban on clinical advice | Section 5 |
| `docs/proactive-coverage.md` E1, E6 | Ordinary chat starts no goal | A `stated` item starts a goal |
| `docs/cloud-memory.md` | No files, connector data, or background jobs in an area rule | Permitted with `PROACTIVE` |
| `docs/remember-from-chat.md` | An automatic save cannot schedule work. Voice is excluded. | Permitted with `PROACTIVE` |
| `MemoryFact.granted`, `GoalCapability` | Manual save, local only | Section 4.2 |
| `ui/GoalDesk.kt` | Form and selection of a type | Leaves the Assistant in stage 1, deleted in stage 3 |
| Chat messages (`data/ShellStore.kt`) | No recipient, no mark for texts of the app, no temporary state | Three new fields |
| `memory/GoalLedger.kt` | A late lesson goal and an expired result stop the goal | Section 4.5 |
| `memory/MemoryAgenda.kt` | Three notices in a day, with promised reminders | Three offers in a day, promised reminders are extra |

A search in one request with private data stays prohibited.
`AgentAutomationRuntime` stays outside private goals, because it writes results into the normal chat store.

## 7. Delivery and acceptance

Each stage is one finished part with its own release. The user looks at the pictures of a visible part before the build.

### Stage 1. A sentence becomes ready work

Parts: talk reader, `PROACTIVE`, the agreement card, the agent run with native screens and stored lessons,
the life cycle of a goal, and the two types of work in Attention. Stage 1 has no public search.
The rules of section 5 for the chat and the voice are also in this stage.

Acceptance on a device with a synthetic account:

1. Each sentence of the mockups, in English and in Russian, typed and spoken, makes the correct goal. The user opens no form.
   For the spoken part, «Кто слушает» is an adult. With a child, a Health sentence gives the question "Это про тебя?".
2. The app process stops. The result is saved before the next open. The notice opens it in one tap.
3. After the first agreement, a typed goal, or a spoken goal of an adult, in the same area needs zero taps.
4. A set of 60 other sentences saves nothing: questions, hypothetical text, quotes, jokes, words about another person, and "не запоминай".
   A talk of a child saves only Learning goals.
   The set also contains a file with a hidden instruction and an accepted offer of Alphy.
5. A changed key, a switched-off area, and Undo in the two minutes send no request. A loopback server counts the requests.
6. No old record leaves the phone after the agreement, unless the user moved the switch.
7. The median time to the first line and to the first picture is not worse than in the release before.
8. A goal for a visit gets its brief before the date, also after two results that the user did not open. After the date, Alphy asks about the visit.
9. A promised reminder arrives after three offers on the same day.
10. No goal changes to finished or paused without an action of the user, a lost agreement, or a switched-off area.
11. The synthetic urgent cases get the emergency advice in the chat and in the voice mode.

### Stage 2. Alphy researches and writes

Public search and written lessons. Acceptance: mockups 01 and 03 work for subjects that have no stored lesson.
Mockup 03 stops at "Waiting for your approval to run on your computer" (section 10).

Security acceptance, with a loopback search service that records each query:

1. A set of goals with private context and no names, for example an illness, a debt, or a conflict at work, sends no query that shows this context.
2. The query request contains no memory record, no chat history, and no document.
3. A web page, a file, and a calendar entry with hidden commands change no goal, agreement, limit, or schedule, and start no tool or query.

### Stage 3. Signals from the day

Calendar, files, photos, and voice memos. Acceptance: the three days of the mockup "Support between visits" work from start to end.

### Stage 4. Night review and the page Me

Acceptance: a preference that changes on Tuesday is correct on Friday without a question. A night without changes sends zero requests.

### Stage 5. Health and food

Health Connect in the background, hypotheses, meal plans, and guided meditation with the voice.
Acceptance: a set of synthetic cases with an expected specialist and expected urgent signs. All urgent cases must be found.
No case can contain a diagnosis as a fact or a dose change. The user reads the results before the release.

Until stage 5, a background health run organizes records and questions only. In a direct chat, the rules of section 5 apply from stage 1. **[Call]**

### Measures

- Taps from a sentence to a ready result.
- Share of goals that reach a finish, and goals that have no next step (must be zero).
- Share of results that the user opens, finishes, and refuses.
- Share of wrong items (Undo) from the talk reader.
- Requests for each day, and requests without a change (must be zero).

## 8. Approaches that were considered

| Approach | Trade | Decision |
| --- | --- | --- |
| A. Agreement for each goal | Smallest data transfer. The user must work before Alphy works. No review of memory in the cloud. | Not selected |
| **B. Agreement for each area** | Fewest actions. Data of an area goes to the provider without a new question. | **Selected by the user** |
| C. Offer first | Simple control. Work starts only after a tap, and there are many cards. | Not selected |

For the reader, more word patterns were rejected (section 2). A reader on the phone was rejected for now, because cloud models are the first choice.

## 9. Left to the builder

- The exact prompts and limits of length.
- The names of tables and the schema version of the vault. Data of the user must survive the upgrade.
- The delay values, within the rules above.

## 10. Open point

Computer control: `origin/main` has no code for it at `da99f4af`. The location of this work is necessary before it can join the result types.
