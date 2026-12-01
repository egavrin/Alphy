# Exa search (design, 2026-12-01)

Status: approved by him on 2026-12-01 («Approve, without S3»).

Evidence (local, not in Git): evidence/search-review-2026-12-01/ holds the review, the research, the probe scripts, and their records. The design states the numbers that it uses.

## 1. Intent

His words (2026-12-01): «поиск работает очень плохо. нужно пересмотреть как работает поиск, сколько запросов делает и где ищет. + добавить exa api», and «Возможно если поиск заменить целиком на exa - то у нас будет поиск по картинкам и быстрее будет». He chose approach A, "Exa only".

His chat of 1 December shows the faults:

- The search found only the official price pages, not the sites that compare a subscription with API tokens.
- «Поищи ещё» gave the same pages again.
- «Попробуй ещё раз» failed with «The assistant returned an invalid search query».
- His link was not read.

A searched reply must find the pages that answer the question, quickly enough for the voice mode, read his links, find new pages on «ещё», and find pictures.

## 2. Goals

- G1. Exa is the one search backend for all 4 callers of `CloudChatProvider.search` and for all 4 chat providers. The 4 provider search wires are deleted.
- G2. The search step of a spoken searched turn takes at most 3 s at the median on the emulator (now about 10 s).
- G3. The answer or the screen shows the expected values of the 15-question set (review, section 3b).
- G4. A message with a link reads the page and answers from its text.
- G5. «Ещё», «поищи ещё», and «попробуй ещё раз» search again and show pages that the chat has not shown.
- G6. A request to see a thing that the content base has no picture of gets web photos, each with its source.
- G7. A long query is cut, not a failure.
- G8. The app has an Exa key setting. With no Exa key, a request that needs a search gets a clear message in the language of the app.

## 3. Non-goals

- The Exa `/answer` and deep modes: the chat model writes the answer, as now.
- Merging the decision call and the search plan call (research recommendation 2). It changes the typed routing, which is stage S5.
- A local cache of search results.
- Web pictures in the content base.

## 4. Anti-goals

- A search request that carries private data: memory facts, other chats, selected text, or assistant replies.
- A web picture with no source shown beside it.
- A spoken searched turn slower than Alpha 37. (A picture request with no base picture may wait up to 2.5 s for web photos: today it gets no photo.)

## 5. Constraints

- Search terms come only from user-authored requests (the SF rule of Alpha 37).
- The Exa key goes only to api.exa.ai. It is stored as the provider key is stored.
- No compatibility with the old search paths (AGENTS.md, "Legacy compatibility").
- The build starts after the S1+S2 patch is committed: both change `CloudProvider.kt`.
- Stage S3 ("One life of a searched screen") stays a stage of its own after this one (his choice, 2026-12-01: «Approve, without S3»). S3 then builds on the new search plan call.

## 6. Approaches

| Approach | Trade |
| --- | --- |
| **A. Exa only (chosen by him)** | One search path, the least code, fastest. Each user needs an Exa key; with no key, search is off. |
| B. Exa with the provider search as a fallback | Works with no Exa key. Two search paths to keep and test. |
| C. Current search, Exa only for links, «ещё», and pictures | Smallest change. The first search stays at 10 to 16 s and finds the same pages. |

## 7. Design

Calls of a searched chat turn after this stage (his choice A):

| # | Call | Change |
| --- | --- | --- |
| 1 | Decision call | No change (stage S5 owns it). |
| 2 | Search plan call | Returns text queries, the kind of values (facts or a series), and a freshness flag. |
| 3 | Exa calls, in parallel | Replace the provider search calls, which now run in sequence. |
| 4 | Grounded call | Can report once that the sources miss the asked facts. Then the plan call writes new queries for one more round. |
| 5+ | Screen calls | Get the web pictures as `web.N` ids. |

### 7.1 One Exa wire (G1, G2)

- A new `ExaSearch` replaces `OpenAiSearch`, `AnthropicSearch`, `OpenRouterSearch`, and `DeepSeekSearch`. `CloudChatProvider.search` calls it for every chat provider. The 4 old wires, `ONE_SEARCH`, `SERIES_TABLE`, `SOURCE_LIST`, and their tests are deleted.
- All 4 callers keep their contract (`List<Source>`): the chat turn, the scheduled agent loop, the course slide sources, and the source refresh job.
- Request: `POST https://api.exa.ai/search`, header `x-api-key`, `type: auto`. Facts ask for 10 results and keep 6 (7.3). Never `lite` (cache only).
- Content of a result:
  - Facts (the default): `highlights` with 800 characters.
  - A series (the kind from the plan call): page `text` with 6000 characters; ask for 6 results and keep 4.
  - Course slide sources: highlights, so the lesson prompt stays under its limit.
- Freshness: when the plan call marks the values as changing (prices, rates, scores, news), the request adds `maxAgeHours: 24`.
- Dated queries of the scheduled agent map to `startPublishedDate` and `endPublishedDate`. The host filter `WebQuery.includes` stays. The paid check counts how many dated results come back, because the filter drops a result with no date.
- Mapping to `Source`: title, url, `summary` = highlights or text (6000 characters max), `siteName` = host of the URL, `siteIcon` = `favicon`, `publishedAt` = `publishedDate`.
- The 2 queries of a plan run in parallel. Each call has a timeout of 10 s.
- `Endpoints` gets an Exa base: production `https://api.exa.ai`, and loopback in tests. The Exa key goes only to this base.
- Failures map to the S1 failure texts: 401 (key rejected), 402 (no credit), 429 (rate limit, one retry after `Retry-After` when it is 2 s or less), timeout, and no results.

### 7.2 Search plan call (G5, G7)

- The plan call keeps the SF rule: it sees the current request and the last 4 earlier user-authored requests, and no other text.
- New host data in the plan call: the queries of the last 2 searched turns of this chat. These queries came only from user-authored requests. A new field on the assistant message stores them (`searchQueries`, ShellStore JSON).
- Rule for a request to search again («ещё», «поищи ещё», «попробуй ещё раз»): write a query with other words, another angle, or English for a global topic. Do not repeat an earlier query.
- This stage does not change the routing. A typed bare «Ещё» can still get clarify, because the typed routing sees no earlier turn (stage S5). «Поищи ещё» and «Попробуй ещё раз» reached a search in his chat.
- A global topic in a Russian request can get a second, English query. Measure on the 15-question set decides whether this is the default.
- A query over 300 characters is cut at the last word boundary. A blank query or a wrong field still fails, as now.
- The plan call also returns the kind of values: facts, or a series (values over time, a ranking, a table). The host uses it to choose highlights or page text (7.1). The form and the title of the frame stay with S3.

### 7.3 New pages first (G5)

- The host asks Exa for 10 results and puts the URLs that this chat already showed after the new URLs. It keeps 6.
- So «ещё» shows new pages first. A known page still fills the list when there are no new pages.

### 7.4 One more round when facts are missing (agentic step)

- Today, when no source states the asked facts, the grounded call returns clarify with "no fitting source".
- After this stage, in that case the grounded decision returns `missing` with a short list of the missing facts, once for each turn. The grounded call writes no query: its input holds selected text, assistant replies, and the shown screen, and these must not become search terms (section 5).
- The host then calls the search plan call again. It sees only the user-authored requests, the earlier queries, and the rule "search again with other words". The host runs the new queries, adds the sources, and calls the grounded call again. A second `missing` becomes clarify.
- This applies to the grounded decision only. The answer kind streams text and keeps its "no fitting source" sentence.
- The normal path has no extra call. This round costs 2 calls and 1 or 2 Exa calls, only where the user now gets "no fitting source".

### 7.5 Links (G4)

- The host finds `http` and `https` URLs in the current user-authored message, at most 3.
- The host reads a link only when the request allows search (`request.search`) and an Exa key exists. The consent line of the Exa key names links. With no key, the reply says that reading a link needs an Exa key.
- For each link, the host calls `POST /contents` with `text` of 8000 characters and `livecrawlTimeout` of 5000 ms, in parallel with the decision call. The page becomes a source with its text.
- The `search` field of the decision decides whether a search runs too: `none` answers from the page only. The plan call keeps its rule of 1 or 2 queries.
- A URL in an assistant reply, a page, or selected text is never read.

### 7.6 Web pictures (G6)

- Trigger (host, no routing change): a request gets a screen, and `LibrarySearch` finds no base candidate above its match threshold. A spoken "покажи флейту" thus keeps the base flute. A request to generate an image ("нарисуй") keeps the decision `image` field.
- The picture query is the text of the current user-authored request, cut to 300 characters. No model call writes it, so the search starts as soon as `LibrarySearch` finds no candidate (about 150 ms). In the probe, the Russian flute query with no site limit found 11 photos, from Wikimedia and Pexels among others.
- The screen calls start after the picture search, at most 2.5 s later. With no picture in that time, the screen draws without web photos.
- The host calls `/search` with `outputSchema` that marks an `images` array with `x-exa-image-references` (up to 8), and `includeDomains`: commons.wikimedia.org, pexels.com, pixabay.com, unsplash.com. These sites give free licenses (my call: the anti-goal says each picture shows its source, and a child app must not show pictures with unknown rights).
- The host downloads each picture by the rules of `SourceIcon.fetchIcon`: https on port 443 only, a public address, no redirect, an image content type. Limits: 2 MiB, decoded at most 1024 px on the long side.
- The host drops an SVG file, a picture under 200 px, and a repeated URL.
- The screen calls get the kept pictures as `web.1` to `web.8` with their alt text and site. A screen draws one with the same `image` command as a base picture.
- The host draws the site name under each web picture. The source chips link the page of each picture. For Wikimedia Commons (mostly CC BY and CC BY-SA), that page names the author and the license; a link to it is the attribution.
- A picture request runs in parallel with the text search (about 1.7 s in the probe).

### 7.7 Exa key (G8)

- A second `SecureKeyStore` instance (`alpha_exa`, `alpha.exa.v1`) holds the Exa key. Its save and read do not take an `AiProvider`.
- The AI settings (`AiKeyPanel`, also on the first start) get an "Exa key" field with a consent line: search queries and links that you send go to Exa.
- The key check makes one `/search` call with 1 result (about $0.005): 401 is rejected, 402 is no credit.
- With no Exa key, a request that needs a search gets the S1 text "Search needs an Exa key. Add it in Settings." A request with search "optional" answers with no search.
- The provider key and the Exa key are independent: a clear of one does not clear the other.

## 8. Checks

- Device tests with a loopback Exa server:
  - the request body for each content mode, dates, freshness, and the picture schema;
  - the key goes only to the Exa base;
  - the mapping to `Source`;
  - the long-query cut;
  - the no-key message;
  - a link read through `/contents`;
  - shown URLs come after new URLs;
  - the cap of one `search_more` round;
  - the picture filter: SVG, small, not https, too large, repeated;
  - no memory fact, selected text, or assistant reply in any Exa body.
- The tests of the deleted wires are deleted. The tests that use a provider search fake move to the Exa fake.
- Paid live check on the emulator, with the real chat model:
  - the 15-question set in the voice mode: median of the search step at most 3 s, and the expected values on the screen, or a named reason for each miss;
  - his chat of 1 December, replayed: the subscription question, «Поищи ещё», «Попробуй ещё раз», and his link;
  - 3 picture requests for things with no base picture (the builder checks the base first; flute, bee, and heart are in the base and must keep their base pictures).
  - Budget: about 150 chat calls and about 150 Exa calls (about $1 of Exa).
- He sees pictures of the searched screens and the picture screens before the release.

## 9. Size and order

- A project of about 2000 changed lines with tests, for one job. It starts after the S1+S2 patch is committed.
- Release: Alpha 39. S3 follows as its own stage.
- S4 also changes the drawing host. The two jobs must not both change `drawSurfaceFrame`; if both need it, S4 runs after this stage.

## 10. Calls I made (for his check)

- Web pictures show on the drawn screens with their site name, not as a strip in the chat card.
- Pictures come only from 4 free-license sites.
- The automatic second round runs only when the sources miss the asked facts. «Ещё» from the user is the other way to a second round.
- Highlights for facts, page text for a series.
- Web photos only when the base has no picture, found by the host, with a wait of at most 2.5 s.
- The second round: the grounded call names the missing facts, and the plan call writes the queries (privacy rule).
- A link is read only with search allowed and an Exa key.
- The replay of his chat is typed, with his exact words.
