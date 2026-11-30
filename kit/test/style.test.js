// The one style of a drawing is in the host (docs/superpowers/specs/2026-11-30-one-style-host-design.md, R4): the kit writes no style rule. It
// names the surface style of each ready plan (ready.js FORMS) and marks flat the shapes whose look the commands cannot tell (draw.js flatOf).
// The rules themselves are tested on the device (SurfaceStyleRulesTest).

import { expect, test } from "bun:test";
import { readFileSync } from "node:fs";
import { Glob } from "bun";
import { compileAppFile } from "../src/compile.js";
import { LIMITS, budgetOf } from "../src/draw.js";
import { handle } from "../src/run.js";
import { FORMS } from "../src/ready.js";
import { clocked, every } from "./helpers.js";

const request = (state, event) => ({ artifactId: "kit-test", revision: 1, state, event });
const scene = (...shapes) => ['scene("A test", lang="en", palette="green")', ...shapes, 'caption = "A test."'].join("\n") + "\n";
const flat = (list) => list.flatMap((one) => (one.type === "group" ? [one, ...flat(one.children)] : [one]));
/** The surfaces and the commands of the open frame of a compiled app file. */
async function drawn(text) {
  const result = await compileAppFile(text);
  expect(result.faults).toEqual([]);
  const { app } = await clocked(result.expanded);
  return { surfaces: result.definition.surfaces, commands: Object.values(handle(request(result.definition.initialState, { type: "open" }), app).surfaces)[0].commands };
}

test("forms: each head of templateHead names its surface style, so a new head fails here until it has one", () => {
  const prompt = JSON.parse(readFileSync(new URL("../../app/src/main/assets/appfile/prompt.json", import.meta.url), "utf8"));
  const heads = /\(([a-z|]+)\)/.exec(prompt.templateHead)[1].split("|");
  expect([Object.keys(FORMS).sort(), [...new Set(Object.values(FORMS))].sort()]).toEqual([heads.sort(), ["flat", "scene", "shapes"]]);
});

test("surface: a ready plan names the style of its form, a drawing of an app names none, a 3D model and a timer bar are flat, and a wrong style is a fault", async () => {
  expect((await drawn(scene('s1 = circle(150, 120, 30, "sun")'))).surfaces).toEqual([{ id: "picture_view", width: 300, height: 300, style: "scene" }]);
  const app = await compileAppFile('app("Ball", "1")\nneed d = drawing("D", 300, 300, [circle(150, 150, 30, "sun")])\n');
  expect([app.faults, app.definition.surfaces]).toEqual([[], [{ id: "d_view", width: 300, height: 300 }]]);
  const model = await compileAppFile(readFileSync(new URL("../../app/src/androidTest/assets/appfile/model3d.plan", import.meta.url), "utf8"));
  expect(model.definition.surfaces.map((one) => one.style)).toEqual(["flat"]);
  const wrong = await compileAppFile('app("Ball", "1")\nneed d = drawing("D", 300, 300, [circle(150, 150, 30, "sun")], style="soft")\n');
  expect(wrong.faults.join(" ")).toContain('style of a drawing is "scene", "shapes", or "flat"');
});

test("marks: a drawn object, the marks of its parts, the shadow and the rings of a picture, a glow, and a see-through shape are flat; the image of a picture is not", async () => {
  const { commands } = await drawn(scene('s1 = use("body.human.circulation", 150, 150, 160, mark="heart", parts=true)',
    's2 = circle(40, 40, 15, "sun", glow=true)', 's3 = circle(260, 40, 15, "accent", opacity=0.7)', 's4 = circle(260, 260, 15, "accent")'));
  const object = commands.find((one) => one.type === "group"), dots = commands.filter((one) => one.type === "circle" && one.radius <= 4);
  // The marked part has its name in a chip (a box and a text), and each other part a dot (two disks).
  expect([object.flat, dots.length > 0, dots.every((one) => one.flat), commands.find((one) => one.type === "roundRect").flat]).toEqual([true, true, true, true]);
  expect(commands.filter((one) => one.type === "circle" && one.y === 40).map((one) => one.flat)).toEqual([true, true, true]);
  expect(commands.find((one) => one.type === "circle" && one.x === 260 && one.y === 260).flat).toBeUndefined();
  const picture = flat((await drawn(scene('s1 = use("body.human.heart", 150, 150, 160, mark="aorta")'))).commands);
  const extras = picture.filter((one) => one.type === "arc" || (one.type === "path" && one.color === undefined));
  expect([picture.find((one) => one.type === "group").flat, picture.find((one) => one.type === "image").flat, extras.length > 0, extras.every((one) => one.flat)])
    .toEqual([undefined, undefined, true, true]);
});

test("limits: each ready plan of the content base, the fixtures, and the look sheets draws no shadow, cap, or backdrop, and stays inside the limits of one reply at each control value", async () => {
  const root = new URL("../../", import.meta.url).pathname, texts = [];
  for (const path of new Glob("content/entries/**/screen.plan").scanSync(root)) texts.push(...readFileSync(root + path, "utf8").split(/^-{3,}.*$/m));
  for (const glob of ["kit/test/fixtures/template/*.plan", "app/src/androidTest/assets/style/*.plan"]) for (const path of new Glob(glob).scanSync(root)) texts.push(readFileSync(root + path, "utf8"));
  const worst = Object.fromEntries(Object.keys(LIMITS).map((key) => [key, 0])), styled = [], heads = {};
  for (const text of texts.map((one) => one.trim()).filter((one) => Object.hasOwn(FORMS, /^(\w+)\(/.exec(one)?.[1]))) {
    const result = await compileAppFile(text + "\n");
    if (!result.definition) continue;
    heads[result.template] = (heads[result.template] ?? 0) + 1;
    const { app } = await clocked(result.expanded), control = every(result.definition.ui).find((node) => node.action === "v_field" && node.options);
    const states = [result.definition.initialState, ...(control?.options ?? []).map((option) => handle(request(result.definition.initialState, { type: "action", actionId: "v_field", value: option.value }), app).state)];
    for (const state of states) {
      const commands = Object.entries(handle(request(state, { type: "open" }), app).surfaces ?? {}).map(([id, one]) => [id, one.commands ?? []]), budget = budgetOf(commands);
      for (const key of Object.keys(LIMITS)) worst[key] = Math.max(worst[key], budget[key]);
      // A picture is flat: it keeps the line caps of its own SVG (FORMS).
      if (result.template !== "picture" && /"(shadow|cap|backdrop)"/.test(JSON.stringify(commands))) styled.push(text.split("\n")[0]);
    }
  }
  console.log("ready plans", JSON.stringify(heads), "worst", JSON.stringify(worst));
  expect([heads.scene > 20, heads.predict > 0, [...new Set(styled)]]).toEqual([true, true, []]);
  expect(Object.entries(worst).filter(([key, value]) => value > LIMITS[key])).toEqual([]);
}, 300000);
