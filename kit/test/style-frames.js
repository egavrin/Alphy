// The frames of the style goldens (docs/superpowers/specs/2026-11-30-one-style-host-design.md, R1 and R6): the 13 look plans of the device
// tests and the first block of each ready screen of the content base, with the commands of each surface at each control value and at five
// times of a run. `bun kit/test/style-frames.js OUT.json` writes them for the device test of the style pass (SurfaceStylePassTest).

import { readFileSync, writeFileSync } from "node:fs";
import { Glob } from "bun";
import { compileAppFile } from "../src/compile.js";
import { handle } from "../src/run.js";
import { blocksOf } from "../src/template.js";
import { clocked, every } from "./helpers.js";

const root = new URL("../../", import.meta.url).pathname;
const request = (state, event) => ({ artifactId: "kit-test", revision: 1, state, event });
/** The look plans and the ready screens as [name, text]: a ready screen is the first block of its file. */
export const styleScreens = () => [
  ...[...new Glob("app/src/androidTest/assets/style/*.plan").scanSync(root)].sort().map((path) => [path.replace(/^.*\//, "style/"), readFileSync(root + path, "utf8")]),
  ...[...new Glob("content/entries/**/screen.plan").scanSync(root)].sort().map((path) => [path.replace(/^content\/entries\/|\/screen\.plan$/g, ""), blocksOf(readFileSync(root + path, "utf8")).blocks[0].text]),
];
/** The values of a control: each option, else each step of a slider (five of them past 24 steps). */
function valuesOf(node) {
  if (node.options) return node.options.map((option) => option.value);
  if (node.min === undefined) return [];
  const count = Math.round((node.max - node.min) / node.step), steps = count <= 24 ? Array.from({ length: count + 1 }, (_, i) => i) : [0, 1, 2, 3, 4].map((i) => Math.round((count * i) / 4));
  return steps.map((i) => Math.round((node.min + i * node.step) * 1e6) / 1e6);
}
/**
 * The frames of a screen: {name, surfaces: [{id, width, height, style}], frames: [{state, commands: {id: [...]}}]}. state is "start", "v=VALUE"
 * for each value of the control, and "t=K" for K of 0 to 4 fifths of the first round of a run (play, or the run button of predict).
 */
export async function framesOf(name, text) {
  const result = await compileAppFile(text), definition = result.definition;
  if (!definition || result.faults.length) throw new Error(`${name}: ${result.faults.join("; ")}`);
  const { app } = await clocked(result.expanded);
  const frames = [], open = (state, at) => handle(request(state, { type: "open" }), app, at);
  const add = (label, reply) => frames.push({ state: label, commands: Object.fromEntries(Object.entries(reply.surfaces ?? {}).map(([id, one]) => [id, one.commands ?? []])) });
  const first = definition.initialState, start = first.anim && Object.values(first.anim).find((run) => run.end)?.start;
  add("start", open(first, start));
  const control = every(definition.ui).find((node) => node.action === "v_field");
  for (const value of control ? valuesOf(control) : []) add(`v=${value}`, open(handle(request(first, { type: "action", actionId: "v_field", value }), app, start).state, start));
  // A run: the play of a scene from its first state, or the run button of predict after an answer: each button in order until a run starts.
  let state = first;
  for (const node of start ? [] : every(definition.ui).filter((one) => one.type === "button" && one.action)) {
    if (state.anim && Object.values(state.anim).some((one) => one.end)) break;
    state = handle(request(state, { type: "action", actionId: node.action, value: null }), app).state;
  }
  const run = state.anim && Object.values(state.anim).find((one) => one.end);
  if (run) for (let k = 0; k < 5; k++) add(`t=${k}`, handle(request(state, { type: "timer", timerId: "anim" }), app, run.start + ((run.end - run.start) * k) / 5));
  return { name, surfaces: definition.surfaces ?? [], frames };
}

if (import.meta.main) {
  const out = [];
  for (const [name, text] of styleScreens()) out.push(await framesOf(name, text));
  writeFileSync(process.argv[2], JSON.stringify(out));
  console.log(`${out.length} screens, ${out.reduce((sum, one) => sum + one.frames.length, 0)} frames`);
}
