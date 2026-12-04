// The template photos (photo skip, R2): a screen of web photos for a request about how a thing looks. The host shows the photos in the
// place of the picture, so the file draws nothing: the first line, a caption, and a say. The host offers it only in its own host line.

import { expect, test } from "bun:test";
import { readFileSync } from "node:fs";
import "./helpers.js";
import { compileAppFile, compileStep, previewStep } from "../src/compile.js";
import { TEMPLATE_HEAD } from "../src/template.js";
import { promptAsset } from "../build.js";
import { every } from "./helpers.js";

const SECTIONS = Object.fromEntries(readFileSync(new URL("../prompt.md", import.meta.url), "utf8").split(/^## /m).slice(1)
  .map((part) => [part.slice(0, part.indexOf("\n")), part.slice(part.indexOf("\n") + 1).trim()]));
const HEAD = 'photos("Вомбат", lang="ru", palette="brown")';
const CAPTION = "У вомбата коренастое тело, короткие лапы и округлые уши.";
const FILE = `${HEAD}\ncaption = ${JSON.stringify(CAPTION)}\nsay = "Посмотри на его лапы и уши."\n`;

test("photos: a file of the first line, a caption, and a say is a screen with the caption only, and no drawing", async () => {
  expect(TEMPLATE_HEAD.exec(HEAD)?.[1]).toBe("photos");
  const result = await compileAppFile(FILE);
  expect([result.faults, result.template, result.kept]).toEqual([[], "photos", FILE]);
  expect(result.definition.surfaces ?? []).toEqual([]);
  expect(every(result.definition.ui).filter((node) => node.type === "canvas")).toEqual([]);
  expect(every(result.definition.ui).filter((node) => node.type === "text").map((node) => [node.text, node.style.emphasis])).toEqual([[CAPTION, "caption"]]);
  // The step of the host reads a reply the same way.
  const step = await compileStep({ text: FILE, plan: null, read: true, previous: null, cap: 65536 });
  expect([step.result.faults, step.result.template]).toEqual([[], "photos"]);
});

test("photos: a shape, an svg block, or a picture line is a fault of its line, so the screen draws nothing", async () => {
  for (const line of ['s1 = circle(150, 150, 30, "sun")', '<svg viewBox="0 0 300 300">\n<circle cx="150" cy="150" r="30"/>\n</svg>', 'picture = picture("world.animals.giraffe")']) {
    const result = await compileAppFile(`${HEAD}\n${line}\ncaption = ${JSON.stringify(CAPTION)}\n`);
    expect([line, result.faults.length, result.faults.every((fault) => fault.includes("the template photos has no line"))]).toEqual([line, 1, true]);
  }
});

test("photos: the preview of the first line and the caption shows the caption with no drawing", async () => {
  const frame = await previewStep({ text: `${HEAD}\ncaption = ${JSON.stringify(CAPTION)}\n`, plan: null, previous: null });
  expect(frame.kind).toBe("preview");
  expect(frame.frame.definition.surfaces ?? []).toEqual([]);
  expect(every(frame.frame.definition.ui).filter((node) => node.type === "text").map((node) => node.text)).toEqual([CAPTION]);
});

// The owner's phone (Alpha 39): the photos came late, because the host starts the photo search at the first preview frame, and the frame
// waited for the caption at the end of the call. The first line alone gives the frame, and the card shows «Ищу фото…» there.
test("photos: the first line alone gives a preview frame with no drawing", async () => {
  const frame = await previewStep({ text: `${HEAD}\n`, plan: null, previous: null });
  expect(frame.kind).toBe("preview");
  expect(frame.frame.definition.surfaces ?? []).toEqual([]);
  expect(every(frame.frame.definition.ui).filter((node) => node.type === "text").map((node) => node.text)).not.toContain(CAPTION);
});

test("photos: only the host line offers the template, and it asks for no drawing", () => {
  // Without the host line the template call has no word of photos, so the model draws as before (photo skip, R2 and R6).
  expect(SECTIONS.Template).not.toMatch(/\bphotos\b/);
  const line = promptAsset().templatePhotos;
  expect(line).toBe(SECTIONS["Template photos"]);
  expect(line).toContain("photos(TITLE, lang=CODE, palette=PALETTE)\ncaption = TEXT\nsay = TEXT");
  expect([/looks like/.test(line), /no svg, no shapes/.test(line), /why, how a thing works/.test(line)]).toEqual([true, true, true]);
  // Alpha 39: «Покажи вомбата» asks to see a real thing, so it gets the photos too.
  expect(line).toMatch(/asks to see a real thing, in the form «Покажи X» for the thing X/);
});
