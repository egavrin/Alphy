// The line table of the ready plan photos.plan (docs/superpowers/plans/2026-12-01-photo-card.md, photo skip): a screen of web photos for a
// request about how a thing looks. The host finds the photos and shows them in the place of the picture, so the file draws nothing: the
// first line, a caption under the photos, and a say. The host offers this template only when it can search photos (its host line).
//
//   photos("Вомбат", lang="ru", palette="brown")
//   caption = "…"
//   say = "…"

import { CAPTION, NARRATION } from "../src/form-base.js";

export const PHOTOS = {
  word: "photos",
  text: "caption and say",
  values: [],
  // The host draws the photos, so the file needs no drawn line. The caption is a text, not a call, so the count is 0.
  whole: { line: "caption", count: 0 },
  // The first frame waits for the caption: a frame of the title alone has nothing in the place of the photos yet.
  first: "caption",
  lines: [CAPTION, NARRATION],
};
