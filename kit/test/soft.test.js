// The one style of a template scene (docs/superpowers/specs/2026-11-30-one-style-design.md, sections 5 and 7): each rule of soft.js and
// draw.js SOFT in the commands that the run-time of a compiled scene draws, and the drawings that keep their plain look.

import { expect, test } from "bun:test";
import { readFileSync } from "node:fs";
import { Glob } from "bun";
import { compileAppFile } from "../src/compile.js";
import { LIMITS, budgetOf } from "../src/draw.js";
import { handle } from "../src/run.js";
import { STYLE } from "../src/soft.js";
import { buildTemplate } from "../src/template.js";
import { UNITS, entryOf, pictureBox } from "../src/library.js";
import { clocked, every } from "./helpers.js";

const request = (state, event) => ({ artifactId: "kit-test", revision: 1, state, event });
const scene = (...shapes) => ['scene("A test", lang="en", palette="green")', ...shapes, 'caption = "A test."'].join("\n") + "\n";
/** The commands of the open frame of a compiled app file, with the style on or off. */
async function drawn(text, on = true, value) {
  STYLE.on = on;
  try {
    const result = await compileAppFile(text);
    expect(result.faults).toEqual([]);
    const { app } = await clocked(result.expanded), first = result.definition.initialState;
    const state = value === undefined ? first : handle(request(first, { type: "action", actionId: "v_field", value }), app).state;
    const surface = Object.values(handle(request(state, { type: "open" }), app).surfaces)[0];
    return surface.commands;
  } finally {
    STYLE.on = true;
  }
}
const flat = (list) => list.flatMap((one) => (one.type === "group" ? [one, ...flat(one.children)] : [one]));
const SKY = { type: "rect", x: -150, y: -300, width: 600, height: 660 };
const LAND = 's1 = rect(-150, 250, 600, 200, "land", 0)';

test("sky: a scene draws a light sky first, which the dark theme keeps at 0.1, and a plan that fills the box keeps its own sky in its own colors", async () => {
  const [sky, ...rest] = await drawn(scene('s1 = circle(150, 120, 30, "sun")'));
  expect([{ ...sky, gradient: undefined, backdrop: undefined }, sky.backdrop, sky.gradient.stops.map((stop) => stop.color), rest.length]).toEqual([{ ...SKY, gradient: undefined, backdrop: undefined }, 0.1, ["#b3ffffff", "#00ffffff"], 1]);
  const own = await drawn(scene('s1 = rect(0, 0, 300, 300, "#bfdbfe", 0)', 's2 = circle(150, 120, 30, "sun")'));
  expect([own.length, own[0].x, own[0].backdrop]).toEqual([2, 0, undefined]);
});

test("ground: a ground gets a gentle hill near its line, a shade from its top, a light round edge, and keeps 0.4 in the dark theme", async () => {
  const [, ground, edge] = await drawn(scene(LAND));
  const top = ground.segments.slice(0, 9);
  // The hill stays within 3.5 of the line of the plan, on it less 1 at the center, so a thing on the ground still stands on it.
  expect([ground.type, top.every((one) => Math.abs(one.y - 250) <= 3.5), top[4].x, Math.round(top[4].y * 100) / 100, ground.backdrop]).toEqual(["path", true, 150, 249, 0.4]);
  // The shade goes from a lighter top to a darker bottom of the ground's own color.
  expect([ground.gradient.type, ground.gradient.y < ground.gradient.y2, ground.gradient.stops.length]).toEqual(["linear", true, 2]);
  expect([edge.type, edge.segments.length, edge.stroke, edge.cap, edge.backdrop]).toEqual(["path", 9, 2.5, "round", 0.4]);
});

test("ground: water has no hill, and of two grounds only the upper one gets it", async () => {
  const water = await drawn(scene('s1 = rect(-150, 230, 600, 220, "water", 0)'));
  expect([water[1].type, water[1].backdrop, water[2].type, water[2].y, water[2].cap]).toEqual(["rect", 0.4, "line", 231, "round"]);
  const two = await drawn(scene('s1 = rect(-150, 250, 600, 200, "land", 0)', 's2 = rect(-150, 200, 600, 250, "sand", 0)'));
  expect(two.map((one) => one.type)).toEqual(["rect", "rect", "line", "path", "path"]);
  expect(two.slice(1).map((one) => one.backdrop)).toEqual([0.4, 0.4, 0.4, 0.4]);
});

test("thing: a thing is lighter at its upper left and has a soft shadow, an own gradient stays, and a line of a thing is round and 3 wide", async () => {
  const [, ball, own, line] = await drawn(scene('s1 = circle(150, 120, 30, "sun")', 's2 = circle(60, 60, 20, "wood", gradient="wood-2")', 's3 = line(20, 200, 280, 200, "wood")'));
  expect([ball.gradient.type, ball.gradient.x < ball.x, ball.gradient.y < ball.y, ball.shadow]).toEqual(["radial", true, true, { y: 3, blur: 5, color: "#382b2410" }]);
  const plain = await drawn(scene('s1 = circle(150, 120, 30, "sun")', 's2 = circle(60, 60, 20, "wood", gradient="wood-2")', 's3 = line(20, 200, 280, 200, "wood")'), false);
  expect([own.gradient, Boolean(own.shadow)]).toEqual([plain[1].gradient, true]);
  // A ball ends in its own color, not in a darker step: a darker step of a yellow is an olive.
  expect(ball.gradient.stops.at(-1).color).toBe(plain[0].color);
  expect([line.stroke, line.cap, line.shadow.blur]).toEqual([3, "round", 5]);
});

test("diagram: a box of a diagram gets round corners and a light shadow, a line of a diagram is round, and a faint tone stays plain", async () => {
  const [, box, line, faint] = await drawn(scene('s1 = rect(50, 50, 100, 60, "accent")', 's2 = line(20, 200, 280, 200, "ink", 2)', 's3 = circle(150, 250, 20, "muted")'));
  expect([box.type, box.radius, box.shadow]).toEqual(["roundRect", 8, { y: 2, blur: 3.5, color: "#29000000" }]);
  expect([line.stroke, line.cap, line.shadow]).toEqual([3, "round", undefined]);
  expect([faint.shadow, faint.gradient, faint.cap]).toEqual([undefined, undefined, undefined]);
});

test("picture: a picture on a ground stands on a soft contact shadow with its visible=, and a picture in the air has a lift shadow", async () => {
  const { entry } = entryOf("world.plants.flower"), [, h] = pictureBox(entry), y = 250 - (h / 2) * (130 / UNITS);
  const lines = scene('control = steps("Step", ["One", "Two"])', LAND, `s2 = use("world.plants.flower", 150, ${y}, 130, visible=$/v == "Two")`, 'say1 = "One."', 'say2 = "Two."');
  const ground = flat(await drawn(lines));
  const contact = ground.findIndex((one) => one.shadow?.blur === 6);
  expect([contact, ground[contact].type, ground[contact + 1].type, ground.find((one) => one.type === "image").shadow]).toEqual([3, "path", "group", undefined]);
  expect(flat(await drawn(lines, true, "One")).filter((one) => one.shadow?.blur === 6 || one.type === "image")).toEqual([]);
  const air = flat(await drawn(scene(`s1 = use("world.plants.flower", 150, 100, 130)`)));
  expect(air.find((one) => one.type === "image").shadow).toEqual({ y: 4, blur: 8, color: "#291d2a40" });
});

test("text: a text keeps its plain look and its color on a shaded shape", async () => {
  const lines = scene('s1 = circle(150, 120, 60, "sun")', 's2 = text(150, 120, "Sun")');
  const [styled, plain] = [await drawn(lines), await drawn(lines, false)];
  expect(styled.at(-1)).toEqual(plain.at(-1));
});

test("elements: an arrow of a diagram is wide and has a light shadow, and a cell of a block is a soft tile", async () => {
  const commands = flat(await drawn(scene('s1 = use("straight_arrow", 150, 82, 57, [0], color="accent")', 's2 = use("cell_block", 150, 200, 120, [2, 2, 3], color="sun")')));
  expect(commands.some((one) => one.shadow?.blur === 3.5)).toBe(true);
  expect(commands.filter((one) => one.type === "roundRect" && one.shadow?.blur === 5).length).toBe(3);
});

test("plain: a predict screen and the drawing of an app keep their plain look", async () => {
  const predict = readFileSync(new URL("../../app/src/androidTest/assets/style/predict.plan", import.meta.url), "utf8"), result = await compileAppFile(predict);
  expect([result.faults, result.expanded.includes("soft=")]).toEqual([[], false]);
  const app = await compileAppFile('app("Ball", "1")\nneed d = drawing("D", 300, 300, [circle(150, 150, 30, "sun")])\n');
  expect([app.faults, JSON.stringify(app.frame).includes("shadow")]).toEqual([[], false]);
});

test("cap: a scene whose style passes the cap of the source compiles with its plain shapes", () => {
  const seen = [];
  const build = (text) => { seen.push(text.includes("soft=")); return text.includes("soft=") ? { faults: ["app: the source is 65600 bytes, over 65536"], notes: [] } : { faults: [], notes: [], definition: {} }; };
  const out = buildTemplate(scene(LAND, 's2 = circle(150, 120, 30, "sun")'), null, build);
  expect([seen, out.built.faults, out.expanded.includes("soft=")]).toEqual([[true, false], [], false]);
});

test("limits: each scene of the content base, the fixtures, and the look sheets stays inside the limits of one reply at each control value", async () => {
  const root = new URL("../../", import.meta.url).pathname, texts = [];
  for (const path of new Glob("content/entries/**/screen.plan").scanSync(root)) texts.push(...readFileSync(root + path, "utf8").split(/^-{3,}.*$/m));
  for (const glob of ["kit/test/fixtures/template/*.plan", "app/src/androidTest/assets/style/*.plan"]) for (const path of new Glob(glob).scanSync(root)) texts.push(readFileSync(root + path, "utf8"));
  const worst = Object.fromEntries(Object.keys(LIMITS).map((key) => [key, 0]));
  let scenes = 0;
  for (const text of texts.map((one) => one.trim()).filter((one) => one.startsWith("scene("))) {
    const result = await compileAppFile(text + "\n");
    if (!result.definition) continue;
    scenes++;
    const { app } = await clocked(result.expanded), control = every(result.definition.ui).find((node) => node.action === "v_field" && node.options);
    const states = [result.definition.initialState, ...(control?.options ?? []).map((option) => handle(request(result.definition.initialState, { type: "action", actionId: "v_field", value: option.value }), app).state)];
    for (const state of states) {
      const budget = budgetOf(Object.entries(handle(request(state, { type: "open" }), app).surfaces ?? {}).map(([id, one]) => [id, one.commands ?? []]));
      for (const key of Object.keys(LIMITS)) worst[key] = Math.max(worst[key], budget[key]);
    }
  }
  expect(scenes).toBeGreaterThan(20);
  expect(Object.entries(worst).filter(([key, value]) => value > LIMITS[key])).toEqual([]);
}, 120000);
