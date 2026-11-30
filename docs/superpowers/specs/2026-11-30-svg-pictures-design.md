# Pictures through SVG

Date: 2026-11-30. Base: `554cd12a` (Alpha 31). Release: Alpha 32, together with the style system. The owner first set Alpha 33 («33 сразу релизь как сделаешь»), then one release for all of it («Один релиз, давай»).

## 1. Intent

The owner, on 2026-11-30:

- «может через svg будет лучше? и надежнее?»
- «в будущем я смогу сделать модель, которая специализируется на генерации svg - и мы сможем унифицировать изображения и svg на лету. Все будет через svg»
- After the test pictures: «svg на голову-две лучше».
- On streaming: «это обязательно надо использовать».
- The settings: «Off full rules, simple для интерактивного режима. Медиум для чата». The tier: «Чат без Фаст, голос с фаст».

Goal: when a person asks how a thing works or what an idea is, the model writes the picture as SVG, the screen draws it piece by piece while it arrives, and the app has one drawing engine for every picture. A later model that only writes SVG must be able to use the same door.

Anti-goals: a second renderer, raw SVG on the screen, a slower first picture, and a screen that loses the walk through its steps.

## 2. What was measured

The numbers and the pictures are in `2026-11-30-style-system-design.md`, section 5c: 126 calls, all replies one well-formed SVG with no banned element. With terra, thinking off, and the priority tier, the first piece comes at 0.6 to 0.9 s and the whole picture in 3.6 to 12.4 s. The same model writes our short shape lines plainer. Luna is out. More reasoning buys little. A richer drawing has more label faults.

## 3. Approaches

- A: draw the SVG with an SVG library of the platform. A second renderer: the theme, the neatness check, the walk, and the limits would each need a second form. Raw SVG also needs a sanitizer.
- B: the kit reads a strict subset of SVG and gives the drawing commands that the app already draws. One renderer, the checks stay, and nothing that the reader does not know can reach the screen.
- C: keep our lines and only borrow the rules of the skills. Measured: clearly plainer pictures.

Implementation choice: B. The owner's direction and the anti-goals leave no other.

## 4. Design

### The plan of a picture screen

A new template head, `picture`, beside the present heads. The model writes:

```
picture("Как работает фен", lang="ru")
control = steps("Этап", ["Воздух", "Нагрев", "Поток"], "Нагрев")
<svg viewBox="0 0 300 300">
<desc>…one plan line…</desc>
…one element on each line…
</svg>
say1 = "…"
say2 = "…"
say3 = "…"
```

- The control line is optional. With no control the screen has one `caption` line in place of the `say` lines.
- Steps: a group `<g data-step="2">` shows only at step 2, and `<g data-from="2">` shows from step 2 on. An element outside such a group always shows. So the walk with the voice keeps working.
- Each element stands on its own line. The preview of a streaming reply already works by whole lines, so each finished line draws at once.
- The present templates stay for screens that SVG cannot express: a slider or a play control that moves a shape, a task, a list, a data form, reading, a ready screen. The prompt says when a picture is the right template: a thing with a body, or an idea, that the person wants to see or understand, with no number to drag.

### The reader

A new module of the kit reads the SVG block into the drawing commands of the app.

- Elements: `svg`, `g`, `defs`, `linearGradient`, `radialGradient`, `stop`, `rect`, `circle`, `ellipse`, `line`, `polyline`, `polygon`, `path`, `text`, and `tspan`. `desc` and `title` are read and dropped.
- Attributes: the geometry of each element, `fill`, `stroke`, `stroke-width`, `stroke-linecap`, `stroke-linejoin`, `stroke-dasharray`, `opacity`, `fill-opacity`, `stroke-opacity`, `rx`, `ry`, `transform` (translate, scale, rotate, matrix), `font-size`, `font-weight`, `text-anchor`, `id` of a gradient, the gradient attributes, `data-step`, and `data-from`.
- Path data: every command of SVG, also arcs, as segments of the app.
- Colors: hex, `rgb()`, the basic color names, `none`, and `url(#id)` for a gradient.
- Everything else is dropped and counted: an unknown element with its children, an unknown attribute, `style`, `script`, `image`, `use`, `filter`, a link, an event attribute. Nothing that the reader does not know reaches the screen.
- A line that is not complete, or an element that is not closed, waits. A reply that ends with an open group still draws what is complete.
- The limits of one reply (`LIMITS` of `draw.js`) hold for a picture too. The job measures the worst picture and reports it.

### Colors and the theme

The prompt gives the colors of the style sheet as hex. The reader turns an exact color of the style sheet into its role (ink, accent, soft accent, card, line), so the app draws it in the light and in the dark theme. Each other color stays as it is. A text with no fill takes the ink role.

### Style and neatness

- The model lights the picture itself, by the rules of the prompt. So the surface of a picture takes no style pass: its form is flat in the table of the forms.
- The neatness check of stage 2 reads commands, so it reads a picture too. The kit fixes what it can with no call: a text cut by an edge moves inside. Each other fault is counted in the record, and sends no repair call in this stage: a repair call would cost about 8 s.

### Settings

- Model: terra. Thinking: off. Rules: the short rules and the fuller rules of the two skills (`svg-exp.js`: `SKILLS`, `P3`, `P4`).
- Level of drawing: simple (10 to 14 elements) in the voice mode, medium (18 to 26 elements) in the chat. The host tells the kit the mode, and the task text of the call carries the level.
- Tier: the priority tier for the calls of the voice mode only. This is a change in the app, by the main session.
- The screen call runs with low thinking today, for every template. Thinking off for the whole call is right only if the other templates keep their clean rate. The job measures both on the stand sets and reports. Until the review, the call keeps its present thinking, and a picture is measured both ways.

### Faults

- A picture with fewer than three drawn elements after the reply ends is a fault of the plan, as a scene with no shape is today.
- A change request on a picture screen gives a whole new picture. A change of one element by its name is not in this stage.

## 5. Requirements and their tests

Write each test before its code.

| # | Requirement | Test |
| --- | --- | --- |
| S1 | The reader turns each element and attribute of section 4 into the right commands. | Kit tests, one for each element kind, each path command, each transform, both gradients, opacity, and text anchors, against expected commands. |
| S2 | Nothing unknown reaches the screen. | Kit tests with `script`, `style`, `image`, `use`, `filter`, a link, an event attribute, an entity, and a broken tag: no command from them, a count of dropped items, no throw. |
| S3 | A picture draws while it arrives. | A kit test feeds a real reply byte by byte to the preview: the count of commands never goes down, each finished line adds its commands, and the end equals the whole compile. |
| S4 | Steps work. | Kit tests: `data-step` and `data-from` at each step of a control. A device test of the walk at integration. |
| S5 | The theme works. | Kit tests: each color of the style sheet becomes its role, each other color stays. |
| S6 | The 126 real replies of the experiments compile. | A kit test over the saved SVG files of `evidence/modelcheck/svg-exp*`: each gives commands inside the limits, and the report lists each dropped item. The files stay outside Git: the test skips when the folder is absent, and five of them become fixtures. |
| S7 | The prompt gives pictures of the measured quality, in a whole screen call. | The model check: the seven requests of the experiment and the stand sets, with the new prompt. Look sheets beside the experiment. Clean rate, time to the first drawn piece, time to the whole screen, the share of `picture` among the replies, and the label faults. |
| S8 | The other templates do not get worse. | The stand sets with the new prompt against the present records: the clean rate and the times of each other template. |
| S9 | Thinking off for the screen call is measured. | The same sets with thinking off: the clean rate and the times of each template. The report gives both, with a recommendation. |
| S10 | Speed is reported. | For the voice settings (simple, priority tier) and the chat settings (medium, default tier): the medians and the ranges of the first piece and of the whole screen. |
| S11 | Nothing else breaks. | Kit tests and `bun kit/build.js --check`. |

Paid budget: at most 400 calls.

## 5a. Rulings of the build (2026-11-30)

- Colors (S5, replaces the first sentence pair of "Colors and the theme"): a thing keeps its colors in both themes, as a ready picture does. A fill keeps its hex. A text in the ink, muted, or accent color takes that role, and a line only in the ink or the accent: the app draws a shape of the muted role faint. A rect over the whole box in a surface color of the style sheet is dropped, because the stage is the background. The first build made each style color a role, and the cream parts of a thing turned black in the dark theme.
- A label in a box reads in both themes by the rule of the drawer (`SurfaceDrawing.kt` `readableOn`). A label on an ellipse or a path has no such guard: the reader makes an ellipse a path.
- Steps: each step shows a change that a person sees at once. In a scheme the box of the step has the accent fill. With no such change the picture has no control.
- Labels: a text wider than its box gets a smaller size until it fits, down to 10.
- The surface of a picture has the style `flat`: the app adds no shading and no shadow to it.
- Settings in the app: the level line stands under the request of each template call, simple for a spoken request and medium for a typed one (`AppFilePrompt.pictureLevel`). A template call of the explain family (scene, picture, show, set, and the other forms of the section Template) asks OpenAI for no reasoning (`CloudRequest.noReasoning`, `ProviderProfile.reasoningNone`). The data family (compare, table, chart) keeps the low level, because the model check did not measure it with none. A spoken request asks for the priority tier (F1 of the style system). Two calls with the exact request fields of the app proved that the service takes them together: the voice call ran on the priority tier, and both calls used 0 reasoning tokens and gave a picture with no fault.
- Speed: the prompt grew by 3317 characters (951 tokens). Two paired runs of 12 stand requests gave no slower first text, but the base prompt was slower in that hour for a cause that the job did not find. The estimate from the first round is up to 0.4 s for the first text.
- Labels: a pale form with no outline gets a thin rim in the muted role, so a cream thing shows on the light stage.
- Paid calls: 347 of 400 by the job, and 2 for the proof of the request fields.

Known limits: the label faults that the kit cannot see (a leader that crosses an arrow, a label on a pipe) are 2 for each voice sheet and 5 for each chat sheet of 7 pictures. One stand request (the neck of a giraffe) moved from a scene to a ready picture. The walk of the voice over the steps of a picture has no device test.

## 6. Not in this stage

- Ready pictures of the content base as SVG. They come right after.
- A change of one element of a picture by its name.
- A slider or a motion inside an SVG picture.
- A second model for the picture.
