// The line table of the ready plan set.plan (content base plan, C2.3): 2 to 6 picture entries of the content base side by side, each in a tile
// with its label, and a choice of their labels. Each tile is on the surface color, as the cards of the target pictures, and the selected tile has an
// accent ring and an accent label. The caption is the text of the selected item. When an entry of the set names a checked sound (the field sound of a picture), a sound button plays the sound of the selected entry, and it
// is disabled for an entry with no sound, so nothing moves when the selection changes.

import { show } from "../src/dsl.js";
import { BUDGET, CONTROL_LABEL, CONTROL_LINE, CONTROL_VALUE, NARRATION, optionFault } from "../src/form-base.js";
import { entryOf, lineWidth, LABEL, pictureBox, soundOf } from "../src/library.js";
import { wordOf } from "../src/words.js";

const ITEM = /^i[1-6]$/;
/**
 * The grid of the tiles (units of the drawing): the margin to the edge of the drawing, the gap between the tiles, the inset of a picture in its tile,
 * the band of the label under the picture, and the ring of the selected tile outside it. Two columns of 146 or three columns of 94 fill the width of
 * 330, so the ring stays 10 units from the edge of the drawing. Each grid keeps the empty bands of the
 * large picture card at 30% or less at the phone and the fold sizes (job C2 report): 2 tiles side by side, 3 or 4 in two rows of two, 5 or 6 in two
 * rows of three. A short last row is in the center.
 */
const GRID = { width: 330, margin: 14, gap: 10, inset: 8, band: 28, ring: 4 };
const columnsOf = (count) => (count <= 4 ? 2 : 3);
const tileOf = (columns) => Math.floor((GRID.width - 2 * GRID.margin - (columns - 1) * GRID.gap) / columns);

/** The id of the sound of a picture entry when the call has that sound with its file, else "". */
const soundIdOf = (entry) => (soundOf(entry.sound) ? entry.sound : "");

/** The fault of the id of an item: a picture entry of the call with a file. A drawing of shapes has no file to show in a tile. read takes it too. */
export function pictureFault(tree, word = "set") {
  const id = tree.args[0].v, found = entryOf(id);
  if (found?.kind !== "object") return `the base has no picture ${JSON.stringify(id)}. Write the id of a picture of the list under the request`;
  return found.entry.file ? null : `${id} is a drawing of shapes, and ${word} shows picture files${word === "set" ? ". Fill items or a scene for it" : ""}`;
}

/** The size of a label that fits the width of its tile: the size of the columns, and smaller for a long label, at least 10. */
const labelSize = (text, width, size) => Math.max(10, Math.min(size, Math.floor(((width - 12) * LABEL.size) / lineWidth(text))));

/**
 * The drawing of the tiles: for each item, the ring of the selected tile, the tile, the picture inside a square of its tile by the ratio of its
 * file, and its label. Returns the width and the height of the drawing, its shapes, and its tap regions: a tap on a tile selects its picture, as
 * its option does.
 */
function tiles(items) {
  const count = Math.max(items.length, 2), columns = columnsOf(count), rows = Math.ceil(count / columns), tile = tileOf(columns);
  const height = tile + GRID.band - GRID.inset, side = tile - 2 * GRID.inset, size = columns === 2 ? 17 : 14, taps = [];
  const shapes = items.flatMap(({ entry, label }, index) => {
    const row = Math.floor(index / columns), inRow = Math.min(columns, items.length - row * columns), left = (GRID.width - inRow * tile - (inRow - 1) * GRID.gap) / 2;
    const x = left + (index % columns) * (tile + GRID.gap), y = GRID.margin + row * (height + GRID.gap), on = `$/v == ${show(label)}`;
    const [w, h] = pictureBox(entry).map((part) => (part * side) / 100), fixed = (value) => Math.round(value * 10) / 10;
    taps.push(`{x: ${fixed(x)}, y: ${y}, w: ${tile}, h: ${height}, value: ${show(label)}}`);
    return [`rect(${fixed(x - GRID.ring)}, ${fixed(y - GRID.ring)}, ${fixed(tile + 2 * GRID.ring)}, ${height + 2 * GRID.ring}, "accent", 16, visible=${on})`,
      `rect(${fixed(x)}, ${y}, ${fixed(tile)}, ${height}, "surface", 12)`,
      `image(${fixed(x + GRID.inset + (side - w) / 2)}, ${fixed(y + GRID.inset + (side - h) / 2)}, ${fixed(w)}, ${fixed(h)}, ${JSON.stringify(entry.id)})`,
      `text(${fixed(x + tile / 2)}, ${fixed(y + GRID.inset + side + (height - GRID.inset - side) / 2)}, ${show(label)}, ${on} ? "accent-1" : "ink", ${labelSize(label.v, tile, size)})`];
  });
  return { width: String(GRID.width), height: String(2 * GRID.margin + rows * height + (rows - 1) * GRID.gap), shapes: shapes.join(", "), taps: taps.join(", ") };
}

export const SET = {
  word: "set",
  text: "control and i1 to i6 (2 to 6 pictures)",
  values: [CONTROL_VALUE],
  whole: { line: "i", count: 2, fault: "set: the screen needs at least 2 pictures with no fault" },
  // The grid of the tiles comes from the count of the pictures, and the choice line comes after them, so the first frame waits for a choice
  // after 2 pictures or more and no tile moves later (the gate "the picture only grows", template-grow.test.js).
  first: "control",
  after: { line: "i", count: 2 },
  lines: [
    { ...CONTROL_LINE, form: "the control of set is choice(LABEL) after the pictures: its options are the labels of the pictures", forms: { choice: [CONTROL_LABEL] } },
    { name: "i", count: BUDGET.items, part: true, form: "an item of set is picture(ID, LABEL, TEXT), with the id of a picture of the list under the request in quotes",
      forms: { picture: [{ type: "text", what: "the id", cap: 80 }, { type: "text", what: "the label", cap: BUDGET.fewOption },
        { type: "text", what: "the text", cap: BUDGET.caption, long: true }] },
      // The choice shows the labels, so it cannot tell two items of one label apart.
      check(tree, { lines }) {
        const fault = pictureFault(tree);
        if (fault) return fault;
        const twin = lines.find((line) => line.tree && ITEM.test(line.name) && line.tree.args[1].v === tree.args[1].v);
        return twin ? `the label ${show(tree.args[1])} is the label of ${twin.name} too. Each picture needs a label of its own: the choice shows the labels` : null;
      },
      /**
       * The list of the items with the text and the sound of each, the tiles and their tap regions, the labels as the options of the inline choice,
       * the caption, and the sound button when an entry has a sound. A preview with no item yet draws an empty drawing of two tiles.
       */
      fill: (parts, { lang }) => {
        const items = parts.map(({ tree: { args: [id, label, text] } }) => ({ entry: entryOf(id.v).entry, label, text }));
        const sounds = items.some(({ entry }) => soundIdOf(entry));
        return {
          items: items.map(({ entry, label, text }) => `{label: ${show(label)}, text: ${show(text)}, sound: ${JSON.stringify(soundIdOf(entry))}}`).join(", "),
          ...tiles(items),
          options: show({ k: "list", items: items.map((item) => item.label) }),
          caption: parts.length ? "$/now/text" : null,
          listen: sounds ? JSON.stringify(wordOf(lang, "Listen")) : null,
          heard: sounds ? "0" : null,
        };
      } },
    NARRATION,
  ],
  /** The labels are the options of the choice, so their cap follows the number of pictures (optionFault), which only the whole file knows. */
  context(lines) {
    const items = lines.filter((line) => line.tree && ITEM.test(line.name));
    return items.flatMap((line) => [optionFault("the label", line.tree.args[1], items.length, "picture")].filter(Boolean).map((fault) => [line.name, fault]));
  },
  /** The start of $/v: the label of the first picture, or 0 with no picture. */
  start: ({ parts }) => parts[0]?.tree.args[1] ?? { k: "lit", v: 0 },
};
