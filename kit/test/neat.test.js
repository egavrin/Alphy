// The neatness of a drawn template screen (docs/superpowers/specs/2026-11-30-style-system-design.md, stage 2, section 5a): the fixes that the
// kit makes itself, the faults of neat.js that go to the one repair call, and the screen that stays with a fault. Each fault has a fixture of a
// real plan of the detail experiment of 2026-11-30 (kit/test/fixtures/neat), or of the owner's phone.

import { expect, test } from "bun:test";
import { readFileSync } from "node:fs";
import { compileAppFile, compileStep, previewStep } from "../src/compile.js";
import { readTemplate } from "../src/template.js";
import { GAP } from "../templates/scene.js";
import { NEAT, NEAT_SHEET } from "../src/neat.js";
import { dataOf } from "../src/emit.js";
import { every, flat, press as pressed } from "./helpers.js";

const neat = (name) => readFileSync(new URL(`./fixtures/neat/${name}.plan`, import.meta.url), "utf8");
const scene = (...lines) => ['scene("A test", lang="en", palette="green")', ...lines, 'caption = "A test."', 'say = "Look."'].join("\n") + "\n";
/** The compile of a new screen of the model, with the neatness check, as compileStep gives it. */
const checked = (text) => compileAppFile(text, null, false, true);
const step = (input) => compileStep({ read: true, previous: null, cap: 65536, ...input });
/** The line of the name in a template text. */
const lineOf = (text, name) => text.split("\n").find((line) => line.startsWith(`${name} = `));
/** The faults of a compile that start with the name, and the neat faults of the compile that hold each text. */
const of = (faults, name, ...texts) => faults.filter((fault) => fault.startsWith(`${name}: `) && texts.every((text) => fault.includes(text)));
/** The drawn commands of the first frame of a compile, with each group replaced by its children. */
const commands = (result) => flat(Object.values(result.frame.drawing)[0].commands);

test("the colors of the check are the light colors of the style sheet of the app", () => {
  // The kit cannot read Kotlin when it runs, so this test pins its copy to the one style sheet (AlphaTheme.kt AlphaStyle.light).
  const sheet = readFileSync(new URL("../../app/src/main/java/com/alpha/assistant/ui/AlphaTheme.kt", import.meta.url), "utf8");
  const light = /val light = AlphaColors\(([\s\S]*?)\n {4}\)/.exec(sheet)[1];
  const hex = (name) => "#" + new RegExp(`\\b${name} = (?:AlphaTone\\()?Color\\(0xFF([0-9A-F]{6})\\)`).exec(light)[1].toLowerCase();
  expect(NEAT_SHEET.LIGHT).toEqual({ default: hex("ink"), muted: hex("muted"), accent: hex("accent"), surface: hex("card"), success: hex("success"), warning: hex("warning"), error: hex("error") });
  expect("#" + NEAT_SHEET.STAGE.map((value) => value.toString(16).padStart(2, "0")).join("")).toBe(hex("stage"));
});

test("the margin and the contrast of the check are those of the text check of the host (TextRecord.kt), through one shared table", () => {
  const shared = JSON.parse(readFileSync(new URL("./fixtures/text-check.json", import.meta.url), "utf8"));
  expect({ margin: NEAT.margin, contrast: NEAT.contrast }).toEqual(shared);
});

test("fix: the text of a label box stands in its middle, and a box with two texts, a box with parts, and a row keep their texts", async () => {
  const off = await checked(scene('s1 = rect(60, 40, 90, 32, "accent+2", 10)', 's2 = text(70, 52, "Input", "ink", 14)'));
  expect([off.faults, lineOf(off.kept, "s2")]).toEqual([[], 's2 = text(105, 56, "Input", "ink", 14)']);
  // A row with a text at its start, and a box two lines high, keep their texts.
  const row = await checked(scene('s1 = rect(20, 100, 260, 30, "accent+2", 10)', 's2 = text(60, 115, "Speed", "ink", 14)', 's3 = rect(60, 160, 90, 60, "accent+2", 10)', 's4 = text(80, 175, "Two", "ink", 14)'));
  expect([lineOf(row.kept, "s2"), lineOf(row.kept, "s4")]).toEqual(['s2 = text(60, 115, "Speed", "ink", 14)', 's4 = text(80, 175, "Two", "ink", 14)']);
  // LoRA of the example arm: "Модель W" and "заморожена" share one box, so both stay where the model put them.
  const lora = await checked(neat("lora-example"));
  expect([lineOf(lora.kept, "s5"), lineOf(lora.kept, "s6")]).toEqual(['s5 = text(75, 99, "Модель W", "surface", 16)', 's6 = text(75, 120, "заморожена", "surface", 12)']);
  // The fridge of the example arm: the box "Внутри" holds the boxes of its parts, so its title stays at the top.
  expect(lineOf((await checked(neat("fridge-example"))).kept, "s2")).toBe('s2 = text(80, 50, "Внутри", "ink", 15)');
  // The flag of the content base: the stars stand on the field (the last box under them), not on the stripe under the field, so they stay.
  const flag = await checked(scene('s1 = rect(28, 77, 244, 10, "#B31942", 0)', 's2 = rect(28, 77, 98, 69, "#0A3161", 0)',
    's3 = text(77, 83.8, "★   ★   ★", "#FFFFFF", 6.8)', 's4 = text(77, 90.65, "★   ★", "#FFFFFF", 6.8)'));
  expect(lineOf(flag.kept, "s3")).toBe('s3 = text(77, 83.8, "★   ★   ★", "#FFFFFF", 6.8)');
  // A box past the picture is a background: a text on the ground stays.
  expect(lineOf((await checked(scene('s1 = rect(-150, 250, 600, 200, "land", 0)', 's2 = text(60, 270, "Soil", "surface", 14)'))).kept, "s2")).toBe('s2 = text(60, 270, "Soil", "surface", 14)');
});

test("fix: an arrow whose end lies inside a plain box ends at the edge of that box with a gap, and an arrow into a box with parts keeps its end", async () => {
  const boxes = ['s1 = rect(20, 100, 80, 50, "accent+2", 8)', 's2 = text(60, 125, "A", "ink", 14)', 's3 = rect(200, 100, 80, 50, "accent+2", 8)', 's4 = text(240, 125, "B", "ink", 14)'];
  const into = await checked(scene(...boxes, 's5 = arrow(100, 125, 230, 125, "ink", 4)'));
  expect([into.faults, lineOf(into.kept, "s5")]).toEqual([[], `s5 = arrow(100, 125, ${200 - GAP}, 125, "ink", 4)`]);
  // The hair dryer of the rule arm: the air arrow ends inside the body, which holds the fan and the coil.
  const dryer = await checked(neat("dryer-rule"));
  expect(lineOf(dryer.kept, "s12")).toBe('s12 = arrow(13, 124, 43, 124, "water", 4)');
});

test("color: a text on a box with a gradient of the model reads the plain color of the box, and a text on the sky keeps its own color", async () => {
  // LoRA of the example arm: the model wrote "surface" on the dark box, and the kit drew it in the dark ink (the dark text on a dark box).
  const lora = commands(await checked(neat("lora-example")));
  expect(lora.filter((one) => one.type === "text" && ["Модель W", "заморожена"].includes(one.text)).map((one) => one.color)).toEqual(["surface", "surface"]);
  // The thermos of today's prompt: "Чай" on the tea, a gradient of wood to a darker wood, is white.
  const thermos = commands(await checked(neat("thermos-now")));
  expect(thermos.find((one) => one.text === "Чай").color).toBe("#ffffff");
  // The press of the tuning set (tpl-f1-final-u): "surface" on the "ink" box stays light.
  // The tiles of a read screen in "surface" keep the own color of their texts (read.test.js, the stepper).
  const press = await checked(neat("press-final"));
  expect([commands(press).find((one) => one.type === "text" && one.text === "А Б В Г Д").color, press.neat]).toEqual(["surface", []]);
  // The language model of the stage 2 prompt: "ink" on a light "accent+2" box stays the ink, and "surface" on the "accent" box stays light. The
  // host has the last word in each theme (SurfaceStyleWorkflowTest aTextOnAShapeOfARoleReadsInBothThemes).
  // Its texts show at its answer step "Прогноз", and the frame of a stepped screen starts at step 1 (Alpha 52, K3), so the test presses the answer.
  const llmResult = await checked(neat("llm-new")), llmApp = dataOf(llmResult.definition);
  const llmChoice = every(llmResult.definition.ui).find((node) => node.type === "singleChoice");
  const llm = flat(Object.values(pressed(llmResult.definition.initialState, llmApp, llmChoice.action, "Прогноз").surfaces)[0].commands);
  expect(["Кошка сидит на", "Вероятности продолжений", "ковре · полу · диване"].map((text) => llm.find((one) => one.text === text).color)).toEqual(["default", "surface", "default"]);
  // The surface role on a light box gives no fault to the model: the host draws it in the ink of the theme.
  const light = await checked(scene('s1 = rect(60, 40, 120, 40, "accent+2", 8)', 's2 = text(120, 60, "Step", "surface", 14)'));
  expect([commands(light).find((one) => one.text === "Step").color, light.neat]).toEqual(["default", []]);
  // A white text that the model wrote on the light box keeps its color in the kit, with no fault: the host draws it in the ink too.
  expect((await checked(scene('s1 = rect(60, 40, 120, 40, "accent+2", 8)', 's2 = text(120, 60, "Step", "#ffffff", 14)'))).neat).toEqual([]);
  // A text on the sky (a gradient that fades out) keeps its own color.
  const sky = commands(await checked(scene('s1 = text(150, 40, "Sky", "ink", 14)')));
  expect(sky.find((one) => one.text === "Sky").color).toBe("default");
});

test("neat: two texts on each other, as on the owner's phone: a scene of a language model with the answer and the word Модель under a ball", async () => {
  const ball = ['scene("Как отвечает языковая модель", lang="ru", palette="indigo")', 's1 = circle(150, 110, 60, "accent")',
    's2 = text(150, 200, "Модель", "ink", 18)', 's3 = text(150, 206, "Ответ: «Здравствуйте», «мир»!", "ink", 16)',
    'caption = "Модель пишет ответ по одному слову."', 'say = "Посмотри, как модель отвечает."'].join("\n") + "\n";
  const result = await checked(ball);
  expect(of(result.neat, "s3", "«Здравствуйте»", '"Модель"', "s2").length).toBe(1);
  // Two texts with a gap of 4 units do not touch.
  expect((await checked(scene('s1 = text(150, 100, "One", "ink", 14)', 's2 = text(150, 118, "Two", "ink", 14)'))).neat).toEqual([]);
});

test("neat: an arrow through a text, the fridge of the example arm", async () => {
  const result = await checked(neat("fridge-example"));
  expect(of(result.neat, "s15", "arrow", '"Испаритель"', "s5").length).toBe(1);
  expect(of(result.neat, "s13", "arrow", '"Конденсатор"', "s7").length).toBe(1);
});

test("neat: the other kinds, each with a real plan of the template check, and boxes that touch", async () => {
  // A dark text on the dark rod of the pendulum element (tpl-lib-final-m).
  expect(of((await checked(neat("pendulum-final"))).neat, "s3", "hard to read", "s2").length).toBe(1);
  // A label wider than the mountain that holds it (tpl-luna-v).
  expect(of((await checked(neat("snow-line-luna"))).neat, "s4", "wider than", "s1").length).toBe(1);
  // A fraction bar drawn after its fraction covers it (tpl-lib-final-m).
  expect(of((await checked(neat("half-final"))).neat, "s2", "s3 covers", '"10/15"').length).toBe(1);
  // An arrow through the compressor box (tpl-lib-none-o).
  expect(of((await checked(neat("fridge-none"))).neat, "s14", "passes through the shape s9").length).toBe(1);
  // An emoji has its own colors, so the contrast of its text color is no fault (tpl-lib-final3-n, the battery of the satellite).
  expect((await checked(neat("satellite-final"))).neat).toEqual([]);
  // No plan of the 1222 kept template plans has two word boxes that touch, so this case is written here.
  const touch = await checked(scene('s1 = rect(40, 100, 100, 40, "accent+2", 8)', 's2 = text(90, 120, "Input", "ink", 14)', 's3 = rect(140, 100, 100, 40, "accent+2", 8)', 's4 = text(190, 120, "Output", "ink", 14)'));
  expect(of(touch.neat, "s3", "touches the box s1").length).toBe(1);
});

test("neat: a text that an edge cuts, the thermos of today's prompt", async () => {
  const result = await checked(neat("thermos-now"));
  // The label runs past the left edge of the picture, and the walls of the thermos cut it.
  expect(of(result.neat, "s8", "edge of the picture", '"Двойные стенки"').length).toBe(1);
  expect(of(result.neat, "s8", "edge of the shape s2", '"Двойные стенки"').length).toBe(1);
});

test("neat: a fault only at a later step and at a later time of play", async () => {
  const later = await checked(scene('control = steps("Step", ["One", "Two"], "One")', 's1 = text(150, 100, "Top", "ink", 14)',
    's2 = text(150, $/v == "Two" ? 102 : 200, "Low", "ink", 14)', 'say1 = "One."', 'say2 = "Two."').replace('caption = "A test."\nsay = "Look."\n', ""));
  expect(of(later.neat, "s2", '"Low"', '"Top"').length).toBe(1);
  const play = await checked(scene('play = play("Move", 0, 100, 10)', 's1 = text(150, 100, "Fixed", "ink", 14)', 's2 = text(50 + $/t, 100, "Moving", "ink", 14)'));
  expect(of(play.neat, "s2", '"Moving"', '"Fixed"').length).toBe(1);
});

test("neat: a fault keeps the screen: the definition stays, no line is left out, and the faults hold it for the repair call", async () => {
  const result = await checked(neat("fridge-example"));
  expect([result.definition !== null, result.leftOut, result.neat.length > 0, result.neat.every((fault) => result.faults.includes(fault))]).toEqual([true, [], true, true]);
  expect(result.faults.filter((fault) => !result.neat.includes(fault))).toEqual([]);
});

test("neat: a preview, a ready screen of the base, a change of a stored screen, and the content build get no check", async () => {
  const text = neat("fridge-example");
  // The content build compiles each screen of the base with the default arguments: a neat fault must not take a screen out of the catalog.
  expect((await compileAppFile(text)).faults).toEqual([]);
  const preview = await previewStep({ text });
  expect(preview.kind).toBe("preview");
  const first = await checked(text), previous = { appFile: first.kept, stateSchema: JSON.stringify(first.definition.stateSchema), state: JSON.stringify(first.definition.initialState) };
  const change = await step({ text: 'caption = "Холодильник уносит тепло наружу."', plan: first.kept, previous });
  expect([change.result.definition !== null, change.result.neat ?? []]).toEqual([true, []]);
});

test("guard: a repair reply that breaks a line of a plan with only neat faults keeps the plan, and a repair that fixes it is taken", async () => {
  const plan = neat("fridge-example"), first = await step({ text: plan, plan: null });
  expect([first.result.neat.length > 0, first.result.faults.length === first.result.neat.length]).toEqual([true, true]);
  const broken = await step({ text: 's15 = arrow(80, 222, 80, "x", "ink", 4)\n', plan: first.text });
  expect([broken.text, broken.result.leftOut, broken.result.definition !== null]).toEqual([first.text, [], true]);
  const moved = await step({ text: 's5 = text(80, 200, "Испаритель", "ink", 13)\n', plan: first.text });
  expect([lineOf(moved.text, "s5"), moved.result.leftOut]).toEqual(['s5 = text(80, 200, "Испаритель", "ink", 13)', []]);
});

test("neat: the read of a template keeps each line of a scheme that the kit does not fix", () => {
  const read = readTemplate(neat("fridge-example"));
  expect(read.faults).toEqual([]);
});

test("neat: the point of a leader label is its place, as the center of a ring is (the owner's fold, 2026-12-02)", async () => {
  // A model gives one place to a ring and to the leader label of the thing in it. The point stood 50 units off the ring, because the place
  // of the mark was the middle of its line.
  const drawn = Object.values((await checked(scene('s1 = use("ring", 150, 100, 100)', 's2 = use("leader_label", 150, 100, 100, label="Here")'))).frame.drawing)[0].commands;
  const at = (group, type) => { const child = group.children.find((one) => one.type === type); return [group.transform[4] + child.x, group.transform[5] + child.y]; };
  const ring = at(drawn[0], "arc");
  expect(at(drawn[1], "circle")).toEqual([ring[0] + 46, ring[1] + 46]);
  expect(drawn.find((one) => one.text === "Here")).toMatchObject({ x: 236, y: 36, align: "start" });
});
