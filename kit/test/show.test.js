// The template show (content base plan, C1.7): one picture entry of the content base on the large picture card, its caption, and its source line.

import { expect, test } from "bun:test";
import { readFileSync } from "node:fs";
import { every } from "./helpers.js";
import { compileStep, previewStep } from "../src/compile.js";
import { sourceText } from "../templates/show.js";

const read = (path) => readFileSync(new URL(path, import.meta.url), "utf8");
const step = (text) => compileStep({ text, plan: null, read: true, previous: null, cap: 65536 });
const show = (id, lang = "en") => `show("Look", lang="${lang}", palette="amber")\npicture = picture("${id}")\ncaption = "A caption of the picture."\nsay = "Look at it."\n`;
/** The drawing, the caption, and the source line of a compiled show screen. */
function screenOf(result) {
  const nodes = every(result.definition.ui), text = (emphasis) => nodes.find((node) => node.style?.emphasis === emphasis);
  const [drawing] = Object.values(result.frame.drawing), [node] = result.definition.surfaces;
  return { drawing, node, caption: text("caption"), source: text("source") };
}

test("show: a photo fills a drawing box with the ratio of its file, with the caption and the source line of its credit and link", async () => {
  const { result } = await step(read("./fixtures/template/show-house.plan"));
  expect([result.template, result.faults, result.leftOut]).toEqual(["show", [], []]);
  const { drawing, node, caption, source } = screenOf(result);
  // The house is 1024 x 683 pixels, so the box is 300 x 200, and the image fills it.
  // The picture of a styled form has the lift shadow of the one style (soft.js FORMS).
  expect([node.width, node.height, drawing.commands]).toEqual([300, 200, [{ type: "image", id: "test.things.house", x: 0, y: 0, width: 300, height: 200, shadow: { y: 4, blur: 8, color: "#291d2a40" } }]]);
  expect([caption.text, source.text, source.style.tone]).toEqual(["Домик стоит на лугу. Красная крыша укрывает его от дождя.", "Alphy test drawing · example.org", "muted"]);
  // A portrait photo keeps its ratio too: the lighthouse is 683 x 1024 pixels.
  const tall = screenOf((await step(read("./fixtures/template/show-lighthouse.plan"))).result);
  expect([tall.node.width, tall.node.height]).toEqual([200, 300]);
});

test("show: an entry with no credit and no link has no source line, and a vector entry draws its layers in a square box", async () => {
  const { result } = await step(show("test.plants.sunflower"));
  expect([result.faults, screenOf(result).source, result.expanded.includes("variant=\"source\"")]).toEqual([[], undefined, false]);
  const cube = await step(show("math.figures.cube"));
  const { drawing, node } = screenOf(cube.result);
  expect([cube.result.faults, node.width, node.height, drawing.commands[0].type]).toEqual([[], 300, 300, "group"]);
  // A short name of a moved object names the same entry.
  expect((await step(show("heart"))).result.expanded).toContain('"body.human.heart"');
  expect([sourceText({ source: { credit: "", link: "https://www.nasa.gov/image/1" } }), sourceText({ source: { credit: "A", link: "" } }), sourceText({})]).toEqual(["nasa.gov", "A", null]);
});

test("show: an id that the base lacks, a line of another form, and an element are faults that name the list, and the screen waits for the picture", async () => {
  for (const [line, fault] of [['picture("world.animals.unicorn")', 'the base has no picture "world.animals.unicorn"'], ['picture("thermometer")', 'the base has no picture "thermometer"'],
    ['use("test.things.house", 150, 150, 200)', "the picture is picture(ID)"]]) {
    const { result } = await step(show("x").replace('picture("x")', line));
    expect([line, result.faults[0]?.includes(fault), result.leftOut]).toEqual([line, true, ["picture"]]);
  }
  // The first frame of a stream waits for the picture line, so the card never changes its box later.
  const head = 'show("Look", lang="en", palette="amber")\ncaption = "A caption."\n';
  expect((await previewStep({ text: head })).frame ?? null).toBe(null);
  const frame = (await previewStep({ text: head + 'picture = picture("test.animals.fish")\n' })).frame;
  expect(Object.values(frame.drawing)[0].commands[0]).toEqual({ type: "image", id: "test.animals.fish", x: 0, y: 0, width: 300, height: 300, shadow: { y: 4, blur: 8, color: "#291d2a40" } });
});

test("show: the engine has no line of its own for show, and the reply names the entry by its id", () => {
  // The ready plan and its line table are the whole template (ready plans design, section 5).
  expect(read("../src/template.js").includes('"show"')).toBe(false);
  expect(read("../templates/show.plan").includes("{{shapes}}")).toBe(true);
});
