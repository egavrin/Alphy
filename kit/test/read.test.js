// The template read (content base plan, the reading screen): a row of reading units of any script in tiles under an optional picture, with the
// ring of the lit unit, kinds, an accent mark, a small line, the direction of the row, joined units, a tap on a tile, and the walk of the stepper.

import { expect, test } from "bun:test";
import { readFileSync } from "node:fs";
import { budgetOf, utf8 } from "../src/draw.js";
import { compileStep, previewStep } from "../src/compile.js";
import { handle } from "../src/run.js";
import { unitWidth } from "../templates/read.js";
import { every, press, valueAt } from "./helpers.js";

const fixture = (name) => readFileSync(new URL(`./fixtures/template/${name}.plan`, import.meta.url), "utf8");
const step = (text) => compileStep({ text, plan: null, read: true, previous: null, cap: 65536 });
const FIXTURES = ["read-1", "read-3", "read-3-bare", "read-6", "read-12", "read-33", "read-33-picture", "read-chips", "read-join", "read-over", "read-rtl",
  "read-ja", "read-he", "read-hi", "read-th", "read-ko"];
/** The tiles of the units of an expansion by the value of each unit: {t, x, y, w, h}. */
const tilesOf = (expanded) => Object.fromEntries([...expanded.matchAll(/\{value: "(u\d+)", t: ("(?:[^"\\]|\\.)*"), x: ([\d.]+), y: ([\d.]+), w: ([\d.]+), h: ([\d.]+)/g)]
  .map(([, value, t, ...box]) => { const [x, y, w, h] = box.map(Number); return [value, { t: JSON.parse(t), x, y, w, h }]; }));

/** The compiled screen of a template file with no fault: the result, the app, its first state, the commands of its drawing, its stepper, and its tiles. */
async function screen(text) {
  const { result } = await step(text);
  expect(result.faults).toEqual([]);
  const [surface, { commands }] = Object.entries(result.frame.drawing)[0], app = JSON.parse(result.definition.source.slice(result.definition.source.lastIndexOf("handle(input, ") + 14, -2));
  const stepper = every(result.definition.ui).find((node) => node.variant === "stepper");
  return { result, app, state: result.definition.initialState, surface, commands, stepper, tiles: tilesOf(result.expanded) };
}
const send = (app, state, event) => handle({ artifactId: "kit-test", revision: 1, state, event }, app);
/** A finger down and up at the middle of a tile. */
const tap = (app, state, surface, { x, y, w, h }) => {
  const at = { type: "pointer", surfaceId: surface, x: x + w / 2, y: y + h / 2, pointer: 0 };
  return send(app, send(app, state, { ...at, phase: "down" }).state, { ...at, phase: "up" });
};
/** The texts of the units of a template file in the order of their numbers. */
const textsOf = (text) => [...text.matchAll(/^u\d+ = unit\("((?:[^"\\]|\\.)*)"/gm)].map(([, one]) => one);

test("read: each fixture compiles with no fault into one drawing of 330 by 340 with a stepper or 330 by 374 with none, with a tile and a text for each unit", async () => {
  for (const name of FIXTURES) {
    const text = fixture(name), { result, commands, tiles } = await screen(text), texts = textsOf(text);
    expect([name, result.definition.surfaces.map(({ width, height }) => [width, height])]).toEqual([name, [[330, /^control =/m.test(text) ? 340 : 374]]]);
    expect([name, Object.values(tiles).map((tile) => tile.t)]).toEqual([name, texts.map((one) => (one.trim() ? one : ""))]);
    const drawn = commands.filter((command) => command.type === "text").map((command) => command.text);
    for (const one of texts.filter((each) => each.trim())) expect([name, one, drawn.includes(one)]).toEqual([name, one, true]);
  }
});

test("read: each tile lies inside the drawing with its text, no two tiles overlap, and the picture stands above the tiles", async () => {
  for (const name of FIXTURES) {
    const { result, commands, tiles } = await screen(fixture(name)), list = Object.values(tiles), [{ height }] = result.definition.surfaces;
    // The ring of a lit tile is 4 outside it, and each tile is 6 or more from the edge of the drawing. Joined tiles touch, within the rounding of 0.1.
    for (const { x, y, w, h } of list) expect([name, x >= 6 && y >= 6 && x + w <= 324.05 && y + h <= height - 5.95]).toEqual([name, true]);
    for (const [a, b] of list.flatMap((one, index) => list.slice(index + 1).map((other) => [one, other])))
      expect([name, a.x + a.w <= b.x + 0.15 || b.x + b.w <= a.x + 0.15 || a.y + a.h <= b.y + 0.15 || b.y + b.h <= a.y + 0.15]).toEqual([name, true]);
    // Each unit text has one size, and its width by the width rule fits its tile.
    const texts = commands.filter((command) => command.type === "text" && list.some((tile) => tile.t === command.text && tile.t));
    expect([name, new Set(texts.map((command) => command.size)).size <= 1]).toEqual([name, true]);
    for (const { text, x, y, size } of texts) {
      const tile = list.find((one) => one.t === text && x > one.x && x < one.x + one.w && y > one.y && y < one.y + one.h);
      expect([name, text, Boolean(tile) && unitWidth(text) * size <= tile.w]).toEqual([name, text, true]);
    }
    const image = commands.find((command) => command.type === "image");
    if (image) expect([name, image.y + image.height <= Math.min(...list.map((tile) => tile.y)) - 8]).toEqual([name, true]);
  }
});

test("read: the tiles grow with fewer units, one row holds 1 to 6 units under a picture, and 33 letters fill a grid", async () => {
  const rows = {};
  for (const name of ["read-1", "read-3", "read-6", "read-12", "read-33-picture", "read-3-bare", "read-33"]) {
    const list = Object.values((await screen(fixture(name))).tiles);
    rows[name] = [new Set(list.map((tile) => tile.y)).size, Math.round(list[0].h)];
  }
  expect(rows["read-1"][0]).toBe(1);
  expect(rows["read-3"][0]).toBe(1);
  expect(rows["read-6"][0]).toBe(1);
  expect(rows["read-12"][0]).toBe(2);
  expect(rows["read-1"][1] >= rows["read-6"][1] && rows["read-6"][1] >= rows["read-12"][1] && rows["read-12"][1] >= rows["read-33-picture"][1]).toBe(true);
  expect(rows["read-3-bare"][0]).toBe(1);
  expect(rows["read-33"][0] * rows["read-33"][1]).toBeGreaterThan(0.85 * 323);
});

test("read: with no picture, a tile of 1 to 6 units is at most 1.4 times as high as it is wide, and the tiles stand in the middle", async () => {
  const bare = fixture("read-3-bare").split("\n").filter((line) => !/^(u\d+|say\d+) = /.test(line));
  for (let count = 1; count <= 6; count++) {
    const units = Array.from({ length: count }, (_, index) => `u${index + 1} = unit("${"мaлинoк"[index]}")`);
    const says = count > 1 ? Array.from({ length: count }, (_, index) => `say${index + 1} = "Слог."`) : [];
    const lines = count > 1 ? [bare[0], ...units, ...bare.slice(1), ...says] : [bare[0], ...units, ...bare.slice(1).filter((line) => !line.startsWith("control"))];
    const { result, tiles } = await screen(lines.join("\n") + "\n"), height = result.definition.surfaces[0].height;
    const list = Object.values(tiles), top = Math.min(...list.map((tile) => tile.y)), bottom = Math.max(...list.map((tile) => tile.y + tile.h));
    for (const { w, h } of list) expect([count, h <= 1.4 * w + 0.05]).toEqual([count, true]);
    expect([count, Math.abs((top + bottom) / 2 - height / 2) <= 0.5]).toEqual([count, true]);
  }
  // The row of read-3-bare: three tiles of 1.4 times their width in the middle of the drawing, not tiles of the full height.
  const { tiles } = await screen(fixture("read-3-bare"));
  expect(tiles.u1.h).toBeLessThan(0.5 * 340);
});

test("read: a right-to-left row has its first unit at the right, an arrow to the left, and its taps follow", async () => {
  const { tiles, result, app, state, surface, stepper } = await screen(fixture("read-rtl"));
  expect(tiles.u1.x > tiles.u2.x && tiles.u2.x > tiles.u3.x).toBe(true);
  const [, from, to] = /arrow\(([\d.]+), [\d.]+, ([\d.]+)/.exec(result.expanded);
  expect(Number(from) > Number(to)).toBe(true);
  // A left-to-right row with dir="ltr" has its arrow to the right, and a row with no dir= has no arrow.
  const ltr = await screen(fixture("read-3").replace('palette="amber")', 'palette="amber", dir="ltr")'));
  const [, a, b] = /arrow\(([\d.]+), [\d.]+, ([\d.]+)/.exec(ltr.result.expanded);
  expect([Number(a) < Number(b), ltr.tiles.u1.x < ltr.tiles.u2.x]).toEqual([true, true]);
  expect((await screen(fixture("read-3"))).result.expanded.includes("arrow(")).toBe(false);
  // The tile at the left is the last unit, and a tap on it lights the last unit.
  const tapped = tap(app, state, surface, tiles.u3);
  expect(tapped).toEqual(press(state, app, stepper.action, "u3"));
});

test("read: a finger down and up on a tile lights its unit as its step does, also a tile right after another and a second tile of one letter", async () => {
  for (const [name, order] of [["read-3", ["u2", "u3", "u1"]], ["read-6", ["u4", "u3", "u6"]], ["read-join", ["u3", "u2"]]]) {
    const { app, state, surface, stepper, tiles } = await screen(fixture(name));
    let now = state;
    for (const value of order) {
      const tapped = tap(app, now, surface, tiles[value]);
      expect([name, value, tapped]).toEqual([name, value, press(now, app, stepper.action, value)]);
      now = tapped.state;
    }
  }
  // A screen with no stepper lights a unit by a tap too.
  const { app, state, surface, tiles } = await screen(fixture("read-33"));
  const key = Object.keys(state).find((one) => state[one] === "u1");
  expect(tap(app, state, surface, tiles.u12).state[key]).toBe("u12");
});

test("read: the stepper has a step for each unit in their order and the step whole after them, and the first unit is lit at the start", async () => {
  const options = async (name) => (await screen(fixture(name))).stepper.options.map(({ value, text }) => [value, text]);
  expect(await options("read-3")).toEqual([["u1", "ко"], ["u2", "ро"], ["u3", "ва"]]);
  expect(await options("read-join")).toEqual([["u1", "sh"], ["u2", "ee"], ["u3", "p"], ["whole", "sheep"]]);
  // A chip has its number, and a letter that comes twice has its number after it, so each step has a text of its own for the voice.
  expect(await options("read-chips")).toEqual([["u1", "1"], ["u2", "2"], ["u3", "3"]]);
  expect((await options("read-6")).map(([, text]) => text)).toEqual(["r", "a", "b", "b 4", "i", "t"]);
  const { state, stepper, app, commands } = await screen(fixture("read-join"));
  expect([stepper.text, valueAt(state, stepper.bind)]).toEqual(["Sound", "u1"]);
  // At the step whole, each unit has the color of the lit unit.
  const colors = (list) => ["sh", "ee", "p"].map((one) => list.find((command) => command.type === "text" && command.text === one).color);
  const [lit, plain] = colors(commands);
  expect(lit).not.toBe(plain);
  const whole = press(state, app, stepper.action, "whole"), drawn = Object.values(whole.surfaces)[0].commands;
  expect(colors(drawn)).toEqual([lit, lit, lit]);
});

test("read: the walk keeps a say line for each step, and a file with no stepper keeps its one say line", async () => {
  const said = async (text) => (await step(text)).result.kept.split("\n").filter((line) => /^say\d* =/.test(line)).map((line) => line.split(" =")[0]);
  expect(await said(fixture("read-3"))).toEqual(["say1", "say2", "say3"]);
  expect(await said(fixture("read-join"))).toEqual(["say1", "say2", "say3", "say4"]);
  expect(await said(fixture("read-33"))).toEqual(["say"]);
  // A say line beside a walk and a step past the last unit are left out.
  expect(await said(fixture("read-3") + 'say = "Ко-ро-ва."\nsay4 = "Корова."\n')).toEqual(["say1", "say2", "say3"]);
});

/** A read file of these units in English, with more lines after them. */
const reply = (units, ...more) => ['read("Look", lang="en", palette="blue")', ...units.map((unit, index) => `u${index + 1} = ${unit}`), ...more].join("\n") + "\n";
const faultOf = async (text, part) => { const { result } = await step(text); return [part, result.faults.some((fault) => fault.includes(part)) ? part : result.faults]; };

test("read: each fault names its line with a text that a repair can follow", async () => {
  const letters = (count, text = "a") => Array.from({ length: count }, () => `unit("${text}")`);
  for (const [text, part] of [
    ['read("Look", lang="en")\ncaption = "No unit."\n', "read: the screen needs at least 1 unit"],
    [reply(letters(49)), "the template read has no line u49"],
    [reply(['unit("abcdefghijklmnop")', 'unit("b")']), "u1: the text of a unit has 16 characters, and its cap is 14"],
    [reply(letters(12, "abcdefghijkl")), "is too wide for a tile of 12 units"],
    [reply(letters(48, "ab").map((unit) => unit.replace(")", ', over="ab", accent=true, kind=1)')), 'legend = ["vowel"]', 'picture = picture("world.animals.owl")'), "are too small for their text and marks. Keep at most"],
    [reply(['unit("a", kind=0)', 'unit("b")']), "kind= is the number of the kind of the unit"],
    [reply(['unit("a", kind=4)', 'unit("b")']), "the screen shows at most 3 kinds"],
    [reply(['unit("a", kind=1)', 'unit("b")'], 'legend = ["vowel", "consonant"]'), "legend: the units have kind 1, so the legend needs 1 name, and it has 2"],
    [reply(['unit("a")', 'unit("b")'], 'legend = ["vowel"]'), "no unit has kind="],
    [reply(['unit("a")'], 'picture = picture("world.animals.unicorn")'), 'the base has no picture "world.animals.unicorn"'],
    [reply(['unit("a")'], 'control = steps("Letter")'), "the walk needs at least 2 steps"],
    [reply(letters(31), 'control = steps("Letter")'), "the walk has 31 steps, and the stepper takes at most 30"],
    [reply(letters(7), 'whole = "abcdefg"'), "the line whole joins the units in one row of at most 6"],
    [reply(['unit("")', 'unit("b")']), "an empty unit is a chip of its kind"],
    [reply(['unit("a", color="red")', 'unit("b")']), "a unit is unit(TEXT)"],
  ]) expect(await faultOf(text, part)).toEqual([part, part]);
});

test("read: the first frame comes with the control or a say line after the units, and a caption or a stepper before the units gives no frame", async () => {
  const lines = fixture("read-3").split("\n").filter(Boolean), control = lines.findIndex((line) => line.startsWith("control ="));
  const frame = async (list) => (await previewStep({ text: list.join("\n") + "\n" })).frame ?? null;
  const size = (shown) => shown.definition.surfaces.map(({ width, height }) => [width, height]);
  expect(await frame(lines.slice(0, control))).toBe(null);
  expect(size(await frame(lines.slice(0, control + 1)))).toEqual([[330, 340]]);
  // With no stepper, the caption gives no frame, because a control can come after it and change the height. The first say line gives it.
  const bare = fixture("read-33").split("\n").filter(Boolean), say = bare.findIndex((line) => line.startsWith("say"));
  expect([await frame(bare.slice(0, say)), size(await frame(bare.slice(0, say + 1)))]).toEqual([null, [[330, 374]]]);
  // A stepper before the units counts for no frame: the first say line after the units gives it, and the drawing has each unit from then on.
  const first = [lines[0], lines[control], ...lines.slice(1, control), ...lines.slice(control + 1)], at = first.findIndex((line) => line.startsWith("say"));
  for (let k = 2; k <= at; k++) expect([k, await frame(first.slice(0, k))]).toEqual([k, null]);
  expect(Boolean(await frame(first.slice(0, at + 1)))).toBe(true);
});

test("read: the heaviest files of each mark stay under each limit of the source and of one frame", async () => {
  const cyrillic = "абвгдежзиклмнопрстуф", kinds = (index) => `, kind=${(index % 3) + 1}`;
  const files = {
    // The most units, each with a kind and an accent, a legend of three long names, and the longest title and caption.
    most: ['read("Буквы и звуки русского языка", lang="ru", palette="teal")', 'picture = picture("world.animals.owl")', 'legend = ["гласные звуки", "согласные звуки", "мягкие согласные"]',
      ...Array.from({ length: 48 }, (_, index) => `u${index + 1} = unit("${cyrillic[index % 20].toUpperCase()}"${kinds(index)}, accent=true)`),
      `caption = "${"Слово. ".repeat(15).trim().slice(0, 110)}"`],
    // The most chips, each with an accent: the most commands.
    chips: ['read("Звуки русского языка и букв", lang="ru", palette="teal")', 'picture = picture("world.animals.owl")', 'legend = ["гласные звуки", "согласные звуки", "мягкие согласные"]',
      ...Array.from({ length: 48 }, (_, index) => `u${index + 1} = unit(""${kinds(index)}, accent=true)`), `caption = "${"Слово. ".repeat(15).trim().slice(0, 110)}"`],
    // The most steps, each unit with a small line, a kind, and an accent.
    steps: ['read("Слоги и знаки", lang="ru", palette="teal", dir="ltr")', 'legend = ["первый", "второй", "третий"]',
      ...Array.from({ length: 30 }, (_, index) => `u${index + 1} = unit("母${index}"${kinds(index)}, over="mǔ", accent=true)`), 'control = steps("Знак")', `caption = "${"Слово. ".repeat(15).trim().slice(0, 110)}"`,
      ...Array.from({ length: 30 }, (_, index) => `say${index + 1} = "${"Слог. ".repeat(18).trim().slice(0, 110)}"`)],
  };
  for (const [name, lines] of Object.entries(files)) {
    const { result } = await step(lines.join("\n") + "\n");
    expect([name, result.faults]).toEqual([name, []]);
    const opened = handle({ artifactId: "kit-test", revision: 1, state: result.definition.initialState, event: { type: "open" } },
      JSON.parse(result.definition.source.slice(result.definition.source.lastIndexOf("handle(input, ") + 14, -2)));
    const budget = budgetOf(Object.entries(opened.surfaces).map(([id, { commands }]) => [id, commands]));
    expect([name, utf8(result.definition.source) < 65536, budget.commands <= 512, budget.chars <= 2048, budget.bytes <= 32768]).toEqual([name, true, true, true, true]);
  }
});

test("read: the width rule counts a wide character as one size, a mark as none, and each other character as the name chip does", () => {
  expect(unitWidth("母鸡")).toBe(2);
  expect(unitWidth("ねこ")).toBe(2);
  expect(unitWidth("고양")).toBe(2);
  expect(unitWidth("ＡＢ")).toBe(2);
  // The Thai tone mark and the combining acute take no width, and the Devanagari virama neither.
  expect(unitWidth("ไก่")).toBeCloseTo(1.12, 5);
  expect(unitWidth("ро́")).toBeCloseTo(1.12, 5);
  expect(unitWidth("ल्ल")).toBeCloseTo(1.12, 5);
  expect(unitWidth("Wa")).toBeCloseTo(1.41, 5);
  // The code of the template holds no letter of a language: only ASCII, with the ranges of the wide characters as escapes.
  expect(/[^\x00-\x7f]/.test(readFileSync(new URL("../templates/read.js", import.meta.url), "utf8"))).toBe(false);
});
