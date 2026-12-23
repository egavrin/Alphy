# Contract between the Content Store and the app (prototype "talk and lessons from the store")

Approved design: `2026-12-07-lessons-from-store-design.md`. This file fixes the HTTP contract so that the store and the app are built at the same time. A change of this file needs both sides.

## Requests that the app makes

All requests are plain HTTP to the address of the setting (example `http://192.168.1.20:4747`). The store answers JSON in UTF-8. The app sends no key.

### `POST /api/lesson/pack`

Body: `{"q": "<the question or request of the learner>", "lang": "ru", "limit": 12}`. `limit` is optional (1 to 24, default 12).

Answer 200:

```json
{
  "subjects": [
    {
      "id": "earth.sky.blue_sky",
      "title": "Почему небо голубое",
      "line": "Воздух рассеивает синий свет сильнее красного.",
      "score": 0.61,
      "steps": [
        {
          "id": "s1",
          "idea": "Небо голубое, потому что воздух рассеивает синий свет сильнее.",
          "text": "Небо голубое, потому что ...",
          "cards": ["c1", "c2"],
          "show": {"view": "world.weather.sky_blue_scene", "action": "scatter"},
          "ask": null,
          "wait": false
        }
      ]
    }
  ],
  "cards": [
    {"id": "c1", "subject": "earth.sky.blue_sky", "text": "…", "source": {"title": "…", "link": "https://…"}}
  ],
  "links": [
    {"id": "l1", "from": "earth.sky.blue_sky", "to": "bio.plants.leaf", "kind": "feeds", "claim": "c7", "claimSubject": "bio.plants.leaf"}
  ],
  "views": [
    {
      "id": "world.weather.sky_blue_scene",
      "subject": "earth.sky.blue_sky",
      "kind": "scene",
      "names": {"ru": ["…"]},
      "line": {"ru": "…"},
      "actions": [{"id": "scatter", "names": {"ru": "…"}, "line": {"ru": "…"}}],
      "waits": null,
      "files": [{"name": "scene.js", "hash": "<sha256>", "bytes": 12345}],
      "scene": {"contract": 1, "code": "scene.js", "textures": [{"slot": "sky", "file": "sky.webp", "width": 1024, "height": 512}], "data": []}
    }
  ]
}
```

Rules:
- `subjects` are in descending `score`. The first subjects are the nearest to the question by the search of the store; the others are one or two links away from them and have `score: null`.
- A subject with no steps is not in the pack.
- `steps` are in the language `lang`; when a subject has no steps in that language, it is not in the pack.
- `step.cards` and `link.claim` name only checked cards, and each named card is in `cards`.
- `step.show` is null or names a view of `views`; `action` is null or an action id of that view.
- `step.ask` is null or `{"text": "…", "answer": "…", "card": "c3"}`.
- `subject.teaching` is optional (added 2026-12-23): the teaching notes of the subject, `{"goal_by_age": {"4-6": {"text", "cards"}}, "mistakes": [{"mistake", "do", "contested", "cards"}], "telling": {"note", "4-6": {"idea", "comparison_or_story", "game", "song_idea", "questions", "cards"}}, "adult_note": [{"text", "cards"}]}`. Each part is optional, and an age band is `FROM-TO` in years. The notes are material for the retell call of the app and no text for the voice: a child listener gets the goal and the telling of each band that has one of its ages (the band with the same ages alone, when there is one) and the mistakes; a teen and an adult get the mistakes and the notes for the adult. `contested` goes as a disagreement of sources. Notes of another form are dropped, and the pack stays. The app does not check the `cards` of a notes part.
- `step.wait` is true only when the view of the step has `waits` (the name of a field of the scene snapshot state that becomes true when the learner did the action).
- `link.kind` is one of `inside`, `explains`, `feeds`, `needs`.
- `view.kind` is `scene` or `picture`. A picture view has one file (`picture.webp`, `.png`, `.jpg`, or `.svg`) and no `scene`.
- A scene follows the scene contract of the app content base (`content/GUIDE.md`, "A scene", `contract: 1`).
- With no near subject, the answer is 200 with empty lists.

### `GET /api/files/HASH`

The bytes of a stored file by its SHA-256 hash (lower-case hex). The app keeps files in a disk cache by hash and never asks twice.

## What the store refuses from another machine

A request that does not come from the Mac itself may use only: `GET` of pages, `GET /api/files/HASH`, `GET /api/map`, `POST /api/lesson/pack`, `POST /api/search` (if present), and the scene host pages. Everything else answers 403.
