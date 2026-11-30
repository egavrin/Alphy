// The line table of the ready plan read.plan (kit/README.md, section "The template read"): a row of reading units for each language. Each unit is
// a whole text that the model writes, such as a letter, a syllable, a character, or a word, and the kit cuts no text and knows no language. The
// units stand in tiles under an optional picture of the content base. The marks are the same for each script: the ring of the lit unit, up to 3
// kinds as a color, an accent mark, a small line over a unit, the direction of the row, and joined units. A tap on a tile or a step lights a unit.

import { show } from "../src/dsl.js";
import { BUDGET, CAPTION, CONTROL_LABEL, CONTROL_LINE, CONTROL_VALUE, NARRATION, isText, labelsFault, namedColor, numberOf, textFault } from "../src/form-base.js";
import { charWidth, entryOf, pictureBox } from "../src/library.js";
import { pictureFault } from "./set.js";

/** The most units of one screen. An alphabet of 33 letters fits, and the source of the most units with each mark stays under its limit (read.test.js). */
const MOST = 48;
/** The most steps of the stepper: the host takes at most 30 options of a single choice (ToolUiCatalog). */
const STEPS = 30;
/** The caps of the text of a unit, of its small line, of a name of the legend, and of the whole word. */
const CAP = { unit: 14, over: 12, legend: BUDGET.fewOption, whole: BUDGET.text };
/** The color of the text or of the chip of each kind. */
const KINDS = ["blue", "red", "green"].map(namedColor);
/**
 * The frame: the drawing width, its margin, the gap between the tiles (a smaller gap in a grid of more than 12 units), the ring of the lit tile, the
 * least and the most text size, the least height of a picture above a grid, the band of the arrow and of the legend under the tiles, and the
 * largest ratio of the height to the width of a tile of 1 to 6 units with no picture.
 */
const BOX = { width: 330, margin: 6, gap: 8, grid: 4, ring: 4, least: 12, most: 64, small: 9, picture: 110, band: 16, tallest: 1.4 };
/**
 * The drawing height with the stepper under the card and with no stepper. The large picture card is taller with no stepper. With the margin of 6,
 * only these two ratios keep the empty bands of the card on each axis under 30% in sum at both the phone and the fold sizes (evidence/content/c2/scripts/bands.py).
 */
const HEIGHT = { stepper: 317, alone: 351 };
const UNIT = /^u(\d+)$/;

/** The characters that take a full text size: CJK, kana, Hangul, and the full-width forms, by their Unicode ranges. */
const WIDE = /[\u1100-\u115f\u2e80-\u303e\u3041-\u33ff\u3400-\u4dbf\u4e00-\u9fff\ua960-\ua97f\uac00-\ud7a3\uf900-\ufaff\ufe30-\ufe4f\uff00-\uff60\uffe0-\uffe6\u{20000}-\u{3fffd}]/u;
/** The characters that take no width of their own: the combining marks and the format characters. */
const MARK = /[\p{Mn}\p{Me}\p{Cf}]/u;
/** The width of a unit text as a part of its text size: 1 for a wide character, 0 for a mark, and the width of a name chip for each other one. */
export const unitWidth = (text) => [...text].reduce((sum, char) => sum + (WIDE.test(char) ? 1 : MARK.test(char) ? 0 : charWidth(char)), 0);

const FORM = "a unit is unit(TEXT), and kind=1, 2, or 3, over=TEXT, and accent=true can come after the text";
/** The fault of a unit line: one text of at most CAP.unit characters, a kind from 1 to 3, a small line, and an accent. An empty text is a chip of its kind. */
function unitFault(tree) {
  const [text, ...more] = tree.args, { kind, over, accent, ...other } = tree.named;
  if (more.length || !isText(text) || Object.keys(other).length) return FORM;
  if ([...text.v].length > CAP.unit) return `the text of a unit has ${[...text.v].length} characters, and its cap is ${CAP.unit}. Write a shorter unit`;
  if (kind !== undefined) {
    const value = numberOf(kind);
    if (!Number.isInteger(value) || value < 1) return `kind= is the number of the kind of the unit: 1, 2, or 3, and ${show(kind)} is not one`;
    if (value > KINDS.length) return `the screen shows at most ${KINDS.length} kinds, and this unit has kind ${value}. Use kind=1, 2, or 3`;
  }
  if (!text.v.trim() && kind === undefined) return "an empty unit is a chip of its kind: give it kind=1, 2, or 3, or write its text";
  if (over !== undefined) return textFault("the small line over=", over, CAP.over);
  return accent === undefined || (accent.k === "lit" && accent.v === true) ? null : "accent= is true, or leave it out";
}

/** The fault of the legend: a list of 1 to 3 names in quotes, one for each kind. */
function legendFault(tree) {
  if (tree.k !== "list" || !tree.items.length || tree.items.length > KINDS.length) return `the legend is a list of 1 to ${KINDS.length} names in quotes: the name of kind 1, then of kind 2, then of kind 3`;
  return labelsFault("name", tree.items, CAP.legend);
}

/** The drawn units in the order of their numbers, as {name, text, kind, over, accent}. A unit of only spaces is a chip with no text. */
const unitsOf = (lines) => lines.filter((line) => line.tree && UNIT.test(line.name)).sort((a, b) => UNIT.exec(a.name)[1] - UNIT.exec(b.name)[1])
  .map(({ name, tree: { args: [text], named } }) => ({ name, text: text.v.trim() ? text.v : "", kind: numberOf(named.kind) ?? 0, over: named.over?.v ?? "", accent: named.accent?.v === true }));

/**
 * The tiles of count units and the box of the picture. 1 to 6 units are one row, and 7 to 12 are two rows under a picture. Each other count takes the
 * rows that give the largest tiles under a picture, or the tiles nearest to a ratio of 1.25 with no picture. Under a picture, a row of 1 to 3 units
 * is 0.34 of the height and a row of 4 to 6 is 0.28. The picture takes the rest, at least BOX.picture above a grid. With no picture, the tiles fill
 * the height, 1 to 6 units only up to BOX.tallest times their width, and the tiles and the bands under them stand in the middle. Joined units touch in one row. A short row is in the center, and a right-to-left row has its first unit at the right.
 */
function gridOf(count, { picture, joined, bands, rtl, stepper }) {
  const full = stepper ? HEIGHT.stepper : HEIGHT.alone, inner = BOX.width - 2 * BOX.margin, height = full - 2 * BOX.margin - bands * BOX.band, gap = joined ? 0 : count <= 12 ? BOX.gap : BOX.grid;
  const columnsOf = (rows) => Math.ceil(count / rows), widthOf = (rows) => (inner - (columnsOf(rows) - 1) * gap) / columnsOf(rows);
  const tall = picture ? (rows) => Math.min(widthOf(rows) * 1.25, count <= 3 ? 0.34 * height : count <= 6 ? 0.28 * height : Infinity, (height - BOX.picture - BOX.gap - (rows - 1) * gap) / rows)
    : (rows) => (height - (rows - 1) * gap) / rows;
  const score = picture ? (rows) => -tall(rows) : (rows) => Math.abs(tall(rows) / widthOf(rows) - 1.25);
  const rows = joined || count <= (picture ? 6 : 3) ? 1 : picture && count <= 12 ? 2
    : Array.from({ length: count - 1 }, (_, index) => index + 2).reduce((best, one) => (score(one) < score(best) ? one : best));
  const columns = columnsOf(rows), tile = picture || count > 6 ? tall(rows) : Math.min(tall(rows), BOX.tallest * widthOf(rows));
  const width = count <= 3 ? Math.min(widthOf(rows), tile * 1.5) : widthOf(rows), block = rows * tile + (rows - 1) * gap;
  const top = BOX.margin + (picture ? height - block : (height - block) / 2);
  const tiles = Array.from({ length: count }, (_, index) => {
    const row = Math.floor(index / columns), inRow = Math.min(columns, count - row * columns), left = BOX.margin + (inner - inRow * width - (inRow - 1) * gap) / 2;
    return { x: left + (rtl ? inRow - 1 - (index % columns) : index % columns) * (width + gap), y: top + row * (tile + gap), w: width, h: tile };
  });
  return { tiles, box: picture ? { x: BOX.margin, y: BOX.margin, w: inner, h: height - block - BOX.gap } : null, under: top + block, height: full };
}

/**
 * The text size of the units and of their small lines: the size that fits the widest text in its tile and the block of the tile (the small line,
 * the accent mark, and the text) in its height. high is the size that the height gives, and wide and wideOver are the units whose text or small
 * line is too wide for the tile at the least size.
 */
function sizesOf(units, { w, h }) {
  const pad = Math.max(4, w * 0.08), room = w - 2 * pad, over = units.some((unit) => unit.over), accent = units.some((unit) => unit.accent);
  const fit = (text) => (text ? room / unitWidth(text) : Infinity), high = (h - 8 - (over ? 2 : 0)) / (1.3 + (accent ? 0.3 : 0) + (over ? 0.55 : 0));
  const size = Math.floor(Math.min(BOX.most, high, ...units.map((unit) => fit(unit.text))));
  const small = over ? Math.floor(Math.min(Math.max(BOX.small, size * 0.42), ...units.map((unit) => fit(unit.over)))) : 0;
  return { size: Math.max(size, BOX.least), small: Math.max(small, over ? BOX.small : 0), high,
    wide: units.filter((unit) => fit(unit.text) < BOX.least), wideOver: units.filter((unit) => fit(unit.over) < BOX.small) };
}

/** The frame of the units with a picture, joined units, a legend, the direction dir= of the first line, and a stepper: the grid and the sizes. */
function frameOf(units, { picture, joined, legend, dir, stepper }) {
  const grid = gridOf(units.length, { picture, joined, bands: (legend ? 1 : 0) + (dir ? 1 : 0), rtl: dir === "rtl", stepper });
  return { ...grid, ...sizesOf(units, grid.tiles[0]) };
}

const fixed = (value) => Math.round(value * 10) / 10;
const text = (value) => show({ k: "lit", v: value });

/**
 * The drawing of the frame: the picture box, the ring of the lit unit (and of all units at the step whole), the tiles, the texts of the units in
 * their kind colors, the small lines, the accent marks, the chips, the arrow of the direction, and the legend. Each mark of a unit comes from the
 * list $/units, so the source grows little with each unit.
 */
function shapesOf(units, frame, { picture, joined, legend, dir }) {
  const { tiles, box, size, small, under } = frame, [{ w, h }] = tiles, ring = BOX.ring, shapes = [];
  const over = units.some((unit) => unit.over), accent = units.some((unit) => unit.accent), kinds = units.some((unit) => unit.kind);
  if (box) {
    const [width, height] = pictureBox(picture), scale = Math.min((box.w - 12) / width, (box.h - 12) / height), [iw, ih] = [width * scale, height * scale];
    shapes.push(`rect(${box.x}, ${box.y}, ${box.w}, ${fixed(box.h)}, "surface", 12)`, `image(${fixed(box.x + (box.w - iw) / 2)}, ${fixed(box.y + (box.h - ih) / 2)}, ${fixed(iw)}, ${fixed(ih)}, ${text(picture.id)})`);
  }
  const left = Math.min(...tiles.map((tile) => tile.x)), right = Math.max(...tiles.map((tile) => tile.x + w)), top = tiles[0].y;
  if (joined) shapes.push(`rect(${fixed(left - ring)}, ${fixed(top - ring)}, ${fixed(right - left + 2 * ring)}, ${fixed(h + 2 * ring)}, "accent", 14, visible=$/v == "whole")`);
  const ringed = `each($/units, rect($x - ${ring}, $y - ${ring}, $w + ${2 * ring}, $h + ${2 * ring}, "accent", 14, visible=$value == $/v))`;
  if (joined) {
    shapes.push(`rect(${fixed(left)}, ${fixed(top)}, ${fixed(right - left)}, ${fixed(h)}, "surface", 12)`);
    for (let index = 1; index < units.length; index++) shapes.push(`line(${fixed(left + index * w)}, ${fixed(top + 10)}, ${fixed(left + index * w)}, ${fixed(top + h - 10)}, "ink@25", 1.5)`);
    // The ring of the lit unit stands over the row, and its tile over the ring, so the ring shows on each side of a joined unit.
    shapes.push(ringed, 'each($/units, rect($x, $y, $w, $h, "surface", 10, visible=$value == $/v))');
  } else shapes.push(ringed, 'each($/units, rect($x, $y, $w, $h, "surface", 10))');
  // The block of a tile in its middle: the small line, the band of the accent mark, and the text.
  const overBand = over ? 1.3 * small + 2 : 0, markBand = accent ? 0.3 * size : 0, start = (h - overBand - markBand - 1.3 * size) / 2, textAt = start + overBand + markBand + 0.65 * size;
  const lit = joined ? '($value == $/v || $/v == "whole")' : "$value == $/v", color = `${lit} ? "accent-1" : "ink"`;
  shapes.push(`each($/units, text($x + $w / 2, $y + ${fixed(textAt)}, $t, ${kinds ? `$c == "" ? (${color}) : $c` : color}, ${size}))`);
  if (over) shapes.push(`each($/units, text($x + $w / 2, $y + ${fixed(start + 0.65 * small)}, $o, "ink@70", ${small}))`);
  // The accent mark of a unit with $a, and the chip of a unit with no text in the color of its kind.
  const mark = start + overBand, half = fixed(w / 2);
  if (accent) shapes.push(`each($/units, line($x + ${fixed(w / 2 - 0.07 * size)}, $y + ${fixed(mark + 0.28 * size)}, $x + ${fixed(w / 2 + 0.09 * size)}, $y + ${fixed(mark + 0.02 * size)}, "ink", ${fixed(Math.max(1.5, 0.09 * size))}, visible=$a))`);
  if (units.some((unit) => !unit.text)) shapes.push(`each($/units, circle($x + ${half}, $y + ${fixed(textAt)}, ${fixed(0.3 * Math.min(w, h))}, $c, visible=$t == ""))`);
  const rtl = dir === "rtl", rowRight = Math.max(...tiles.filter((tile) => tile.y === top).map((tile) => tile.x + w)), rowLeft = Math.min(...tiles.filter((tile) => tile.y === top).map((tile) => tile.x));
  // The arrow and the legend stand low in their bands, so the empty band under them is near the margin.
  const low = BOX.band - 6;
  if (dir) shapes.push(`arrow(${fixed(rtl ? rowRight - 6 : rowLeft + 6)}, ${under + low}, ${fixed(rtl ? rowLeft + 6 : rowRight - 6)}, ${under + low}, "accent", 2)`);
  if (legend) {
    const y = under + (dir ? BOX.band : 0) + low, names = rtl ? [...legend.entries()].reverse() : [...legend.entries()];
    const widths = names.map(([, name]) => 14 + unitWidth(name) * 12), total = widths.reduce((sum, one) => sum + one, 0) + 12 * (names.length - 1);
    let x = (BOX.width - total) / 2;
    names.forEach(([kind, name], index) => {
      shapes.push(`circle(${fixed(x + 5)}, ${y}, 5, ${text(KINDS[kind])})`, `text(${fixed(x + 14 + (widths[index] - 14) / 2)}, ${y}, ${text(name)}, "ink", 12)`);
      x += widths[index] + 12;
    });
  }
  return shapes;
}

/** The options of the stepper by the value of each step: the text of each unit, its number for a chip, and its number after a text that comes twice. */
function optionsOf(units, whole) {
  const labels = units.map((unit, index) => unit.text || String(index + 1)), seen = new Set();
  const unique = [...labels, ...(whole ? [whole] : [])].map((label, index) => { const one = seen.has(label) ? `${label} ${index + 1}` : label; seen.add(one); return one; });
  return `{${[...units.map((unit) => unit.name), ...(whole ? ["whole"] : [])].map((value, index) => `${value}: ${text(unique[index])}`).join(", ")}}`;
}

/** The options of the frame from the lines: the picture entry, joined units, the names of the legend, dir= of the first line, and the stepper. */
const optionsFrom = (line, head) => ({ picture: line("picture") && entryOf(line("picture").tree.args[0].v).entry, joined: Boolean(line("whole")),
  legend: line("legend")?.tree.items.map((item) => item.v), dir: head?.named?.dir?.v, stepper: Boolean(line("control")) });

export const READ = {
  word: "read",
  text: `picture, whole, legend, u1 to u${MOST} (1 to ${MOST} units), control, caption, and say`,
  head: [{ name: "dir", values: ["ltr", "rtl"] }],
  values: [CONTROL_VALUE],
  whole: { line: "u", count: 1, fault: "read: the screen needs at least 1 unit with no fault" },
  // The grid comes from the count of the units, the marks of the lines before them, and the stepper, so the first frame waits for the control or a
  // say line after the units (the gate "the picture only grows", template-grow.test.js). A control after a say line moves the tiles.
  first: ["control", "say"],
  after: { line: "u", count: 1 },
  lines: [
    { name: "picture", form: "the picture is picture(ID), with the id of a picture of the list under the request in quotes",
      forms: { picture: [{ type: "text", what: "the id", cap: 80 }] }, check: (tree) => pictureFault(tree, "read") },
    { name: "whole", fault: (tree) => textFault("the whole word", tree, CAP.whole) },
    { name: "legend", fault: legendFault },
    { name: "u", count: MOST, part: true, form: FORM, forms: { unit: unitFault },
      /** The list of the units with the tile of each, the drawing, and the options of the stepper. */
      fill(parts, { line, head }) {
        if (!parts.length) return { units: "", shapes: "", options: null, height: String(HEIGHT.alone) };
        const units = unitsOf(parts), options = optionsFrom(line, head), frame = frameOf(units, options), { tiles: [{ w, h }] } = frame;
        const kinds = units.some((unit) => unit.kind), over = units.some((unit) => unit.over), accent = units.some((unit) => unit.accent);
        return {
          units: units.map((unit, index) => `{value: ${text(unit.name)}, t: ${text(unit.text)}, x: ${fixed(frame.tiles[index].x)}, y: ${fixed(frame.tiles[index].y)}, w: ${fixed(w)}, h: ${fixed(h)}`
            + `${kinds ? `, c: ${text(unit.kind ? KINDS[unit.kind - 1] : "")}` : ""}${over ? `, o: ${text(unit.over)}` : ""}${accent ? `, a: ${unit.accent}` : ""}}`).join(", "),
          shapes: shapesOf(units, frame, options).join(", "),
          options: optionsOf(units, line("whole")?.tree.v),
          height: String(frame.height),
        };
      } },
    { ...CONTROL_LINE, form: "the control of read is steps(LABEL): a step for each unit in their order", forms: { steps: [CONTROL_LABEL] },
      walk: (tree, { parts, line }) => parts.length + (line("whole") ? 1 : 0) },
    CAPTION,
    NARRATION,
  ],
  /**
   * The faults of the whole file: a legend with a name for each kind, joined units in one row, a text too wide for its tile, more units than the
   * tiles can hold, and a walk of 2 to STEPS steps.
   */
  context(lines) {
    const units = unitsOf(lines), named = (name) => lines.find((line) => line.name === name && line.tree), faults = [];
    if (!units.length) return faults;
    const kinds = Math.max(...units.map((unit) => unit.kind)), legend = named("legend"), whole = named("whole"), control = named("control");
    if (legend && legend.tree.items.length !== kinds) faults.push(["legend", kinds ? `the units have ${kinds === 1 ? "kind 1" : `kinds 1 to ${kinds}`}, so the legend needs ${kinds} name${kinds === 1 ? "" : "s"}, and it has ${legend.tree.items.length}`
      : "no unit has kind=, so the legend names nothing. Give the units kind=, or leave out the legend"]);
    if (whole && units.length > 6) faults.push(["whole", `the line whole joins the units in one row of at most 6, and this screen has ${units.length} units`]);
    const options = { picture: Boolean(named("picture")), joined: Boolean(whole) && units.length <= 6, legend: legend && legend.tree.items.length === kinds, dir: lines[0].tree?.named?.dir?.v, stepper: Boolean(control) };
    const frame = frameOf(units, options);
    let out = [];
    if (frame.high < BOX.least) {
      let keep = units.length - 1;
      while (keep > 1 && frameOf(units.slice(0, keep), options).high < BOX.least) keep--;
      out = units.slice(keep);
      out.forEach((unit) => faults.push([unit.name, `the tiles of ${units.length} units are too small for their text and marks. Keep at most ${keep} units`]));
    } else {
      out = [...new Set([...frame.wide, ...frame.wideOver])];
      frame.wide.forEach((unit) => faults.push([unit.name, `the text ${text(unit.text)} is too wide for a tile of ${units.length} units. Write a shorter unit, or fewer units`]));
      frame.wideOver.filter((unit) => !frame.wide.includes(unit)).forEach((unit) => faults.push([unit.name, `the small line ${text(unit.over)} is too wide for its tile. Write it shorter`]));
    }
    const steps = units.length - out.length + (options.joined ? 1 : 0);
    if (control && steps < 2) faults.push(["control", "the walk needs at least 2 steps, and this screen has 1 unit. Leave out the control line, or add the line whole"]);
    if (control && steps > STEPS) faults.push(["control", `the walk has ${steps} steps, and the stepper takes at most ${STEPS}. Leave out the control line: a tap on a tile lights its unit`]);
    return faults;
  },
  /** The start of $/v: the first unit. */
  start: ({ parts }) => ({ k: "lit", v: unitsOf(parts)[0]?.name ?? "" }),
};
