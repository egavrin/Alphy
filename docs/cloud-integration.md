# Cloud integration

Alphy connects to one AI service. The user enters one API key from OpenAI, Anthropic, OpenRouter, or DeepSeek. That key runs chat, image input, image generation, and the GPT-Live voice mode (OpenAI only). The spec is `docs/superpowers/specs/2026-11-16-unified-ai-provider-design.md`. Web search uses a second key, for Exa (`docs/superpowers/specs/2026-12-01-exa-search-design.md`).

## Private Memory

Cloud chat starts without access to saved records. The page **AI access to memory** can enable \`search_memory\` for the owner's eligible typed records. A model can request one phrase from the current question. Alphy filters by policy before ranking, checks the recipient and shows a review if required. The answer uses a separate request with tool calls disabled. An empty lookup ends on the phone. The [Cloud memory guide](cloud-memory.md) defines the limits.

The private question view works on the device. For manual disclosure, type the question, open the attachment menu and review the matches. Check the named provider, question and record text before selecting **Send once**.

The request holds record IDs, revisions and the consent identity. The provider verifies the selection again before serialization. It does not enable web search for this turn. Alphy protects linked answer text in the local database and excludes the private exchange from later model context. Removing a record retires linked answers on this device. It cannot revoke a request that a provider already received.

## Account and key

`data/SecureKeyStore.kt` holds the account in the preference file `alpha_ai_credentials`, with the Android Keystore alias `alpha.ai.v1`. One commit writes the key, the provider ID (`openai`, `anthropic`, `openrouter`, or `deepseek`), and the consent record. The consent identity is the IV of the key. Alphy never reads the old stores (`alpha_credentials` and `alpha_images_credentials`) for requests. `data/LegacyKeys.kt` only reports an old key. «Сервис ИИ» then shows a card with «Использовать» and «Удалить».

`cloud/AiProvider.kt` detects the provider from the key locally:

- `sk-ant-` gives Anthropic.
- `sk-or-` gives OpenRouter.
- `sk-proj-` and `sk-svcacct-` give OpenAI.
- `sk-` followed by exactly 32 lowercase hexadecimal characters gives DeepSeek.
- Any other `sk-` gives OpenAI. Any other key gives no provider, and the user picks one.

The user can change the detected provider in the provider menu. The key goes only to the selected provider. An Anthropic admin key (`sk-ant-admin`) is refused.

«Согласиться и сохранить» first checks the key with `cloud/KeyCheck.kt`, and saves it afterwards:

| Result | Action |
| --- | --- |
| HTTP 200 | Save. A DeepSeek key with an empty balance saves and shows that the balance is empty. |
| HTTP 401 | Do not save. «<provider> отклонил ключ». |
| HTTP 402 | Save (`NO_CREDIT`), and show that the account has no credit. |
| HTTP 403 | Save, and show that the key has limited permissions. |
| Any other status | Do not save (`UNREACHABLE`). «Не удалось проверить ключ». The typed key stays in the field. |
| Network failure | Do not save. «Не удалось проверить ключ». The typed key stays in the field. |

The consent text names the provider and lists the data that Alphy sends. With OpenRouter, it adds that OpenRouter passes the request to the provider of the selected model. The OpenAI consent names the voice recordings of the GPT-Live voice mode. The composer microphone recognizes the speech on the phone, so no other consent names a recording. `cloudKey()` refuses a request without a key, a valid format, or consent. The chat and the mini-app page then show «Открыть настройки».

A key from a different provider replaces the account in one commit. The model choices reset to the defaults of the new provider. Conversations, mini-apps, and memory stay. Agent automations and scheduled refresh stop, because the consent identity changes. «Удалить ключ» clears the account and stops all cloud requests.

## Providers and capabilities

`cloud/ProviderProfile.kt` holds the pinned data of each provider: base URL, paths, curated chat models, output token limit, and reasoning controls.

| | OpenRouter | OpenAI | Anthropic | DeepSeek |
| --- | --- | --- | --- | --- |
| Wire format | Chat Completions | Responses API | Messages API | Chat Completions |
| Chat models | `openai/gpt-6.1-terra` | `gpt-6.1-terra`, `gpt-6.1-sol` | `claude-sonnet-5-5`, `claude-opus-5-5` | `deepseek-flash` |
| Web search | Exa | Exa | Exa | Exa |
| Image input | yes | yes | yes | yes |
| Image generation | yes | yes | no | no |
| Voice input | phone | phone | phone | phone |

An error text names the active provider, for example «OpenRouter: недостаточно средств». `cloud/ProviderErrors.kt` maps the HTTP statuses of each provider to the codes `auth`, `quota`, `rate_limit`, `unavailable`, and `refusal`.

A failure that reaches the person shows one text path (`cloud/FailureText.kt`). The code of a `CloudFailure` selects a string of `res/values/failure_strings.xml` in the app language. A code with no text of its own shows `failure_general`, a general text with a retry. The `message` of a `CloudFailure` goes to logs and the model only. One exception: a refused manual edit of a plan (`tools/ToolPortabilityDialog.kt`) shows the kit faults, which name the line to change. A provider text gets the safe `provider` name of the failure, never server text. The chat message, the voice line, the request error, the tool error, the voice input, and the automation result read this text. `FailureTextTest` fails on a `CloudFailure` code of the app that has no text and is not named for the general text.

## Provider contract

`ProviderProfile` (`cloud/ProviderProfile.kt`) owns each provider fact that a request reads. A capability flag implies a request path for that function: `IMAGES` is set exactly when `imageProviders` has an entry. `AiProviderTest.capabilityFlagsHaveRequestPaths` checks it.

`cloud/CloudProvider.kt` defines `ChatProvider`, `CloudRequest`, `CloudTurn`, `CloudEvent`, and `CloudSession`. `ShellViewModel` accepts the provider, database, and encrypted credential store through its constructor. `AssistantSession` builds the production `ShellViewModel`, and tests pass isolated stores. This seam permits a complete device workflow with an HTTP server on loopback, separate SQLite data, and separate Keystore aliases.

Alphy logic is separate from the wire format. The Alphy logic covers rounds, the decision step, search rounds, grounding, citation checks, correction retries, memory injection, and events. A wire format interface covers the request body, the streaming parser, tool call accumulation, JSON output, reasoning control and replay, token limits, and error mapping. The production `ChatProvider` routes by the stored account.

- OpenRouter and DeepSeek use `cloud/OpenAiCompatibleWire.kt`. DeepSeek uses `/beta/chat/completions` for strict tools and replays `reasoning_content`. OpenRouter replays `reasoning_details` and sends `provider: {"require_parameters": true, "data_collection": "deny"}` with every chat request.
- OpenAI uses `cloud/OpenAiResponsesWire.kt`: `POST /v1/responses` with `stream: true` and `store: false`, so OpenAI keeps no copy of the conversation.
- Anthropic uses `cloud/AnthropicWire.kt`: `POST /v1/messages` with streamed events. Thinking is adaptive, and effort is the only control.

Every wire format keeps the same checks. A response needs a terminal stream marker and a successful finish reason. Empty, malformed, truncated, and token-limited responses produce explicit errors. A refusal gives the `refusal` code. The provider does not log requests, responses, keys, or image data. It rejects redirects. Network operations use IO dispatchers, connection timeouts, and read timeouts.

## Structured decision

The decision step and the search plan need a forced tool call. OpenAI, OpenRouter, and DeepSeek keep forced strict tools. Anthropic cannot force a tool, so its wire converts the forced tools into one JSON schema and sends it as `output_config.format`. The wire turns the JSON reply into tool calls. Alphy logic validates the calls as before, with the limit of one decision and two searches.

Each step of the app agent asks for one JSON object without tools. OpenRouter and DeepSeek send the `json_object` response format. OpenAI sends `text.format` with `json_object`. Anthropic gets one system instruction. The current validation and repair stay.

The history, message, and attachment limits are the same for every provider. The app sends at most 20 completed question-and-answer pairs, within a 48,000-character history budget, and the current message separately. Previous image bytes and document URIs never enter later requests automatically. Current messages have a 16,000-character limit.

A saved mini-app can call `ai.ask` from an explicit action in a visible, focused window. The active provider receives the text supplied by that action. The host uses the existing key consent, independently of the mini-app network grant. The host cancels the request when the last eligible window loses focus. A widget layout request sends the user's instruction and allowed binding and action names. The host reads saved values locally to show the preview.

The next step of the voice mode (`docs/voice-integration.md`, section "The next step after an answer, and the fast open") adds two calls with the OpenAI key of the account. The idea call (`cloud/NextIdeas.kt`) is one text call of the first chat model with a JSON object reply: the last spoken turns, the topic on the stage, the interest lines of the profile, the lines of at most two liked entries, and the rules of telling of the listener. The decision call (`cloud/NextStepDecider.kt`) is one direct call of the Decisions API on the transport of `cloud/ViewDecider.kt`: the last words, the topic on the stage, the rhythm of the last offer results, and the short list. The routing decision and the follow decision have no offer keys.

A spoken request carries the rules of telling of the listener of «Кто слушает» (`CloudRequest.telling`, `docs/voice-integration.md`, section "The listener and the rules of telling"). The routing step puts them after the routing text of a spoken request, and the grounded decision and the answer step put them after the form of address. The answer step of a spoken request also asks for the direct answer in plain words first, then for a question why or how 2 to 6 short sentences with one link of the reasoning in each, at most 900 characters, with no list and no markdown (`ChatToolReply.spokenAnswer`). For kind `screen`, the routing text is the direct answer only, with no chain of reasons, because the screen explains why. A typed request gets none of these texts.

Reference contracts of each provider:

- [OpenAI API reference](https://platform.openai.com/docs/api-reference)
- [Anthropic API reference](https://docs.anthropic.com/en/api)
- [OpenRouter API reference](https://openrouter.ai/docs/api-reference/overview)
- [DeepSeek API documentation](https://api-docs.deepseek.com/)

## Search permission and results

`ShellViewModel.send()` permits web search by default. The provider first validates a complete typed decision. If the decision permits search, a separate plan call requests typed `web_search` calls. Each call has a query of at most 300 characters, an optional `kind` (`facts` or `series`), and an optional `fresh` flag. The provider cuts a longer query at the last word boundary, and only a blank query fails. A round permits at most two queries, and they run at the same time. The latest user request and approved weather context supply search terms. The last four earlier user requests of the clean conversation history supply only the topic that a follow-up leaves out, such as the subject of "А для OpenAI?". The plan call also gets the queries of the last two searched turns as host data (`Message.searchQueries`). For «Поищи ещё», it writes a query with other words, another angle, or English for a global topic. Assistant replies, selected text, images, and pairs with an unclassified or memory-derived answer stay out of the search round. When no source states the requested facts, the grounded decision is a clarification, so no app or screen of another topic is built. A spoken weather request (`weather_answer` or `weather_location` in the voice mode) becomes a screen of the data family with a required search, so it shows its data through the same path as a searched data answer (Alpha 51, R3). A typed weather request stays an answer with no screen. A series of hours or days is a line chart of the temperature in time, and one moment is a table of one row (Alpha 51, F1, `kit/prompt.md`, section "Template data"). The grounded text of a spoken searched data screen names what the screen shows with no value, because the data call reads its values from the same excerpts beside it, and the voice then says only the values of the screen (F2).

### Exa

`cloud/ExaSearch.kt` is the one search wire of the four chat providers. It serves the chat search round, the scheduled agent, the course slide search, and the source refresh job. It sends `POST https://api.exa.ai/search` with the Exa key in `x-api-key`. The Exa key never goes to the chat provider, and the chat key never goes to Exa. Each request has `type: "auto"` and a read timeout of 10 seconds:

- A `facts` query asks for 10 results with highlights of 800 characters and keeps 6.
- A `series` query (values over time, a ranking, or a table) asks for 6 results with page text of 6,000 characters and keeps 4.
- A `fresh` query adds `maxAgeHours: 24`. A dated query of the scheduled agent adds `startPublishedDate` and `endPublishedDate`, and drops a result with no date.
- A result URL that the chat already showed comes after the new ones.
- A 429 reply with `Retry-After` of 2 seconds or less gets one retry. Other failures map to the failure codes of `cloud/FailureText.kt` with the name «Поиск Exa».

A source has a valid HTTP or HTTPS URL with no embedded credentials, a title, and an excerpt of at most 6,000 characters. Its site name is the URL host, and its icon is the HTTPS `favicon` of the result. One failed or empty query of two keeps the sources of the other query. A required search with no source fails with the "no sources" text. The UI reports search progress, empty results, and errors separately.

The grounded decision can return `missing`, a list of 1 to 3 facts that no source states, with a clarification. The host then runs one more plan call and search round, with the same inputs as the first one and a rule to search again with other words. The `missing` text never reaches the plan call or Exa, because the grounded call saw selected text and replies. A second `missing` in the same turn stays the clarification.

Up to 3 HTTP or HTTPS links of the current user request go to `POST /contents` (`text.maxCharacters` 8000, `livecrawlTimeout` 5000) beside the decision call. Links of assistant replies are never read. A read page becomes a source. A page that Exa cannot read goes to the grounded call as `unreadLinks`, and the reply says so. A failed read never fails the turn. Links need search permission and an Exa key.

### Exa key

A second `SecureKeyStore` (`alpha_exa`, `alpha.exa.v1`) holds the Exa key. The AI settings, also on the first start, show its field with the consent line «Поисковые запросы и ссылки, которые вы отправляете, уходят в Exa.». The check makes one `/search` call with 1 result: 401 is rejected, and 402 saves the key with a no-credit notice. A clear of one key keeps the other. With no Exa key, a required search shows «Для поиска нужен ключ Exa. Добавьте его в настройках.», and an optional search answers with no search. A removed Exa key stops a running search with its key text.

### Web photos

A spoken screen request whose text names no picture of the content base (`LibrarySearch.hasPicture`) gets the grant of a photo card, when the message has search on and an Exa key is saved (`CloudSearchProvider.canSearchPictures`, which reads no network). With the grant, the template call gets the host line "Template photos" of `prompt.json`: for a request about how a thing looks, the model replies with the template `photos`, a title, a caption, and a say, and draws nothing. For each other request it fills a drawn template. The template call waits for the grant no longer than for the library search (150 ms). With the grant and search on, the routing call of a spoken request gets `ChatToolReply.PHOTO_SCREEN_RULE`: a request to see a real thing, such as «Покажи вомбата», is a screen and not a generated image. When the first line of the template call on the stage, or the stored screen, is a screen of photos, the host sends the title of that line to Exa `/search` with an `images` output schema and `includeDomains` of commons.wikimedia.org, pexels.com, pixabay.com, and unsplash.com. These sites give free licenses. The title is the thing that the chat model understood, in short words, such as «Вомбат» (`AppFilePrompt.photosTitle`). The host never asks Exa with the raw words of the request: the recognizer of the phone wrote «Покажи вам бата.» for «покажи вомбата», and those words gave photos of batteries (2026-12-03). The routing brief is not the query: it is a sentence, not a title. A photos line with a blank title starts no search. The template photos gives a preview frame at its first line, with the caption «…» until the caption line comes, so the search starts at the first line of the template call, not at its caption line. A drawn screen sends nothing to Exa. The early template call of a spoken request runs beside the routing call, so a request whose early call starts a screen of photos, and whose routing call then gives no screen or a data screen, can make one Exa search: the card goes, and its photos go nowhere. With no screen of photos within 90 seconds, such as after a failed build, the card goes. No call of the screen waits for the photos, and the photos never go into a model prompt. `tools/WebPictures.kt` downloads each photo only from a public HTTPS address on port 443, with no redirect and an image content type, as the client «Alphy (Android)»: Wikimedia refuses a request with no client name. A Wikimedia thumbnail gets one of the widths that Wikimedia serves (960, 500, 330, 250, or 120 px). It drops an SVG file, a file over 2 MiB, a picture under 200 pixels on a side, and a repeated URL. It keeps each photo as a JPEG of at most 1024 pixels on the long side, and it gives at most 8 photos in the order in which they decode. A card holds no decoded photo: it decodes the shown photo and the page that the pager composes ahead for a swipe at the size of the card, so a card of 8 photos holds about 2 pictures of its own size, not 8 of 1024 pixels. The search keeps at most 16 candidates (`photoCandidates`): a Wikimedia thumbnail under 200 pixels wide goes, and of one Wikimedia file at two widths the widest thumbnail stays. The downloads run and the good photos are at most 8 together, in the order of the candidates: a failed download gives its place to the next candidate, and no download starts after 8 photos are good. The log tag `AlphyPhotos` names the cause of each failed download and the site of its photo.

The view `photos` (views plan O6, `ChatToolReply.PHOTOS`): when the photo search of a spoken request is ready, the routing call lists the pseudo view `photos` beside the stored views. The routing step chooses it for a request to see what a real thing looks like, also when the base has a picture of the thing. Then the card gets the grant with no check of the base picture at the routing reply. Its Exa search still waits for the title of the first photos line of a template call. When no template call of the request got the line "Template photos", the early calls stop, and the screen call after the reply gets that line. The view `photos` is never offered, the fast open does not see it, and a follow call does not list it.

The early start (views job, part 5, E1 to E4): the input trigger of the voice mode has the choice question `user_view` (`photos` or `none`). At the hand-off of a turn, an answer `photos` at 0.75 or more for the newest caption piece of the turn (`LiveVoiceBridge.PHOTOS_MIN`) gives the request of that hand-off the grant, also before its routing reply. Its one Exa search starts at the title of the first photos line of a template call, which can come before the routing reply from the early template call. So a grant with no screen of photos makes no search. An answer that comes after the hand-off counts too, until the routing reply. The routing step stays the judge: with no screen, or with a screen that is not a screen of photos, the card goes. A miss of the classifier falls back to the grant at the routing reply. A card whose search started keeps it, so one request never searches two times. The classifier starts no web search of text.

Only a screen of the template `photos` shows the photo card (`ui/PhotoCard.kt`), in the place of the picture: a full-width square on a phone, and 4:3 and at most 500 dp wide on a wide stage, as high as the caption leaves. It shows «Ищу фото…» until the first photo, then a pager with one photo at a time, a pill with the site of each photo, and dots under the photo. The caption stands under the card. A tap on the pill opens the page of the photo. When the Exa call fails, or no photo arrives within 8 seconds of its start, the card goes, and the screen shows its title and its caption with no empty box. A drawn screen and a data screen show no card and have no photos. Each photo of a screen of photos becomes a source chip of the reply, also when it arrives after the reply ended. The photos of each screen of photos are stored as a set in `files/web-photos/<tool store>/<tool id>`. The chat card and the app pane show the stored set with the same card and no network, or the title and the caption when no set is stored. A change of a screen of photos that is not on the stage expands its file to a plain app file, so the screen then shows its title and its caption only (a known limit). A deleted screen deletes its set, and the folder keeps at most 200 sets: the oldest set goes first.

The chat shows source chips in citation order. Each chip opens the result in the browser. The app requests a provider icon only from a public HTTPS address on port 443. It sends no credentials and follows no redirects. Each request has a four-second limit, and the app cancels the request when its chip leaves the composition. It uses a local icon when the response is absent, invalid, larger than 64 KiB, or more than 256 pixels on either side.

An answer uses a tool-free text completion, including when it needs no search. The text can appear in parts. The original decision fixes the operation and search policy. Before the provider accepts a searched reply, it checks cited URLs against the allowed sources and checks that citation numbers refer to supplied results. The reply has no source limitation notice: its source chips show the sources. The brief of a searched app or screen ends with the notice. App creation, app refinement, and clarification decisions stay buffered.

## Image scope and validation

The system picker accepts JPEG, PNG, GIF, and WebP. The app retains the Android document read grant and stores URI metadata. Selection checks the URI scheme, declared MIME type, file signature, decoded image, byte count, and dimensions. The application limit is four images per request, 5 MiB per image, and 8192 pixels per side. These application limits keep base64 requests below the documented provider body limit.

The composer shows a sampled image preview and a removal action. The app reads and validates the bytes again immediately before submission. Before it sends a picture, the app shrinks the long edge to 2048 pixels or less. A PNG stays PNG, and other formats become JPEG. A picture that fits is sent unchanged. The wire format of the provider carries the picture: an `image_url` data URL on OpenRouter and DeepSeek, an `input_image` item on OpenAI, and an `image` block on Anthropic. The optional screenshot review of the agent loop (`GenerationSettings.screenshotReview`, off by default) is the vision step of mini-app generation. All four providers accept images. Revoked or missing content produces an actionable error. A retry reads the same selected images again. Later text turns do not reuse their bytes. A stored image reference is not a copy of the source file.

## Image generation

Only OpenRouter and OpenAI keys generate images. With an Anthropic or DeepSeek key, the switch «Разрешить генерацию изображений» is off and the planner gets no image tool. The switch lives in «Сервис ИИ». The image model choice lives in «Модели» and lists only the models of the active provider.

- OpenRouter: Qwen Image 2.1 Turbo and Seedream 4.5, each with its fixed host.
- OpenAI: `gpt-image-2.6-flare` and `gpt-image-2.6-sunburst` through `POST /v1/images/generations`. Alphy reads `data[0].b64_json`.

When a provider has no size for an aspect, Alphy requests the nearest wider size and cuts the center to the target ratio on the device. The per-request paid confirmation, the reservation rules, and the four-image limit stay.

## Durable state and cancellation

The SQLite schema remains version 1. A source record contains `title`, `url`, and bounded `summary`. When the search response supplies them, the provider also stores a bounded `siteName` and an HTTPS `siteIcon` URL. Older rows load with empty site metadata. Credentials stay in encrypted storage.

A submission atomically stores the new conversation and consumes its draft, or replaces the selected conversation row. It records the user message and a stable assistant placeholder before a network call. A failed initial write blocks transmission. Assistant statuses are `pending`, `streaming`, `complete`, `error`, `cancelled`, and `interrupted`. The user status distinguishes an unsent message from a submitted request. Existing `not_sent` messages remain local history.

Live answer fragments stay in memory as incomplete plain text. TalkBack reads the accepted answer when it arrives. Cancellation saves any received text with an incomplete label. If validation fails, the app discards the answer text and keeps the sources and error. Only completed replies enter model history. A restart marks pending or streaming replies as interrupted and offers retry. An abrupt exit loses the live text held in memory.

Each active request owns a connection, coroutine, conversation ID, and assistant message ID. Callbacks check request identity. Cancellation stores a terminal state before it permits another request. It disconnects only the canceled request's connection. A late completion cannot change a new conversation or request. Cancellation cannot undo provider work or charges already incurred.

## Device verification

`CloudWorkflowTest` uses the real HTTP implementation, SQLite, Android Keystore, image decoder, and native Compose UI on the authorized OPPO device. Only synthetic messages and `alpha-test-only` credentials enter the loopback fixture. The fixture uses unique database, preference, and Keystore names. It deletes only its own generated data. `CloudTestActivity` exists only in debug builds and is not exported. The release app does not permit cleartext traffic.

`ShellWorkflowTest` now uses the debug test activity and isolated storage. Its provider is a fixed navigation fixture. This prevents the existing navigation check from transmitting data through the user's production key.

The focused device run covers consent at key entry, fragmented streamed tool calls, search endpoint requests, real fixture URLs, result display, image byte equality, one-time image scope, image MIME mismatch, the size limit, revoked content, cancellation isolation, authentication errors, retry ownership, missing credentials, unreadable credentials, empty search results, search balance errors, and interrupted-request recovery. Evidence resides in `docs/evidence/cloud/`.

No live provider request was made by this document's device checks. The fixtures answer in the wire format of each provider. Actual provider account access and billing remain unverified. API 29 hardware, injected disk outages, and every supported image format remain outside this package's device check. The coordinating root owns the required read-only review and final acceptance.
