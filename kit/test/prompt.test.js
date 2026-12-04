// The plan prompt (kit/prompt.md) against the kit: each kind, each option, and each icon that the prompt names exists,
// and each example plan of the prompt compiles with no fault. So the prompt and the kit cannot differ.

import { expect, test } from "bun:test";
import { readFileSync } from "node:fs";
import { createContext, runInContext } from "node:vm";
import { ICON_NAMES } from "../src/core.js";
import { HOST_ICONS } from "../src/icons.js";
import { BUDGET, TEMPLATE_HEAD } from "../src/template.js";
import { compileStep } from "../src/compile.js";
import { WALKS } from "../src/form-base.js";
import { LIBRARY, entryOf, useEntries } from "../src/library.js";
import * as prompts from "../prompt.js";
import { PROMPT as SECTIONS, changeText, repairText } from "../prompt.js";
import { bundle, promptAsset } from "../build.js";
import { every, faultsOf, valueAt } from "./helpers.js";

const SYSTEM = SECTIONS.System;
/** Each kind of the list "Kinds." as [kind, its paragraph]: the line need NAME = kind(...) and the lines under it. */
const KINDS = SYSTEM.slice(SYSTEM.indexOf("Kinds."), SYSTEM.indexOf("\nFormulas:")).split(/\n(?=need NAME = )/).slice(1)
  .map((paragraph) => [/^need NAME = (\w+)\(/.exec(paragraph)[1], paragraph]);
/** The examples of the prompt as [request, plan]: the lines after "Request:" up to an empty line. */
const EXAMPLES = [...SYSTEM.matchAll(/^Request: (.*)\n((?:.+\n?)+)/gm)].map(([, request, plan]) => [request, plan]);
const optionsIn = (text) => [...new Set([...text.matchAll(/\b([A-Za-z]+)=/g)].map(([, key]) => key))];
/** A task text of prompt.json with each placeholder filled one time, as the host fills it. */
const fill = (template, values) => template.replace(/\{\{(\w+)\}\}/g, (_, key) => values[key]);

test("prompt: the file has the sections System, Repair, Dialogue, Change, Template, Template library, Template photos, Template repair, Template change, Template rest, Template data, Telling, and Telling listeners", () => {
  expect(Object.keys(SECTIONS)).toEqual(["System", "Repair", "Dialogue", "Change", "Template", "Template library", "Template photos", "Template repair", "Template change", "Template rest", "Template data", "Telling", "Telling listeners"]);
  // The section Template library is one line over the candidates that the host puts in (stage 6, S3), so it is short.
  for (const [name, text] of Object.entries(SECTIONS)) expect([name, text.length > (name === "Template library" ? 40 : 100)]).toEqual([name, true]);
  expect(SECTIONS["Template library"]).toContain("{{candidates}}");
  expect(KINDS.length).toBe(17);
  expect(EXAMPLES.length).toBe(4);
});

test("prompt: the section System names no hole and no rule that only kept a look option from a fault, and a request that no kind serves gets outside (K1 item 5)", () => {
  // The first loop of the app takes no plan with a section of its own lines, so the prompt names no hole, and the kit still has the kind.
  expect(KINDS.map(([kind]) => kind)).not.toContain("hole");
  expect(SYSTEM).not.toContain("Components:");
  // A look option that cannot apply is a note of the kit now (A0-K4).
  expect(SYSTEM).not.toContain("which takes no icon");
  expect(SYSTEM).not.toContain("never with add=false");
  expect(SYSTEM.split("\n").find((line) => line.includes('outside("other")'))).toContain("a main thing that no kind below gives");
});

test("prompt (K1 fix 4): outside has a sixth word, other, for a main thing that no kind gives, and the section Repair names no component line", () => {
  expect([...SYSTEM.matchAll(/outside\("(\w+)"\)/g)].map(([, word]) => word)).toEqual(["game", "drawing", "3d", "picture", "device", "other"]);
  expect(SECTIONS.Repair).toContain("delete NAME removes a need line, and delete $/NAME removes a state line");
  expect(SECTIONS.Repair).not.toContain("component");
});

test("prompt (task 1): the section Change is one paragraph that names the changed lines, delete NAME, and outside", () => {
  const change = SECTIONS.Change;
  expect(change.split("\n")).toHaveLength(1);
  for (const part of ["delete NAME", 'outside("', 'outside("other")', "Do not rename a need or a field", "Reply with lines only."]) expect([part, change.includes(part)]).toEqual([part, true]);
  expect(changeText({ request: "Add a note", plan: "P\n\n" })).toBe(`Add a note\n\nYour app file:\nP\n\n${change}`);
});

test("svg pictures: the task text of a screen call carries the level of drawing of its mode, and prompt.json holds each level for the host", () => {
  const { LEVELS, taskText } = prompts;
  expect(Object.keys(LEVELS)).toEqual(["simple", "medium"]);
  expect(taskText({ request: "Покажи фен", level: "simple" })).toBe(`User request: Покажи фен\n${LEVELS.simple}\n${taskText({ request: "Покажи фен" }).slice("User request: Покажи фен\n".length)}`);
  expect([/10 to 14 elements/.test(LEVELS.simple), /18 to 26 elements/.test(LEVELS.medium)]).toEqual([true, true]);
  expect(promptAsset().pictureLevels).toEqual(LEVELS);
});

test("prompt.json (task 1): it holds each section of prompt.md and the two templates, and a filled template is the text that the model check sends", () => {
  const asset = promptAsset();
  expect(Object.keys(asset)).toEqual(["system", "repair", "dialogue", "change", "repairTask", "changeTask", "template", "templateLibrary", "templatePhotos", "templateRepairTask", "templateChangeTask", "templateRestTask", "templateHead", "templateData", "dataHead", "pictureLevels", "walks", "telling", "templateTelling"]);
  // The host checks a spoken answer with no screen by the walk of its listener (TellingCheck.kt, G9).
  expect(asset.walks).toEqual(WALKS);
  expect([asset.system, asset.repair, asset.dialogue, asset.change, asset.template]).toEqual([SECTIONS.System, SECTIONS.Repair, SECTIONS.Dialogue, SECTIONS.Change, SECTIONS.Template]);
  // templateHead is the source of the pattern of a first line, not a text of the prompt, so it is short. pictureLevels holds a text for each level.
  const { templateHead, dataHead, templateLibrary, pictureLevels, walks, telling, templateTelling, ...texts } = asset;
  expect(templateLibrary).toBe(SECTIONS["Template library"]);
  expect(templateHead).toBe(TEMPLATE_HEAD.source);
  expect(new RegExp(dataHead).test('chart("T", lang="en")') && !new RegExp(dataHead).test('scene("T", lang="en")')).toBe(true);
  expect(Object.values(texts).filter((text) => typeof text !== "string" || text.length < 100 || text.includes("undefined"))).toEqual([]);
  for (const part of ["{{task}}", "{{plan}}", "- {{faults}}"]) expect([part, asset.repairTask.includes(part)]).toEqual([part, true]);
  expect([asset.repairTask.endsWith(SECTIONS.Repair), asset.changeTask.endsWith(SECTIONS.Change)]).toEqual([true, true]);
  // The host fills each placeholder one time: the plan with trimEnd, and the faults joined by "\n- ".
  const plan = 'app("T", lang="en")\nneed a = content("a")\n', faults = ["f1", "f2"];
  expect(fill(asset.repairTask, { task: "TASK", plan: plan.trimEnd(), faults: faults.join("\n- ") })).toBe(repairText({ task: "TASK", plan, faults }));
  expect(fill(asset.changeTask, { request: "Add a note", plan: plan.trimEnd() })).toBe(changeText({ request: "Add a note", plan }));
});

test("prompt (K2): the timer paragraph keeps the rest between two rounds and names cycle=true for a cycle of two phases", () => {
  const timer = KINDS.find(([kind]) => kind === "timer")[1];
  expect(timer).toContain("a rest phase of rest seconds is between two rounds");
  expect(timer).toContain("With cycle=true each round is the work phase and then the rest phase, also the last round,");
  expect(timer).toContain("a timer of one round with a rest runs both phases");
  expect(optionsIn(timer)).toContain("cycle");
});

test("prompt (P3): the entries paragraph names the count of check fields that puts each label over its mark, and its sort by a choice compiles", async () => {
  const entries = KINDS.find(([kind]) => kind === "entries")[1], sortBy = 'sort=$/by == "aisle" ? $aisle : $name';
  expect([entries.includes("more than two check fields"), entries.includes(sortBy)]).toEqual([true, true]);
  const { compileAppFile } = await import("../src/compile.js");
  const circles = async (count) => JSON.stringify((await compileAppFile(['app("T", lang="en")', `need days = entries("Days", fields={name: "text", ${["a", "b", "c"].slice(0, count).map((field) => `${field}: "check"`).join(", ")}})`].join("\n"))).definition).includes('"variant":"circle"');
  expect([await circles(2), await circles(3)]).toEqual([false, true]);
  expect(await faultsOf('need by = input("choice", "Order by", "aisle", options=["aisle", "name"])', `need items = entries("Items", fields={name: "text", aisle: "text"}, ${sortBy})`)).toEqual([]);
});

test("prompt (P4): the section System says what a request implies, and each form that it names compiles and gives what it says", async () => {
  const { compileAppFile } = await import("../src/compile.js"), { settings } = await import("../src/core.js");
  const entries = KINDS.find(([kind]) => kind === "entries")[1];
  for (const part of ["Plan what the request asks for, and nothing more", "What a request implies is a part of what it asks for.", 'such as "top five" or "up to three", is max= of the entries',
    "The first screen of an app must not be empty"]) expect([part, SYSTEM.includes(part)]).toEqual([part, true]);
  expect(optionsIn(entries)).toContain("max");
  const shown = (result, name) => {
    expect(result.faults).toEqual([]);
    return valueAt(result.definition.initialState, every(result.definition.ui).find((node) => node.bind?.includes(name) || node.text === name)?.bind);
  };
  // The total of a budget is the main figure, the sum of each group is one line of text in the form of the prompt, and the first tab holds the chart with the total.
  // The sums are joined by " · ", because ", " beside a decimal comma hides where a sum ends, as in "Comida: 19,75, Casa: 300,00" (task P4b).
  const line = /content\(join\(map\(groups\(.*?\), " · "\)\)/.exec(SYSTEM)?.[0];
  const budget = await compileAppFile(['app("Costs", lang="en")', 'need total = figure("money", "This month", sum($/costs, $amount), example=[{costs: [{amount: 1}, {amount: 2}]}, 3])',
    'need chart = chart("By category", groups($/costs, $category, $amount), $key, $value)', `need byCategory = ${line}`,
    'need costs = entries("Costs", fields={category: ["Food", "Home"], amount: "money"}, rows=[{category: "Food", amount: 1.1}, {category: "Food", amount: 2.2}, {category: "Home", amount: 5}])',
    'need pages = tabs(["Summary", "Add"], [[total, chart, byCategory], [costs]])'].join("\n"));
  expect([typeof line, shown(budget, "byCategory")]).toEqual(["string", "Food: 3.3 · Home: 5"]);
  expect(every(budget.definition.ui).find((node) => node.children?.some((child) => child.type === "chart")).children.map((node) => [node.type, node.variant])).toEqual([["card", "hero"], ["chart", undefined], ["text", undefined]]);
  // A number that limits a list: the hero count shows the rows against max=.
  expect(shown(await compileAppFile('app("Top", lang="en")\nneed tasks = entries("Top five", fields={task: "text"}, reorder=true, max=5, countText="Ranked")'), "Ranked")).toBe("0 / 5");
  // A weekend starts on the coming Saturday, and the end of a range one day later, on each day of a week.
  const saturday = /addDays\(today\(\), \(13 - weekday\(today\(\)\)\) % 7\)/.exec(SYSTEM)[0], end = /addDays\(\$\/start, 1\)/.exec(SYSTEM)[0], now = settings.now;
  try {
    for (const [today, start, last] of [["2026-11-16", "2026-11-21", "2026-11-22"], ["2026-11-20", "2026-11-21", "2026-11-22"], ["2026-11-21", "2026-11-21", "2026-11-22"], ["2026-11-22", "2026-11-28", "2026-11-29"]]) {
      settings.now = () => Date.parse(`${today}T12:00:00`);
      const trip = await compileAppFile(['app("Trip", lang="en")', `need start = input("date", "From", ${saturday})`, `need end = input("date", "To", ${end})`].join("\n"));
      expect([today, trip.faults, trip.definition.initialState.start, trip.definition.initialState.end]).toEqual([today, [], start, last]);
    }
  } finally { settings.now = now; }
});

test("prompt (B1): the input paragraph names each kind of input of the kit, a slider for a value that changes a drawing or a 3D model, and the section Dialogue names it", async () => {
  const input = KINDS.find(([kind]) => kind === "input")[1];
  const named = [.../kind: ((?:"\w+", )*"\w+")\./.exec(input)[1].matchAll(/"(\w+)"/g)].map(([, kind]) => kind);
  // The fault of an unknown kind lists each kind of the kit.
  const kit = /Use one of the kinds ((?:\w+, )*\w+)/.exec((await faultsOf('need x = input("nothing", "X", 1)')).find((fault) => fault.includes("is not built")))[1].split(", ");
  expect([named.toSorted(), named.includes("slider")]).toEqual([kit.toSorted(), true]);
  expect(input).toContain('"slider" is a number that the person drags from min= to max=, for a value that changes a drawing or a 3D model.');
  expect(SECTIONS.Dialogue).toContain('A number that changes the main visual is an input of kind "slider".');
  // A drawing and a 3D model that read the value of a slider: a liveInput of the slider draws each one again at the new value.
  const { handle } = await import("../src/run.js"), { built } = await import("./helpers.js");
  const slider = 'need angle = input("slider", "Angle", 0, min=0, max=360, step=30)';
  const visuals = [['need orbit = drawing("Orbit", 300, 300, [circle(150, 150, 95, "ink", stroke=true), circle(150 + 95 * cos($/angle), 150 - 95 * sin($/angle), 15, "sand")])', "orbit_view"],
    ['need crane = model3d("Crane", [box("", 0, 0.5, 0, 2, 1, 2, "surface"), box("arm", 1.5 * cos($/angle), 1.5, 1.5 * sin($/angle), 0.4, 0.4, 0.4, "accent")], turn=false, explode=false)', "crane_model"]];
  for (const [visual, surface] of visuals) {
    expect([surface, await faultsOf(visual, slider)]).toEqual([surface, []]);
    const { definition, app } = await built('app("T", lang="en")', visual, slider);
    const send = (state, event) => handle({ artifactId: "kit-test", revision: 1, state, event }, app);
    const opened = send(definition.initialState, { type: "open" }), moved = send(opened.state, { type: "liveInput", actionId: "angle_field", value: 90 });
    const drawn = (reply) => JSON.stringify(reply.surfaces[surface].commands);
    expect([surface, moved.state.angle, drawn(opened) === drawn(moved)]).toEqual([surface, 90, false]);
  }
});

test("prompt: each kind that the prompt names is a part of the kit", async () => {
  for (const [kind] of KINDS) expect((await faultsOf(`need x = ${kind}()`)).filter((fault) => fault.includes("no part for need kind"))).toEqual([]);
});

test("prompt: each option that the prompt names for a kind is an option of its part", async () => {
  let checked = 0;
  for (const [kind, paragraph] of KINDS) {
    // A drawing takes no option: visible= and stroke= of its paragraph are options of a shape.
    if (kind === "drawing") {
      expect(optionsIn(paragraph)).toEqual(["visible", "stroke"]);
      expect(await faultsOf('need d = drawing("D", 100, 100, [circle(50, 50, 10, "ink", visible=true, stroke=true)])')).toEqual([]);
      continue;
    }
    const options = optionsIn(paragraph);
    checked += options.length;
    const faults = kind === "button" ? await faultsOf("$/x = 0", "need shown = content(text($/x))", `need x = button("B", inc($/x), ${options.map((key) => `${key}=${key === "icon" ? '"Plus"' : key === "variant" ? '"filled"' : "true"}`).join(", ")})`)
      : (await faultsOf(`need x = ${kind}(${options.map((key) => `${key}=1`).join(", ")})`)).filter((fault) => /has no option|has no property/.test(fault));
    expect([kind, faults]).toEqual([kind, []]);
  }
  expect(checked).toBeGreaterThan(80);
});

test("prompt: each icon of the list is an icon of Alphy or of the kit", () => {
  const icons = /An icon is one of these names: (.*)\./.exec(SYSTEM)[1].split(", ");
  expect(icons.length).toBeGreaterThan(150);
  expect(icons.filter((name) => !HOST_ICONS.includes(name) && !Object.hasOwn(ICON_NAMES, name))).toEqual([]);
});

for (const [index, [request, plan]] of EXAMPLES.entries()) test(`prompt: example ${index + 1} compiles with no fault (${request.slice(0, 40)})`, async () => {
  const { compileAppFile } = await import("../src/compile.js");
  const result = await compileAppFile(plan);
  expect(result.faults).toEqual([]);
  expect(result.definition).not.toBeNull();
});

// ---- The template sections (stage templates plan, Task 2).

const TEMPLATE = SECTIONS.Template ?? "";
/**
 * The examples of the section Template as [request, reply]: the line "Request:" and the lines between the two fence lines under it. Lines between
 * the request and the fence are the host line of the request, such as the candidates of the library (stage 6, S3).
 */
const TEMPLATE_EXAMPLES = [...TEMPLATE.matchAll(/^Request: (.*)\n(?:(?!```|Request: ).*\n)*```\n([\s\S]*?)```$/gm)].map(([, request, reply]) => [request, reply]);
const ship = readFileSync(new URL("./fixtures/template/ship.plan", import.meta.url), "utf8");
/**
 * Compiles each example of the section Template with the entries of the kit and the pictures of its candidate lines that the base lacks, such as
 * the giraffe of the show example: the prompt teaches the form with pictures that no request of a check names.
 */
async function exampleSteps() {
  const before = [...new Set(LIBRARY.entries.values())];
  const more = [...TEMPLATE.matchAll(/^- ([a-z]+\.[a-z_]+\.[a-z_]+) \(picture\): (.*)$/gm)].filter(([, id]) => !entryOf(id))
    .map(([, id, line]) => ({ id, kind: "picture", names: {}, line: { en: line }, box: [100, 75], file: { path: "", width: 1024, height: 768, alpha: false } }));
  useEntries([...before, ...more]);
  try {
    return await Promise.all(TEMPLATE_EXAMPLES.map(async ([request, reply]) => [request, reply, await compileStep({ text: reply, plan: null, read: true, previous: null, cap: 65536 })]));
  } finally { useEntries(before); }
}

test("theFreeHashStays", () => {
  // The free records and fixtures carry this hash, so a template section is in no part of it.
  expect(prompts.PROMPT_HASH).toBe("69759b168bc3");
});

test("theTemplateHashIsItsOwn", () => {
  const { PROMPT_HASH, TEMPLATE_HASH, hashOf } = prompts, names = ["Template", "Template repair", "Template change"];
  expect(TEMPLATE_HASH).toMatch(/^[0-9a-f]{12}$/);
  expect(TEMPLATE_HASH).not.toBe(PROMPT_HASH);
  expect(hashOf(names)).toBe(TEMPLATE_HASH);
  // One changed word of a template section gives another template hash, and the free hash stays.
  const copy = { ...SECTIONS, Template: SECTIONS.Template.replace(/\bcaption\b/, "kaption") };
  expect(copy.Template).not.toBe(SECTIONS.Template);
  expect([hashOf(names, copy) === TEMPLATE_HASH, hashOf(["System", "Repair", "Dialogue", "Change"], copy)]).toEqual([false, PROMPT_HASH]);
});

test("eachTemplateExampleCompilesClean", async () => {
  // Each fence pair of the section is the reply of an example.
  expect(TEMPLATE.split("```").length - 1).toBe(TEMPLATE_EXAMPLES.length * 2);
  const words = [], outside = [];
  for (const [request, , step] of await exampleSteps()) {
    if (step.kind === "outside") { outside.push(step.word); continue; }
    expect([request, step.result.faults, step.result.leftOut, step.result.definition === null]).toEqual([request, [], [], false]);
    words.push(step.result.template);
  }
  expect([...new Set(words)].sort()).toEqual(["cells", "collect", "items", "picture", "predict", "scene", "show"]);
  expect(outside.length).toBeGreaterThan(0);
});

test("each example of Template compiles clean with its narration", async () => {
  // Plan "one scene", Task 26: each template example teaches the narration lines, and a steps scene and a steps picture have one say line for each step.
  let stepped = 0;
  for (const [request, reply, step] of await exampleSteps()) {
    if (step.kind === "outside") continue;
    const says = step.result.kept.split("\n").filter((line) => line.startsWith("say"));
    expect([request, step.result.faults, step.result.leftOut, says.length > 0]).toEqual([request, [], [], true]);
    const steps = /^control = steps\("[^"]*", \[(.*?)\]/m.exec(reply);
    if (steps) { stepped++; expect([request, says.length]).toEqual([request, steps[1].split(",").length]); }
  }
  expect(stepped).toBe(2);
});

test("theTemplateSectionStatesTheBudget", () => {
  // The rules state each cap: the text caps 30, 28, 32, 140, 12, 14, and the list caps 6, 12, 100. The examples do not count.
  const rules = TEMPLATE.replace(/```[\s\S]*?```/g, "");
  for (const [name, cap] of Object.entries(BUDGET)) expect([name, cap, new RegExp(`\\b${cap}\\b`).test(rules)]).toEqual([name, cap, true]);
});

test("theTemplateTasksHaveTheirPlaceholders", () => {
  const asset = promptAsset(), faults = ["f1", "f2"];
  for (const part of ["{{task}}", "{{plan}}", "{{faults}}"]) expect([part, asset.templateRepairTask?.includes(part)]).toEqual([part, true]);
  for (const part of ["{{request}}", "{{plan}}"]) expect([part, asset.templateChangeTask?.includes(part)]).toEqual([part, true]);
  expect([asset.templateRepairTask.endsWith(SECTIONS["Template repair"]), asset.templateChangeTask.endsWith(SECTIONS["Template change"])]).toEqual([true, true]);
  // The host fills them as the free task texts: the plan with trimEnd, and the faults joined by "\n- ".
  expect(fill(asset.templateRepairTask, { task: "TASK", plan: ship.trimEnd(), faults: faults.join("\n- ") })).toBe(prompts.templateRepairText({ task: "TASK", plan: ship, faults }));
  expect(fill(asset.templateChangeTask, { request: "Add a sun", plan: ship.trimEnd() })).toBe(prompts.templateChangeText({ request: "Add a sun", plan: ship }));
});

test("theBundleReadsATemplate", async () => {
  // The sandbox of the host: a fresh context of the language with the bundle and nothing more.
  const context = createContext();
  runInContext(await bundle(), context);
  const input = { text: ship, plan: null, read: true, previous: null, cap: 65536 };
  const step = JSON.parse(await runInContext(`compileStep(${JSON.stringify(input)}).then(JSON.stringify)`, context));
  expect([step.kind, step.text, step.result.faults, step.result.template, step.result.definition === null]).toEqual(["plan", ship, [], "scene", false]);
});

test("theRestSectionChangesNoHash", () => {
  // The hashes of the free records and of the records of gate 2b: the rest section came after them.
  const { PROMPT_HASH, TEMPLATE_HASH, hashOf } = prompts, rest = SECTIONS["Template rest"];
  expect([PROMPT_HASH, TEMPLATE_HASH]).toEqual(["69759b168bc3", "cb880a59856f"]);
  expect(rest?.length).toBeGreaterThan(100);
  const copy = { ...SECTIONS, "Template rest": `${rest} Write it.` };
  expect([hashOf(["System", "Repair", "Dialogue", "Change"], copy), hashOf(["Template", "Template repair", "Template change"], copy)]).toEqual([PROMPT_HASH, TEMPLATE_HASH]);
  // The task text of a rest call: the task and the complete lines so far, filled as the host fills the other task texts.
  const asset = promptAsset();
  for (const part of ["{{task}}", "{{plan}}"]) expect([part, asset.templateRestTask?.includes(part)]).toEqual([part, true]);
  expect(asset.templateRestTask.endsWith(rest)).toBe(true);
  expect(fill(asset.templateRestTask, { task: "TASK", plan: ship.trimEnd() })).toBe(prompts.templateRestText({ task: "TASK", plan: ship }));
});

const DATA = SECTIONS["Template data"] ?? "";
/** The examples of the section Template data as [request, excerpts, reply]: the request, its source excerpt lines, and the lines between the fences. */
const DATA_EXAMPLES = [...DATA.matchAll(/^Request: (.*)\n((?:Source \[\d+\] excerpt: .*\n)*)```\n([\s\S]*?)```$/gm)].map(([, request, excerpts, reply]) => [request, excerpts, reply]);

test("the data family has its own section and hash, and the explain sections and hashes stay (block 2 plan, D1)", () => {
  const { PROMPT_HASH, TEMPLATE_HASH, DATA_HASH, hashOf } = prompts;
  expect([PROMPT_HASH, TEMPLATE_HASH]).toEqual(["69759b168bc3", "cb880a59856f"]);
  expect(DATA_HASH).toBe(hashOf(["Template data", "Template repair", "Template change"]));
  expect([DATA_HASH === TEMPLATE_HASH, DATA_HASH === PROMPT_HASH]).toEqual([false, false]);
  // The explain prompt does not grow: it names no data form.
  for (const word of ["compare(", "table(", "chart(", "nodata("]) expect([word, SECTIONS.Template.includes(word)]).toEqual([word, false]);
  expect(promptAsset().templateData).toBe(DATA);
});

test("each example of Template data compiles clean with its narration, and a searched example passes the host check of its excerpts", async () => {
  expect(DATA.split("```").length - 1).toBe(DATA_EXAMPLES.length * 2);
  const words = [];
  for (const [request, excerpts, reply] of DATA_EXAMPLES) {
    const data = excerpts ? { excerpts, site: "example.org", time: "now" } : null;
    const step = await compileStep({ text: reply, plan: null, read: true, previous: null, cap: 65536, data });
    expect([request, step.result.faults, step.result.leftOut, step.result.kept.includes("\nsay = ")]).toEqual([request, [], [], true]);
    if (data) expect([request, step.result.rejected]).toEqual([request, null]);
    words.push(step.result.template);
  }
  expect(words.sort()).toEqual(["chart", "compare", "nodata", "plot", "plot", "table"]);
});

test("the section Template data states the caps of the data forms", () => {
  const rules = DATA.replace(/```[\s\S]*?```/g, "");
  for (const cap of [30, 16, 12, 4, 32, 140, 110, 6, 8, 2, 3]) expect([cap, new RegExp(`\\b${cap}\\b`).test(rules) || (cap === 3 && rules.includes("t3"))]).toEqual([cap, true]);
});

test("motion takes the template: a first screen gets a play line, a change adds one, and a diagram gets a parts control (block 2 plan, M3 and C3)", async () => {
  const rules = TEMPLATE.replace(/```[\s\S]*?```/g, "");
  // M3: the rule of outside names no thing that moves by itself, and the scene names the play line and the parts control.
  expect(/outside\("other"\)/.test(rules) && !/moves by itself, or any other thing/.test(rules)).toBe(true);
  expect(["play = play(LABEL, FROM, TO, SECONDS)", "control = parts(LABEL, [PART, ...])"].map((form) => rules.includes(form))).toEqual([true, true]);
  // C3: a change to motion is changed lines with a play line.
  expect(SECTIONS["Template change"]).toContain("When the screen is a scene and the person asks that the picture moves by itself, add the line play = play(LABEL, FROM, TO, SECONDS)");
  // One example teaches play, one a parts control over a ready object, and one (stage 7b, R3) the parts of a thing with no ready object at their points. Each compiles clean.
  const play = TEMPLATE_EXAMPLES.filter(([, reply]) => /^play = play\(/m.test(reply)), parts = TEMPLATE_EXAMPLES.filter(([, reply]) => /^control = parts\(/m.test(reply));
  expect([play.length, parts.length]).toEqual([1, 2]);
  const steps = await Promise.all(parts.map(([, reply]) => compileStep({ text: reply, plan: null, read: true, previous: null, cap: 65536 })));
  expect(steps.map((step) => [step.result.faults, step.result.kept.split("\n").filter((line) => line.startsWith("say")).length])).toEqual([[[], 3], [[], 4]]);
  expect(parts[1][1]).toContain('part("flame", 150, 64)');
});

// The telling plan of 2026-12-02: the rules of telling are one text for each source of spoken text, with a part for each listener (T6).
const TELLING = SECTIONS.Telling ?? "", LISTENERS = [...(SECTIONS["Telling listeners"] ?? "").matchAll(/^- (\w+), ([^:]+): (.+)$/gm)];
const fitOf = (key) => LISTENERS.find(([, one]) => one === key)?.[3] ?? "";

test("T6: the rules of telling are one shared text with a part for each listener, and the asset holds them filled for each listener", () => {
  const asset = promptAsset();
  expect(LISTENERS.map(([, key]) => key)).toEqual(Object.keys(WALKS));
  expect(Object.keys(asset.telling)).toEqual(Object.keys(WALKS));
  for (const [, key, name, fit] of LISTENERS) {
    expect(asset.telling[key]).toBe(TELLING.replace("{{listener}}", name).replace("{{fit}}", fit));
    const { steps, say, sentences } = WALKS[key];
    // A child listener gets its sentences of a step beside the cap (the longer telling of 2026-12-04, T1, T2), and teen and adult keep the line of one sentence (T3).
    const line = sentences ? `each narration line is ${sentences} short sentences with at most ${say} characters in all` : `each narration line has at most ${say} characters`;
    expect(asset.templateTelling[key]).toBe(`${asset.telling[key]}\nA walk on this screen has at most ${steps} steps, and ${line}.`);
  }
  // No rule names a topic: the rules hold no quoted example and no placeholder of a topic.
  for (const text of [TELLING, SECTIONS["Telling listeners"]]) expect(/[«»"“”]/.test(text)).toBe(false);
  for (const text of Object.values(asset.telling)) expect(text).not.toMatch(/\{\{/);
});

test("T3, T4, T4a, T7: the rules give the direct answer first, then each link, nothing untrue, and the fit of the listener", () => {
  expect(TELLING).toContain("The direct answer comes first, in one plain sentence");
  expect(TELLING).toContain("never hold the answer back");
  expect(TELLING).toContain("Never jump from a cause to a result that needs a step between them");
  expect(TELLING).toContain("Never say a thing that is not true to make a sentence shorter or simpler: leave a detail out before you bend it");
  expect(TELLING).toContain("Never use a fixed opening, a fixed ending");
  // T4a: a small child hears no term in the direct answer and one picture of its life from the first step on, and an adult a plain explanation of each term.
  for (const key of ["child4", "child7"]) {
    expect([key, fitOf(key)]).toEqual([key, expect.stringContaining("No term in the direct answer")]);
    expect([key, fitOf(key)]).toEqual([key, expect.stringContaining("Name it in the first step and say how it is like the thing of the question. Bring the same comparison back by its name in at least two later steps, and end the walk on it")]);
  }
  expect(fitOf("child4")).toContain("No other term and no other word of science for what happens");
  expect(fitOf("child7")).toContain("also no word of science for what happens there");
  // The direct answer is one plain sentence with no detail, so a term of an older listener comes there only with its meaning in the same sentence.
  for (const key of ["teen", "adult"]) {
    expect([key, fitOf(key)]).toEqual([key, expect.stringContaining(key === "teen" ? "Each new term gets a short plain gloss in the same sentence at its first use" : "one plain explanation at its first use")]);
    expect([key, fitOf(key)]).toEqual([key, expect.stringContaining("In the direct answer, a term comes only when the same sentence says in plain words what it means")]);
  }
  // The last link reaches what the question asks, so no walk stops one step before its answer.
  expect(TELLING).toContain("The walk ends at the thing that the question asks about");
  // T4: the narration of a screen owns the why, and a question why or how always gets a walk whose first step does not repeat the answer.
  expect(TEMPLATE).toContain("A question why or how always gets steps or parts with say1 to sayN");
  expect(TEMPLATE).toContain("say1 does not repeat the answer");
  expect(TEMPLATE).toContain("When a step is one sentence, never put a reason into a second sentence of a line");
  // The walks of the examples tell a link in each step, and no step starts with a flat look-here.
  expect(TEMPLATE).not.toMatch(/say\d+ = "(Смотри|Посмотри|Look|Watch)\b/);
});

// The longer telling of 2026-12-04 (the owner chose variant B, longer): a small child hears 4 short sentences in each step, a child of 7 to 10
// hears 3, and a teenager and an adult keep one sentence in each step.
test("T1, T2, T3: the part of each listener gives the sentences of a step, and teen and adult keep one sentence", () => {
  const asset = promptAsset(), child4 = fitOf("child4"), child7 = fitOf("child7");
  for (const part of ["A step is 4 short sentences, and never fewer than 3", "Never join links or drop a step",
    "at most one small invitation that needs no answer", "and end the walk on it",
    "The last step says the key thought again in one sentence", "about 50 to 65 seconds"]) expect([part, child4.includes(part)]).toEqual([part, true]);
  // No word of science as a class, not as a list of words: a name of a substance, a gas, a tiny part, a force, or a process.
  expect(child4).toContain("no name of a substance, a gas, a tiny part that the eye cannot see, a force, or a process");
  for (const part of ["A step is 3 short sentences", "at most one small invitation that needs no answer", "At most two real terms in the whole telling"]) expect([part, child7.includes(part)]).toEqual([part, true]);
  expect(child7).not.toContain("4 short sentences");
  // The shared rules let the part of the listener give a step more sentences, and the truth and the direct answer always hold.
  expect(TELLING).toContain("a step is one sentence after the direct answer, unless the part of the listener gives a step more sentences");
  expect(TELLING).toContain("The rules of truth and the rule of the direct answer always hold");
  // Teen and adult: no part of theirs gives more sentences, so a step stays one sentence, and their walk line has no sentence count.
  for (const key of ["teen", "adult"]) {
    expect([key, /short sentences|invitation/.test(fitOf(key))]).toEqual([key, false]);
    expect([key, asset.templateTelling[key].endsWith(`and each narration line has at most ${WALKS[key].say} characters.`)]).toEqual([key, true]);
  }
  expect(asset.templateTelling.child4).toContain("each narration line is 4 short sentences with at most 420 characters in all");
  expect(asset.templateTelling.child4).not.toMatch(/narration line has at most|one sentence of/);
  // The narration rule of the template section gives a line the sentences of the listener, and the caption of a walk is its first sentence (T5).
  expect(TEMPLATE).toContain("Each narration line is one spoken sentence, or the number of sentences that the rules of telling under the request give a step");
  expect(TEMPLATE).toContain("the screen shows the first sentence of the narration line of the present step");
});

test("T9: a spoken answer with no screen gives a child the room of its telling, and teen and adult keep 2 to 6 sentences", () => {
  expect(fitOf("child4")).toContain("In a spoken answer with no screen, the steps after the direct answer have at most 1500 characters in all");
  expect(fitOf("child7")).toContain("In a spoken answer with no screen, the steps after the direct answer have at most 1400 characters in all");
  for (const key of ["teen", "adult"]) expect([key, fitOf(key).includes("spoken answer with no screen")]).toEqual([key, false]);
});

// The telling research of 2026-12-04 (evidence of the owner, rules A to I): the same true causal line for each listener, with its own words,
// sentences, terms, questions, and voice. The rules are classes of things, never a list of topics.
test("A to I: the rules of telling carry the research rules of each listener, and the flat bans of terms and questions are gone", () => {
  const child4 = fitOf("child4"), child7 = fitOf("child7"), has = (text, parts) => parts.map((part) => [part, text.includes(part)]);
  const all = (parts) => parts.map((part) => [part, true]);
  // A: the direct answer holds a real cause. F: a question only where the part of the listener asks for it, and it gets its answer.
  const shared = ["in one plain sentence that holds a real cause, never the question again in other words",
    "Ask the listener a question only when the part of the listener asks for it, and then answer it yourself", "a teaching question"];
  expect(has(TELLING, shared)).toEqual(all(shared));
  expect(TELLING).not.toContain("a fixed ending, a question to the listener");
  // B, E, F for both children: what happens and never a purpose or a wish, no new word as the explanation, nothing off the line of the cause,
  // the repeat in the same words, and a question that the next sentence answers, since the app does not hear the child.
  const children = ["Explain each thing by what happens, never by what it is for", "never wants, plans, tries, or feels", "never gives it a wish",
    "A new word is never the explanation", "Never add a fact, a joke, or a second comparison that is not on the line of the cause",
    "with the same words as the sentence that said it first, not in other words", "the app does not hear the child", "no quiz", "no question such as do you remember"];
  for (const [key, fit] of [["child4", child4], ["child7", child7]]) {
    expect([key, has(fit, children)]).toEqual([key, all(children)]);
    expect([key, has(fit, ["Never ask the child a question", "no term in the steps"])]).toEqual([key, [["Never ask the child a question", false], ["no term in the steps", false]]]);
  }
  // C, D, F, G for a small child.
  const small = ["one idea in one clause of about 5 to 8 words", "the doer comes first and does the action", "everyday words of the home",
    "one small ordinary thing that does one job", "at most one real word that is new to the child", "and the last sentence of the walk says that word again",
    "ask exactly one teaching question about a cause", "never in the first sentence of the walk and never as the last sentence: the next sentence answers it at once",
    "no pause for an answer, no praise, no request to answer", "speak as I, calmly and warmly", "no baby words and no wrong grammar"];
  expect(has(child4, small)).toEqual(all(small));
  // C, D, F, G for a child of 7 to 10.
  const middle = ["at most two clauses", "a part with because or when comes second", "At most two real terms in the whole telling", "the next sentence uses it again",
    "where the comparison stops being true", "this is a simple picture, and the full story has more parts", "ask exactly one question about what happens in the next step, never in the first sentence of the walk and never as the last sentence",
    "never the voice for a small child", "never say again a thing that a child of this age knows"];
  expect(has(child7, middle)).toEqual(all(middle));
  // H: a teenager and an adult.
  const teen = ["Name the parts first, then tell the chain of causes in its order", "one worked concrete case with a real place, time, or number before the general relation",
    "call it a model and say where it stops being true", "Give reasons, not orders", "Never praise the question", "never use a diminutive word",
    "never end with a moral", "Never make a thing simpler until it is false"];
  expect(has(fitOf("teen"), teen)).toEqual(all(teen));
  const adult = ["for a listener who is new to the subject", "One idea in each sentence", "When the topic has a usual wrong idea, say it and correct it",
    "a normal adult voice at each level of detail", "never slow, exaggerated, or childish"];
  expect(has(fitOf("adult"), adult)).toEqual(all(adult));
  // No list of topics and no offer of more depth: the owner keeps these out of the rules.
  for (const [key, fit] of LISTENERS.map(([, one, , text]) => [one, text])) expect([key, /season|soil|fall faster|more depth|more detail\?/i.test(fit)]).toEqual([key, false]);
});

// The telling rules of 2026-12-04, round 3 (goals G1 to G8 from model check 2): the length by steps, a comparison that is carried, a required
// question, terms after plain words, no purpose words, a repeat in the same words, a direct answer with its cause, and no filler sentence.
test("G1 to G8: the rules of each child carry the steps, the comparison, the question, the terms, and the repeat, and a teen gets a gloss", () => {
  const child4 = fitOf("child4"), child7 = fitOf("child7"), has = (text, parts) => parts.map((part) => [part, text.includes(part)]);
  const all = (parts) => parts.map((part) => [part, true]);
  // G7: the direct answer says what makes it happen, not only what sets it off, and no purpose word.
  const shared = ["never only the thing that sets it off, and never with a word of purpose"];
  expect(has(TELLING, shared)).toEqual(all(shared));
  const children = [
    // G2: one comparison that works like the thing, named in step 1, back by its name in two later steps, and the end.
    "a thing at home, in the yard, or in play that works like the thing of the question, never only a place where the thing is",
    "Bring the same comparison back by its name in at least two later steps, and end the walk on it",
    // G5: no help, need, let, or so that, also mild and in the direct answer, with the replacement form in words.
    "Never say that a thing helps, needs, lets, or tries to do a thing, and never say that it does a thing so that a thing happens, also not in a mild form and also not in the direct answer",
    "In place of X helps Y do Z, say that with X, Y does Z, or that X gives Y what Y uses",
    // G6: the repeat at the end in the same words.
    "The last step says the key thought again in one sentence, with the same words as the sentence that said it first",
    // G8: no sentence off the causal chain.
    "never a sentence about what else the thing can do or where else it can be",
    // G1: the time with the direct answer, and the word figure from the measured voice (about 130 words a minute).
    "The whole telling with the direct answer takes about 50 to 65 seconds to say aloud, which is about 100 to 130 words after the direct answer"];
  // G1, G2 after model check 3: a spoken answer names the comparison in its first step, and its steps have the sentences of a step.
  children.push("In a spoken answer with no screen, the first paragraph after the direct answer is the first step, and it names the comparison");
  for (const [key, fit] of [["child4", child4], ["child7", child7]]) expect([key, has(fit, children)]).toEqual([key, all(children)]);
  // G1 and G3 for a small child: 5 or 6 steps by real links, and one teaching question as a requirement.
  const small = ["For a question how or why, use 5 or 6 steps when the reasoning has that many links: split a big link into two real links",
    "never pad a step with a detail that is not a link", "For a question how or why, ask exactly one teaching question about a cause",
    // G4: one new word said again in the last sentence, and no class word for tiny parts.
    "never as tiny bits, grains, or particles that the eye cannot see", "and the last sentence of the walk says that word again"];
  expect(has(child4, small)).toEqual(all(small));
  const middle = ["For a question how or why, use 4 to 6 steps", "For a question how or why, ask exactly one question about what happens in the next step",
    "Each term comes only after a sentence in plain words that says what it is, never as the first words about it"];
  expect(has(child7, middle)).toEqual(all(middle));
  for (const [key, fit] of [["child4", child4], ["child7", child7]]) expect([key, has(fit, ["You may ask", "at least 4 when the topic has them"])]).toEqual([key, [["You may ask", false], ["at least 4 when the topic has them", false]]]);
  // G4: a teenager gets the gloss in the same sentence, and a worked case on a screen and in a spoken answer.
  const teen = ["Each new term gets a short plain gloss in the same sentence at its first use",
    "Count as a term each word that a school book of science uses, also a common one, and give it the gloss too: the term, a comma, and a few plain words that say what it is",
    "On a screen and in a spoken answer, give one worked concrete case with a real place, time, or number before the general relation"];
  expect(has(fitOf("teen"), teen)).toEqual(all(teen));
});
