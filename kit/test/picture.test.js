// The template picture (docs/superpowers/specs/2026-11-30-svg-pictures-design.md, sections 4 and 5, S3, S4, S5, and S6): an SVG block in a
// template file, drawn by the reader of the kit (svg.js) through the commands of the app, with the steps of its control.

import { expect, test } from "bun:test";
import { existsSync, readFileSync, readdirSync } from "node:fs";
import { compileAppFile, previewStep } from "../src/compile.js";
import { dataOf } from "../src/emit.js";
import { budgetOf, LIMITS } from "../src/draw.js";
import { readSvg } from "../src/svg.js";
import { mergeTemplate, readTemplate } from "../src/template.js";
import { every, flat, press, valueAt } from "./helpers.js";
import { frameFaults } from "./frame-check.js";

const svgFixture = (name) => readFileSync(new URL(`./fixtures/svg/${name}.svg`, import.meta.url), "utf8");
const FIXTURES = ["dryer", "teeth", "fridge", "gun", "llm"];
/** A picture file of an SVG text with no control and a caption. */
const pictureOf = (svg, title = "Как работает фен") => `picture(${JSON.stringify(title)}, lang="ru")\n${svg.trim()}\ncaption = "Воздух греется и выходит наружу."\n`;
const commands = (frame) => Object.values(frame.drawing).flatMap((surface) => surface.commands);
const readCommands = (svg) => readSvg(svg).chunks.flatMap((chunk) => chunk.commands);

const STEPS = [
  'picture("Как работает фен", lang="ru")',
  'control = steps("Этап", ["Воздух", "Нагрев", "Поток"], "Нагрев")',
  '<svg viewBox="0 0 300 300">',
  "<desc>Фен: воздух входит, греется и выходит потоком.</desc>",
  '<rect x="40" y="110" width="180" height="80" rx="20" fill="#4C8DF6"/>',
  '<g data-step="1">',
  '<path d="M10 150 L40 150" stroke="#1E2B28" stroke-width="3"/>',
  "</g>",
  '<g data-step="2">',
  '<path d="M90 130 L110 170 L130 130" fill="none" stroke="#E4572E" stroke-width="3"/>',
  "</g>",
  '<g data-from="3">',
  '<path d="M220 150 L290 150" stroke="#E4572E" stroke-width="4"/>',
  '<text x="255" y="135" text-anchor="middle" font-size="14">Поток</text>',
  "</g>",
  '<circle cx="70" cy="150" r="14" fill="#FFFDF8"/>',
  "</svg>",
  'say1 = "Холодный воздух входит сзади."',
  'say2 = "Спираль нагревает воздух."',
  'say3 = "Горячий поток выходит спереди."',
].join("\n") + "\n";

test("a picture file reads its SVG block as one line, keeps it whole, and draws the commands of the reader", async () => {
  const text = pictureOf(svgFixture("dryer")), read = readTemplate(text);
  expect(read.faults).toEqual([]);
  expect(read.lines.map((line) => line.name)).toEqual(["picture", "svg", "caption"]);
  const result = await compileAppFile(text);
  expect(result.faults).toEqual([]);
  // The stored text keeps the block line by line, so a change reads it again the same way.
  expect(result.kept.split("\n").filter((line) => line.trim().startsWith("<")).length).toBeGreaterThan(20);
  expect(readTemplate(result.kept).lines.map((line) => line.name)).toEqual(["picture", "svg", "caption"]);
  // The run-time draws exactly the commands of the reader: one renderer, and no SVG in the source.
  expect(commands(result.frame)).toEqual(readCommands(svgFixture("dryer")));
  expect(result.definition.source).not.toContain("<svg");
  expect(every(result.frame.ui).filter((node) => node.type === "text").map((node) => node.text)).toEqual(["Воздух греется и выходит наружу."]);
});

test("the packed commands keep each text of a picture, also one with quotes, a backslash, and letters of each language", async () => {
  const texts = [`It's "hot"`, "a\\b\\", "Жар ☀ 熱"], svg = ['<svg viewBox="0 0 300 300">', ...texts.map((text, index) => `<text x="10" y="${30 + 30 * index}">${text.replace(/"/g, "&quot;")}</text>`),
    '<path d="M0 0 L-5.5 1e2 C1 2 3 4 5 6 Q1 1 2 2 Z" fill="#F0A14A"/>', "</svg>"].join("\n");
  const result = await compileAppFile(pictureOf(svg));
  expect(result.faults).toEqual([]);
  expect(commands(result.frame)).toEqual(readCommands(svg));
  expect(commands(result.frame).filter((command) => command.type === "text").map((command) => command.text)).toEqual(texts);
});

test("the control of a picture is steps only, and the picture keeps no slider and no play line", () => {
  const slider = readTemplate(STEPS.replace(/^control = .*$/m, 'control = slider("Сила", 0, 10, 1, 5)'));
  expect(slider.faults.some((fault) => fault.startsWith("control: "))).toBe(true);
  expect(readTemplate(STEPS.replace("</svg>\n", '</svg>\nplay = play("Ход", 0, 1, 4)\n')).faults.some((fault) => fault.startsWith("play: "))).toBe(true);
});

test("svg S4: data-step shows a group at its step only, data-from from its step on, and an element outside a group at each step", async () => {
  const result = await compileAppFile(STEPS);
  expect(result.faults).toEqual([]);
  const app = dataOf(result.definition), choice = every(result.definition.ui).find((node) => node.type === "singleChoice");
  expect(choice.options.map((option) => option.text)).toEqual(["Воздух", "Нагрев", "Поток"]);
  const at = (step) => {
    const reply = press(result.definition.initialState, app, choice.action, step);
    return Object.values(reply.surfaces).flatMap((surface) => surface.commands).map((command) => command.type + (command.text ? `:${command.text}` : ""));
  };
  // The pale disk at the end has its faint rim (svg.js RIM), an arc after the disk.
  expect(at("Воздух")).toEqual(["roundRect", "path", "circle", "arc"]);
  expect(at("Нагрев")).toEqual(["roundRect", "path", "circle", "arc"]);
  expect(at("Поток")).toEqual(["roundRect", "path", "text:Поток", "circle", "arc"]);
  // The stored start is the answer step (decision 3), and the caption is the narration of the step (the walk of scene).
  const caption = every(result.frame.ui).find((node) => node.type === "text").bind;
  expect(valueAt(press(result.definition.initialState, app, choice.action, "Нагрев").state, caption)).toBe("Спираль нагревает воздух.");
  expect(Object.values(result.definition.initialState).filter((value) => typeof value === "string")).toContain("Нагрев");
  // The frame of the stage starts at step 1, because the voice walks the steps from there (Alpha 52, K3).
  expect(commands(result.frame)).toEqual(Object.values(press(result.definition.initialState, app, choice.action, "Воздух").surfaces).flatMap((surface) => surface.commands));
  expect(valueAt(result.frame.state, caption)).toBe("Холодный воздух входит сзади.");
  // A step past the count of steps never shows, and with no control each group shows.
  const late = await compileAppFile(STEPS.replace('<g data-from="3">', '<g data-step="4">'));
  expect(press(late.definition.initialState, dataOf(late.definition), choice.action, "Поток").surfaces).toBeDefined();
  expect(Object.values(press(late.definition.initialState, dataOf(late.definition), choice.action, "Поток").surfaces).flatMap((surface) => surface.commands).map((command) => command.type))
    .toEqual(["roundRect", "circle", "arc"]);
  const plain = await compileAppFile(STEPS.replace(/^control = .*\n/m, "").replace(/^say\d = .*\n/gm, "").replace("</svg>\n", '</svg>\ncaption = "Фен греет воздух."\n'));
  expect(plain.faults).toEqual([]);
  expect(commands(plain.frame).map((command) => command.type)).toEqual(["roundRect", "path", "path", "path", "text", "circle", "arc"]);
});

test("a picture with fewer than three drawn elements is a fault of the plan, and one with none is a fault of its line", async () => {
  const two = pictureOf('<svg viewBox="0 0 300 300">\n<rect x="0" y="0" width="10" height="10" fill="#000000"/>\n<circle cx="5" cy="5" r="5" fill="#ff0000"/>\n<script>x</script>\n</svg>');
  const result = await compileAppFile(two);
  expect(result.definition).toBeNull();
  expect(result.faults).toContain("picture: the picture needs at least 3 drawn elements");
  const none = readTemplate(pictureOf('<svg viewBox="0 0 300 300">\n<desc>Пусто.</desc>\n</svg>'));
  expect(none.faults).toEqual(["svg: the picture has no element that draws. Write one element on each line: rect, circle, ellipse, line, polyline, polygon, path, or text"]);
});

test("a change reply with a new SVG block replaces the stored block whole, and a reply of other lines keeps it", () => {
  const stored = pictureOf(svgFixture("dryer")), fresh = '<svg viewBox="0 0 300 300">\n<circle cx="150" cy="150" r="40" fill="#F0A14A"/>\n</svg>';
  const merged = mergeTemplate(stored, `${fresh}\n`);
  expect(merged).toContain(fresh);
  expect(merged).not.toContain("Вентилятор");
  expect(merged.split("\n").filter((line) => line.startsWith("<svg"))).toHaveLength(1);
  const caption = mergeTemplate(stored, 'caption = "Другая подпись."\n');
  expect(caption).toContain("Вентилятор");
  expect(caption).toContain('caption = "Другая подпись."');
});

test("svg S5: a picture keeps the colors of its fills in both themes, and its labels and lines in the ink or the accent take their roles", async () => {
  const text = pictureOf(['<svg viewBox="0 0 300 300">', '<rect x="0" y="0" width="300" height="300" fill="#FBF5EC"/>', '<rect x="10" y="10" width="120" height="60" rx="12" fill="#FFFDF8" stroke="#EBDFCC"/>',
    '<text x="70" y="45" text-anchor="middle" fill="#1E2B28">Вход</text>', '<rect x="150" y="10" width="120" height="60" rx="12" fill="#F0A14A"/>',
    '<text x="210" y="45" text-anchor="middle" fill="#1E2B28">Тепло</text>', '<rect x="10" y="100" width="120" height="60" rx="12" fill="#0E6B5B"/>',
    '<text x="70" y="135" text-anchor="middle" fill="#FFFFFF">Выход</text>', '<text x="150" y="250" text-anchor="middle">Подпись</text>', "</svg>"].join("\n"));
  const result = await compileAppFile(text), colors = commands(result.frame).map((command) => [command.type, command.text ?? "", command.color]);
  expect(colors).toEqual([["roundRect", "", "#fffdf8"], ["path", "", "#ebdfcc"], ["text", "Вход", "default"], ["roundRect", "", "#f0a14a"], ["text", "Тепло", "default"],
    ["roundRect", "", "#0e6b5b"], ["text", "Выход", "#ffffff"], ["text", "Подпись", "default"]]);
  // The host draws a picture as it is: its surface style is flat (ready.js FORMS, SurfaceStyle.kt).
  expect(result.definition.surfaces.map((surface) => surface.style)).toEqual(["flat"]);
});

test("svg S5: in the teeth fixture the cream of the tooth keeps its hex, its labels take the ink role, and its dots keep their hex", () => {
  const list = flat(readCommands(svgFixture("teeth"))), tooth = list.find((command) => command.gradient?.stops[0].color === "#fffdf8" && command.type === "path");
  expect(tooth.gradient.stops.map((stop) => stop.color)).toEqual(["#fffdf8", "#b9dcd3"]);
  expect(list.filter((command) => command.type === "text").map((command) => [command.text, command.color]))
    .toEqual([["Щётка", "default"], ["Налёт", "default"], ["Эмаль", "default"], ["Меньше налёта — здоровее зубы", "accent"]]);
  expect(list.filter((command) => command.type === "circle").map((command) => command.color)).toEqual(["#f0a14a", "#f0a14a", "#0e6b5b", "#0e6b5b", "#0e6b5b"]);
});

test("svg S3: a reply that arrives byte by byte draws more with each finished line, never less, and ends as the whole compile", async () => {
  const reply = STEPS.replace(/^control = .*\n/m, "").replace(/^say\d = .*\n/gm, "").replace(/<g data-(?:step|from)="\d">\n|<\/g>\n/g, "").replace("</svg>\n", '</svg>\ncaption = "Фен греет воздух."\n');
  const bytes = Buffer.from(reply), counts = [];
  let last = 0;
  for (let end = 1; end <= bytes.length; end++) {
    // shortcut: a prefix that cuts a letter of two bytes is no text of the host, which sends whole lines; such a prefix is skipped.
    if (end < bytes.length && (bytes[end] & 0xc0) === 0x80) continue;
    const step = await previewStep({ text: bytes.subarray(0, end).toString("utf8") }), count = step.kind === "preview" ? commands(step.frame).length : 0;
    expect(count).toBeGreaterThanOrEqual(last);
    last = count;
    if (bytes[end - 1] === 0x0a) counts.push(count);
  }
  // After each finished line of an element, the frame holds the commands of the elements so far.
  const lines = reply.split("\n").slice(0, -1);
  lines.forEach((line, index) => {
    const svg = lines.slice(1, index + 1).filter((one) => one.startsWith("<")).join("\n");
    expect([index, counts[index]]).toEqual([index, svg ? readCommands(svg).length : 0]);
  });
  expect(commands((await compileAppFile(reply)).frame)).toEqual(commands((await previewStep({ text: reply })).frame));
});

test("svg S6: each picture fixture compiles inside the limits of a reply and the cap of a source, with each command as the app takes it", async () => {
  for (const name of FIXTURES) {
    const svg = svgFixture(name), result = await compileAppFile(pictureOf(svg));
    expect([name, result.faults]).toEqual([name, []]);
    const drawn = commands(result.frame), budget = budgetOf([["p", drawn]]);
    for (const [unit, limit] of Object.entries(LIMITS)) expect([name, unit, budget[unit] <= limit]).toEqual([name, unit, true]);
    expect([name, frameFaults(drawn)]).toEqual([name, []]);
    expect([name, readSvg(svg).dropped]).toEqual([name, {}]);
  }
});

test("the frame check refuses a point past 8192 after the transforms of its groups, as the app does", () => {
  const rect = { type: "rect", x: 100, y: 0, width: 1, height: 1, color: "default" }, gradient = { type: "radial", x: 0, y: 0, radius: 2000, stops: [{ offset: 0, color: "accent" }, { offset: 1, color: "muted" }] };
  expect(frameFaults([{ type: "group", transform: [80, 0, 0, 80, 0, 0], children: [rect] }])).toEqual([]);
  expect(frameFaults([{ type: "group", transform: [90, 0, 0, 90, 0, 0], children: [{ type: "group", transform: [1, 0, 0, 1, 0, 0], children: [rect] }] }]).length).toBe(1);
  expect(frameFaults([{ type: "group", transform: [5, 0, 0, 5, 0, 0], children: [{ type: "circle", x: 0, y: 0, radius: 1, gradient }] }]).length).toBe(1);
});

// The replies of the experiments stay outside Git: set SVG_REPLIES to the folder that holds the folders svg-exp*.
const REPLIES = process.env.SVG_REPLIES;
test.skipIf(!REPLIES || !existsSync(REPLIES))("svg S6: each saved reply of the experiments gives commands inside the limits, and the dropped items are listed", async () => {
  const dropped = {};
  let count = 0;
  for (const dir of readdirSync(REPLIES).filter((one) => one.startsWith("svg-exp") && !one.endsWith(".json"))) {
    for (const file of readdirSync(`${REPLIES}/${dir}`).filter((one) => one.endsWith(".svg"))) {
      const svg = readFileSync(`${REPLIES}/${dir}/${file}`, "utf8"), read = readSvg(svg), drawn = read.chunks.flatMap((chunk) => chunk.commands), budget = budgetOf([["p", drawn]]);
      for (const [unit, limit] of Object.entries(LIMITS)) expect([dir, file, unit, budget[unit] <= limit]).toEqual([dir, file, unit, true]);
      expect([dir, file, frameFaults(drawn)]).toEqual([dir, file, []]);
      expect([dir, file, read.drawn >= 3]).toEqual([dir, file, true]);
      for (const [key, value] of Object.entries(read.dropped)) dropped[key] = (dropped[key] ?? 0) + value;
      count++;
    }
  }
  console.log(`svg S6: ${count} replies, dropped ${JSON.stringify(dropped)}`);
  expect(count).toBeGreaterThan(100);
});
