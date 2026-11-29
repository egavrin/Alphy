// The template set and the sound buttons (content base plan, C2.3 and C2.4): 2 to 6 picture entries in tiles with a choice of their labels, and a
// sound button for an entry with a checked sound.

import { expect, test } from "bun:test";
import { readFileSync } from "node:fs";
import { built, every, press, valueAt } from "./helpers.js";
import { compileStep, previewStep } from "../src/compile.js";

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
