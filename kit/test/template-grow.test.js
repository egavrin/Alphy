// Gate 4 (stage templates plan, Task 21): the picture only grows. Each longer prefix of a saved template file keeps the ui and the drawing of the shorter.

import { expect, test } from "bun:test";
import { existsSync, readFileSync } from "node:fs";
import { basename } from "node:path";
import { fileURLToPath } from "node:url";
import { compileStep, previewStep } from "../src/compile.js";
import { plansIn } from "../build.js";
import { DATA_WORDS, READY } from "../src/ready.js";
import "./helpers.js";

/** The saved template files: the examples and the cap files, and the change bases when they exist. */
const FOLDERS = ["template", "template-bases"].map((name) => fileURLToPath(new URL(`./fixtures/${name}`, import.meta.url))).filter((folder) => existsSync(folder));

/**
 * Each place where the ui after does not keep the ui before: a node of before that after has not at its path with its type and its own
 * properties, or children or options of before that are not the start of those of after. New nodes and new options come only after the old ones.
 */
function moved(before, after, path = "ui", gains = false) {
  // The divider of a data form holds the place of its table or chart until a line of rows or points comes (form-data.js dataFill).
  if (gains && before.type === "divider") return [];
  // The caption «…» of a frame of photos holds the place of its caption until the caption line comes (templates/photos.js).
  if (before.type === "text" && before.text === "…" && before.style?.emphasis === "caption" && after?.type === "text") return [];
  if (after?.type !== before.type) return [`${path}: ${before.type} is ${after?.type ?? "gone"}`];
  // The sign of each card of items comes with its option (C4), so the signs grow as the options do.
  const { children = [], options = [], signs = [], ...own } = before, { children: more = [], options: moreOptions = [], signs: moreSigns = [], ...ownAfter } = after;
  // A node of a data form can gain a property or a list item when a later line comes, such as the marked cell of a table when its row comes
  // or a column when a thing comes (block 2 plan, D9). Its old items stay at the start of the list.
  // The values of a data chart stand in its series (brief-plot A1), so they grow inside it. A plot gains series and notes.
  const grown = (key) => (Array.isArray(own[key]) && Array.isArray(ownAfter[key])
    ? ownAfter[key].slice(0, own[key].length).map((one, index) => (key === "series" && one.values ? { ...one, values: one.values.slice(0, own[key][index].values?.length) } : one))
    : ownAfter[key]);
  const kept = gains ? Object.fromEntries(Object.keys(own).map((key) => [key, grown(key)])) : ownAfter;
  if (JSON.stringify(own) !== JSON.stringify(kept)) return [`${path}: ${JSON.stringify(own)} is ${JSON.stringify(ownAfter)}`];
  if (JSON.stringify(moreOptions.slice(0, options.length)) !== JSON.stringify(options)) return [`${path}: options ${JSON.stringify(options)} are ${JSON.stringify(moreOptions)}`];
  if (JSON.stringify(moreSigns.slice(0, signs.length)) !== JSON.stringify(signs)) return [`${path}: signs ${JSON.stringify(signs)} are ${JSON.stringify(moreSigns)}`];
  return children.flatMap((child, index) => moved(child, more[index], `${path}/${index}`, gains));
}

test("eachLongerPrefixKeepsTheUiAndTheDrawingOfTheShorter", async () => {
  const files = FOLDERS.flatMap(plansIn);
  expect(files.length).toBeGreaterThanOrEqual(9);
  for (const path of files) {
    const text = readFileSync(path, "utf8"), name = basename(path), lines = text.split("\n").filter((line) => line.trim()), frames = [];
    // A template with a first line (kit/src/ready.js) gives no frame before that line, or before the first of its first lines.
    const firsts = [READY[/^\s*(\w+)/.exec(lines[0])[1]]?.first ?? []].flat();
    const start = firsts.length ? lines.findIndex((line) => firsts.some((first) => new RegExp(`^${first}\\d* =`).test(line))) + 1 : 1;
    for (let k = 1; k <= lines.length; k++) {
      const step = await previewStep({ text: lines.slice(0, k).join("\n") + "\n", plan: null, previous: null });
      expect([name, k, step.kind]).toEqual([name, k, k < start ? "none" : "preview"]);
      if (step.kind === "preview") frames.push(step.frame);
    }
    // The picture card has its size from the first line. A data form, items (cards, C4), and photos (the host shows web photos) have no picture,
    // show has the ratio of its picture file (show.test.js), set has the grid of its count of pictures (set.test.js), and read has its own drawing (read.test.js).
    const word = /^\s*(\w+)/.exec(lines[0])[1], data = DATA_WORDS.has(word);
    if (!["show", "set", "read"].includes(word)) expect([name, (frames[0].definition.surfaces ?? []).map(({ width, height }) => [width, height])]).toEqual([name, data || word === "items" || word === "photos" ? [] : [[300, 300]]]);
    frames.forEach((frame, k) => expect([name, k + 1, frame.definition.surfaces]).toEqual([name, k + 1, frames[0].definition.surfaces]));
    for (let k = 1; k < frames.length; k++) {
      const [shorter, longer] = [frames[k - 1], frames[k]], at = `${name}, lines ${k} to ${k + 1}`;
      for (const [id, { commands }] of Object.entries(shorter.drawing)) expect([at, id, longer.drawing[id]?.commands.slice(0, commands.length)]).toEqual([at, id, commands]);
      expect([at, moved(shorter.ui, longer.ui, "ui", data)]).toEqual([at, []]);
    }
    const { result } = await compileStep({ text, plan: null, read: true, previous: null, cap: 65536 });
    if (!result.faults.length) expect([name, result.frame.drawing]).toEqual([name, frames.at(-1).drawing]);
  }
});
