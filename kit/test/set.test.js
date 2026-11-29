// The template set and the sound buttons (content base plan, C2.3 and C2.4): 2 to 6 picture entries in tiles with a choice of their labels, and a
// sound button for an entry with a checked sound.

import { expect, test } from "bun:test";
import { readFileSync } from "node:fs";
import { built, every, press, valueAt } from "./helpers.js";
import { compileStep, previewStep } from "../src/compile.js";
import { handle } from "../src/run.js";

const read = (path) => readFileSync(new URL(path, import.meta.url), "utf8");
const step = (text) => compileStep({ text, plan: null, read: true, previous: null, cap: 65536 });
/** A set reply of the items [id, label] in English, with the choice after them. */
const reply = (...items) => ['set("Look", lang="en", palette="blue")', ...items.map(([id, label], index) => `i${index + 1} = picture("${id}", "${label}", "The text of ${label}.")`),
  'control = choice("Picture")', 'say = "Pick one."'].join("\n") + "\n";

/** The compiled screen of a reply: the drawing size, the commands, the button of the sound, and the app with its first state. */
async function screen(text) {
  const { result } = await step(text);
  expect(result.faults).toEqual([]);
  const app = await built(...result.expanded.split("\n").filter(Boolean)), [node] = result.definition.surfaces;
  const button = every(app.definition.ui).find((one) => one.type === "button");
  return { result, app, size: [node.width, node.height], commands: Object.values(result.frame.drawing)[0].commands, button, state: app.definition.initialState };
}

test("set: the grid of the count of pictures fills the drawing, and each tile has its picture and its label", async () => {
  // 2 tiles side by side, 4 in two rows of two, 6 in two rows of three: the drawing is 330 wide, and its height comes from the rows.
  const sizes = [];
  for (const name of ["set-2", "set-4", "set-6"]) {
    const { size, commands } = await screen(read(`./fixtures/template/${name}.plan`));
    const images = commands.filter((command) => command.type === "image");
    sizes.push([name, ...size, images.length]);
    // Each picture lies inside the drawing, 14 units or more from its edge.
    for (const { x, y, width, height } of images) expect([name, x >= 14 && y >= 14 && x + width <= size[0] - 14 && y + height <= size[1] - 14]).toEqual([name, true]);
  }
  expect(sizes).toEqual([["set-2", 330, 194, 2], ["set-4", 330, 370, 4], ["set-6", 330, 266, 6]]);
});

test("set: a choice selects its picture and its caption, and the sound button plays the sound of the selected picture or is off", async () => {
  const { app, button, state } = await screen(read("./fixtures/template/set-2.plan"));
  // The fish names the bubbles of the test base, and the sunflower has no sound.
  expect([button.text, button.icon, button.variant, button.soundBind, valueAt(state, button.soundBind)]).toEqual(["Послушать", "Volume", "tonal", "d.now_sound", "test.sounds.bubbles"]);
  expect(valueAt(state, button.enabledBind)).toBe(true);
  const choice = every(app.definition.ui).find((one) => one.type === "choice" || one.options);
  const next = press(state, app.app, choice.action ?? choice.id, "Подсолнух").state;
  expect([valueAt(next, button.soundBind), valueAt(next, button.enabledBind)]).toEqual(["", false]);
  // A set with no sound has no sound button: the shipped base has no sound entry.
  expect((await screen(read("./fixtures/template/set-6.plan"))).button).toBe(undefined);
});

test("set: the first frame waits for the choice after the pictures, so no tile moves later", async () => {
  const text = read("./fixtures/template/set-4.plan"), lines = text.split("\n").filter(Boolean), control = lines.findIndex((line) => line.startsWith("control ="));
  expect((await previewStep({ text: lines.slice(0, control).join("\n") + "\n" })).frame ?? null).toBe(null);
  const frame = (await previewStep({ text: lines.slice(0, control + 1).join("\n") + "\n" })).frame;
  expect(frame.definition.surfaces.map(({ width, height }) => [width, height])).toEqual([[330, 370]]);
  // A reply with its choice before its pictures gets no preview frame: its grid is known only at the end, and the final compile draws it.
  const first = [lines[0], lines[control], ...lines.slice(1, control), ...lines.slice(control + 1)];
  for (let k = 2; k <= first.length; k++) expect([k, (await previewStep({ text: first.slice(0, k).join("\n") + "\n" })).frame ?? null]).toEqual([k, null]);
  const { result } = await step(first.join("\n") + "\n");
  expect([result.faults, result.definition.surfaces.map(({ width, height }) => [width, height])]).toEqual([[], [[330, 370]]]);
});

/** One event of the finger (pointer 0) on the surface [surfaceId] at the point [x, y]. */
const finger = (surfaceId, phase, [x, y]) => ({ type: "pointer", surfaceId, phase, x, y, pointer: 0 });
/** The center of each picture of the commands of a surface, by the id of its entry. */
const centers = (commands) => Object.fromEntries(commands.filter(({ type }) => type === "image").map(({ id, x, y, width, height }) => [id, [x + width / 2, y + height / 2]]));
const SET4 = [["test.animals.fish", "Fish"], ["test.things.house", "House"], ["test.things.lighthouse", "Lighthouse"], ["test.things.kite", "Kite"]];

test("set: a finger down and up in a tile selects its picture as its option does, also a tile right after another tile", async () => {
  const { result, app, state } = await screen(read("./fixtures/template/set-4.plan"));
  const send = (from, event) => handle({ artifactId: "kit-test", revision: 1, state: from, event }, app.app);
  const choice = every(app.definition.ui).find((node) => node.options);
  const [surface, { commands }] = Object.entries(result.frame.drawing)[0], at = centers(commands);
  let now = state;
  // The lighthouse, the kite at once after it, then the fish: the state, the screen, and the drawing of each tap are those of its option.
  for (const index of [2, 3, 0]) {
    const [id, label] = SET4[index];
    const down = send(now, finger(surface, "down", at[id])).state;
    const tapped = send(down, finger(surface, "up", at[id]));
    expect([label, tapped]).toEqual([label, press(now, app.app, choice.action, label)]);
    now = tapped.state;
  }
});

test("set: a finger that leaves its tile, a tap outside each tile, and a tap of the selected tile change nothing", async () => {
  const { result, app, state } = await screen(read("./fixtures/template/set-4.plan"));
  const send = (from, event) => handle({ artifactId: "kit-test", revision: 1, state: from, event }, app.app);
  const [surface, { commands }] = Object.entries(result.frame.drawing)[0], at = centers(commands);
  const [fish, house, kite] = [0, 1, 3].map((index) => at[SET4[index][0]]);
  // A down in the house and an up in the kite: the tap ends, and the state is the state before it.
  const down = send(state, finger(surface, "down", house)).state;
  expect(down).not.toEqual(state);
  expect(send(down, finger(surface, "up", kite)).state).toEqual(state);
  // A move out of the house ends the tap, so an up back in the house selects nothing. A move inside the house keeps the tap.
  const left = send(down, finger(surface, "move", kite)).state;
  expect(left).toEqual(state);
  expect(send(left, finger(surface, "up", house))).toEqual({ state: left });
  expect(send(down, finger(surface, "move", [house[0] + 3, house[1] + 3]))).toEqual({ state: down });
  // A down in the margin of the drawing, outside each tile, and a down on the fish, which the set selects first, start no tap.
  for (const point of [[2, 2], fish]) expect(send(state, finger(surface, "down", point))).toEqual({ state });
});

test("set: each count of pictures has one surface, and each picture lies inside the drawing with no overlap", async () => {
  const sizes = {};
  for (const name of ["set-2", "set-3", "set-4", "set-5", "set-6"]) {
    const { result } = await screen(read(`./fixtures/template/${name}.plan`));
    sizes[name] = result.definition.surfaces.map(({ width, height }) => [width, height]);
    // Each picture lies 14 units or more inside the drawing, the longer side of each picture has one size, and no two of them overlap.
    const [{ id, width, height }] = result.definition.surfaces, images = result.frame.drawing[id].commands.filter(({ type }) => type === "image");
    expect([name, images.length, new Set(images.map((image) => Math.max(image.width, image.height))).size]).toEqual([name, Number(name.at(-1)), 1]);
    for (const { x, y, width: w, height: h } of images) expect([name, x >= 14 && y >= 14 && x + w <= width - 14 && y + h <= height - 14]).toEqual([name, true]);
    for (const [a, b] of images.flatMap((one, index) => images.slice(index + 1).map((other) => [one, other])))
      expect([name, a.x + a.width <= b.x || b.x + b.width <= a.x || a.y + a.height <= b.y || b.y + b.height <= a.y]).toEqual([name, true]);
  }
  expect(sizes).toEqual({ "set-2": [[330, 194]], "set-3": [[330, 370]], "set-4": [[330, 370]], "set-5": [[330, 266]], "set-6": [[330, 266]] });
});

test("set: a drawing of shapes, an id that the base lacks, twin labels, and one picture are faults", async () => {
  for (const [items, fault] of [[[["test.animals.fish", "Fish"], ["math.figures.cube", "Cube"]], "set shows picture files"],
    [[["test.animals.fish", "Fish"], ["world.animals.unicorn", "Unicorn"]], 'the base has no picture "world.animals.unicorn"'],
    [[["test.animals.fish", "Fish"], ["test.things.kite", "Fish"]], "Each picture needs a label of its own"],
    [[["test.animals.fish", "Fish"]], "set: the screen needs at least 2 pictures"]]) {
    const { result } = await step(reply(...items));
    expect([fault, result.faults.some((one) => one.includes(fault))]).toEqual([fault, true]);
  }
});

test("show: a picture with a checked sound has a sound button under its source line, and a picture with none has no button", async () => {
  const { button } = await screen(read("./fixtures/template/show-house.plan"));
  expect([button.text, button.icon, button.sound]).toEqual(["Послушать", "Volume", "test.sounds.doorbell"]);
  const none = await screen('show("Look", lang="en", palette="amber")\npicture = picture("test.plants.sunflower")\ncaption = "A flower."\n');
  expect(none.button).toBe(undefined);
});
