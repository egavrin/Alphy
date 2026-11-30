# One style system for the whole app

Date: 2026-11-30. Base: `554cd12a` (Alpha 31). Status: the owner chose the direction (shell B) on 2026-11-30. This document waits for his yes before a build.

## 1. Intent

The owner used Alpha 31 on his phone and wrote:

- «Мне визуальный стиль очень не нравится. Он неоднородный — похоже на поделку. Как будто бы нет единого стиля. Шрифты, блоки и т. д.»
- «Я поспрашивал вопросы, про которые у нас нет заготовленных визуализаций, и получилось очень слабо.»
- «Время не проблема. Главное унификация и отсутствие дублирования.»
- «Мы можем поиграть с промптами и просить более красивую детализацию.»

He then chose shell B: the whole app takes the look of his four target pictures, not only the generated screens.

Goal: every screen of the app, made by hand or by the model, reads one style sheet. Anti-goals: a second place that sets a color, a text size, or a corner; a screen kind that keeps its own look; a slower first screen with no measurement.

## 2. What is wrong today, and where

Four of his chats were read on his phone (read-only). Each fault has an owner in the code:

| What he saw | Owner |
| --- | --- |
| One small sign and one word in a large empty card | The `items` layout of the kit shows one item of six. Each item already has a label, a sign, and a text. |
| A tiny drawing, a frame in a frame, a button cut in half | The chat card (`ToolUi.ArtifactCard`) is a scroll window of 280 dp over the whole screen, with a surface of 180 dp. |
| A loud color for each card | The model picks `palette=` from ten vibrant schemes (`ToolPalettes.kt`). The shell is graphite with no accent (`AlphaTheme.kt`). |
| Mixed text styles | The app has no font of its own (`Typography()` default, the system font of each phone). Each component sets its own size. |
| Primitive drawings | The prompt asks for "as few shapes as show the thing: most pictures need 4 to 8" and permits an emoji. |

Faults of function, on a separate list: an English error text in a Russian chat, weather with no data, no map, matrices as broken text, the same card two times.

## 3. Approaches

- A: keep the gray shell and make only the generated screens consistent. The app and its screens stay two styles.
- B: one look for the whole app, from his target pictures: a warm surface, one green accent, one round bold font.

He chose B. For the code, one rule follows from his words: one source of the style values, which the shell and every generated screen read.

## 4. The style sheet

The values below are the targets that he saw (`mock.html`, tokens at its top). The build keeps them in one Kotlin source.

| Part | Values |
| --- | --- |
| Font | One font in the app, the same on every phone. Proposal: Nunito (open license, Cyrillic and Latin). A language outside it uses the system font. |
| Text | Five styles: title 22 extra bold, heading 17 extra bold, body 15, label 13 bold, small 12. No other size in a generated screen, except the text of a drawing. |
| Color, light | Canvas `#FBF5EC`, card `#FFFDF8`, line `#EBDFCC`, stage `#F3EBDC`, ink `#1E2B28`, muted `#5F6A65`, accent `#0E6B5B`, soft accent `#DCEEE7`. |
| Color, dark | He rejected the first dark target («темная тема неудачная») and chose the warm night of three variants: canvas `#1A1714`, card `#24201C`, line `#3A342C`, stage `#2E2924`, bubble `#2B2621`, ink `#F4ECDF`, muted `#B7AC9C`, accent `#2E9C84` with white text on it, soft accent `#1F3D36`. Known limit: a near-black part of a drawing fades on the dark stage. The drawing rules of stage 5 must keep such a part visible. |
| Accent | One accent for the whole app. A screen does not pick the color of its card. Other colors appear only inside a picture or a chart. |
| Shape | Three corner sizes: 24 dp for a card, 16 dp for a block inside a card, full round for a pill, a chip, and a button. |
| Space | 8, 12, 16, 24 dp. |
| Card | One block: a title row with "Open", a stage, and one text. No frame inside a frame. A preview never cuts a control. |
| Stage | The picture fills it. In the chat its ratio is 2 to 1. Opened, the screen has a stage and one panel: side by side on a wide screen, one under the other on a phone. |
| List of items | Every item is on the screen. The chosen one is filled, and its text stands under the row. Steps, dates, and kinds use this one layout. |
| Controls | One filled main button, an outlined second button, a tray with a filled pill, rounded answer rows. |
| Picture | A ready picture first. Then a designed layout. Then a drawing by the model. No emoji as a sign: a number, a short word, or a ready picture found by the name. |

## 5. Stages

Each stage is a finished part with its own pictures and its own release decision.

| Stage | What he sees | Main changes |
| --- | --- | --- |
| 1. Style sheet and shell | The whole app in the new colors and the one font. Every generated screen in the same colors and controls. | One source of the values. The shell reads it. Generated screens read it: the palette of a screen no longer colors its card, and the controls of rule 8 apply to every generated screen. |
| 2. Detailed and neat pictures | A drawn thing has its real parts. No text lies on a second text or on a shape. | The prompt change of section 5a, and a neatness check in the kit with the one repair call that the app already has. |
| 3. Chat card and lists | A screen in the chat is one clean card with a large picture. A list shows every item. | The chat card. The `items` layout of the kit, with no prompt change. |
| 4. Data parts | Tables, comparisons, charts, and info cards as in the target. Ready pictures as signs. | The data controls of `NativeToolUi.kt`. A sign looks up a ready picture by the name. |
| 5. Drawing rules in one place | Apps and games draw in the same style. | The style rules of a drawing move into the app (`2026-11-30-one-style-host-design.md`, to revise). |

### Stage 1: requirements and their tests

Write each test before its code.

| # | Requirement | Test |
| --- | --- | --- |
| R1 | One source holds every color, text style, corner, and space value of section 4. | A test scans the UI code: no color literal, no text size literal, and no corner literal outside the source, except a list of named exceptions with a reason each (a drawing, a picture, the mascot). |
| R2 | The shell reads the source in light and dark. | Device pictures of home, menu, chat, settings, and a course, at phone and fold size, light and dark, beside the targets. |
| R3 | The font is in the app and each text style uses it. | A device test reads the font of each of the five styles. Pictures show Russian, English, and Polish text with no fallback glyph. A Korean text falls back to the system font and still fits. |
| R4 | A generated screen takes the same values. Its `palette=` does not color the card. | Device pictures of the 13 look plans and two free apps: each uses the accent and the surfaces of the source. A test compiles one plan with each palette name and compares the colors of its controls. |
| R5 | The controls of rule 8 apply to every generated screen. | The `LocalKitForm` gate is gone. The present control tests pass on a template screen and on a free app. |
| R6 | Touch targets, contrast, and large font still hold. | Present accessibility tests pass. Each text pair of the source has a contrast of 4.5 to 1 or more, by a unit test. |
| R7 | Nothing else breaks. | Kit tests, and one run at the end of the device classes that own the changed code. |

Stage 2 touches no file of stage 1, so it runs beside it. Stage 5 runs beside both in its own worktree.

The release: all five stages go into Alpha 32. The owner: «согласен, и 32й релиз можно сразу сделать не ожидая аппрува», and on stage 5 «да, лучше сразу в 32, пока мы помним». The main session publishes when its own review and the device pictures hold, and sends him the pictures with the release. Pull request 16 is postponed («отложим»).

### Stages 3 and 4: requirements and their tests

These two stages are one job, after stages 1 and 2 are in the tree. Targets: `1-today-and-target.png`, `3-opened-screen.png`, `4-home-data-task.png`. Write each test before its code.

| # | Requirement | Test |
| --- | --- | --- |
| C1 | A screen in the chat is one block: a title row with "Open", a stage, and one text. No frame inside a frame. | Device pictures of a chat with a scene card, a list card, and a table card, at phone and fold size, light and dark, beside the targets. A test reads the tree of the card: one card container. |
| C2 | The picture fills the stage. In the chat the stage of a drawing has a ratio of 2 to 1 on a wide screen and no less than 4 to 3 on a phone. | A device test measures the drawn box of a scene card: its height is the height of the stage. |
| C3 | A preview never cuts a control or a row. It shows the stage, the step control when the control fits whole, and one text. Each other control is only in the opened screen. | A device test of three cards (steps, a slider with answers, a table of 6 rows): each shown control and row is whole. A table shows whole rows and one line with the count of the rows that it leaves out. |
| C4 | A list (`items`) shows every item: a row of cards on a wide screen, a grid on a phone. The chosen one is filled, and its text stands under the cards. | Kit tests of the new plan of `items` with 2, 4, and 6 items, with steps and with a choice. Device pictures at both widths. No prompt change: the prompt hash stays. |
| C5 | A sign of an item or of a thing is never an emoji. It is a ready picture when the base has one by the name of the thing, else a short word or a number that the model gave, else the number of the item or the first letter. | Kit or host tests for each case. A picture of the comparison of the planets with ready pictures as signs. |
| C6 | Tables, comparisons, charts, and info cards take the look of the target: one panel, a quiet marked row in both themes, bars with round ends, the text styles of the source. | Device pictures of the compare, table, and chart test screens at both widths, light and dark, beside the target. The present tests of these controls pass. |
| C7 | Speed does not change. | No new call to a model. The time to the first picture of the stage tests stays inside their present bars. |
| C8 | Nothing else breaks. | Kit tests, and one run at the end of the device classes that own the changed code. |

### Stages 3 and 4: rulings of the build (2026-11-30)

- C2: a chat card narrower than 520 dp has a stage of 4 to 3, and a wider one has a stage of 2 to 1. A scene of a template shows past its box in that stage, so its sky and its ground reach the edges of the stage.
- C3: a table in a chat card shows 3 whole rows and a line with the count of the other rows. An app with no stage, no choice, and no data part shows its whole parts in their order up to 320 dp, and never a cut part.
- C4: the kit writes a list as a choice of the variant `items` with one sign for each option, and the app draws the cards. `items` has no drawing.
- C5: the app finds a ready picture by the exact name of a thing in the index of the base, with no search call. A list or a comparison shows one kind of sign: the pictures only when each thing has one and no thing has a text sign of its own. A text sign of the model, such as a year, is information, so no picture takes its place.
- C6: an info card is a card with a title and one plain text. On the stage of the voice mode a data part has no panel of its own, and a row of a comparison has less padding, so a data form at its caps fits that stage.
- F1 (the owner: «Чат без Фаст, голос с фаст»): each model call of a spoken request asks OpenAI for the priority tier. `CloudSession.priority` carries the mark, and only the OpenAI wire reads it. A typed request and all background work send no tier. Measured: the screen call takes 4.1 s on the priority tier against 10.6 s on the default tier.
- Stage 1 follow-up: the theme of an app sets no corner. An inline canvas has the block corner of the style sheet.

### 5a. Stage 2: the prompt for detailed and neat pictures

His words: «не хватает изменений в промте, чтобы картинки было более подробные / аккуратные».

Measured on 2026-11-30: seven requests whose thing has no ready picture (a glue gun, a hair dryer, language models, teeth, LoRA, a fridge, a thermos), the model and effort of the app, one run each, 20 calls, no faulty reply.

| Prompt | Shape lines, median | Full screen, median | What the pictures show |
| --- | --- | --- | --- |
| Today | 8 | 10.3 s | The glue gun is a T. The hair dryer is an empty box with a coil. |
| Detail rule | 14 | 10.2 s | The gun and the dryer have a body, a nozzle, a trigger, and a cord. Schemes stay clean. |
| Detail rule and one detailed example | 12 | 12.1 s | The best hair dryer. One scheme became worse (crossed arrows). |

The sample is small: the time difference of the rule is inside the noise, and the example costs about 2 s.

Causes in the prompt of today: the sentence "Use as few shapes as show the thing: most pictures need 4 to 8", the permit to draw a thing with an emoji, and its own examples (a candle of 4 shapes, a cart of 7 shapes).

Changes:

- The detail rule replaces the "few shapes" sentence: a thing from its real parts, 10 to 16 shapes, parts that touch where they join, round corners for a made thing, 3 or 4 colors, a ground under it, and each text beside what it names.
- No emoji for a thing.
- The two primitive examples of the prompt become detailed ones. No extra example, because the extra example cost time and hurt a scheme.
- A neatness check in the kit, because a prompt cannot promise neatness. The pictures of the test still had a text on a shape, a dark text on a dark box, and an arrow through a box. The check finds these and sends them with the one repair call.

Tests: the usual model check of the stand sets with the new prompt against the present one (clean rate, time to the first picture and to the full screen), look sheets of the same seven requests and of twenty more, and a kit test for each fault that the neatness check finds. Paid budget: at most 300 model check calls.

### 5b. What the plan takes from Papermorph

Source: `github.com/DozenTwelve/Papermorph` (MIT), read on 2026-11-29 and 2026-11-30.

- A style file that keeps the words of the owner and the approved examples. Here: section 1 keeps his words, and the approved target screens are the reference for each later stage.
- Composition rules for one picture: the subject first and large, a text beside what it names, an arrow that starts at the thing that acts. These are in the detail rule.
- Checks that a machine runs before a person looks: a text cut by an edge, a text under a second element, a collision of an arrow and a text. This is the neatness check of stage 2.
- Not taken: a picture that an image model paints at request time. The owner: «дело не в цене, а в скорости. 12с превратятся в 60». Nothing on the path of a request may add such a wait. Painted pictures stay a work of the content base, made before a request.

## 5c. Pictures through SVG (the experiment; the stage is in `2026-11-30-svg-pictures-design.md`, released with Alpha 32)

The owner, on 2026-11-30: «может через svg будет лучше? и надежнее?», then «в будущем я смогу сделать модель, которая специализируется на генерации svg - и мы сможем унифицировать изображения и svg на лету. Все будет через svg». After the first pictures: «svg на голову-две лучше». On streaming: «это обязательно надо использовать».

Measured the same day: seven requests, the model of the app, one static SVG picture each, 29 calls in all.

| Arm | First piece | Whole picture | Result |
| --- | --- | --- | --- |
| Our lines with the detail rule (the whole screen) | 3.5 to 6.3 s | 8.4 to 11.0 s | Things have their parts. Plain look. |
| SVG, a short prompt, thinking low | 6.1 to 10.7 s | 15.7 to 22.3 s | Clearly better pictures, with labels and leader lines. |
| SVG, a short prompt, thinking off | 1.1 to 2.6 s | 14.3 to 26.6 s | The same quality. One text on a shape. |
| SVG, the rules of his two skills in the style sheet, thinking off | 1.1 to 1.7 s | 9.1 to 22.6 s | The house style: no outline, one light, a contact shadow, cream boxes with one accent box. One scheme too simple. |
| SVG, the rules of his two skills in the style sheet, thinking low | 3.6 to 11.7 s | 10.5 to 19.3 s | Smaller pictures (1.2 to 2.7 KB). A better scheme of LoRA, but a box scheme in place of a picture for the hair dryer and the fridge, and one label on an arrow. |

All 29 replies were one well-formed SVG with no banned element. The sample is small.

Reading: thinking off starts the picture at about 1.3 s and draws richer things. Thinking low starts at about 6 s, ends sooner on the median (15.6 against 20.2 s), reasons better about an abstract scheme, and more often picks boxes in place of a picture.

### Round 2: models, reasoning, and the service tier

The owner: «Думаю нам надо поэкспериментировать с промптами и уровнем ризонинга», «может и луна лучше такое нарисует», «или использовать fast режим у openai».

A sharper prompt was added to the rules of his skills: draw the thing itself when the request names a thing with a body, a scheme only for an idea with no body, keep the true structure of an idea (a branch, a merge, a loop), write one short plan line first, and draw from back to front. Seven requests for each arm, 35 calls.

| Arm | First piece, median | Whole picture, median | Result |
| --- | --- | --- | --- |
| terra, thinking off, default tier | 2.5 s | 21.0 s | Each thing is drawn as the thing. LoRA keeps its two branches. |
| terra, thinking off, priority tier | 0.6 s | 7.9 s (3.7 to 9.5) | The same quality, the best arm. |
| terra, thinking low, default tier | 7.1 s | 16.8 s | No visible gain over thinking off with this prompt. |
| luna, thinking off | 1.2 s | 8.9 s | Rougher: deformed forms, labels cut by the edge or on each other. |
| luna, thinking low | 5.4 s | 13.5 s | Better than luna with thinking off, still rougher than terra. |

The priority tier also serves the present screen call (the prompt, model, and effort of the app, the same seven requests, 14 calls): the first text at 1.6 s against 4.2 s, and the whole plan in 4.1 s against 10.6 s (medians).

Reading: the choice for a build is terra with thinking off on the priority tier, with the sharper prompt. Labels cut by an edge and labels on each other still happen, so the neatness check stays necessary. The priority tier costs more for each call: the owner decides whether the app uses it.

### Round 3: reasoning levels and levels of drawing

The owner disqualified luna («Луну дисквалифицируем сразу») and asked to go on with the skills and the levels. He also decided: «Для интерактивного режима пусть всегда будет фаст режим».

All arms: terra on the priority tier, seven requests each, 42 calls, all well-formed.

| Arm | First piece, median | Whole picture, median | Result |
| --- | --- | --- | --- |
| Thinking off, short rules (round 2) | 0.6 s | 7.9 s | Good. |
| Thinking off, fuller rules of the skills | 0.8 s | 8.7 s | No clear gain over the short rules. Larger pictures, some labels crowded. |
| Thinking low, fuller rules | 3.1 s | 9.7 s | A little neater labels. |
| Thinking medium, fuller rules | 9.3 s | 16.4 s | A little more detail. |
| Thinking high, fuller rules | 20.0 s | 25.8 s | The most detail. Too slow for a person who waits. |
| Thinking off, level "simple" (10 to 14 elements) | 0.8 s | 6.6 s (3.6 to 7.4) | The neatest: few labels, no crowding. |
| Thinking off, level "rich" (30 to 40 elements) | 0.9 s | 11.9 s | More inner parts, and more faults: labels on each other, a text wider than its box, a box cut by the edge. |

Reading: more reasoning buys little here, and a richer drawing brings more label faults. A level of drawing in the prompt works: the element counts follow it. The choice for a build stays terra with thinking off on the priority tier and the short rules, with the level as a setting (simple where speed matters most), and the neatness check for labels.

The owner's choice of the settings, 2026-11-30: «Off full rules, simple для интерактивного режима. Медиум для чата». So: thinking off, the fuller rules of the two skills, the level "simple" in the interactive (voice) mode, and a medium level in the chat. The medium level has no measured arm of its own yet: the arm with no level gave 21 to 35 elements.

What a stage would build: a door for SVG into the one drawing engine. The kit reads a safe subset of SVG element by element, as it arrives, and gives the same drawing commands, so the neatness check, the theme, and the one renderer stay. Open design points: steps as groups of the SVG, colors that follow the theme, where the controls and the narration come from, one call or two, and scenes with motion or a slider, which SVG cannot express.

## 6. What stays open

- The font: Nunito is a proposal. A different font changes only the file and its name in the source.
- A thing with no ready picture, such as a glue gun. Stage 2 gives it real parts from the prompt, with no measured cost of time. Speed is a hard limit: each stage reports the time to the first picture and to the full screen against Alpha 31.
- Pull request 16 edits the prompt files. Stages 1 to 3 do not touch them.

## 7. Non-goals

- New ready pictures and painted backgrounds.
- The faults of function of section 2.
- A new logo or mascot.
