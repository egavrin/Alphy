// The ready plans (docs/superpowers/specs/2026-11-28-ready-plans-design.md, section 5): each template is a ready plan with a line table, and
// one engine fills it. The task templates collect and predict (stage B) are ready plans that need no line of engine code.

import { expect, test } from "bun:test";
import { readFileSync } from "node:fs";
import { built, every, press, valueAt } from "./helpers.js";
import { compileStep, previewStep } from "../src/compile.js";
import { handle } from "../src/run.js";
import { READY } from "../src/ready.js";

const read = (path) => readFileSync(new URL(path, import.meta.url), "utf8");
const step = (text, input = {}) => compileStep({ text, plan: null, read: true, previous: null, cap: 65536, ...input });

/** The example reply of each ready plan of kit/templates. */
const EXAMPLES = { scene: "ship", items: "word-parts", cells: "majority", compare: "compare-caps", table: "table-caps", chart: "chart-caps", plot: "plot-caps", nodata: "nodata-caps",
  collect: "collect-stones", predict: "predict-cart", show: "show-house", set: "set-4", read: "read-3", picture: "picture-dryer",
  photos: "photos-wombat" };
const TASKS = { collect: "collect-stones", predict: "predict-cart" };
const reply = (word) => read(`./fixtures/template/${TASKS[word]}.plan`);

test("each ready plan of kit/templates with the slots of its example reply is an app file that compiles clean", async () => {
  expect(Object.keys(READY)).toEqual(Object.keys(EXAMPLES));
  for (const [word, name] of Object.entries(EXAMPLES)) {
    const { result } = await step(read(`./fixtures/template/${name}.plan`));
    expect([word, result.template, result.faults]).toEqual([word, word, []]);
    // Each line of the app file is a line of the ready plan with each slot filled.
    const lines = READY[word].plan.split("\n").filter(Boolean).map((line) => new RegExp(`^${line.split(/\{\{\w+\}\}/).map((part) => part.replace(/[.*+?^${}()|[\]\\]/g, "\\$&")).join("[^]*")}$`));
    for (const line of result.expanded.split("\n").filter(Boolean)) expect([word, line, lines.some((one) => one.test(line))]).toEqual([word, line, true]);
    const app = await step(result.expanded, { read: false });
    expect([word, app.result.template, app.result.faults]).toEqual([word, undefined, []]);
  }
});

/** The app of the expansion of a task reply, the text of its caption in a state, and the node of a button by its text. */
async function task(word, text = reply(word)) {
  const { result } = await step(text), app = await built(...result.expanded.split("\n").filter(Boolean));
  // A text that a formula gives, and the ready state of a button, are values of the state at the bind of their node.
  const caption = ({ ui, state }) => valueAt(state, every(ui).find((node) => node.style?.emphasis === "caption").bind);
  const button = ({ ui }, label) => every(ui).find((node) => node.type === "button" && node.text === label);
  const ready = (shown, label) => { const node = button(shown, label); return node.enabledBind ? valueAt(shown.state, node.enabledBind) : node.enabled ?? true; };
  const value = ({ ui, state }) => valueAt(state, every(ui).find((node) => node.style?.emphasis === "display").bind);
  return { result, app, caption, button, ready, value, start: { state: app.definition.initialState, ui: app.definition.ui } };
}
/** The screen after an event: the run-time gives a ui only when it changed. */
const after = (shown, out) => ({ state: out.state, ui: out.ui ?? shown.ui });
const HINT = (word) => JSON.parse(reply(word).split("\n").find((line) => line.startsWith("say =")).slice(6));

test("collect: the caption is the hint until a check, the right or the wrong text of the checked count after it, and the hint after a change", async () => {
  const { app, caption, button, value, start } = await task("collect"), act = (shown, id) => after(shown, press(shown.state, app.app, id));
  const [right, wrong] = ["Верно! Три и два — это пять.", "Пока не пять. Посчитай камешки ещё раз."];
  expect([caption(start), value(start), button(start, "Проверить")?.icon]).toEqual([HINT("collect"), 3, "Check"]);
  const checked = act(start, "check_button");
  expect(caption(checked)).toBe(wrong);
  const more = act(checked, "v_plus");
  expect(caption(more)).toBe(HINT("collect"));
  const five = act(act(more, "v_plus"), "check_button");
  expect([value(five), caption(five)]).toEqual([5, right]);
  // The counter has no section title of its own: the less and the more buttons stand beside the value.
  expect(every(start.ui).some((node) => node.type === "section")).toBe(false);
});

test("collect: the picture has a place for each piece of the target in rows of five, and each piece is a ball with a gradient", async () => {
  const { result } = await task("collect", reply("collect").replace("target(5, 3)", "target(7, 6)"));
  const commands = Object.values(result.frame.drawing).flatMap((surface) => surface.commands), circles = commands.filter((command) => command.type === "circle");
  const pieces = circles.filter((command) => command.gradient), places = circles.filter((command) => !command.gradient), rings = commands.filter((command) => command.type === "arc");
  // 7 places, each a fill and a ring, and 6 pieces: two rows, the second at y 161. An empty place has a color of the theme (fix round 1, L4),
  // and the count stands directly under the rows (L5).
  expect([places.length, rings.length, pieces.length, [...new Set(circles.map((command) => command.y))]]).toEqual([7, 7, 6, [95, 161]]);
  expect([...new Set(places.map((command) => command.color))]).toEqual(["surface@60"]);
  expect(commands.filter((command) => command.type === "text").map((command) => [command.text, command.y])).toEqual([["6 / 7", 223]]);
  expect(pieces.every((command) => command.gradient.stops.length >= 2)).toBe(true);
});

test("predict: the button is ready only after a selection, and when a run ends the caption is the right or the wrong text of that answer", async () => {
  const { app, caption, button, ready, start } = await task("predict");
  const at = (shown, event, now) => after(shown, handle({ artifactId: "kit-test", revision: 1, state: shown.state, event }, app.app, now));
  const act = (shown, id, now = 1_000) => at(shown, { type: "action", actionId: id, value: null }, now);
  // The run of the example takes 1 + $/v = 3 s. The host sends timer events while it runs, and the last one ends it.
  const tick = (shown, now) => at(shown, { type: "timer", timerId: app.app.anim.field }, now);
  const [right, wrong, go] = ["Верно: та же сила разгоняет тяжёлую тележку слабее.", "Нет: та же сила разгоняет тяжёлую тележку слабее.", "Проверить в опыте"];
  expect([caption(start), ready(start, go)]).toEqual([HINT("predict"), false]);
  const picked = act(start, "pick_opt1");
  expect([caption(picked), ready(picked, go), button(picked, "Уменьшится").variant]).toEqual([HINT("predict"), true, "filled"]);
  // B3: the press starts the run and changes no caption. The caption is the hint while the run goes, and the verdict when it ends.
  const ran = act(picked, "go_button");
  expect(caption(ran)).toBe(HINT("predict"));
  expect(caption(tick(ran, 2_500))).toBe(HINT("predict"));
  const ended = tick(ran, 5_000);
  expect(caption(ended)).toBe(right);
  // A new selection shows the hint again, and the end of a run of it gives the wrong text.
  const other = act(ended, "pick_opt0", 6_000);
  expect(caption(other)).toBe(HINT("predict"));
  const again = act(other, "go_button", 6_000);
  expect([caption(again), caption(tick(again, 10_000))]).toEqual([HINT("predict"), wrong]);
});

test("predict: the time of the run is a number or a formula of $/v, and a formula of another value is a fault of the run line", async () => {
  const { result } = await task("predict");
  expect(result.expanded).toContain("animate($/t, 90, max(0.5, min(120, (1 + $/v))) * 1000)");
  const other = await step(reply("predict").replace("run(\"Проверить в опыте\", 0, 90, 1 + $/v)", "run(\"Проверить в опыте\", 0, 90, $/t)"));
  expect(other.result.faults).toEqual(["run: SECONDS of run is a number above 0 and at most 120, or a formula of $/v such as 8 / $/v"]);
});

/**
 * Each node of before that after does not keep at its path: the same type, and the children of before first. A text, a value, or a state
 * of a node can change, as a later line fills it, but no node moves.
 */
function moved(before, after, path = "ui") {
  if (before.type !== after?.type) return [`${path}: ${before.type} is ${after?.type}`];
  return (before.children ?? []).flatMap((child, index) => moved(child, after.children?.[index], `${path}/${index}`));
}

test("collect and predict: the first frame has the picture, the task title, the caption, and each control, and no later line moves a part", async () => {
  for (const word of Object.keys(TASKS)) {
    const lines = reply(word).split("\n").filter(Boolean), frames = [];
    // predict gives its first frame with its run line (first), so its slider, answers, and button are in their places from that frame (R6).
    const start = READY[word].first ? lines.findIndex((line) => line.startsWith(`${READY[word].first} =`)) + 1 : 1;
    for (let count = 1; count <= lines.length; count++) {
      const out = await previewStep({ text: lines.slice(0, count).join("\n") + "\n" });
      expect([word, count, out.kind]).toEqual([word, count, count < start ? "none" : "preview"]);
      if (out.kind === "preview") frames.push(out.frame);
    }
    const kinds = (ui) => every(ui).map((node) => node.style?.emphasis ?? node.type);
    expect([word, ["canvas", "task", "caption"].every((kind) => kinds(frames[0].ui).includes(kind))]).toEqual([word, true]);
    if (word === "predict") expect(every(frames[0].ui).filter((node) => ["slider", "button"].includes(node.type)).length).toBeGreaterThanOrEqual(3);
    for (let k = 1; k < frames.length; k++) {
      const [shorter, longer] = [frames[k - 1], frames[k]];
      for (const [id, { commands }] of Object.entries(shorter.drawing)) expect([word, k, id, longer.drawing[id]?.commands.slice(0, commands.length)]).toEqual([word, k, id, commands]);
      expect([word, k, moved(shorter.ui, longer.ui)]).toEqual([word, k, []]);
    }
  }
  // collect has each control from the first line: the counter and the check button.
  const first = await previewStep({ text: reply("collect").split("\n")[0] + "\n" });
  expect(every(first.frame.ui).filter((node) => node.type === "button").map((node) => node.text)).toEqual(["Меньше", "Больше", "Проверить"]);
});

test("collect and predict: a wrong line is a fault of that line, each other line stays, and a repair reply replaces it by its name", async () => {
  const cases = {
    collect: ["target = target(12)", "target", "COUNT is a whole number from 2 to 10, and 12 is not one"],
    predict: ['ask = ask("Как?", ["Да", "Нет"], "Может", "Верно.", "Нет.")', "ask", 'RIGHT "Может" is not one of the answers'],
  };
  for (const [word, [wrong, name, message]] of Object.entries(cases)) {
    const good = reply(word).split("\n").find((line) => line.startsWith(`${name} =`)), broken = reply(word).replace(good, wrong);
    const { result } = await step(broken);
    expect([word, result.faults[0], result.leftOut]).toEqual([word, `${name}: ${message}`, [name]]);
    for (const line of reply(word).split("\n").filter((one) => one && one !== good)) expect([word, result.kept.includes(line + "\n")]).toEqual([word, true]);
    const repaired = await step(good, { plan: broken });
    expect([word, repaired.text, repaired.result.faults, JSON.stringify(repaired.result.definition)]).toEqual([word, reply(word), [], JSON.stringify((await step(reply(word))).result.definition)]);
  }
});

test("a line of a task reads only the values of its ready plan, and a control that no shape reads is a fault", async () => {
  const { result } = await step(reply("predict").replace('s5 = circle(44 + $/t, 220, 16, "ink")', 's5 = circle(44 + $/x, 220, 16, "ink")'));
  expect(result.faults).toEqual(["s5: a line reads only $/v, the value of the control, and $/t, the value of run, and this line reads $/x"]);
  const unread = await step(reply("predict").replace(/\$\/v/g, "1"));
  expect(unread.result.faults).toEqual(["control: the control changes nothing on the screen, because no line reads $/v. Make a shape read $/v, such as a size or a place"]);
  // collect has no reply line that reads a value: the counter and the picture are in its ready plan.
  const collect = await step(reply("collect").replace("target(5, 3)", "target($/v)"));
  expect(collect.result.faults[0]).toBe("target: the target is target(COUNT) or target(COUNT, START) with whole numbers: COUNT from 2 to 10, and START (the pieces at the start, 0 by default) from 0 to 10");
});

test("a ready plan line with a slot that has no value is not in the app file", async () => {
  const { result } = await step(reply("predict").split("\n").filter((line) => !line.startsWith("ask =")).join("\n"));
  expect([result.expanded.includes("need picture"), result.expanded.includes("need pick")]).toEqual([true, false]);
  const ship = await step(read("./fixtures/template/ship.plan").split("\n").filter((line) => !line.startsWith("caption =")).join("\n"));
  expect([ship.result.faults, ship.result.expanded.includes("need picture"), ship.result.expanded.includes("need caption")]).toEqual([[], true, false]);
});

test("the engine names no template word outside a comment", () => {
  const code = read("../src/template.js").replace(/\/\*[^]*?\*\//g, "").replace(/\/\/.*$/gm, "");
  expect(code.match(/\b(?:scene|items|cells|compare|table|chart|nodata|collect|predict)\b/g)).toBeNull();
});
