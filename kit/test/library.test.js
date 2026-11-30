// The graphics library of stage 6 (round 1): the registries of the shape kinds, the elements, and the ready objects, their lines in a scene,
// the faults of a library line, the miss log, and the catalog checks of L7.

import { afterAll, beforeAll, expect, test } from "bun:test";
import { readFileSync } from "node:fs";
import "./helpers.js";
import { STYLE } from "../src/soft.js";
import { compileAppFile, compileStep } from "../src/compile.js";
import { KINDS, PROPERTIES } from "../src/kinds.js";
import { TONES } from "../src/core.js";
import { ELEMENTS } from "../src/elements.js";
import * as SCENE_FORM from "../templates/scene.js";
import { LABEL, LEAST, LIBRARY, SEGMENTS, entryOf, lineWidth, partName, segmentsOfEntry, useEntries, useFault, useShapes } from "../src/library.js";
import { parseExpression } from "../src/dsl.js";
import { COLOR_NAMES, toneColor } from "../src/form-base.js";
import { runtime } from "../src/emit.js";
import { expandTemplate, mergeTemplate, readTemplate } from "../src/template.js";
import { PROMPT, candidatesText, filled, registryValues } from "../prompt.js";
import { indexEntries } from "../../content/build.js";

/** The entries of the content base (content/index/catalog.json), and each ready object by its short name, as a scene names it. */
const entries = indexEntries();
/** The 28 objects that moved from the library of Alpha 26: only they have a short name (alias). */
const moved = entries.filter((entry) => entry.alias);
const OBJECTS = Object.fromEntries(moved.map((entry) => [entry.alias, entry]));
/** Runs work with the entries list as the entries of the kit, and gives the kit its entries back after it. */
async function withEntries(list, work) {
  const before = [...new Set(LIBRARY.entries.values())];
  useEntries(list);
  try { return await work(); } finally { useEntries(before); }
}

/** A scene template with the shape lines, a slider that each shape reads, a caption, and a say line. */
const scene = (...shapes) => [`scene("Probe", lang="en", palette="blue")`, `control = slider("Size", 1, 10, 1, 5)`,
  ...shapes.map((shape, index) => `s${index + 1} = ${shape.replace(/\)$/, ", visible=$/v > 0)")}`), `caption = "Shapes of the library."`, `say = "Look."`].join("\n") + "\n";
// These tests read each kind and each object as the kit draws it plain: soft.test.js tests the one style of a scene.
beforeAll(() => { STYLE.on = false; });
afterAll(() => { STYLE.on = true; });
const compiled = async (...shapes) => {
  const result = await compileAppFile(scene(...shapes), null);
  return { ...result, commands: Object.values(result.frame?.drawing ?? {})[0]?.commands ?? [] };
};

test("each shape kind of the prompt draws from one line", async () => {
  const lines = { circle: 'circle(150, 150, 40, "accent")', rect: 'rect(40, 40, 80, 60, "sun", 8)', line: 'line(10, 10, 200, 100, "ink", 3)', text: 'text(150, 20, "Hi", "ink", 14)',
    polygon: 'polygon([0, 0, 40, 0, 20, 30], "land")', path: 'path([10, 10, 50, 40, 90, 10], "accent", 3, smooth=true)', arrow: 'arrow(20, 150, 200, 150, "accent", 6)', arc: 'arc(150, 150, 40, 0, 90, "ink", 4)' };
  const types = { circle: "circle", rect: "roundRect", line: "line", text: "text", polygon: "polygon", path: "path", arrow: "path", arc: "arc" };
  expect(Object.keys(lines).sort()).toEqual(Object.keys(KINDS).filter((kind) => KINDS[kind].prompt).sort());
  for (const [kind, line] of Object.entries(lines)) {
    const { faults, commands } = await compiled(line);
    expect([kind, faults, commands.map((command) => command.type)]).toEqual([kind, [], [types[kind]]]);
  }
  // A solid arrow is one closed path with rounded corners, and an arc goes counterclockwise as sin and cos of the prompt.
  const arrow = (await compiled(lines.arrow)).commands[0];
  expect([arrow.segments.at(-1).type, arrow.segments.some((segment) => segment.type === "quad"), arrow.stroke]).toEqual(["close", true, undefined]);
  const arc = (await compiled(lines.arc)).commands[0];
  expect([Math.abs(arc.start), arc.sweep, arc.stroke]).toEqual([0, -90, 4]);
});

test("each shape property of the prompt changes the drawing", async () => {
  const plain = (await compiled('rect(100, 100, 60, 30, "land")')).commands;
  expect(plain).toEqual([{ type: "rect", x: 100, y: 100, width: 60, height: 30, color: "#65a30d" }]);
  const ball = (await compiled('circle(150, 150, 40, "water+1", gradient="water-1", radial=1)')).commands[0];
  expect([ball.gradient.type, ball.gradient.stops.length, ball.gradient.x < 150, ball.gradient.y < 150]).toEqual(["radial", 2, true, true]);
  const fall = (await compiled('rect(100, 100, 60, 30, "land", gradient="land-2")')).commands[0];
  expect([fall.gradient.type, fall.gradient.y, fall.gradient.y2]).toEqual(["linear", 100, 130]);
  const glow = (await compiled('rect(40, 40, 80, 60, "sun", glow=true)')).commands;
  expect([glow.length, glow[0].gradient.type, glow[1].type]).toEqual([2, "radial", "rect"]);
  expect((await compiled('circle(150, 150, 40, "accent", opacity=0.5)')).commands[0].color).toBe("accent@50");
  const turned = (await compiled('rect(100, 100, 60, 30, "land", turn=30)')).commands[0];
  expect([turned.type, turned.transform.map((value) => Math.round(value * 1000) / 1000).slice(0, 4), turned.children.length]).toEqual(["group", [0.866, -0.5, 0.5, 0.866], 1]);
  const named = Object.keys(PROPERTIES).filter((name) => PROPERTIES[name].prompt);
  expect(named).toEqual(["visible", "stroke", "gradient", "radial", "glow", "opacity", "turn"]);
});

test("each element draws from one library line, inside the drawing budget", async () => {
  expect(Object.keys(ELEMENTS).length).toBeGreaterThanOrEqual(40);
  expect(new Set(Object.values(ELEMENTS).map((entry) => entry.group)).size).toBe(8);
  for (const [name, entry] of Object.entries(ELEMENTS)) {
    const label = entry.text ? ', label="a^2 + b^2"' : "";
    const { faults, leftOut, commands } = await compiled(`use("${name}", 150, 150, 160${label})`);
    expect([name, faults, leftOut, commands.length > 0]).toEqual([name, [], [], true]);
  }
});

test("each ready object draws with the name chip of its marked part, a dot at each other part, and a mark that a control moves", async () => {
  const accent = (await compiled('circle(150, 150, 4, "accent")')).commands[0].color;
  for (const name of Object.keys(OBJECTS)) {
    // An entry with no part (the star) takes no mark.
    const first = (OBJECTS[name].parts ?? [])[0]?.id;
    const { faults, leftOut, commands } = await compiled(`use("${name}", 90, 150, 120, parts=true${first ? `, mark="${first}"` : ""})`);
    expect([name, faults, leftOut]).toEqual([name, [], []]);
    // One group for the object, the name of the marked part in its chip, and a dot at each other part (stage A, K3).
    const texts = commands.filter((command) => command.type === "text").map((command) => command.text);
    const dots = commands.filter((command) => command.type === "circle" && command.color === accent && command.radius < 4);
    expect([name, commands[0].type, texts, dots.length]).toEqual([name, "group", first ? [(OBJECTS[name].parts ?? [])[0].names.en] : [], Math.max(0, (OBJECTS[name].parts ?? []).length - 1)]);
  }
  // A mark that is a formula of $/v becomes the id of its part once, by its id or by its name in the language of the scene.
  const choose = (value) => [`scene("Heart", lang="ru", palette="red")`, `control = choice("Часть", ["Аорта", "Желудочек"], "${value}")`,
    `s1 = use("heart", 90, 150, 160, mark=$/v == "Аорта" ? "аорта" : "left_ventricle")`, `caption = "Сердце качает кровь."`, `say = "Смотри."`].join("\n") + "\n";
  for (const [value, marked] of [["Аорта", "аорта"], ["Желудочек", "левый желудочек"]]) {
    const result = await compileAppFile(choose(value), null), commands = Object.values(result.frame.drawing)[0].commands;
    expect(result.faults).toEqual([]);
    expect(result.expanded).toContain("$/s1m := ");
    const accent = commands.filter((command) => command.type === "text" && command.color === "accent").map((command) => command.text);
    expect([value, accent.join(" ")]).toEqual([value, marked]);
  }
});

test("a library line over a limit is a fault, and an unknown name is a miss that still gives a screen", async () => {
  const fault = (line) => useFault(parseExpression(line));
  expect(fault(`use("heart", 150, 150, ${LEAST - 1})`)).toBe(`the SIZE of heart is from ${LEAST} to 300, and this line has ${LEAST - 1}`);
  expect(fault('use("heart", 150, 150, 120, label="A text that is far too long for a caption")')).toBe("label= has 41 characters, and its cap is 28");
  expect(fault('use("thermometer", 150, 150, 120, [1, 2, 3])')).toBe("thermometer takes at most 1 numbers: value");
  expect(fault('use("heart", 150, 150, 120, mark="tail")')).toContain('heart has no part "tail"');
  expect(fault('use("thermometer", 150, 150, 120, mark="glass")')).toBe("thermometer is an element: it has no parts to mark");
  expect(fault('use("heart", 150, 150, 120, parts=true)')).toBe(null);
  // The name of a marked part stands in a chip inside the picture, so the long Russian names of the heart need no room at its sides (stage A, K3).
  const wide = parseExpression('use("heart", 150, 150, 300, parts=true, mark="left_ventricle")');
  expect([useFault(wide), SCENE_FORM.partFault(wide), SCENE_FORM.partFault(parseExpression('use("heart", 150, 150, 10, parts=true)'))?.slice(0, 16)]).toEqual([null, null, "the SIZE of hear"]);
  const result = await compiled('circle(150, 150, 40, "accent")', 'use("unicorn", 60, 60, 80)');
  expect([result.faults, result.misses, result.leftOut, result.definition === null]).toEqual([['s2: the library has no "unicorn". Draw it with shapes, or with an emoji in a text shape'], ["unicorn"], ["s2"], false]);
});

test("H1: each palette name is its own fixed color with a tone step and an alpha, in a shape and in an element, and an unknown word is a fault", async () => {
  const names = ["teal", "green", "blue", "amber", "orange", "red", "pink", "purple", "indigo", "brown", "graphite"];
  for (const name of names) {
    for (const [given, step, alpha] of [[name, "", 100], [`${name}+2`, "+2", 100], [`${name}-1`, "-1", 100], [`${name}@40`, "", 40], [name.toUpperCase(), "", 100]]) {
      // The color is the hex of the name with its tone, so "red" is red in each palette and in both themes.
      const want = toneColor(COLOR_NAMES[name], step, alpha), shape = await compiled(`circle(150, 150, 40, "${given}")`), element = await compiled(`use("thermometer", 60, 150, 120, color="${given}")`);
      expect([given, shape.faults, shape.commands[0].color, element.faults, JSON.stringify(element.commands).includes(`"color":"${want}"`)]).toEqual([given, [], want, [], true]);
    }
  }
  // A choice of color names in color= of an element gets the same colors.
  const choice = await compiled('use("thermometer", 60, 150, 120, color=$/v > 5 ? "red+2" : "Blue")'), drawn = JSON.stringify(choice.definition);
  expect([choice.faults, drawn.includes("#f1a8a8"), drawn.includes(COLOR_NAMES.blue)]).toEqual([[], true, true]);
  expect(toneColor("#dc2626", "+2", 100)).toBe("#f1a8a8");
  expect(toneColor("#4b5563", "", 40)).toBe("#664b5563");
  for (const line of ['circle(150, 150, 40, "shiny")', 'use("thermometer", 60, 150, 120, color="shiny")', 'circle(150, 150, 40, "red+4")']) {
    expect([line, (await compiled(line)).faults[0]]).toEqual([line, expect.stringContaining("is not a color of the kit")]);
  }
});

test("H2: a ready object reads from SIZE 24 and is drawn at its SIZE, and a SIZE under 24 or above 300 is a fault with the range", async () => {
  expect(useFault(parseExpression('use("sun", 60, 150, 40)'))).toBe(null);
  const small = await compiled('use("sun", 60, 150, 40)');
  expect([small.faults, small.commands[0].transform.map((value) => value + 0)]).toEqual([[], [0.4, 0, 0, 0.4, 60, 150]]);
  expect(useFault(parseExpression('use("sun", 60, 150, 10)'))).toBe("the SIZE of sun is from 24 to 300, and this line has 10");
  expect(useFault(parseExpression('use("sun", 60, 150, 301)'))).toBe("the SIZE of sun is from 24 to 300, and this line has 301");
});

test("K3: a change reply that adds a ready object to a scene of shapes merges by name and compiles", async () => {
  const shapes = scene('rect(60, 100, 80, 90, "error", 8)', 'rect(160, 100, 80, 90, "water", 8)', 'text(150, 40, "Chambers", "ink", 14)');
  const merged = mergeTemplate(shapes, 's4 = use("heart", 150, 150, 200, parts=true, visible=$/v > 0)\ndelete s1\ndelete s2\n');
  const result = await compileAppFile(merged, null);
  expect([result.faults, merged.includes('s4 = use("heart"'), merged.includes("s1 ="), JSON.stringify(result.definition).includes("body.human.heart")]).toEqual([[], true, false, true]);
});

test("K3: the name chip of a marked part stands above its point when it has room, else under it, inside the picture, and the object keeps its place and size", () => {
  // A wide letter takes more room: the Russian name of the porthole of the rocket was cut at the edge of the phone stage with 0.56 for each letter.
  expect([lineWidth("корпус"), lineWidth("иллюминатор"), lineWidth("Южная")].map(Math.round)).toEqual([40, 81, 41]);
  const numbers = (shape) => /^\w+\(([-\d.]+), ([-\d.]+), ([-\d.]+), ([-\d.]+)/.exec(shape).slice(1).map(Number);
  for (const name of Object.keys(OBJECTS)) {
    for (const lang of ["en", "ru"]) {
      for (const part of (OBJECTS[name].parts ?? [])) {
        const at = `${name} ${lang} ${part.id}`, { shapes, marks } = useShapes(parseExpression(`use("${name}", 150, 150, 300, parts=true, mark="${part.id}")`), lang);
        // The object keeps X, Y, and SIZE: no name column takes room from it.
        expect([at, shapes[0].startsWith("group(150, 150, 3, [")]).toEqual([at, true]);
        // Two shapes of a dot at each other part, then the box and the text of the chip.
        expect([at, marks.length, marks.at(-1).includes(JSON.stringify(partName(part, lang)))]).toEqual([at, 2 * ((OBJECTS[name].parts ?? []).length - 1) + 2, true]);
        const [x, y, w, h] = numbers(marks.at(-2)), py = 150 + part.label[1] * 3, ring = (part.ring ?? 8) * 3, room = py - ring - LABEL.gap - LABEL.height >= LABEL.margin;
        expect([at, x >= 0 && y >= 0 && x + w <= 300 && y + h <= 300, room ? y + h <= py - ring + 0.01 : y >= Math.min(py + ring + LABEL.gap, 300 - LABEL.margin - LABEL.height) - 0.01]).toEqual([at, true, true]);
      }
    }
  }
  // With no mark and no parts=, an object has no marks.
  expect(useShapes(parseExpression('use("heart", 90, 120, 100)'), "en").marks).toEqual([]);
});

test("F3: a marked part keeps its own colors, and an accent rim stands around it", async () => {
  const group = async (line) => (await compiled(line)).commands[0].children;
  for (const [name, part] of [["water_molecule", "oxygen"], ["cube", "face"], ["cone", "base"], ["right_triangle", "hypotenuse"], ["heart", "aorta"], ["eye", "lens"]]) {
    const plain = await group(`use("${name}", 150, 150, 200, parts=true)`), marked = await group(`use("${name}", 150, 150, 200, parts=true, mark="${part}")`);
    // Each command of the plain object stays as it is, in its order, and nothing fades.
    let next = 0;
    for (const command of marked) if (next < plain.length && JSON.stringify(command) === JSON.stringify(plain[next])) next += 1;
    const added = marked.filter((command) => !plain.some((one) => JSON.stringify(one) === JSON.stringify(command)));
    const accent = (await compiled('circle(150, 150, 4, "accent")')).commands[0].color;
    expect([name, next, added.length > 0, added.every((command) => command.color === accent && command.stroke > 0)]).toEqual([name, plain.length, true, true]);
    expect([name, marked.some((command) => /@/.test(command.color ?? "") || command.opacity !== undefined)]).toEqual([name, plain.some((command) => /@/.test(command.color ?? "") || command.opacity !== undefined)]);
  }
});

test("F4: the body of a solid arrow is a third of its head, and each arrow element but flow and link draws solid arrows", () => {
  for (const width of [4, 8, 12]) {
    const { segments } = KINDS.arrow.draw({ x1: 0, y1: 0, x2: 200, y2: 0, width });
    const points = segments.flatMap((one) => [[one.x, one.y], [one.cx, one.cy]]).filter(([x]) => x !== undefined);
    const half = (from, to) => Math.max(...points.filter(([x]) => x >= from && x <= to).map(([, y]) => Math.abs(y)));
    // The body from the tail to the middle is the width, and the head is at most 3 widths wide.
    expect([width, half(0, 100), half(0, 200) * 2 <= width * 3 + 0.01]).toEqual([width, width / 2, true]);
  }
  for (const [name, entry] of Object.entries(ELEMENTS).filter(([key, entry]) => entry.group === "arrows" && !["flow", "link"].includes(key))) {
    const shapes = entry.draw({ n: entry.defaults.map(String), c: '"accent"', u: "1" }).join(" ");
    expect([name, /arrow\(/.test(shapes), /polygon\(/.test(shapes)]).toEqual([name, true, false]);
  }
});

test("G2: a number of an element that is a formula is written one time, and a plain number above the cap of its element is a fault", async () => {
  const bytes = (result) => Buffer.byteLength(result.definition.source);
  // The held-out scene of the model check (evidence/modelcheck/tpl-lib-final-m/m-half.0.txt) with its option label cut to the cap of 12.
  const half = [`scene("Сравнение дробей", lang="ru", palette="indigo")`, `control = choice("Представление", ["Дроби", "Общий знамен"], "Общий знамен")`,
    `s1 = text(150, 40, "2/3 больше 3/5", "ink", 20)`, `s2 = text(150, 85, $/v == "Дроби" ? "2/3" : "10/15", "ink", 18)`,
    `s3 = use("fraction_bar", 150, 120, 240, [$/v == "Дроби" ? 3 : 15, $/v == "Дроби" ? 2 : 10])`, `s4 = text(150, 180, $/v == "Дроби" ? "3/5" : "9/15", "ink", 18)`,
    `s5 = use("fraction_bar", 150, 215, 240, [$/v == "Дроби" ? 5 : 15, $/v == "Дроби" ? 3 : 9])`,
    `caption = "При общем знаменателе получаем 10/15 и 9/15. Разница равна 1/15."`, `say = "Выбери представление и сравни закрашенные части равных полос."`].join("\n") + "\n";
  const result = await compileAppFile(half, null), app = (one) => one.definition.source.slice(runtime.text.length);
  console.log(`G2 m-half source: ${bytes(result)} bytes, of them the app after the run-time ${Buffer.byteLength(app(result))} (before the change: 67322)`);
  // Each formula of a number stands one time in the app, and the source keeps under the limit.
  expect([result.faults, bytes(result) < 65536, app(result).split("? 3 : 15").length - 1, app(result).split("? 5 : 15").length - 1]).toEqual([[], true, 1, 1]);
  // Six lines of each element with numbers, each number a formula, write each formula one time for each line.
  // shortcut: these elements draw up to their cap of shapes with formulas, and six of them pass the 9.2 KB that the 56.3 KB run-time leaves
  // in the 64 KB source, or the budget of gradient stops; lift the list when an element draws fewer shapes for a formula (fix list 2, G2).
  const heavy = ["grid", "ruler", "sector", "fraction_bar", "dots", "wave", "layers", "branch", "cell_block"];
  for (const [name, entry] of Object.entries(ELEMENTS).filter(([, one]) => one.numbers.length)) {
    const numbers = entry.numbers.map((_, index) => `$/v == "A${index}" ? ${entry.defaults[index] + 1} : ${entry.defaults[index] + 2}`).join(", ");
    const label = entry.text ? ', label="a^2"' : "";
    const plan = [`scene("Six", lang="en", palette="blue")`, `control = choice("Kind", ["A", "B"], "A")`,
      ...[0, 1, 2, 3, 4, 5].map((i) => `s${i + 1} = use("${name}", ${50 + 100 * (i % 3)}, ${60 + 100 * Math.floor(i / 3)}, 80, [${numbers}]${label})`),
      `caption = "Six of one element."`, `say = "Look."`].join("\n") + "\n";
    const six = await compileAppFile(plan, null), lines = readTemplate(plan);
    const once = expandTemplate(lines, new Set()), counts = entry.numbers.map((_, index) => once.split(`"A${index}"`).length - 1);
    expect([name, counts]).toEqual([name, entry.numbers.map(() => 6)]);
    expect([name, heavy.includes(name) ? six.faults.length === 1 && /bytes|gradient stops/.test(six.faults[0]) : six.faults.length === 0]).toEqual([name, true]);
  }
  // A plain number above the cap is a fault that names the cap, and a formula above it draws the cap.
  expect(useFault(parseExpression('use("fraction_bar", 150, 120, 240, [15, 10])'))).toBe("the parts of fraction_bar is at most 12, and this line has 15");
  expect(useFault(parseExpression('use("fraction_bar", 150, 120, 240, [12, 10])'))).toBe(null);
  for (const [name, entry] of Object.entries(ELEMENTS).filter(([, one]) => one.caps)) {
    for (const [number, cap] of Object.entries(entry.caps)) {
      const values = entry.numbers.map((one, index) => (one === number ? cap + 1 : entry.defaults[index]));
      expect([name, useFault(parseExpression(`use("${name}", 150, 120, 200, [${values.join(", ")}])`))]).toEqual([name, `the ${number} of ${name} is at most ${cap}, and this line has ${cap + 1}`]);
    }
  }
});

test("a change of a registry changes the prompt, the grammar, and the faults", async () => {
  const before = registryValues();
  KINDS.star = { args: ["x", "y", "r"], prompt: "star(x, y, r, color)", draw: () => null };
  ELEMENTS.kite = { group: "marks", numbers: [], defaults: [], color: "accent", prompt: "a kite", draw: () => ['circle(0, 0, 10, "accent")'] };
  const moon = { id: "test.sky.moon", kind: "picture", alias: "moon2", box: [100, 100], layers: [{ role: "muted", circle: [0, 0, 40] }], parts: [{ id: "crater", names: { en: "crater" }, label: [10, 10] }] };
  try {
    const after = registryValues();
    expect([before.kinds.includes("star("), after.kinds.includes("star(x, y, r, color)"), after.elements.includes("kite() a kite")]).toEqual([false, true, true]);
    expect(filled("Kinds: {{kinds}}. {{candidates}}", after)).toBe(`Kinds: ${after.kinds}. {{candidates}}`);
    expect(SCENE_FORM.partFault(parseExpression('star(1, 2, 3, "ink")'))).toBeNull();
    expect(SCENE_FORM.partFault(parseExpression('comet(1, 2, 3, "ink")'))).toContain("star");
    // A new entry of the content base is a ready object by its id and by its short name.
    await withEntries([...entries, moon], () => expect([entryOf("moon2")?.kind, entryOf("test.sky.moon")?.kind, useFault(parseExpression('use("moon2", 150, 150, 100, mark="crater")'))])
      .toEqual(["object", "object", null]));
  } finally {
    delete KINDS.star;
    delete ELEMENTS.kite;
  }
  expect([registryValues(), entryOf("moon2")]).toEqual([before, null]);
});

test("the candidates of a request are one line each, with the id, the kind, the line, and the parts", () => {
  const pictures = [OBJECTS.eye, OBJECTS.heart], text = candidatesText(pictures);
  expect(text.split("\n")[0]).toBe(PROMPT["Template library"].split("\n")[0]);
  for (const entry of pictures) expect(text).toContain(`- ${entry.id} (picture): ${entry.line.en}. Parts: ${entry.parts.map((part) => part.id).join(", ")}`);
  // An entry with no line in English gives its first line, and an entry with no part gives no part list.
  expect(candidatesText([{ id: "test.animals.cat", kind: "picture", line: { ru: "Кошка" } }]).split("\n")[1]).toBe("- test.animals.cat (picture): Кошка");
  expect(candidatesText([])).toBe("");
  // Content base plan, C2.4: a picture that names a sound says so, and a sound entry gets no line, so a list of only sounds gives no text.
  const sound = { id: "test.sounds.bell", kind: "sound", line: { en: "A bell rings" } };
  expect(candidatesText([{ id: "test.things.bell", kind: "picture", line: { en: "A bell" }, sound: sound.id }, sound]).split("\n").slice(1))
    .toEqual(["- test.things.bell (picture): A bell. It has a sound"]);
  expect(candidatesText([sound])).toBe("");
});

// ---- The checks of the moved objects (L7). content/build.js checks the files, the parts, and the layers of each entry (content.test.js).

const names = JSON.parse(readFileSync(new URL("./fixtures/library-names.json", import.meta.url), "utf8")).entries;

test("catalog: each name is unique across the objects, the elements, and the names of the spec list", () => {
  const ids = moved.map((entry) => entry.alias);
  expect(new Set([...ids, ...Object.keys(ELEMENTS)]).size).toBe(ids.length + Object.keys(ELEMENTS).length);
  for (const lang of ["ru", "en"]) {
    const all = entries.flatMap((entry) => entry.names[lang]);
    expect([lang, new Set(all).size]).toEqual([lang, all.length]);
  }
  const listed = names.map((entry) => entry.name);
  expect(new Set(listed).size).toBe(listed.length);
  for (const entry of moved) expect([entry.id, listed.includes(entry.alias) || entry.alias === "water_molecule"]).toEqual([entry.id, true]);
});

test("I1, I4, I5: an image entry compiles to a node with its image, its box, its labels, and its mark, keeps its colors, and a missing image is a miss", async () => {
  const { faults, commands } = await compiled('use("eye", 150, 150, 200, parts=true, mark="lens")');
  const group = commands[0], image = group.children[0];
  expect([faults, group.type, image]).toEqual([[], "group", { type: "image", id: "body.human.eye", x: -50, y: -50, width: 100, height: 100 }]);
  // The picture fills the box of the line: the group scales the 100 units of the entry to SIZE.
  const lens = OBJECTS.eye.parts.find((part) => part.id === "lens"), ring = group.children[1], accent = (await compiled('circle(150, 150, 4, "accent")')).commands[0].color;
  expect([group.children.length, ring.type, ring.color, ring.width, ring.x + ring.width / 2, ring.y + ring.height / 2]).toEqual([2, "arc", accent, 2 * lens.ring, lens.label[0], lens.label[1]]);
  expect(group.transform.map((one) => one + 0)).toEqual([2, 0, 0, 2, 150, 150]);
  // Only the marked part has its name in the picture, in the accent color.
  const texts = commands.filter((command) => command.type === "text");
  expect([texts.map((one) => one.text), texts.filter((one) => one.color === accent).map((one) => one.text)]).toEqual([["lens"], ["lens"]]);
  // A color or a tone on a picture is a fault that names the option, and turn= turns it.
  expect(useFault(parseExpression('use("eye", 150, 150, 120, color="red")'))).toBe("eye is a ready picture with its own colors, so it takes no color=");
  expect(useFault(parseExpression('use("eye", 150, 150, 120, tone=1)'))).toContain("tone= is not one");
  const [a, b] = (await compiled('use("rocket", 150, 150, 120, turn=30)')).commands[0].transform;
  expect(Math.round((Math.atan2(-b, a) * 180) / Math.PI)).toBe(30);
  // The host gives no entry whose file it cannot open, so its name is a miss: the repair draws it with shapes or an emoji.
  const plan = scene('use("eye", 150, 150, 120)'), step = (list) => compileStep({ text: plan, plan: null, read: false, previous: null, cap: 100000, entries: list });
  const missing = await withEntries(entries, () => step(entries.filter((entry) => entry.id !== "body.human.eye")));
  expect([missing.result.misses, missing.result.faults[0]]).toEqual([["eye"], 's1: the library has no "eye". Draw it with shapes, or with an emoji in a text shape']);
  expect((await withEntries(entries, () => step(entries))).result.faults).toEqual([]);
});

test("catalog: each picture entry has at most 40 segments, roles and tone steps only, and a label point inside its box for each part", () => {
  const steps = (layer) => [layer.tone, layer.outline, ...(layer.gradient ?? []).slice(0, 2)].filter((step) => step !== undefined);
  // A screen entry has no box: content/build.js checks its file with the compile (screens.test.js).
  for (const entry of entries.filter((one) => one.kind === "picture")) {
    const [w, h] = entry.box, parts = (entry.parts ?? []).map((part) => part.id);
    expect([entry.id, segmentsOfEntry(entry) <= SEGMENTS, Boolean(entry.file) !== Boolean(entry.layers)]).toEqual([entry.id, true, true]);
    // An entry with a picture file: its label points and its mark rings lie inside its box (I1, I3).
    if (entry.file) for (const part of entry.parts ?? []) {
      const [x, y] = part.label;
      expect([entry.id, part.id, part.ring > 0 && Math.abs(x) + part.ring <= w / 2 + 0.01 && Math.abs(y) + part.ring <= h / 2 + 0.01]).toEqual([entry.id, part.id, true]);
    }
    for (const layer of entry.layers ?? []) {
      expect([entry.id, Object.hasOwn(TONES, layer.role)]).toEqual([entry.id, true]);
      expect([entry.id, steps(layer).every((step) => Number.isInteger(step) && Math.abs(step) <= 3)]).toEqual([entry.id, true]);
      if (layer.part) expect([entry.id, layer.part, parts.includes(layer.part)]).toEqual([entry.id, layer.part, true]);
    }
    for (const part of entry.parts ?? []) {
      const [x, y] = part.label;
      expect([entry.id, part.id, Math.abs(x) <= w / 2 && Math.abs(y) <= h / 2, Boolean(part.names.ru && part.names.en)]).toEqual([entry.id, part.id, true, true]);
      if (entry.layers) expect([entry.id, part.id, entry.layers.some((layer) => layer.part === part.id)]).toEqual([entry.id, part.id, true]);
    }
    expect([entry.id, new Set(parts).size]).toEqual([entry.id, parts.length]);
  }
});

test("catalog: the base holds the 28 moved objects, 20 pictures and 8 vector entries, each with its short name", () => {
  expect([moved.length, moved.filter((entry) => entry.file).length, moved.filter((entry) => !entry.file).map((entry) => entry.id)]).toEqual([28, 20, ["chem.molecules.water_molecule",
    "math.figures.circle_radius", "math.figures.cone", "math.figures.coordinate_plane", "math.figures.cube", "math.figures.cylinder", "math.figures.right_triangle", "math.figures.square_grid"]]);
  expect(moved.every((entry) => entry.alias === entry.id.split(".")[2])).toBe(true);
});

test("catalog: the checks hold for 27 more objects", async () => {
  // 27 copies of the samples under other ids stand for the first set of round 2: each one compiles by its id.
  const pictures = entries.filter((entry) => entry.kind === "picture");
  const copies = Array.from({ length: 27 }, (_, index) => {
    const entry = pictures[index % pictures.length], name = `copy_${index}`;
    return { ...entry, id: `test.copies.${name}`, alias: undefined, names: { ru: [`копия ${index}`], en: [`copy ${index}`] } };
  });
  await withEntries([...entries, ...copies], async () => {
    // Three objects of a scene at a time: Alphy draws at most 32768 bytes and 512 path segments in one reply, so a scene holds a few objects.
    for (let index = 0; index < copies.length; index += 3) {
      const three = copies.slice(index, index + 3).map((entry, k) => `use("${entry.id}", ${60 + k * 90}, 150, 80)`);
      const { faults, leftOut } = await compiled(...three);
      expect([index, faults, leftOut]).toEqual([index, [], []]);
    }
  });
});
