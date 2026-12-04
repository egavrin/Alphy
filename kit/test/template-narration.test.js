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
const sentence = (length) => { const text = "Звено ведёт к следующему звену рассуждения ".repeat(12).slice(0, length - 1); return text.replace(/ $/, "а") + "."; };
/** A line of count sentences and length characters in all. */
const said = (length, count = 1) => {
  const each = Math.floor((length - count + 1) / count);
  return Array.from({ length: count }, (_, index) => sentence(index < count - 1 ? each : length - (count - 1) * (each + 1))).join(" ");
};
/** The line of a step with its first sentence turned into a question of the same length: the one teaching question of a child walk (G3). */
const asking = (line) => line.replace(".", "?");
/**
 * A steps scene with count steps and a narration line of length characters and count sentences for each step. A walk of lines of 2 or more
 * sentences asks its one question in the first sentence of step 2, and its lines are alike, so the last step repeats the key thought (G3, G6).
 */
const walk = (count, length, sentences = 1) => {
  const steps = Array.from({ length: count }, (_, index) => `Шаг ${index + 1}`);
  const line = (index) => (index === 1 && sentences > 1 ? asking(said(length, sentences)) : said(length, sentences));
  return file(['scene("Цепочка", lang="ru", palette="teal")', `control = steps("Шаг", ${JSON.stringify(steps)})`, 's1 = circle(150, 150, 40, "accent")',
    's2 = text(150, 40, $/v, "ink", 14)', ...steps.map((_, index) => `say${index + 1} = ${JSON.stringify(line(index))}`)]);
};
/** The sentences of a step of the listener: 4 for a small child, 3 for a child of 7 to 10, and 1 for a teenager and an adult (the longer telling of 2026-12-04). */
const shape = (listener) => WALKS[listener]?.sentences ?? 1;
/** The repair text of a line past the cap of its listener: a child line keeps its sentences (T4). */
const over = (name, length, listener) => {
  const { say, sentences } = WALKS[listener] ?? { say: 110 };
  return `${name}: the line has ${length} characters, and its cap for this listener is ${say}. Write it again as ${sentences ? `${sentences} short sentences of at most ${say} characters in all` : `one sentence of at most ${say} characters`}: keep the link of the reasoning, and leave a detail out`;
};
/** The fault of a child walk of a how or why screen with no question (G3 of 2026-12-04). */
const NO_QUESTION = "say1: the walk has no question, and this listener gets one question that the next sentence answers. " +
  "After the plain words of a link, write one sentence of a step as a question about the cause, and answer it in the next sentence";
const step = (text, listener, plan = null) => compileStep({ text, plan, read: true, previous: null, cap: 65536, listener });

test("T5: each listener has its walk: a count of steps and a length of a narration line", () => {
  // The longer telling of 2026-12-04 (T4): the caps of a child line are the caps that the accepted examples were told (their longest line had 225 characters).
  expect(WALKS).toEqual({ child4: { steps: 8, say: 420, sentences: 4, least: 3, questions: 1, repeat: true }, child7: { steps: 7, say: 340, sentences: 3, questions: 1, repeat: true }, teen: { steps: 6, say: 125 }, adult: { steps: 6, say: 140 } });
});

test("T5: a walk at the caps of its listener is clean, and each line stays whole", async () => {
  for (const [listener, { steps, say }] of Object.entries(WALKS)) {
    const { result } = await step(walk(steps, say, shape(listener)), listener);
    expect([listener, result.faults, result.leftOut, result.definition === null]).toEqual([listener, [], [], false]);
    expect([listener, result.kept.split("\n").filter((line) => line.startsWith("say")).map((line) => [...JSON.parse(line.slice(line.indexOf("=") + 1))].length)])
      .toEqual([listener, Array(steps).fill(say)]);
  }
});

test("T5: a line or a step past the walk of the listener is a fault of the new screen, and the reply keeps it whole", async () => {
  for (const [listener, { steps, say }] of Object.entries(WALKS)) {
    const long = await step(walk(2, say + 1, shape(listener)), listener);
    expect([listener, long.result.faults]).toEqual([listener, [1, 2].map((index) => over(`say${index}`, say + 1, listener))]);
    expect([listener, long.result.definition === null, long.result.leftOut, long.result.kept]).toEqual([listener, false, [], walk(2, say + 1, shape(listener))]);
    // A form takes at most 8 steps, so one step more than the walk of the listener is a fault of the walk only when the walk has fewer.
    if (steps < 8) {
      const many = await step(walk(steps + 1, say, shape(listener)), listener);
      expect([listener, many.result.faults]).toEqual([listener, [`control: the walk has ${steps + 1} steps, and its cap for this listener is ${steps}. Join two steps into one, and keep each link of the reasoning`]]);
      expect([listener, many.result.leftOut, many.result.kept]).toEqual([listener, [], walk(steps + 1, say, shape(listener))]);
    }
  }
});

test("T5: a call with no listener, such as a data screen, checks the lines against BUDGET.say, and a preview and a change give no fault of a walk", async () => {
  const long = walk(8, 200);
  expect((await step(long, undefined)).result.faults).toEqual(Array.from({ length: 8 }, (_, index) =>
    over(`say${index + 1}`, 200, undefined)));
  expect((await step(walk(8, 110), undefined)).result.faults).toEqual([]);
  expect((await compileAppFile(long, null, false, false)).faults).toEqual([]);
  expect((await previewStep({ text: long, listener: "child4" })).kind).toBe("preview");
  const stored = { appFile: walk(8, 110), stateSchema: "{}", state: "{}" };
  expect((await compileStep({ text: 'say1 = "' + sentence(200).slice(0, -1) + '."', plan: walk(8, 110), read: true, previous: stored, cap: 65536, listener: "child4" }))
    .result.faults.filter((fault) => fault.includes("cap for this listener"))).toEqual([]);
});

test("T5: the repair reply writes the long line again, and a long repair keeps the reply as it is", async () => {
  const first = walk(3, 425, 4), fixed = `say1 = ${JSON.stringify(said(400, 4))}`;
  const repaired = await step(fixed, "child4", first);
  expect(repaired.result.faults).toEqual([over("say2", 425, "child4"), over("say3", 425, "child4")]);
  expect(repaired.result.kept.split("\n").filter((line) => line.startsWith("say"))).toEqual([fixed, `say2 = ${JSON.stringify(asking(said(425, 4)))}`, `say3 = ${JSON.stringify(said(425, 4))}`]);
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
    // A child line has the sentences of its listener (T1), and its first sentence, the caption of its step, is at the caption cap 110 (T5).
    const text = readFileSync(new URL(`./fixtures/template/${name}.plan`, import.meta.url), "utf8"), { result } = await step(text, listener);
    expect([name, result.faults, result.leftOut, result.kept]).toEqual([name, [], [], text]);
    const says = text.split("\n").filter((line) => line.startsWith("say")).map((line) => [...JSON.parse(line.slice(line.indexOf("=") + 1))].length);
    expect([name, says]).toEqual([name, Array(count).fill(WALKS[listener].say)]);
    expect([name, WALKS[listener].steps]).toEqual([name, count]);
    const lines = text.split("\n").filter((line) => line.startsWith("say")).map((line) => JSON.parse(line.slice(line.indexOf("=") + 1)));
    // The child walk asks its one question in the first sentence of step 2 (G3).
    expect([name, lines.map((line) => line.split(/(?<=[.?]) /u).length)]).toEqual([name, Array(count).fill(shape(listener))]);
    if (listener === "child4") expect([name, lines.map((line) => [...line.split(/(?<=[.?]) /u)[0]].length)]).toEqual([name, Array(count).fill(110)]);
  }
});

// The longer telling of 2026-12-04.
test("T1: a 4-sentence child4 line passes the walk check, and a line of fewer than 3 sentences gets a repair that asks for the full shape", async () => {
  expect((await step(walk(4, 225, 4), "child4")).result.faults).toEqual([]);
  expect((await step(walk(4, 160, 3), "child4")).result.faults).toEqual([]);
  const short = await step(walk(4, 80, 1), "child4"), faultOf = (index, count) => `say${index}: the line has ${count} ${count === 1 ? "sentence" : "sentences"}, and a step for this listener is 4 short sentences, ` +
    "never fewer than 3. Write it again as 4 short sentences: one says the link of the reasoning, and each other one adds a new thought or one more concrete detail of the picture";
  // A walk of one-sentence steps is not in the shape of a child telling: it gets the floor, and no question or repeat check (G3).
  expect(short.result.faults).toEqual([1, 2, 3, 4].map((index) => faultOf(index, 1)));
  // The fault never takes a line: a reply that the repair does not fix stays as it is, and the voice says each line whole.
  expect([short.result.leftOut, short.result.kept]).toEqual([[], walk(4, 80, 1)]);
  expect((await step(walk(4, 160, 2), "child4")).result.faults).toEqual([1, 2, 3, 4].map((index) => faultOf(index, 2)));
  // Implementation choice: the floor is for a small child only, so a child of 7 to 10, a teenager, and an adult get no fault for one sentence.
  for (const listener of ["child7", "teen", "adult"]) expect([listener, (await step(walk(4, 100, 1), listener)).result.faults]).toEqual([listener, []]);
  // A choice or a slider takes one say line, not a step of a walk: it gets no floor and no question check, only the length cap.
  for (const lines of [CHOICE, SLIDER]) expect((await step(file([...lines.slice(0, -1), 'say = "Полый корабль плавает?"']), "child4")).result.faults).toEqual([]);
});

test("T5: the caption under the picture is the first sentence of the line of the present step, and the voice keeps the whole line", async () => {
  const lines = ["Представь лужу во дворе.", "Солнце греет её весь день.", "Вода в ней становится тёплой.", "Вечером лужа почти пропала."];
  const text = file([...FAZA, `say1 = ${JSON.stringify(lines.join(" "))}`, 'say2 = "Потом выдох. Они сжимаются. Воздух уходит. Грудь опускается."', 'say3 = "В паузе всё замирает."']);
  const { result } = await step(text, "child4");
  // The frame of a new walk starts at step 1 (Alpha 52, K3).
  expect(result.frame.state.d.caption_view_text).toBe(lines[0]);
  expect(result.kept).toContain(`say1 = ${JSON.stringify(lines.join(" "))}`);
  // A one-sentence line keeps its whole sentence as the caption, also past the caption cap: the present cut rule gives a lone sentence whole.
  const long = `${"Длинное предложение без конца ".repeat(5).trim()}.`;
  expect((await compileAppFile(file([...FAZA, `say1 = ${JSON.stringify(long)}`]))).frame.state.d.caption_view_text).toBe(long);
});

test("T6: a step name past its cap after the repair keeps the walk: the kit cuts the name at a word in each line that names it", async () => {
  // The sky screen of the examples: a picture whose steps are past the cap 12 of 5 or more steps, with its walk by data-step.
  const svg = ['<svg viewBox="0 0 300 300">', '<circle cx="45" cy="145" r="25" fill="#F0A14A"/>', '<path d="M72 145 H137" stroke="#F0A14A" stroke-width="10"/>',
    '<circle cx="150" cy="145" r="9" fill="#EBDFCC"/>', '<path d="M160 145 H226" stroke="#F0A14A" stroke-width="7"/>', '<circle cx="245" cy="218" r="9" fill="#1E2B28"/>',
    '<text x="20" y="99" font-size="14" fill="#1E2B28">солнце</text>', '<text x="122" y="70" font-size="14" fill="#1E2B28">воздух</text>',
    ...[1, 2, 3, 4, 5].map((index) => `<g data-step="${index}">\n<circle cx="${40 * index}" cy="60" r="12" fill="#4C8DF6"/>\n</g>`), "</svg>"];
  const names = ["Свет солнца", "Цвета света", "Воздух", "Синий свет", "Свет со всех сторон"], says = names.map((_, index) => (index === 1 ? asking(said(200, 4)) : said(200, 4)));
  const picture = file(['picture("Почему небо голубое", lang="ru", palette="blue")', `control = steps("Шаг", ${JSON.stringify(names)}, "Свет со всех сторон")`, ...svg,
    ...says.map((line, index) => `say${index + 1} = ${JSON.stringify(line)}`)]);
  for (const listener of ["child4", "adult"]) {
    const { result } = await step(picture, listener);
    // The fault stays for the one repair call, and the control and each narration line stay.
    expect([listener, result.faults.filter((fault) => fault.startsWith("control:"))]).toEqual([listener, ["control: step 5 has 19 characters, and its cap is 12. Write it shorter"]]);
    expect([listener, result.leftOut]).toEqual([listener, []]);
    expect(result.kept).toContain('control = steps("Шаг", ["Свет солнца","Цвета света","Воздух","Синий свет","Свет со…"], "Свет со…")');
    expect([listener, result.kept.split("\n").filter((line) => line.startsWith("say")).length]).toEqual([listener, 5]);
  }
  // A scene: each line that compares $/v with a long name compares with the cut name, so its shape still shows at its step.
  const scene = file(['scene("Почему зимой холодно", lang="ru", palette="blue")', 'control = steps("Шаг", ["Наклон", "Низкое солнце", "Слабее греет", "Длинная ночь", "Холод"], "Холод")',
    's1 = circle(57, 65, 29, "sun")', 's2 = use("ring", 195, 159, 42, visible=$/v == "Низкое солнце")', 's3 = text(150, 280, "Земля", "ink", 15)',
    ...[1, 2, 3, 4, 5].map((index) => `say${index} = ${JSON.stringify(index === 2 ? asking(said(160, 4)) : said(160, 4))}`)]);
  const { result } = await step(scene, "child4");
  expect([result.faults, result.leftOut]).toEqual([["control: step 2 has 13 characters, and its cap is 12. Write it shorter, or keep at most 4 steps: their cap is 16"], []]);
  expect(result.kept).toContain('control = steps("Шаг", ["Наклон", "Низкое…", "Слабее греет", "Длинная ночь", "Холод"], "Холод")');
  expect(result.kept).toContain('s2 = use("ring", 195, 159, 42, visible=$/v == "Низкое…")');
  // Two names that would cut to one name keep the present rule: the control is left out with its fault.
  const same = scene.replace('"Наклон", "Низкое солнце"', '"Низкое облако", "Низкое солнце"');
  expect((await step(same, "child4")).result.leftOut).toContain("control");
});

// The telling research of 2026-12-04 (F): a child hears at most one teaching question, never as the first sentence of the walk and never as
// its last, so the next sentence always answers it. The fault never takes a line, and the one repair call writes the question again.
test("F: one self-answered question passes, and a second question, a question at the start, or a question with no answer after it gets the repair", async () => {
  const lines = (...texts) => file([...FAZA, ...texts.map((text, index) => `say${index + 1} = ${JSON.stringify(text)}`)]);
  const plain = "Вода греется в чайнике. Она бежит вверх. Пар летит к окну. Окно мокнет.";
  const asked = "Вода греется в чайнике. Куда она уходит? Она поднимается паром. Пар летит к окну.";
  // A question as the last sentence of a line is answered by the first sentence of the next step.
  const atEnd = "Вода греется в чайнике. Она бежит вверх. Пар летит к окну. Что с ним будет?";
  const second = "say3: the walk has 2 questions, and this listener gets at most one, which the next sentence answers. Write this question again as a plain sentence";
  for (const listener of ["child4", "child7"]) {
    for (const text of [lines(plain, asked, plain), lines(atEnd, plain, plain)]) expect([listener, (await step(text, listener)).result.faults]).toEqual([listener, []]);
    const two = await step(lines(plain, asked, asked), listener);
    expect([listener, two.result.faults]).toEqual([listener, [second]]);
    expect([listener, two.result.leftOut, two.result.kept]).toEqual([listener, [], lines(plain, asked, asked)]);
    expect([listener, (await step(lines("Куда уходит вода? Она греется. Пар летит к окну. Окно мокнет.", plain, plain), listener)).result.faults])
      .toEqual([listener, ["say1: the walk starts with a question. Start with the link of the reasoning, and write the question again as a plain sentence"]]);
    expect([listener, (await step(lines(plain, plain, atEnd), listener)).result.faults])
      .toEqual([listener, ["say3: the last sentence of the walk is a question with no answer after it. Write it again as a plain sentence that ties the end of the chain to the first picture"]]);
  }
  // Implementation choice: a teenager and an adult have no question in their rules, and the kit has no question check for them.
  for (const listener of ["teen", "adult"]) expect([listener, (await step(lines("Куда уходит вода?", "Что дальше?", "Как?"), listener)).result.faults]).toEqual([listener, []]);
});

// The telling rules of 2026-12-04, round 3: a child walk of a how or why screen asks exactly one question (G3), its last step says the key
// thought again in the same words (G6), and a diagram that walks its parts with narration gets the floor and the question limits (G9).
test("G3, G6, G9: a child walk needs one question and a repeat in the same words, and a diagram with narration gets the floor and the question limits", async () => {
  const lines = (...texts) => file([...FAZA, ...texts.map((text, index) => `say${index + 1} = ${JSON.stringify(text)}`)]);
  const plain = "Вода греется в чайнике. Она бежит вверх. Пар летит к окну. Окно мокнет.";
  const asked = "Вода греется в чайнике. Куда она уходит? Она поднимается паром. Пар летит к окну.";
  const other = "Солнце светит ярко. Птицы поют громко. Дети бегут домой. Наступает вечер.";
  const unsaid = "say3: the last step says no key thought again in the same words. Say the key thought of the walk again in one sentence, " +
    "with the same words as the sentence that said it first, not in other words";
  for (const listener of ["child4", "child7"]) {
    expect([listener, (await step(lines(plain, plain, plain), listener)).result.faults]).toEqual([listener, [NO_QUESTION]]);
    expect([listener, (await step(lines(plain, asked, other), listener)).result.faults]).toEqual([listener, [unsaid]]);
    // The faults never take a line.
    expect([listener, (await step(lines(plain, asked, other), listener)).result.kept]).toEqual([listener, lines(plain, asked, other)]);
  }
  for (const listener of ["teen", "adult"]) expect([listener, (await step(lines("Вода греется.", "Пар летит.", "Окно мокнет."), listener)).result.faults]).toEqual([listener, []]);
  const diagram = (...texts) => file(['scene("Гриб", lang="ru", palette="teal")', 'control = parts("Часть", [part("шляпка", 150, 60), part("ножка", 146, 200)])',
    's1 = circle(150, 60, 40, "accent")', 's2 = rect(140, 100, 12, 100, "ink")', ...texts.map((text, index) => `say${index + 1} = ${JSON.stringify(text)}`)]);
  const floor = (index) => `say${index}: the line has 1 sentence, and a step for this listener is 4 short sentences, never fewer than 3. Write it again as 4 short sentences: ` +
    "one says the link of the reasoning, and each other one adds a new thought or one more concrete detail of the picture";
  // Implementation choice: a diagram need not be a how or why question, so it needs no question and no repeat, but it gets the floor and the limits.
  expect((await step(diagram("Шляпка гриба сверху.", "Ножка гриба внизу."), "child4")).result.faults).toEqual([floor(1), floor(2)]);
  expect((await step(diagram(plain, plain), "child4")).result.faults).toEqual([]);
  expect((await step(diagram(asked, asked), "child4")).result.faults).toEqual([
    "say2: the walk has 2 questions, and this listener gets at most one, which the next sentence answers. Write this question again as a plain sentence"]);
});
