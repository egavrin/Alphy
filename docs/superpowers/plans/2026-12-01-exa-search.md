# Exa Search Implementation Plan

> **For agentic workers:** one job builds this whole plan (the owner's rule: one large job owns failing tests, code, documentation, its test run, and its fixes). Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Exa replaces the web search of all 4 chat providers, reads user links, searches again with new pages, and gives the voice screens web photos when the content base has no picture.

**Architecture:** One `ExaSearch` wire behind `CloudChatProvider.search` serves the 4 callers. The search plan call gets a kind field and the earlier queries. The grounded decision can report missing facts once, and the plan call writes the second round. A host trigger finds web photos when `LibrarySearch` has no base picture, and the drawing host draws them as `web.N` images with their site name.

**Tech Stack:** Kotlin, Android, `org.json`, `HttpURLConnection` through `CloudHttp`, OkHttp for picture downloads (as `SourceIcon`), androidTest with loopback servers.

**Spec:** `docs/superpowers/specs/2026-12-01-exa-search-design.md` (approved 2026-12-01, without S3). Read it first; this plan does not repeat its reasons.

## Global Constraints

- Base: the commit of the S1+S2 patch. Use its failure text path for every new failure; no English text in a Russian talk.
- Search terms come only from user-authored requests and from earlier queries; never from selected text, assistant replies, pages, or memory facts (spec section 5).
- The Exa key goes only to the Exa base of `Endpoints`. Never log or print a key.
- No compatibility code for the old search wires (AGENTS.md, "Legacy compatibility"). Do not delete the provider key or any stored data.
- Exa request values: `type` `auto` (never `lite`); facts ask for 10 results and keep 6, highlights 800 characters; a series asks for 6 results with page text 6000 characters and keeps 4; `maxAgeHours` 24 for changing values, query cut at 300 characters on a word boundary, call timeout 10 s, one 429 retry when `Retry-After` is 2 s or less.
- Links: at most 3, `/contents` text 8000 characters, `livecrawlTimeout` 5000 ms, only with `request.search` and an Exa key.
- Pictures: `includeDomains` commons.wikimedia.org, pexels.com, pixabay.com, unsplash.com; up to 8; https on port 443, public address, no redirect, image content type, 2 MiB, long side decoded to at most 1024 px; drop SVG, under 200 px, repeated URL; wait at most 2.5 s.
- Each code comment and document change follows the controlled English profile of the repository.

## Review Focus

1. A reply with zero Exa results for one of 2 parallel queries: the other query's sources still reach the decision; a required search with no source at all gives the S1 "no sources" text. Test in R2.
2. A link that Exa cannot read (`statuses[].status` not success, or a timeout): the turn goes on without that page and says the page could not be read; it never fails the turn. Test in R5.
3. The Exa key is removed while a search runs: the running request stops with the key failure text, as a provider key change does now (`AccountRoutingTest`). Test in R7.
4. A web picture URL that redirects, is http, or resolves to a private address: dropped, no download. Test in R6.
5. «Поищи ещё» twice in a row: the second search does not repeat either earlier query, and new URLs come first. Test in R3.

---

### R1. One Exa wire for the 4 callers

**Files:**
- Create: `app/src/main/java/com/alpha/assistant/cloud/ExaSearch.kt`
- Modify: `app/src/main/java/com/alpha/assistant/cloud/WebSearch.kt` (delete `OpenAiSearch`, `AnthropicSearch`, `OpenRouterSearch`, `DeepSeekSearch`, `ONE_SEARCH`, `SERIES_TABLE`, `SOURCE_LIST`; keep shared helpers that `ExaSearch` uses, or move them)
- Modify: `app/src/main/java/com/alpha/assistant/cloud/CloudProvider.kt` (`search()` at about line 1254, `requireWebSearchQuery`, `MAX_WEB_SEARCH_QUERY_LENGTH`)
- Modify: `app/src/main/java/com/alpha/assistant/cloud/Endpoints.kt`
- Test: create `app/src/androidTest/java/com/alpha/assistant/cloud/ExaSearchTest.kt`; delete the wire tests of `WebSearchTest.kt`; move the search fakes of `CloudWorkflowTest`, `AnthropicWorkflowTest`, `OpenAiResponsesWorkflowTest`, `AccountRoutingTest`, `AiModelsWorkflowTest`, `AutomaticToolWorkflowTest`, `RecurringSearchWorkflowTest`, `SourceRefreshWorkflowTest`, and `ShellCourseHostWorkflowTest` to an Exa loopback fake.

**Interfaces:**
- Produces: `enum class SearchKind { FACTS, SERIES }`; `data class WebQuery(query, publishedFrom?, publishedUntil?, kind = FACTS, fresh = false)` (extend the existing class); `ExaSearch.search(key: String, query: WebQuery, session: CloudSession, shown: Set<String> = emptySet()): List<Source>`; `ExaSearch.contents(key, urls: List<String>, session): List<Source>`; `ExaSearch.pictures(key, query: String, session): List<WebPicture>`; `Endpoints.exa(): String`.
- `CloudSearchProvider.search(key, query, session)` keeps its signature for the course caller and the refresh job; it builds a `WebQuery(query)` with highlights.

- [ ] Write `ExaSearchTest` against a loopback server. Assertions:
  - `factsQuerySendsAutoHighlights`: body has `type` = `auto`, `numResults` = 10 (at most 6 sources kept, R3), `contents.highlights.maxCharacters` = 800, no `text`; header `x-api-key` = the Exa key; no `Authorization` header.
  - `seriesQuerySendsPageText`: `contents.text.maxCharacters` = 6000, `numResults` = 6, at most 4 sources kept.
  - `freshQueryAsksForADayOldPage`: `contents.maxAgeHours` = 24; absent when `fresh` is false.
  - `datedQueryMapsToPublishedDates`: `startPublishedDate` and `endPublishedDate` equal the `WebQuery` bounds; a result with no `publishedDate` is dropped by `WebQuery.includes`.
  - `resultMapsToSource`: title, url, summary (highlights joined, at most 6000 characters), `siteName` = URL host, `siteIcon` = `favicon`, `publishedAt` = `publishedDate`.
  - `longQueryIsCutOnAWordBoundary`: a 400-character query arrives as at most 300 characters ending at a whole word; a blank query still fails.
  - `failureCodesMapToFailureTexts`: 401, 402, 429 with `Retry-After: 1` (one retry, then success), 429 with `Retry-After: 30` (no retry, failure), timeout; each gives its S1 text.
  - `providerKeyNeverGoesToExa` and `exaKeyNeverGoesToTheChatProvider`.
- [ ] Run `ExaSearchTest`; expect failures (no `ExaSearch`).
- [ ] Implement `ExaSearch` and `Endpoints.exa()` (production `https://api.exa.ai`; loopback in tests by the rule of `Endpoints.checked`).
- [ ] Route `CloudChatProvider.search` and the scheduled agent loop (about line 435) to `ExaSearch` for every `AiProvider`.
- [ ] Move the other search tests to the Exa fake. Delete tests that only check a deleted wire. Keep each behavior test (order, attribution, cancel, stale account, two-call limit).

### R2. Search plan call: kind, freshness, earlier queries, parallel queries

**Files:**
- Modify: `CloudProvider.kt` (`searchTool()` at about line 452, `validateCalls` at about line 504, the chat search block at about lines 1094 to 1118)
- Modify: `app/src/main/java/com/alpha/assistant/data/ShellStore.kt` (`Message.searchQueries: List<String>`, write and read with `opt*`)
- Modify: `app/src/main/java/com/alpha/assistant/ui/ShellViewModel.kt` (store the queries of a searched turn; pass the queries of the last 2 searched turns into `ChatDecisionContext`)
- Test: `CloudWorkflowTest`

**Interfaces:**
- Consumes: `WebQuery`, `SearchKind` from R1.
- Produces: the `web_search` function gets optional fields `kind` (`facts` or `series`) and `fresh` (boolean). `ChatDecisionContext.earlierQueries: List<String>`.

- [ ] Write tests:
  - `searchPlanSeesEarlierQueriesAndOnlyUserRequests`: the plan messages hold the system text, the earlier queries as host data, the last 4 user requests, and the current request; no assistant text, no selected text.
  - `twoPlannedQueriesRunInParallel`: the loopback server holds the first reply until the second request arrives; both arrive.
  - `oneEmptyQueryKeepsTheOtherSources` (Review Focus 1).
  - `searchQueriesPersistOnTheMessage`: after a restart the message keeps `searchQueries`.
  - `seriesKindAsksForPageText`: a plan call with `kind: series` gives an Exa body with `text`.
- [ ] Implement. The plan system text adds the rule of spec 7.2: for a request to search again, write other words, another angle, or English for a global topic; never an earlier query.

### R3. New pages first

**Files:** `ExaSearch.kt`, `CloudProvider.kt`, `ShellViewModel.kt` (the shown URLs of the chat)

- [ ] Test `shownUrlsComeAfterNewUrls`: with 10 results and 4 of them shown earlier in the chat, the 6 kept sources start with the 6 new URLs; with 8 shown, the 2 new URLs come first and 4 shown URLs fill.
- [ ] Test `searchAgainTwiceRepeatsNoQuery` (Review Focus 5): two «Поищи ещё» turns; the plan call of the second turn sees both earlier queries; the fake model returns a new query; the Exa bodies hold 3 different queries.
- [ ] Implement: `shown` comes from the source URLs of the messages of this chat.

### R4. One more round when facts are missing

**Files:** `app/src/main/java/com/alpha/assistant/cloud/ChatToolReply.kt` (grounded decision schema), `CloudProvider.kt`

**Interfaces:** the grounded decision gets an optional `missing: List<String>` (at most 3 items, each at most 120 characters). It is valid only on the first grounded call of a turn and only with no screen and no answer text.

- [ ] Write tests:
  - `missingFactsStartOneMoreRound`: the first grounded reply has `missing`; the host calls the plan call again (only user requests, earlier queries, and the missing list as host data), runs the new query, and calls the grounded call again with all sources.
  - `secondMissingBecomesClarify`: a second `missing` in the same turn gives the clarify "no fitting source".
  - `missingNeverReachesExaFromSelectedText`: selected text and an assistant reply hold a marker word; no Exa body holds it.
  - `answerKindHasNoSecondRound`: an answer kind streams as now.
- [ ] Implement.

### R5. Links

**Files:** `CloudProvider.kt`, `ExaSearch.kt`

- [ ] Write tests:
  - `userLinkIsReadThroughContents`: a user message with one https link sends `POST /contents` with `urls` = [link], `text.maxCharacters` = 8000, `livecrawlTimeout` = 5000, in parallel with the decision call; the decision with `search: none` sees the page as a source and makes no `/search` call.
  - `atMostThreeLinks`: 5 links in the message give one `/contents` call with 3 URLs.
  - `unreadableLinkDoesNotFailTheTurn` (Review Focus 2): a `statuses` entry with an error, and a timeout; the reply goes on and says that the page could not be read.
  - `noLinkReadWithoutSearchOrKey`: `request.search` false gives no `/contents`; no Exa key gives the "needs an Exa key" text.
  - `linkInAssistantReplyIsNeverRead`.
- [ ] Implement.

### R6. Web photos for a voice screen with no base picture

**Files:**
- Create: `app/src/main/java/com/alpha/assistant/tools/WebPictures.kt` (download and filter, by the rules of `ui/SourceIcon.kt` `fetchIcon`)
- Modify: `ExaSearch.kt` (`pictures()`: `outputSchema` with an `images` array marked `x-exa-image-references`, up to 8; `contents.extras.imageLinks` 8 as a fallback; `includeDomains` of Global Constraints)
- Modify: `app/src/main/java/com/alpha/assistant/semantic/LibrarySearch.kt` (a `hasPicture(request)` rule)
- Modify: `ShellViewModel.kt` (the trigger near the template call candidates, about line 320), `app/src/main/java/com/alpha/assistant/tools/LibraryImages.kt` (accept `web.1` to `web.8` from a host map), the drawing host (the site name under a web picture), the template prompt candidates text.
- Test: `ExaSearchTest`, a new `WebPicturesTest`, `LibrarySearchTest`, `LibraryImagesTest`.

**Interfaces:** `data class WebPicture(id: String, url: String, page: String, site: String, alt: String, bitmap: Bitmap?)`; `LibrarySearch.hasPicture(request: String): Boolean`.

Scope: the voice screen path, where `LibrarySearch` runs. Typed screens get web photos when stage S5 joins the two paths.

- [ ] Write tests:
  - `picturesRequestSendsTheImageSchema`: body has `outputSchema.properties.images.x-exa-image-references` = true, `includeDomains` = the 4 sites, `contents.extras.imageLinks` = 8.
  - `pictureFilter` (Review Focus 4): an SVG, a 100 px image, an http URL, a redirect, a private address, a 3 MiB file, and a repeated URL are all dropped; a 1600 px JPEG is kept and decoded to 1024 px on the long side.
  - `basePictureWinsOverWebPhotos`: `hasPicture` is true for «покажи флейту», «пчела», «сердце человека» (base entries `world/music/flute`, `world/animals/bee`, `body/human/heart`), and false for 3 things that the builder checks are not in the base. The threshold is an Implementation choice fixed by this test.
  - `webPhotosReachTheTemplateCallWithin2500Ms`: with no base picture, the template call starts after the picture fake answers, and starts at 2.5 s when the fake never answers.
  - `webPictureDrawsWithItsSite`: a frame with `image("web.1")` draws the bitmap and the site name under it; the source chips list the picture page.
- [ ] Implement.

### R7. Exa key setting

**Files:**
- Modify: `app/src/main/java/com/alpha/assistant/data/SecureKeyStore.kt` (a store with no `AiProvider`, name `alpha_exa`, alias `alpha.exa.v1`, by the existing constructor parameters)
- Modify: `app/src/main/java/com/alpha/assistant/cloud/CloudKey.kt` (`exaKey(context)` with the same failure codes)
- Modify: `app/src/main/java/com/alpha/assistant/ui/SettingsPane.kt` (`AiKeyPanel`: an "Exa key" field with the consent line «Поисковые запросы и ссылки, которые вы отправляете, уходят в Exa.» and its English string), `ShellViewModel.kt` (save, check, clear), string resources (ru and en).
- Test: a new `ExaKeyWorkflowTest` in `app/src/androidTest/java/com/alpha/assistant/ui/`, plus `AccountRoutingTest`.

- [ ] Write tests:
  - `exaKeySavesAfterACheck`: the check sends one `/search` with `numResults` 1; 200 saves; 401 shows "rejected"; 402 shows "no credit"; the field never shows the stored key.
  - `providerAndExaKeysAreIndependent`: a clear of one keeps the other.
  - `requiredSearchWithNoExaKeyShowsTheKeyText` and `optionalSearchWithNoExaKeyAnswersWithoutSearch`.
  - `exaKeyRemovedDuringASearchStopsIt` (Review Focus 3).
  - The first-start screen shows the same field.
- [ ] Implement.

### R8. Documentation

- [ ] Update `docs/cloud-integration.md`: the search section names Exa, the 4 callers, the plan call fields, the second round, links, and web photos. Remove the text about provider search wires.

### R9. Checks of the job (run once, at the end)

- [ ] Device tests: the new and changed tests above, and the tests that own the changed code: `CloudWorkflowTest`, `AnthropicWorkflowTest`, `OpenAiResponsesWorkflowTest`, `AccountRoutingTest`, `ExaSearchTest`, `WebPicturesTest`, `LibrarySearchTest`, `LibraryImagesTest`, `ExaKeyWorkflowTest`, `RecurringSearchWorkflowTest`, `SourceRefreshWorkflowTest`, `ShellCourseHostWorkflowTest`, `AiModelsWorkflowTest`, `AutomaticToolWorkflowTest`. Emulator: the one that the main session names.
- [ ] Paid live check with the real chat model (`run.py live-check`), budget at most 150 chat calls and 150 Exa calls; report the spend:
  - the 15 questions of the review (spec G3; list below) in the voice mode: the median of the search step at most 3 s, and the expected values on the screen, or a named reason for each miss;
  - his chat of 1 December, typed, word for word: «Построй мне график зависимости от стоимости подписки на кодекса или антропик по отношению к стоимости токенов, если их оплачивать через API», «А есть всякие сайты, которые оценивают, сколько токенов даёт подписка. Эти данные давай включим сюда для оценки», «Поищи ещё», «Попробуй ещё раз», and the link https://wokey.ai/coding-plan-comparison: a comparison site among the sources by step 3, no failure in step 4, the page read in step 5;
  - 3 voice requests to show things with no base picture: web photos on the screen with the site name;
  - the dated scheduled agent query of `scheduledAgentUsesDatedPublicSearchAndGroundedResults` with the real Exa: the count of dated results.
- [ ] Pictures for the owner: a searched chart screen, a link answer, and a web photo screen, light and dark, phone width.
- [ ] Report: at most 40 lines; the patch path; test counts; the live numbers; each known fault.

The 15 questions (Exa query texts of the review):

| Name | Query | Expected |
| --- | --- | --- |
| co2 | атмосферный CO2 концентрация по годам полный ряд годовые средние Mauna Loa 1959 2025 график NOAA | 315.9 and 426 or 427 ppm |
| temperature | NASA global average surface temperature annual graph 1925 2025 temperature anomaly 2025 GISS | 1.1x or 1.2x °C |
| datacenters | электропотребление дата-центров мира 2024 ТВт·ч МЭА сравнение со странами | 415 TWh |
| imagenet | ImageNet top-1 accuracy state of the art by year 2012 to 2025 best model each year | AlexNet, a value of 80 to 99 % |
| llm-params | number of parameters of large language models by release year GPT-2 GPT-3 PaLM GPT-4 Llama | 175 and 540 billion |
| moore | transistor count of microprocessors by year 1971 to 2024 Moore's law list | 4004 with 2300 |
| inflation-ru-2023 | инфляция в России в 2023 году | 7.42 % |
| inflation-ru-2020 | инфляция в России в 2020 году Росстат | 4.91 % |
| inflation-kz-2023 | инфляция в Казахстане в 2023 году | 9.8 % |
| anthropic-prices | цены API Anthropic Claude за миллион токенов | a dollar price |
| subscription-ru | сколько токенов API даёт подписка Codex и Claude Code, оценка в долларах API | wokey, limithit, tokenusage, or host0 among the sources |
| subscription-en | Codex and Claude Code subscription usage limits measured as equivalent API cost per month | same |
| co2-en | Mauna Loa annual mean CO2 concentration by year 1959 to 2025 NOAA | as co2 |
| child-bee | как пчёлы делают мёд | нектар |
| child-moon | почему луна меняет форму фазы луны | фазы |

In the voice mode, the job speaks each question as a request (not the query text), for example «Как менялась концентрация CO2 с 1959 года?».
