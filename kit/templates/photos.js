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
  // No first line: the frame of the first line alone shows the card «Ищу фото…» in the place of the photos, and the host starts the photo
  // search at that frame, at the first line of the call (the owner's phone, Alpha 39: the frame of the caption came at the end of the call).
  lines: [CAPTION, NARRATION],
  // A preview frame of the first line alone has the caption «…» until its line comes, so the frame compiles: the stage shows the card there.
  fill: ({ preview, line }) => (preview && !line("caption") ? { caption: '"…"' } : {}),
};
