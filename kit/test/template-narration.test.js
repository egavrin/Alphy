// Narration lines and the steps control of a template file (plan "one scene", Task 25, decisions 2 and 3): a narration line draws nothing, a
// line of the wrong kind or with no sentence end is left out with no fault, and a steps control starts at its answer step. The telling plan of
// 2026-12-02 (T5): the kit never cuts a line, and a walk past the caps of its listener is a fault of a new screen that keeps the line whole.

import { expect, test } from "bun:test";
import { compileAppFile, compileStep, previewStep } from "../src/compile.js";
import { WALKS } from "../src/form-base.js";
import { readFileSync } from "node:fs";
import { every } from "./helpers.js";

const FAZA = ['scene("Дыхание", lang="ru", palette="teal")', 'control = steps("Фаза", ["Вдох", "Выдох", "Пауза"], "Выдох")',
  's1 = circle(150, 110, $/v == "Вдох" ? 60 : 30, "accent")', 's2 = text(150, 30, $/v, "ink", 14)', 's3 = rect(0, 200, 300, 20, "muted", 0)'];
const SAY = ['say1 = "Сначала вдох: лёгкие растут."', 'say2 = "Потом выдох: они сжимаются."', 'say3 = "В паузе всё замирает."'];
const file = (lines) => lines.join("\n") + "\n";
/** The text with the line NAME in place of the line of that name. */
const put = (lines, name, line) => lines.map((one) => (one.startsWith(`${name} = `) ? line : one));
/** The choice of the expanded app: its start value and its options. */
const choiceOf = (result) => {
  const node = every(result.definition.ui).find((one) => one.action === "v_field");
  return { start: result.definition.initialState[node.bind.replace(/^\$\//, "")], options: node.options.map((option) => option.text) };
};
const SLIDER = ['scene("Рычаг", lang="ru")', 'control = slider("Плечо", 1, 10, 1, 5)', 's1 = rect(20, 100, $/v * 20, 10, "ink")', 'caption = "Длиннее плечо, меньше сила."'];
const CHOICE = ['scene("Корабль", lang="ru")', 'control = choice("Предмет", ["Корабль", "Гвоздь"])', 's1 = rect(0, 110, 300, 110, "water", 0, visible=$/v == "Корабль")',
  'caption = "Полый корабль плавает."'];
const PLANETS = ['items("Планеты", lang="ru")', 'control = steps("Планета", "Марс")', 'i1 = item("Земля", "З", "Наш дом.")', 'i2 = item("Марс", "М", "Красная планета.")',
  'i3 = item("Венера", "В", "Самая горячая.")'];

test("a steps scene starts at its answer step", async () => {
  const result = await compileAppFile(file([...FAZA, ...SAY]));
  expect([result.faults, result.leftOut]).toEqual([[], []]);
  expect(choiceOf(result)).toEqual({ start: "Выдох", options: ["Вдох", "Выдох", "Пауза"] });
});

test("the answer step is the last step by default", async () => {
  const result = await compileAppFile(file(put(FAZA, "control", 'control = steps("Фаза", ["Вдох", "Выдох", "Пауза"])')));
  expect(result.faults).toEqual([]);
  expect(choiceOf(result).start).toBe("Пауза");
});

test("the narration lines come last in kept", async () => {
  // The model wrote the narration before the last shape: the kept text puts it last.
  const result = await compileAppFile(file([...FAZA.slice(0, 4), ...SAY, FAZA[4]]));
  expect(result.faults).toEqual([]);
  const kept = result.kept.trim().split("\n");
  expect(kept.slice(-3)).toEqual(["Сначала вдох: лёгкие растут.", "Потом выдох: они сжимаются.", "В паузе всё замирает."].map((text, index) => `say${index + 1} = ${JSON.stringify(text)}`));
  expect(kept.at(-4)).toBe(FAZA[4]);
  // A sentence with a quote mark and a backslash comes back as a JSON string that the kit reads again.
  const quoted = await compileAppFile(file([...FAZA, 'say1 = "Скажи \\"вдох\\" и «выдох»."']));
  expect(quoted.kept.trim().split("\n").at(-1)).toBe(`say1 = ${JSON.stringify('Скажи "вдох" и «выдох».')}`);
  expect((await compileAppFile(quoted.kept)).kept).toBe(quoted.kept);
});

test("T5: the kit never cuts a narration line: a long line stays whole", async () => {
  const first = "Сначала вдох: воздух входит в лёгкие, и они растут.", text = `${first} ${"Потом идёт выдох, и воздух выходит наружу из лёгких сам".padEnd(150 - first.length - 2, "ш")}.`;
  expect([...text].length).toBe(150);
  const result = await compileAppFile(file([...FAZA, `say1 = "${text}"`]));
  expect([result.faults, result.leftOut]).toEqual([[], []]);
  expect(result.kept.trim().split("\n").at(-1)).toBe(`say1 = ${JSON.stringify(text)}`);
});

test("the build leaves out a narration line with no sentence end", async () => {
  const result = await compileAppFile(file([...FAZA, `say1 = "${"ш".repeat(130)}."`, 'say2 = "Потом выдох"', SAY[2]]));
  expect([result.faults, result.leftOut.sort()]).toEqual([[], ["say2"]]);
  expect(result.definition).not.toBeNull();
  expect(result.kept.trim().split("\n").slice(-2)).toEqual([`say1 = "${"ш".repeat(130)}."`, SAY[2]]);
});

/** A sentence of exactly length characters. */
const sentence = (length) => { const text = "Звено ведёт к следующему звену рассуждения ".repeat(8).slice(0, length - 1); return text.replace(/ $/, "а") + "."; };
/** A steps scene with count steps and a narration line of length characters for each step. */
const walk = (count, length) => {
  const steps = Array.from({ length: count }, (_, index) => `Шаг ${index + 1}`);
  return file(['scene("Цепочка", lang="ru", palette="teal")', `control = steps("Шаг", ${JSON.stringify(steps)})`, 's1 = circle(150, 150, 40, "accent")',
    's2 = text(150, 40, $/v, "ink", 14)', ...steps.map((_, index) => `say${index + 1} = ${JSON.stringify(sentence(length))}`)]);
};
const step = (text, listener, plan = null) => compileStep({ text, plan, read: true, previous: null, cap: 65536, listener });

test("T5: each listener has its walk: a count of steps and a length of a narration line", () => {
  expect(WALKS).toEqual({ child4: { steps: 8, say: 90 }, child7: { steps: 7, say: 110 }, teen: { steps: 6, say: 125 }, adult: { steps: 6, say: 140 } });
});

test("T5: a walk at the caps of its listener is clean, and each line stays whole", async () => {
  for (const [listener, { steps, say }] of Object.entries(WALKS)) {
    const { result } = await step(walk(steps, say), listener);
    expect([listener, result.faults, result.leftOut, result.definition === null]).toEqual([listener, [], [], false]);
    expect([listener, result.kept.split("\n").filter((line) => line.startsWith("say")).map((line) => [...JSON.parse(line.slice(line.indexOf("=") + 1))].length)])
      .toEqual([listener, Array(steps).fill(say)]);
  }
});

test("T5: a line or a step past the walk of the listener is a fault of the new screen, and the reply keeps it whole", async () => {
  for (const [listener, { steps, say }] of Object.entries(WALKS)) {
    const long = await step(walk(2, say + 1), listener);
    expect([listener, long.result.faults]).toEqual([listener, [1, 2].map((index) =>
      `say${index}: the line has ${say + 1} characters, and its cap for this listener is ${say}. Write it again as one sentence of at most ${say} characters: keep the link of the reasoning, and leave a detail out`)]);
    expect([listener, long.result.definition === null, long.result.leftOut, long.result.kept]).toEqual([listener, false, [], walk(2, say + 1)]);
    // A form takes at most 8 steps, so one step more than the walk of the listener is a fault of the walk only when the walk has fewer.
    if (steps < 8) {
      const many = await step(walk(steps + 1, say), listener);
      expect([listener, many.result.faults]).toEqual([listener, [`control: the walk has ${steps + 1} steps, and its cap for this listener is ${steps}. Join two steps into one, and keep each link of the reasoning`]]);
      expect([listener, many.result.leftOut, many.result.kept]).toEqual([listener, [], walk(steps + 1, say)]);
    }
  }
});

test("T5: a call with no listener, such as a data screen, checks the lines against BUDGET.say, and a preview and a change give no fault of a walk", async () => {
  const long = walk(8, 200);
  expect((await step(long, undefined)).result.faults).toEqual(Array.from({ length: 8 }, (_, index) =>
    `say${index + 1}: the line has 200 characters, and its cap for this listener is 110. Write it again as one sentence of at most 110 characters: keep the link of the reasoning, and leave a detail out`));
  expect((await step(walk(8, 110), undefined)).result.faults).toEqual([]);
  expect((await compileAppFile(long, null, false, false)).faults).toEqual([]);
  expect((await previewStep({ text: long, listener: "child4" })).kind).toBe("preview");
  const stored = { appFile: walk(8, 110), stateSchema: "{}", state: "{}" };
  expect((await compileStep({ text: 'say1 = "' + sentence(200).slice(0, -1) + '."', plan: walk(8, 110), read: true, previous: stored, cap: 65536, listener: "child4" }))
    .result.faults.filter((fault) => fault.includes("cap for this listener"))).toEqual([]);
});

test("T5: the repair reply writes the long line again, and a long repair keeps the reply as it is", async () => {
  const first = walk(3, 95), fixed = `say2 = ${JSON.stringify(sentence(90))}`;
  const repaired = await step(fixed, "child4", first);
  expect(repaired.result.faults).toEqual(["say1: the line has 95 characters, and its cap for this listener is 90. Write it again as one sentence of at most 90 characters: keep the link of the reasoning, and leave a detail out",
    "say3: the line has 95 characters, and its cap for this listener is 90. Write it again as one sentence of at most 90 characters: keep the link of the reasoning, and leave a detail out"]);
  expect(repaired.result.kept.split("\n").filter((line) => line.startsWith("say"))).toEqual([`say1 = ${JSON.stringify(sentence(95))}`, fixed, `say3 = ${JSON.stringify(sentence(95))}`]);
});

test("the build leaves out a narration line of the wrong kind", async () => {
  const steps = await compileAppFile(file([...FAZA, 'say = "Нажимай шаги."', SAY[0], 'say4 = "Четвёртого шага нет."']));
  expect([steps.faults, steps.leftOut.sort()]).toEqual([[], ["say", "say4"]]);
  const slider = await compileAppFile(file([...SLIDER, 'say1 = "Двигай плечо."', 'say = "Двигай плечо и смотри на силу."']));
  expect([slider.faults, slider.leftOut]).toEqual([[], ["say1"]]);
  // A narration line that is no text draws nothing and is left out too.
  const number = await compileAppFile(file([...SLIDER, "say = 5"]));
  expect([number.faults, number.leftOut]).toEqual([[], ["say"]]);
});

test("a choice and a slider take one say line", async () => {
  for (const lines of [CHOICE, SLIDER]) {
    const result = await compileAppFile(file([...lines, 'say = "Выбери и смотри на картинку."']));
    expect([result.faults, result.leftOut]).toEqual([[], []]);
    expect(result.kept.trim().split("\n").at(-1)).toBe('say = "Выбери и смотри на картинку."');
  }
});

test("a steps scene with no narration is clean", async () => {
  const result = await compileAppFile(file(FAZA));
  expect([result.faults, result.leftOut, result.kept]).toEqual([[], [], file(FAZA)]);
});

test("items take steps over their labels", async () => {
  const result = await compileAppFile(file([...PLANETS, 'say1 = "Это Земля."', 'say2 = "Это Марс."', 'say3 = "Это Венера."', 'say4 = "Лишний."']));
  expect([result.faults, result.leftOut]).toEqual([[], ["say4"]]);
  expect(choiceOf(result)).toEqual({ start: "Марс", options: ["Земля", "Марс", "Венера"] });
  const last = await compileAppFile(file(put(PLANETS, "control", 'control = steps("Планета")')));
  expect([last.faults, choiceOf(last).start]).toEqual([[], "Венера"]);
});

test("the merge puts a new narration line last and replaces one by name", async () => {
  const stored = await compileAppFile(file([...FAZA, SAY[0], SAY[1]])), previous = { appFile: stored.kept, stateSchema: JSON.stringify(stored.definition.stateSchema), state: JSON.stringify(stored.definition.initialState) };
  const changed = await compileStep({ text: ['say2 = "Затем выдох."', 'say3 = "И пауза."'].join("\n"), plan: stored.kept, read: true, previous, cap: 65536 });
  expect(changed.result.faults).toEqual([]);
  expect(changed.result.kept.trim().split("\n").slice(-3)).toEqual([SAY[0], 'say2 = "Затем выдох."', 'say3 = "И пауза."']);
});

test("T5: the walk fixtures of the stage fit test are at the caps of a small child and of an adult, and compile clean", async () => {
  for (const [name, listener, count] of [["steps8-caps", "child4", 8], ["steps-caps140", "adult", 6]]) {
    const text = readFileSync(new URL(`./fixtures/template/${name}.plan`, import.meta.url), "utf8"), { result } = await step(text, listener);
    expect([name, result.faults, result.leftOut, result.kept]).toEqual([name, [], [], text]);
    const says = text.split("\n").filter((line) => line.startsWith("say")).map((line) => [...JSON.parse(line.slice(line.indexOf("=") + 1))].length);
    expect([name, says]).toEqual([name, Array(count).fill(WALKS[listener].say)]);
    expect([name, WALKS[listener].steps]).toEqual([name, count]);
  }
});
