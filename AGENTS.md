# Alpha project instructions

## Legacy compatibility

Do not preserve compatibility with legacy Alpha versions, formats, interfaces, or protocols.
Remove legacy compatibility code and allow breaking changes when implementing the current design.
Do not add compatibility layers or migrations solely to support earlier development versions.
Do not silently delete existing user data or credentials.

## GitHub Releases

Publish only signed APKs from the Gradle `release` build type to GitHub Releases, including prereleases.
Before uploading an APK, verify that `aapt dump badging` succeeds and its output has no `application-debuggable` entry.

## Generated behavior checks

Use one executable behavior checker for generated apps and games.
Derive each scenario from the request and bind its steps to real controls and observable outputs.
Keep expected results and acceptance decisions in the host.
Keep named apps, games, and scenario presets in regression fixtures.
Test the shared generation path with an app workflow and a game workflow.

## Tests

Never write unit tests after you write code.
Highly prefer E2E tests as the sole testing mechanism. Use them to verify that complex features work.
At the end of E2E tests, produce a verifiable and repeatable artifact.

## Personal Memory

- Keep the installed Memory database and the other Alphy stores intact. An upgrade must verify every migrated row before commit. Fail closed on an unknown schema or unavailable key.
- Use the trusted host and a scoped `MemoryAccess` for reads. Apply space, area, entity and purpose checks before ranking. Check current revisions again at the point of use.
- Require an explicit save, an approved connector selection or a prior Automatic choice or an agreement (`PROACTIVE`) for the exact area of a new typed or spoken message. Default to Suggest. See [Remember from chat](docs/remember-from-chat.md). A `stated` item in an area with an agreement can start preparation in Alphy. A `guess` cannot. An action outside Alphy needs its own approval. A sync link cannot authorize model access.
- Offer `search_memory` only for a new typed chat with explicit access. The phone owns the scope, provider identity and record selection. Keep the tool result out of general chat history, other tools and logs. See [Cloud memory](docs/cloud-memory.md).
- Keep provider projections inside the one-reply boundary. One background run for a goal in an area with an agreement is a second boundary: one request, the agreed account, no tools, and no search. Never route a private answer, raw source, local query or derived content into an unrelated provider, log, tool, course or automation.
- Use synthetic profiles and a separate application ID for hardware tests. Preserve the installed app and its permissions. Record the base revision, changed file hashes, exact commands, expected outcomes and observed results.
- Read [the Memory implementation record](docs/personal-memory.md) for storage, capability boundaries and repeatable Android workflows.
