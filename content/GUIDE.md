# The content base: a guide for a fill agent

The content base is the folder `content/`. It holds the pictures that the voice screens of Alphy show, each with a description.
A fill agent adds an entry, makes its file, and runs one build command. The agent needs no knowledge of the app code.

Job C1 of the plan "content base" (`docs/superpowers/plans/2026-11-29-content-base.md`) made the base and its picture entries.
Sounds and ready screens come in stages 2 and 3. Their entries can stay `planned` now, and the build checks no file of them.

## The folder

```
content/
  GUIDE.md                         this guide
  build.js                         the build command
  schema/entry.schema.json         the fields of an entry
  entries/AREA/TOPIC/NAME/
    entry.json                     the description
    picture.webp                   the file of a picture
  index/catalog.json               written by the build: each checked entry
  index/coverage.md                written by the build: the count of each status by topic and kind
```

- The id of an entry is `AREA.TOPIC.NAME`, the path of its folder with dots, such as `body.human.heart`.
  Each segment starts with a small letter and has only small letters, digits, and `_`.
- The build copies the index and the file of each checked entry to `app/src/main/assets/content/`. Do not edit that folder.
- The test pictures of the kit are a separate base in `kit/test/fixtures/content/`, which the app does not ship (section "Test pictures").

## The status of an entry

| Status | Meaning | Who sets it |
| --- | --- | --- |
| `planned` | A description and a recipe, with no file. | The plan. |
| `filled` | The file is in the folder. | The fill agent. |
| `checked` | The build found no fault. Only a checked entry goes into the index. | The build command. |

The build changes only the value of `status` in `entry.json`. A `filled` or `checked` entry with a fault becomes `filled`.

## The fields

`schema/entry.schema.json` gives the exact rules. The fields of a picture:

| Field | Required | Meaning |
| --- | --- | --- |
| `id` | yes | `AREA.TOPIC.NAME`, equal to the path of the folder. |
| `kind` | yes | `picture`. (`sound` and `screen` come in later stages.) |
| `status` | yes | `planned`, `filled`, or `checked`. |
| `names` | yes | The names of the thing in each language, such as `{"ru": ["кошка", "кот"], "en": ["cat"]}`. The search reads them first. |
| `line` | yes | One line about the thing in each language, 3 to 160 characters. The model reads it in the list under the request. |
| `words` | no | Other words of the search in each language: parts, actions, and close words. |
| `topics` | yes | The topics of the entry, such as `world.animals`. |
| `ages` | yes | The youngest and the oldest age of the person, from 3 to 18. |
| `file` | after the fill | `picture.webp`. A planned entry has no file. |
| `source` | yes | `made` (`image model`, `drawn`, `photo`, or `vector`), `credit` (the author and the licence, at most 80 characters), and `link` (empty or `https://...`). |
| `recipe` | yes | What the fill agent makes, 3 to 600 characters. |
| `box` | no | The width and height of the thing in a square of 100 units. With no box, the build takes the ratio of the file. |
| `focus` | no | A photo only: the point of the main thing, from 0 to 1 in x and in y. The card that the photo covers keeps this point in view. |
| `parts` | no | The named parts: `id`, `names` in each language, `label` (a point in the box, from -50 to 50, with 0, 0 at the center), and `ring` (the radius of the mark ring, required for a picture file). |
| `alias` | no | Only the moved objects of Alpha 26 have one, so that a stored screen keeps its picture. Do not add an alias to a new entry. |

The screen writes the source line under the picture from `credit` and the site of `link`. With neither, the screen has no source line.
Give `credit` and `link` for each file from outside, such as a photo with a licence.

## Picture files

### The limits

- The file is WebP, `picture.webp` in the folder of the entry.
- Its longer side has at most 1024 pixels, and its shorter side at least 256 pixels.
- It has at most 256 KB (262,144 bytes). All files of the base have at most 500 MB.

### Two kinds of picture

The alpha channel of the file sets how the screen shows it:

- A cut-out has alpha: the thing on a transparent background. The screen puts it on the tint of the card and keeps all of it in view.
  The objects of the world from the image model are cut-outs. Set `box` to the part of the square that the thing covers.
- A photo has no alpha. On the large picture card, it covers the card, keeps its ratio, and the card cuts its sides.
  Set `focus` when the main thing is not at the center, so the cut keeps it.

### The one style text

Each cut-out of the image model starts its prompt with this text. Then, the prompt names the thing and its parts in one or two sentences.

```
A single object on a fully transparent background. Soft 3D render in a friendly educational style: smooth matte surfaces, gentle studio light from the upper left, soft highlights, rounded forms, no outline, no text, no labels, no letters, no ground plane. The whole object is in view, centered, with a small margin. Clean simple forms that read at a small size.
```

This text made the 20 pictures of Alpha 22 (`evidence/design-target-2026-11-22/library-images-1/gen.js`, OpenAI image API, 1024 x 1024, `background: "transparent"`, PNG output, `quality: "medium"`).
The owner states the budget of each paid batch. Do not write a key in any file.

### Make the WebP file

1. Make or get the PNG of the thing. Do not add the PNG to the repository.
2. Convert a cut-out with `cwebp -q 80 -alpha_q 90 -resize 768 768 picture.png -o picture.webp`.
3. Convert a photo with `cwebp -q 80 -noalpha -resize 1024 0 photo.png -o picture.webp`.
4. Look at the file on a light and on a dark background. The thing must read at a size of 56 pixels.

The heart of Alpha 22 gives 41,586 bytes with the command of step 2.

### Parts

- Give the parts that a lesson names and that the picture shows clearly, at most 8.
- Put `label` on the part, in the units of the box: x from -w/2 to w/2 and y from -h/2 to h/2, with y down.
- Set `ring` so the mark ring covers the part. The label point and its ring must stay inside the box.

## The build command

Run `bun content/build.js` from the root of the repository. It does these steps:

1. It checks each `entry.json` against the schema, the id against the folder, and the alias.
2. It checks the file of each `filled` or `checked` picture: the format, the pixels, the bytes, the parts, and the box.
3. It sets `checked` or `filled` in each entry, and prints each fault with the path of its entry.
4. It writes `index/catalog.json` (format version 1, the hash and the bytes of each file) and `index/coverage.md`.
5. It copies the index and each checked file to `app/src/main/assets/content/`, and removes the copy of an entry that is gone.
6. It writes a review sheet of each new or changed entry to `evidence/content/sheets/` (outside Git), in the light and the dark theme.

The command exits with code 1 when an entry has a fault. A second run with no change writes the same bytes.
`bun content/build.js --check` writes nothing and exits with code 1 when an entry has a fault or a written file differs.
After a change of the base, also run `bun kit/build.js`: it writes the test base and the stand requests of the device tests.

### Faults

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

- The six test pictures (cat, fish, owl, ladybug, sunflower, and kite) are drawn fixtures in `kit/test/fixtures/content/`, with no paid call.
- `bun kit/build.js` builds this base with the entries of `content/` into `app/src/androidTest/assets/content/`, which only the device tests read.
- Do not put a test picture into `content/entries/`.
