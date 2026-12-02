# The content base: a guide for a fill agent

The content base is the folder `content/`. It holds pictures, sounds, ready screens, 3D scenes, and guided paths for Alphy.
Each entry has a description.
A fill agent adds an entry, makes its file, and runs one build command. The agent needs no knowledge of the app code.

Job C1 of the plan "content base" (`docs/superpowers/plans/2026-11-29-content-base.md`) made the base and its picture entries.
Job C2 adds sound entries and file checks. Job C3 adds ready screens as template files.

The folder `content/plan/` holds the topics to age 10 and the work list of each age band (`content/plan/README.md`).
A fill agent takes the ids, the names, and the lines of its batch from the work list.

## The folder

```
content/
  GUIDE.md                         this guide
  build.js                         the build command
  schema/entry.schema.json         the fields of an entry
  schema/path.schema.json          the fields of a path
  entries/AREA/TOPIC/NAME/
    entry.json                     the description
    picture.webp                   the file of a picture
    sound.ogg                      the file of a sound, instead of picture.webp
    screen.plan                    the file of a screen, instead of picture.webp
    scene.js, NAME.webp, NAME.json the code, textures, and data of a scene
    path.json                      the stops and cross links of a path
  index/catalog.json               written by the build: each checked entry
  index/coverage.md                written by the build: the count of each status by topic and kind
```

- The id of an entry is `AREA.TOPIC.NAME`, the path of its folder with dots, such as `body.human.heart`.
  Each segment starts with a small letter and has only small letters, digits, and `_`.
- The folder `AREA/TOPIC` groups the things of one kind, such as `world/animals` or `world/food`. The field `topics` lists the topics of the plan that the entry serves.
  An entry writes a plan topic with `_` in place of `-`, such as `world.farm_animals` for the plan topic `world.farm-animals`.
- The build copies the index and the assets of checked entries to `app/src/main/assets/content/`. Do not edit that folder.
- The test pictures of the kit are a separate base in `kit/test/fixtures/content/`, which the app does not ship (section "Test pictures").

## The status of an entry

| Status | Meaning | Who sets it |
| --- | --- | --- |
| `planned` | A description and a recipe, with no file. | The plan. |
| `filled` | The entry specifies its files and has them ready. | The fill agent. |
| `checked` | The build found no fault. Only a checked entry goes into the index. | The build command. |

The build changes only the value of `status` in `entry.json`. A `filled` or `checked` entry with a fault becomes `filled`.

## The fields

`schema/entry.schema.json` gives the exact rules. The fields of a picture:

| Field | Required | Meaning |
| --- | --- | --- |
| `id` | yes | `AREA.TOPIC.NAME`, equal to the path of the folder. |
| `kind` | yes | `picture`, `sound`, `screen`, `scene`, or `path`. |
| `status` | yes | `planned`, `filled`, or `checked`. |
| `names` | yes | The names of the thing in each language, such as `{"ru": ["кошка", "кот"], "en": ["cat"]}`. The search reads them first. |
| `line` | yes | One line about the thing in each language, 3 to 160 characters. The model reads it in the list under the request. |
| `words` | no | Other words of the search in each language: parts, actions, and close words. |
| `topics` | yes | The plan topics of the entry, with `_` in place of `-`, such as `world.pets` and `world.farm_animals`. |
| `ages` | yes | The youngest and the oldest age of the person, from 3 to 18. |
| `file` | after the fill | `picture.webp`, `sound.ogg`, `screen.plan`, `scene.js`, or `path.json`, according to the kind. A vector picture or a scene with shared code omits it. A planned entry has no file. |
| `sound` | no | A picture only: the id of its sound entry. The screen shows a sound button when that sound passes the build checks. |
| `seconds` | no | A sound only: its length in seconds. The stated length must stay within 0.1 s of the file length. |
| `source` | yes | `made`, `credit` (the author and the licence, at most 80 characters), and `link` (empty or `https://...`). Use `image model`, `drawn`, `photo`, or `vector` for a picture. Use `sound model` or `recorded` for a sound, and `written` for a screen. |
| `recipe` | yes | What the fill agent makes, 3 to 600 characters. |
| `box` | no | The width and height of the thing in a square of 100 units. With no box, the build takes the ratio of the file. |
| `focus` | no | A photo only: the point of the main thing, from 0 to 1 in x and in y. The card that the photo covers keeps this point in view. |
| `parts` | no | The named parts: `id`, `names` in each language, `label` (a point in the box, from -50 to 50, with 0, 0 at the center), and `ring` (the radius of the mark ring, required for a picture file). |
| `alias` | no | Only the moved objects of Alpha 26 have one, so that a stored screen keeps its picture. Do not add an alias to a new entry. |

The screen writes the source line under the picture from `credit` and the site of `link`. With neither, the screen has no source line.
Give `credit` and `link` for each file from outside, such as a photo with a licence.

## Versions by country

A country entry gives its lower-case ISO 3166-1 alpha-2 code in `country` and in the first part of its ID. For example, `ru.symbols.flag_bands` has `"country": "ru"`. A country screen can use pictures with that code and pictures for all children.

Put search names in `content/countries/CODE.json` as word lists by language. A names file belongs to a country that has entries. The build puts the names in the catalog. The search uses the device region for a request with no country name. A named country overrides the region, and a request can find an entry from any region when it contains the stems of one of the entry names. For a name with no stems, the complete request must match the name.

## Picture files

### The limits

- The file is WebP, `picture.webp` in the folder of the entry.
- Its longer side has at most 1024 pixels, and its shorter side at least 256 pixels.
- It has at most 256 KB (262,144 bytes). All files of the base have at most 500 MB.

### Two kinds of picture

The alpha channel of the file sets how the screen shows it:

- A cut-out has alpha: the thing on a transparent background. The screen puts it on the tint of the card and keeps all of it in view.
  The objects of the world from the image model are cut-outs. `box` is the part of the square that the thing covers. The generator sets it (section "The generator").
- A photo has no alpha. On the large picture card, it covers the card, keeps its ratio, and the card cuts its sides.
  Set `focus` when the main thing is not at the center, so the cut keeps it.

### The one style text

Each cut-out of the image model starts its prompt with this text. Then, the prompt names the thing and its parts in one or two sentences.

```
A single object on a fully transparent background. Soft 3D render in a friendly educational style: smooth matte surfaces, gentle studio light from the upper left, soft highlights, rounded forms, no outline, no text, no labels, no letters, no ground plane. The whole object is in view, centered, with a small margin. Clean simple forms that read at a small size.
```

This text made the 20 pictures of Alpha 22 (`evidence/design-target-2026-11-22/library-images-1/gen.js`, OpenAI image API, 1024 x 1024, `background: "transparent"`, PNG output, `quality: "medium"`).
The owner states the budget of each paid batch. Do not write a key in any file.

### People

- A person is a soft 3D figure in the look of `people.family.mother`, `people.jobs.doctor`, and `people.children.wave`. The owner accepted this look.
- An adult reads as an adult beside a child of the base.
- A person at work has one clear thing of the job, so a child can tell two jobs apart.
- No picture shows a real person.

### Make the WebP file

1. Make or get the PNG of the thing. Do not add the PNG to the repository.
2. Convert a cut-out with `cwebp -q 80 -alpha_q 90 -resize 768 768 picture.png -o picture.webp`.
3. Convert a photo with `cwebp -q 80 -noalpha -resize 1024 0 photo.png -o picture.webp`.
4. Look at the file on a light, a dark, and a white background. A screen with several pictures draws each one on a white tile. The thing must read at a size of 56 pixels.
5. A white or a clear thing needs a visible edge or a color, so it does not fade on a white tile. A dark thing needs a part that reads on a dark background.

The heart of Alpha 22 gives 41,586 bytes with the command of step 2.

### The generator

`content/pictures.js` makes the picture of each planned entry of the image model. It names no entry and no topic.

```
bun content/pictures.js --limit N --cap N [--model MODEL] [--dry] [PREFIX]
```

1. It takes each entry with the kind `picture`, the status `planned`, and `source.made` `image model`. A PREFIX, such as `world.food.` or one id, narrows the set.
2. The prompt is the one style text of this guide, a space, and the `recipe` of the entry. `--dry` prints each id and its prompt, and makes no call.
3. It calls the OpenAI image API with the settings of the pictures of Alpha 22: the model `gpt-image-2.6-sunburst`, 1024 x 1024, a transparent background, PNG, and the quality `medium`. At most 4 calls run at the same time.
4. It keeps each PNG outside Git, in `evidence/content/png/ID.png`. When that PNG exists, it makes no call for the entry.
5. It converts the PNG with the command of step 2 of "Make the WebP file".
6. It sets `box` from the bounds of the alpha channel: a pixel with an alpha above 16 is a part of the thing. The box is symmetric about the center, because the kit puts the box at the center of the square.
7. It adds `"file": "picture.webp"` and `box`, and sets the status `filled`. Then, run `bun content/build.js`.

The cap of the calls:

- `--limit N` is required. It is the largest count of calls in this run.
- `--cap N` is required. It is the largest count of calls in all runs. The file `evidence/content/picture-calls.json` (outside Git) counts each call before the script sends it, and keeps the `usage` of the reply. The script makes no call when the total is equal to the cap.
- The owner states the cap of each paid batch.

The script reads the key from `OPENAI_API_KEY`, else from its line in `~/.env`, as `kit/modelcheck.js` does. It sends the key only to `api.openai.com`, and it writes the key nowhere.

The line of an entry ends with `EDGE` when the thing touches an edge of the image. Then, the model probably cut the thing.
Look at each picture (step 4 of "Make the WebP file"). To make a faulty picture again, do these steps:

1. Change the `recipe` of the entry.
2. Remove `file`, `box`, and `picture.webp`, and set the status `planned`.
3. Move the PNG out of `evidence/content/png/`.
4. Run the generator with the id as PREFIX.

### Parts

- Give the parts that a lesson names and that the picture shows clearly, at most 8.
- Put `label` on the part, in the units of the box: x from -w/2 to w/2 and y from -h/2 to h/2, with y down.
- Set `ring` so the mark ring covers the part. The label point and its ring must stay inside the box.

## Sound files

A sound is a short sound of a thing of the world, such as an animal or a machine.
Its file is `sound.ogg` in the entry folder.

- Use Ogg Vorbis (or Opus), mono.
- Keep the length from 0.4 to 10 s and the file at most 256 KB (262,144 bytes).
- Keep the integrated loudness from -24 to -12 LUFS. The target is -18 LUFS.
- Keep the true peak at most -1 dBTP.

To make a sound with a sound model:

1. Read the key from the environment variable `ELEVENLABS_API_KEY`. Never print the key or write it into a file.
2. Send `POST https://api.elevenlabs.io/v1/sound-generation` to the ElevenLabs sound effects API.
   Set `text` to the entry recipe, and give `duration_seconds` and `prompt_influence`.
3. Save the reply as `in.mp3` outside the repository.
4. Convert it to `sound.ogg` in the entry folder with this command:

   ```sh
   ffmpeg -i in.mp3 -af "loudnorm=I=-18:TP=-2:LRA=11" -ar 44100 -ac 1 -c:a libvorbis -q:a 4 sound.ogg
   ```

5. Set `source.made` to `sound model` and `source.credit` to `ElevenLabs`.
6. Set `file` to `sound.ogg` and `status` to `filled`. Run `bun content/build.js`.

A recorded sound from outside needs a free licence.
Set `source.made` to `recorded`. Put its author and licence in `credit`, and its page in `link`.

A picture names its sound with the field `sound`. A screen of that picture then shows a sound button.
When the sound has a fault or stays `planned`, the picture shows with no sound button.
When the sound id is unknown or names another kind, the picture has a fault and stays outside the index.

The build reads the length from the Ogg pages. It measures the integrated loudness and true peak with ffmpeg.
The command `ffmpeg` must be on the path. The index holds the length only, with no loudness or peak.

The app plays a sound only from a button: a tap or a spoken press of it.
While the sound plays in a voice talk, the app sends silence to the voice model.
The sound then does not stop the voice of Alphy.

## Planned screens

A planned screen has a description and a recipe, with no file until a fill agent makes it.
The build keeps its status `planned` and excludes it from the index.

## Screen files

### The entry

A screen entry has the fields of a picture, with these rules:

- Set `kind` to `screen`.
- Set `source` to `{"made": "written", "credit": "", "link": ""}`.
- Set `file` to `screen.plan` after `ages`, and set `status` to `filled` when the file is ready.
- Use `opener` for a short sentence that the voice says when the screen opens with no model call.
- Write no `box`, `focus`, `parts`, or `layers`.
- Describe the picture, the control, and its purpose in `recipe`.
- Name each picture of the base by its id in `recipe`.

The build checks only `screen.plan` at this stage. It gives a fault for `screen.json` or a free app file with `app(...)`.

### The file and its limits

`screen.plan` holds one complete template file for each language, one after another.
The first block is the default language. These screens put Russian first and English second.
Each block has the same line names and shapes. Only its texts differ, including option texts in formulas.

- Start each block with a template first line, such as `scene("Рост животных", lang="ru", palette="amber")`.
- Put `lang="xx"` on each first line, with two small letters and a different language for each block.
- Write no text before the first template line.
- Keep each line complete. An SVG block spans several lines.
- Use an empty line between blocks if needed.
- Keep the whole file at most 16,384 bytes.

The line rules are in `kit/prompt.md`, section "Template", and `kit/README.md`, section "Template files".
A block uses a template such as `scene`, `items`, `cells`, `collect`, `predict`, `show`, or a form of the data family.
Use `scene` when pictures change with a choice, or when a sequence needs drawings for each step.
Use `picture` for an SVG block. For a stepped picture, add a `steps` control and one `sayN` sentence per step.

The limits that a fill agent uses most:

| Text or list | Limit |
| --- | --- |
| Title | 30 characters. |
| Control label | 28 characters. |
| Options or steps | 2 to 6, each at most 16 characters, or 12 with 5 or 6 options. |
| Shapes | 20 lines, including each `use` line. |
| Text in a shape | 28 characters, with at most 3 short texts inside the picture. |
| Caption | 110 characters. With steps, write no caption line. |
| Narration | 110 characters and one sentence per line. |

With a choice, write `say`. With steps, write `say1` to `sayN`, one sentence for each step.
A Russian narration line addresses the person with «ты».
Use `gradient=` with a darker tone and `radial=1` for volume in a drawn object.

### Pictures of the base

Use `s1 = use("ID", X, Y, SIZE)` with an id from `content/index/catalog.json`.
X and Y give the center in the picture box of 300 × 300 units. SIZE gives the longer side of the source square.
The entry's `box` gives the share of that square that the object covers, in units out of 100.
For example, a box of `[53.6, 99]` at SIZE 200 covers about 107 × 198 units.

- Use SIZE 70 or more so that the picture stays clear.
- Keep the whole object inside the box, with its center, SIZE, and entry `box` in mind.
- For a very small comparison, change the scale and show a nearer reference.
- Put texts in free places, with no picture or foreground shape behind them.
- Draw the main thing large, with no empty area larger than one third of the box.
- Draw a missing thing with shapes instead of an id that the catalog does not have.

### How the app takes a screen

The model replies with `take("ID", lang="xx")` to take the whole block for that language.
With no `lang=`, the app takes the first block.
The reply can add changed lines by name, such as `caption = ...` or `say = ...`.
The first line can also set a title with `take("ID", lang="xx", title="TEXT")`.
The kit merges these changes by line name.
The app stores the whole template file, so a later change to the entry does not change the stored screen.

### The build and the look check

1. Run `bun content/build.js` from the repository root.
2. Correct each fault, then run the command again.
3. Run `bun kit/build.js` after the content build.

The content build checks pictures first, then screens in id order.
It compiles each language block with the kit and runs the kit smoke run, which uses each control.
A clean screen becomes `checked`. A screen with a fault stays `filled`.
The catalog holds the path, bytes, and SHA-256 of the file, with no screen text.
The build copies `screen.plan` to the app assets.

| Fault | Correction |
| --- | --- |
| `file: a screen file is screen.plan in this stage; screen.json and an app file are not checked yet` | Write a template file and set `file` to `screen.plan`. |
| `file: the folder has no screen.plan` | Put `screen.plan` in the entry folder, or keep the entry `planned` with no `file`. |
| `file: it has N bytes, and its cap is 16384` | Remove unnecessary lines or shorten texts in both blocks. |
| `file: line N is not inside a template file` | Remove text before the first template line. |
| `file: it has no template file` | Add a complete block with a template first line. |
| `file: the block at line N has no lang=` | Add `lang="xx"` to the first line of that block. |
| `file: two blocks have lang "xx"` | Keep one block for each language. |
| `file (xx): FAULT` for a compile fault | Correct the named line under the template rules. |
| `file (xx): NAME` for a line that the kit leaves out | Use a valid line name and form, within the text and shape limits. |
| `file (xx): ID` for a picture that the base does not have | Use a checked picture id from the catalog. |
| `file (xx): FAULT` when the result has no definition | Complete the block and correct its compile faults. |

The app job takes real pictures at the phone size and the fold size, in the light and the dark theme.
These pictures show layout faults that a clean compile does not find.

### Worked screen: frog growth

`world.animals.frog_growth` uses steps so that the person can move forward and back through four stages.
Each stage uses a picture of the base, with water behind it.
A pond floor starts at y=255, and the frog sits on it.
The tadpole stage shows two tadpoles at different heights.
This is its Russian block:

```
scene("Как растёт лягушка", lang="ru", palette="teal")
control = steps("Этап", ["Икра", "Головастик", "С лапками", "Лягушка"], "Лягушка")
s1 = rect(-150, -150, 600, 600, "water+1", 0, gradient="water-1")
s2 = rect(-150, 255, 600, 195, "sand", 0, gradient="sand-1")
s3 = use("world.animals.frog_eggs", 150, 133.62, 280, visible=$/v == "Икра")
s11 = use("world.animals.tadpole", 150, 207, 296, visible=$/v == "Головастик")
s12 = use("world.animals.tadpole", 213, 88, 150, visible=$/v == "Головастик")
s14 = use("world.animals.tadpole_legs", 150, 150, 290, visible=$/v == "С лапками")
s16 = use("world.animals.frog", 150, 158.65, 235, visible=$/v == "Лягушка")
say1 = "Ты видишь икринки в пруду, внутри которых растут будущие головастики."
say2 = "Ты видишь головастиков с хвостами, которые помогают им плавать."
say3 = "Ты видишь, как у головастика появляются лапы, а хвост постепенно уменьшается."
say4 = "Ты видишь взрослую лягушку без хвоста, которая может жить у воды и на суше."
```

### Worked screen: animal heights

`world.animals.animal_sizes` uses a choice so that each animal and the child share a scale that fits the pair.
The zero label stays above the sand band.
This is its Russian block:

```
scene("Рост животных", lang="ru", palette="amber")
control = choice("Животное", ["Жираф", "Слон", "Лошадь", "Кошка"], "Жираф")
s1 = rect(-150, 270, 600, 180, "sand", 0, gradient="sand-1")
s2 = line(38, 50, 38, 270, "ink", 2)
s3 = path([32, 50, 44, 50, 38, 50, 38, 160, 32, 160, 44, 160, 38, 160, 38, 270, 32, 270, 44, 270], "ink", 2)
s4 = text(17, 252, "0", "ink", 13)
s5 = text(17, 160, $/v == "Жираф" ? "2,5" : $/v == "Слон" ? "2" : $/v == "Лошадь" ? "1,25" : "0,75", "ink", 12)
s6 = text(20, 32, $/v == "Жираф" ? "5 м" : $/v == "Слон" ? "4 м" : $/v == "Лошадь" ? "2,5 м" : "1,5 м", "ink", 13)
s7 = use("world.animals.giraffe", 190, 160, 222.22, visible=$/v == "Жираф")
s8 = use("world.animals.elephant", 174, 157.54, 264, visible=$/v == "Слон")
s9 = use("world.animals.horse", 180, 154.08, 240, visible=$/v == "Лошадь")
s10 = use("world.animals.cat", 220, 231.84, 85, visible=$/v == "Кошка")
s11 = circle(78, $/v == "Жираф" ? 228 : $/v == "Слон" ? 216 : $/v == "Лошадь" ? 184 : 125, $/v == "Жираф" ? 5 : $/v == "Слон" ? 6 : $/v == "Лошадь" ? 10 : 16, "sand+2", gradient="sand-1", radial=1)
s12 = line(78, $/v == "Жираф" ? 237 : $/v == "Слон" ? 227 : $/v == "Лошадь" ? 201 : 152, 78, $/v == "Жираф" ? 251 : $/v == "Слон" ? 247 : $/v == "Лошадь" ? 232 : 210, "teal", $/v == "Жираф" ? 9 : $/v == "Слон" ? 11 : $/v == "Лошадь" ? 17 : 25)
s13 = path([$/v == "Кошка" ? 49 : 65, $/v == "Жираф" ? 247 : $/v == "Слон" ? 239 : $/v == "Лошадь" ? 221 : 190, 78, $/v == "Жираф" ? 239 : $/v == "Слон" ? 229 : $/v == "Лошадь" ? 204 : 159, $/v == "Кошка" ? 107 : 91, $/v == "Жираф" ? 247 : $/v == "Слон" ? 239 : $/v == "Лошадь" ? 221 : 190], "sand", $/v == "Кошка" ? 9 : 4)
s14 = path([$/v == "Кошка" ? 60 : 69, 270, 78, $/v == "Жираф" ? 249 : $/v == "Слон" ? 245 : $/v == "Лошадь" ? 230 : 207, $/v == "Кошка" ? 96 : 87, 270], "indigo", $/v == "Жираф" ? 4 : $/v == "Слон" ? 5 : $/v == "Лошадь" ? 8 : 12)
caption = $/v == "Жираф" ? "До головы жирафа около 5 м, а рост ребёнка — 1,1 м." : $/v == "Слон" ? "Слон в плечах около 3 м, а ребёнок ростом 1,1 м." : $/v == "Лошадь" ? "Лошадь в холке около 1,6 м, а ребёнок ростом 1,1 м." : "Кошка в плечах около 0,3 м, а ребёнок ростом 1,1 м; здесь шкала крупнее."
say = "Выбери животное и сравни его рост с ростом ребёнка по шкале в метрах."
```

### Worked screen: animal babies

`world.animals.animal_babies` uses a choice to compare each parent with its baby.
Each baby has its own picture, smaller than the parent.
The animals stand on the band top, and the tadpole swims inside the water band.
This is its Russian block:

```
scene("Малыши и родители", lang="ru", palette="orange")
control = choice("Родитель", ["Кошка", "Собака", "Корова", "Курица", "Лягушка"], "Кошка")
s1 = rect(-150, 242, 600, 208, "sand", 0, gradient="sand-1", visible=$/v != "Лягушка")
s11 = rect(-150, 242, 600, 208, "water+1", 0, gradient="water-1", visible=$/v == "Лягушка")
s2 = use("world.animals.cat", 94, 161.18, 180, visible=$/v == "Кошка")
s3 = use("world.animals.dog", 94, 158.57, 180, visible=$/v == "Собака")
s4 = use("world.animals.cow", 94, 166.64, 164, visible=$/v == "Корова")
s5 = use("world.animals.chicken", 94, 146.4, 200, visible=$/v == "Курица")
s6 = use("world.animals.frog", 94, 168.2, 180, visible=$/v == "Лягушка")
s7 = use("world.animals.kitten", 230, 189.4, 108, visible=$/v == "Кошка")
s8 = use("world.animals.puppy", 230, 190.65, 108, visible=$/v == "Собака")
s9 = use("world.animals.calf", 230, 189.84, 108, visible=$/v == "Корова")
s10 = use("world.animals.chick", 230, 190.11, 108, visible=$/v == "Курица")
s15 = use("world.animals.tadpole", 230, 269, 108, visible=$/v == "Лягушка")
s18 = text(94, 35, "Родитель", "ink", 16)
s19 = text(230, 35, "Малыш", "ink", 16)
caption = $/v == "Кошка" ? "Котёнок похож на кошку: у него тоже усы и лапы." : $/v == "Собака" ? "Щенок похож на собаку: у него тоже нос и хвост." : $/v == "Корова" ? "Телёнок похож на корову: у него тоже копыта." : $/v == "Курица" ? "Цыплёнок покрыт пухом, а у взрослой курицы вырастают перья." : "Головастик живёт в воде; при росте у него появляются лапы и исчезает хвост."
say = "Выбери родителя и посмотри, чем его малыш похож на него и чем отличается."
```

## A scene

A scene is a 3D view of one thing, such as the Earth or the Moon. The finger turns and zooms it.
The app opens a scene when the person asks for it by name, with no model call. Set `kind` to `scene`.
A scene has no buttons. The person says an action, and the app sends it to the scene.

### The entry

A scene has the fields of a picture (section "The fields") except `box`, `focus`, `shadow`, `parts`, `layers`, `sound`, and `alias`.
It has these more fields:

| Field | Required | Meaning |
| --- | --- | --- |
| `file` | after the fill, for local code | `scene.js`. |
| `code` | no | The id of a checked scene that supplies its `scene.js`. |
| `contract` | after the fill | `1`, the version of the contract below. |
| `textures` | after the fill | Each texture: `slot` (the name that `scene.js` gives to `bindTexture`), `file` (a WebP file of the folder), and `source` (`made`, `credit`, `link`, as the field `source`). |
| `data` | no | Up to four JSON data files. Each item has `file` and `source`. |
| `actions` | after the fill | At most 6 actions: `id` (a string of `scene.js`), `names` (the label of the action in each language, at most 40 characters), and `line` (what it does, in each language). |
| `opener` | after the fill | One short sentence in each language that offers the scene, at most 120 characters. |

Give the source, the credit, and the link of each texture. The app shows them in the settings row «Лицензии».
The field `source` of the entry is the source of `scene.js`, such as `{"made": "written", "credit": "Alphy", "link": ""}`.
Put the words of the search in `names` and `words`, with the word forms that a person says, such as «землю» and «земли».
Each name is unique in the catalog. When a picture has the name of the thing, give the scene a name such as «земля в 3D», and put «земля» in `words`.
The first name in the language of the talk is the title of the scene.

### The contract

`scene.js` is a JavaScript module. It exports `async function createScene(context)`, and it imports nothing.
The app runs it in the three.js worker of 3D apps, with three.js r180. The context has these fields:

- `THREE`: three.js. `addons`: the three.js addons, such as `addons.OrbitControls`.
- `canvas`: the surface of the renderer. Make one `THREE.WebGLRenderer` with this canvas.
- `input`: the target of the pointer events. Give it to `OrbitControls`.
- `bindTexture(slot, mesh)`: it puts the texture of the slot on the `map` of the mesh. Call it once for each slot, before `createScene` returns.
  The mesh needs a geometry with `uv` and one material with a `map`, such as `MeshBasicMaterial` or `MeshStandardMaterial`. Each slot needs its own mesh.
- `viewport`: `{width, height}` of the canvas in pixels. `state`: the saved state of the app, `{"ready": true}` for a scene. The scene does not change it.

`createScene` draws its first frame before it returns. It returns four functions:

- `event(event)`: `viewport` (with `width` and `height`), the pointer events, and `action` (with `actionId`, an id of `actions`).
- `frame({dtMs})`: one frame, with the milliseconds since the last frame.
- `snapshot()`: it returns `{state}` with the state of the context, unchanged.
- `dispose()`: it frees the controls and the renderer.

Use `OrbitControls` for the turn and the zoom. Turn the scene slowly with no touch: `controls.autoRotate = true`.
Each action changes the picture of the scene. Do not use `fetch`, `import`, `document`, `window`, `self`, `location`, storage, or a web address.
Each texture of the entry has a `bindTexture` call with its slot in quotes, and each such call has a texture.

### The limits

| Limit | Value |
| --- | --- |
| `scene.js` | at most 65536 bytes |
| One texture | a WebP file, at most 409600 bytes, at most 2048 x 1024 pixels |
| One data file | a JSON file, at most 262144 bytes |
| All files of one scene | at most 1048576 bytes |

A map around a sphere has a width that is twice its height. The app repeats it around the sphere.
Make a texture with `cwebp -q 80 -resize 2048 0 map.png -o surface.webp`. For a large map, use `-resize 1024 0` or a lower `-q`.

### The example scene

The test scene `test.scenes.globe` in `kit/test/fixtures/content/entries/test/scenes/globe/` is this example. Its texture has the slot `"surface"`, and its action is `tilt`.

```js
export async function createScene({ THREE, addons, canvas, input, bindTexture, state, viewport }) {
  const renderer = new THREE.WebGLRenderer({ canvas, antialias: true });
  const scene = new THREE.Scene();
  scene.background = new THREE.Color(0x0b1220);
  const camera = new THREE.PerspectiveCamera(40, viewport.width / viewport.height, 0.1, 50);
  camera.position.set(0, 0, 3.4);
  const controls = new addons.OrbitControls(camera, input);
  controls.enablePan = false;
  controls.minDistance = 1.6;
  controls.maxDistance = 8;
  controls.autoRotate = true;
  controls.autoRotateSpeed = 0.8;
  const globe = new THREE.Mesh(new THREE.SphereGeometry(1, 48, 32), new THREE.MeshBasicMaterial());
  scene.add(globe);
  await bindTexture("surface", globe);
  const size = (width, height) => {
    camera.aspect = width / height;
    camera.updateProjectionMatrix();
    renderer.setSize(width, height, false);
  };
  const draw = (seconds = null) => {
    controls.update(seconds);
    renderer.render(scene, camera);
  };
  size(viewport.width, viewport.height);
  draw();
  return {
    event(event) {
      if (event.type === "viewport") size(event.width, event.height);
      if (event.type === "action" && event.actionId === "tilt") globe.rotation.x = globe.rotation.x ? 0 : 0.7;
      draw();
    },
    frame({ dtMs }) { draw(dtMs / 1000); },
    snapshot() { return { state }; },
    dispose() { controls.dispose(); renderer.dispose(); }
  };
}
```

### Shared code and data files

Set `code` to a scene id in the form `AREA.TOPIC.NAME`. Omit `file` and `scene.js` from the scene that uses shared code.
The named scene must pass its checks with its own code. A scene cannot name itself or a scene that uses shared code.
The build checks local code first. It checks each scene's texture slots and action ids against the module that the scene uses.

Put each `data` file in the scene's own folder. Each file name must be unique within the entry.
Use 1 to 40 lowercase letters, digits, or underscores before `.json`. Start the name with a lowercase letter.
Give each data item a `source` with `made`, `credit`, and `link`. The build checks that each file exists, fits its byte cap, and parses as JSON.
The total cap and the scene hash include the module, the textures, and the data. The build copies the shared module once.

The scene context has an `assets` list of `{id, name, mediaType, size}` objects. Each asset name matches the file name in `data`.
The app supplies the data files of the entry that opens. `readAsset(id)` returns a promise for the bytes.

```js
const file = context.assets.find((asset) => asset.name === "molecule.json");
const data = JSON.parse(new TextDecoder().decode(await context.readAsset(file.id)));
```

### Scene faults

| Fault | Correction |
| --- | --- |
| `file: it has N bytes, and its cap is 65536` | Make `scene.js` shorter. |
| `file: it does not parse as a module` | Correct the syntax of `scene.js`. |
| `file: it does not export createScene` | Export `async function createScene(context)`. |
| `file: it imports ...` or `file: it imports a module` | Remove the import. Use `THREE` and `addons` of the context. |
| `file: it uses NAME` | Remove the name. A scene uses only its context. |
| `file: it has a web address; ...` | Move the link into the field `source` of the texture. |
| `file: each bindTexture call names its slot in quotes` | Write `bindTexture("slot", mesh)` with the slot in quotes. |
| `textures: scene.js binds the slot NAME, and the entry has no texture for it` | Add the texture, or remove the call. |
| `textures.NAME: scene.js binds no slot NAME` | Add the call, or remove the texture. |
| `textures.NAME: it has N bytes, and its cap is 409600` | Use a lower `-q` or a smaller width. |
| `textures.NAME: it is W x H pixels, and a texture has at most 2048 x 1024 pixels` | Use `-resize 2048 0`. |
| `the scene has N bytes in its files, and its cap is 1048576` | Reduce the size of the code, textures, or data. |
| `actions.ID: scene.js has no string "ID"` | Handle the action in `event`, or remove it. |

## A path

A path guides the person through a sequence of views. Each stop can have a different domain.
In `entries/AREA/TOPIC/NAME/`, set `kind` to `path` and `file` to `path.json` in the filled `entry.json`.
Use the common entry fields for names, search words, topics, ages, status, source, and recipe.
The build adds the stops and crosses to the catalog. A path has no copied asset.

Write 2 to 20 `stops` in order in `path.json`. Give each stop a unique `id`, a checked scene or screen id in `entry`, and a `domain` of 1 to 40 characters.
Use 1 to 40 lowercase letters, digits, or underscores for each stop id. Start the id with a lowercase letter.
Each stop except the last needs a `bridge` that offers the next stop in one sentence. Omit `bridge` from the last stop.
Each bridge has `ru` and `en` text of 3 to 160 characters each.

Add up to eight optional `crosses`. Each cross names a local stop in `from`, another path id in `path`, and a stop in that path in `stop`.
Give each cross its own bilingual `bridge`. A cross can start at the last stop.
The build checks paths after scenes and screens. It checks the JSON, the schema, the stop ids, and the bridges.
Each stop needs a checked view. Each cross needs a valid local stop and a stop in another path's parseable `path.json`.

```json
{
 "stops": [
  {"id": "galaxy", "entry": "space.scenes.milky_way_scene", "domain": "astronomy",
   "bridge": {"ru": "Хочешь спуститься ближе, к Солнечной системе?", "en": "Do you want to go closer, to the Solar System?"}},
  {"id": "solar", "entry": "space.scenes.solar_system", "domain": "astronomy"}
 ],
 "crosses": [
  {"from": "solar", "path": "body.paths.breath", "stop": "lungs",
   "bridge": {"ru": "Хочешь узнать, как работают лёгкие?", "en": "Do you want to see how lungs work?"}}
 ]
}
```

## The build command

Run `bun content/build.js` from the root of the repository. It does these steps:

1. It checks each `entry.json` against the schema, the id against the folder, and the alias.
2. It checks the file of each `filled` or `checked` picture: the format, the pixels, the bytes, the parts, and the box.
3. It checks each sound file: the Ogg codec, channels, bytes, length, integrated loudness, and true peak.
4. It checks each picture sound reference. A faulty or planned sound leaves the picture with no sound button.
5. It checks each filled or checked scene, then each screen, then each path. It checks scenes with local code before scenes with shared code.
6. It sets `checked` or `filled` in each entry, and prints each fault with the path of its entry.
7. It writes `index/catalog.json` (format version 1, the hash and the bytes of each file) and `index/coverage.md`.
8. It copies the index and each checked file to `app/src/main/assets/content/`, and removes the copy of an entry that is gone.
9. It writes review sheets of new or changed pictures to `evidence/content/sheets/` (outside Git), in the light and dark themes.

The command exits with code 1 when an entry has a fault. A second run with no change writes the same bytes.
`bun content/build.js --check` writes nothing and exits with code 1 when an entry has a fault or a written file differs.
After a change of the base, also run `bun kit/build.js`: it writes the test base and the stand requests of the device tests.

### Faults

The table below gives entry and picture faults. Section "Screen files" gives screen faults and their corrections.
The build prints each fault as `relative path: fault`, with the path of `entry.json`.

| Fault | Correction |
| --- | --- |
| `id: it is "...", and the folder gives ...` | Make the id equal to the path of the folder. |
| `file: the folder has no picture.webp` | Put the file in the folder, or set the status `planned`. |
| `file: it is not a WebP file` | Convert the file again (section "Make the WebP file"). |
| `file: it is W x H pixels, and a picture has at most 1024 and at least 256 pixels on a side` | Change the size with `-resize`. |
| `file: it has N bytes, and its cap is 262144` | Use a lower `-q` or a smaller size. |
| `parts.ID: its label point and its ring are not inside the box W x H` | Move the point to the center, or make the ring smaller. |
| `parts.ID: a part of a picture file needs ring, the radius of its mark` | Add `ring`. |
| `alias: NAME is the alias of ... too` | Remove the alias. A new entry has none. |
| `ENTRY: this field is not allowed here` or `an entry has no field ...` | Remove the field. A planned entry has no `file`. |

## Worked example: a kite

The kite is a test picture of the kit (`kit/test/fixtures/content/entries/test/things/kite/`). A real entry has the same steps in `content/entries/`.

1. Make the folder `entries/test/things/kite/`.
2. Write `entry.json` with the status `planned`:

```json
{
 "id": "test.things.kite",
 "kind": "picture",
 "status": "planned",
 "names": {"ru": ["воздушный змей"], "en": ["kite"]},
 "line": {"ru": "Воздушный змей с хвостом из бантиков", "en": "A kite with a tail of bows"},
 "words": {"ru": ["ветер", "летать", "нитка", "небо"], "en": ["wind", "fly", "string", "sky"]},
 "topics": ["test.things"],
 "ages": [3, 8],
 "source": {"made": "drawn", "credit": "Alphy test drawing", "link": ""},
 "recipe": "One kite with its tail, on a transparent background."
}
```

3. Make the picture by its recipe, and convert it to `picture.webp` in the folder.
4. Add `"file": "picture.webp"` and set the status `filled`.
5. Run `bun content/build.js`. It prints `wrote` for the index, the copy, and `entry.json`, and the status becomes `checked`.

After the build, a request about a kite finds the entry, and the model can write this screen:

```
show("Kite", lang="en", palette="blue")
picture = picture("test.things.kite")
caption = "A kite flies on the wind."
say = "Look."
```

A scene can place the same entry with `s1 = use("test.things.kite", 150, 150, 200)`.
The test `kit/test/content.test.js` (T2) does these steps in a copy of the base, and `LibrarySearchTest` finds the kite on the device.

## Test pictures

- The five test pictures are drawn fixtures in `kit/test/fixtures/content/`, with no paid call:
  - the fish and the kite: cut-outs.
  - the sunflower: a photo with no source line.
  - the house: a 3:2 photo with a credit and a link.
  - the lighthouse: a 2:3 photo with `focus`.
- Three test sounds use ffmpeg only: bubbles for the fish, a doorbell for the house, and a foghorn for the lighthouse.
- A test picture shows a thing that the base does not have, so each request of the stand and of the device tests has one right entry.
  When a real entry of the same thing comes into the base, remove the test picture, and give its test role to a test picture of a different thing.
- `bun kit/build.js` builds this base with the entries of `content/` into `app/src/androidTest/assets/content/`, which only the device tests read.
- Do not put a test picture into `content/entries/`.
