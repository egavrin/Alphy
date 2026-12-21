# Personal Memory architecture

Start with the [user guide](memory-guide.md), [trust boundaries](memory-security.md) and [delivery record](personal-memory.md). Source paths below are relative to `app/src/main/java/com/alpha/assistant`.

## One host, one store

The existing Assistant, Memory and Workspace destinations remain in `ui/AlphaShell.kt`. The same shell owns dictation, tools and courses. The native Memory library uses the [Resonance design](resonance.md). On a wide screen the selection opens beside the list. A compact screen opens the same record as a separate page. Layout depends on usable width, height and font scale. Destination state holds identifiers and the no-memory flag. Question text, answers, passwords and capture bytes stay out of navigation state.

`memory/PersonalMemory.kt` defines the record types, units, origin, observed and validity times, confirmation, commitments and disclosure policy. A `MemoryFact` keeps its stable ID, creation time, explicit or accepted source and increasing revision. An edit replaces the current revision. There is no permanent plaintext correction history. A learner can use Learning. A separate workspace can use Work. The owner can browse seven areas and the Inbox. Linked records use an explicit entity ID within a space and area. A shared spelling never joins two people or projects.

`MemoryStore` owns the transactions. `MemoryVault` stores the encrypted record, typed fields and provenance in a single authenticated payload. SQLite also holds the space, indexed routing and source identities, encrypted original chunks, deletion markers, saved bindings and peer state. Routing narrows rows before ranking. The host checks decrypted scope, purpose and optional entity before it uses the text. A saved view receives current permitted rows each time. It does not store a rendered snapshot.

The v7 helper verifies the schema. For v2 text and v3 protected payloads it validates and rewrites every existing row inside the upgrade transaction. These migrated rows start on the device. For v4 and v5 it verifies the wrapped key and existing records, adds any missing device tables and initializes empty cloud policy tables. For v6 the helper authenticates the existing cloud permissions and keeps them intact. It adds an encrypted queue and suppression digests. All seven areas start in Suggest. Existing manual reviews keep their scope. An upgrade grants no new access to saved records. An unsupported version, unavailable key or failed readback aborts opening or migration. The surrounding credential, chat, course and tool stores keep their identities.

`CloudMemoryPolicy` stores authenticated area defaults and exceptions separately from records. `CloudMemorySearch` serves at most one lookup for a new typed chat. `MemoryStore` checks the current space, policy version, credential generation, source revision and expiry. `CloudProvider` permits a plain reply after the lookup. The shell saves protected source references before transport. See [the request and revocation sequence](cloud-memory.md).

A [chat suggestion](remember-from-chat.md) is a proposed excerpt. The phone checks input provenance and the source switches, then combines compatible suggestions from the two models. The store checks the current save rule for the area and the lifetime of the turn. A pending excerpt has no record ID. A saved excerpt has message origin and stays out of cloud projections.

## Capture and recall

1. A direct submission commits the selected original and pending record together. A separate review-first action waits for Save. A content digest deduplicates originals per space. A connector supplies its own stable identity. Explicit deletion blocks a repeated import of a known source until the owner deliberately adds it again.
2. The foreground and a named Android job share one extraction lock. The worker rechecks revision, processing state and source identity. Cancellation, an unsupported source or a failed model leaves an original that can be retried. A stale completion cannot replace a correction.
3. TXT and Markdown use UTF-8. An isolated service reads PDF text and keeps page boundaries. The bundled Latin OCR model handles JPEG images. GigaAM processes 16 kHz mono WAV recordings. Capture accepts up to 60 seconds. Originals have an 8 MiB limit. Text extraction has a 64,000 character limit. A PDF has at most 32 pages. There is no network fallback.
4. The optional grouping rules can propose an area, decision or goal and extract an explicit first step. Ambiguous material remains in Inbox. Suggested facts require review before action. Contact, calendar and Health Connect reads are user-selected snapshots. Refresh compares the same identity and current revision. There is no continuous account scan.
5. The library shows bounded literal matches first. It computes the full lexical order in the background. Private questions also use source sections, bilingual terms, subject, type, local calendar dates and the existing on-device semantic runtime. The full numeric or alphanumeric identifier filters candidates before ranking, including prefixes joined by a hyphen or underscore. A question with no qualifying evidence produces an empty result. A hit links to the current source, including its page when available.

The vector cache holds up to 512 records and three excerpts per record. Each entry is keyed by database, ID and revision. An interactive question can embed up to 16 new candidates. A foreground action can prepare more. Changes invalidate individual entries. Leaving the app, memory pressure and closing a store clear session data. The existing AppSearch implementation remains available for other content and for a synthetic comparison. The private library deliberately avoids a persistent index of private text and vectors.

## Views, progress and scheduling

`MemoryViewDesign` chooses a proposal from local rules or the bundled embedding model. Only the request and a closed catalog participate in selection. `ViewBinding` checks the version, native component, area, optional focus and time window. The host owns the profile, query and calculations. It groups like units and currencies. Unknown fields, unsupported combinations and executable text are rejected. A view stores the binding. Its sources remain independently editable.

Skill maps and project overviews group evidence by explicit links. Practice prioritizes the lowest of the latest linked results and allows a different skill. Answers are transient. Saving a practice result requires a separate edit and confirmation. A goal outline is editable before saving. Moving a step retains its completion. A changed label starts unchecked.

`MemoryAgenda` computes due occurrences and recurring dates. `MemoryJobs` schedules the next needed check with JobScheduler. It shares the existing clock and restart handling. Personal reminders require opt-in and Android notification permission. Quiet hours run from 21:00 through 07:59 in the device time zone. The daily budget covers three items. The scheduler records the occurrence before posting a generic private notification. Interruption can suppress delivery. Android can delay delivery.

`MemoryFollowUps` handles separate, opt-in suggestions inside Coming up. It considers the latest linked activity and explicit feedback. The weekly summary links to recent changes. Neither mechanism purchases, sends, modifies medication or executes a phone action.

## Extending the implementation

- Add a record type to the allowed areas and validation rules. Define how it appears in the editor, search and native views. Supply both English and Russian strings.
- Bind any new data recipient to a specific purpose. Reject other uses before accessing records. Test revocation during processing and just before delivery. Keep synthetic evidence free of owner data.
- Exercise the real Android workflow, including restart, correction, deletion and an inaccessible source. Preserve existing fixtures and exact upgrade behavior. See [AGENTS.md](../AGENTS.md) for contribution checks.
