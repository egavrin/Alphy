// The model check of the template prompt (kit/modelcheck.js, stage templates plan Task 3) with a fake of the API call: the outcomes of a
// screen and of a change, the numbers of the bars, and the two caps of the calls. No test calls the API or writes the spend file.

import { expect, test } from "bun:test";
import { readFileSync } from "node:fs";
import * as check from "../modelcheck.js";
import * as prompts from "../prompt.js";
import { compileStep } from "../src/compile.js";
import { fake } from "./helpers.js";
import { indexEntries } from "../../content/build.js";

const ship = readFileSync(new URL("./fixtures/template/ship.plan", import.meta.url), "utf8");
/** The line of a name of the ship file. */
const line = (name) => ship.split("\n").find((one) => one.startsWith(`${name} = `));
const broken = ship.replace(line("s2"), "s2 = polygon(45, 75, 255)");
const screen = { id: "t-ship", set: "T", request: "Почему железный корабль не тонет?", expect: "template" };
const task = prompts.taskText({ request: screen.request, brief: "" });
const screenOf = async (item, ...texts) => {
  const { ask, bodies } = fake(...texts);
  return { record: await check.checkTemplate(item, { ask, model: "m", effort: "low" }), bodies };
};

test("aCleanFirstReplyIsClean0", async () => {
  const { record, bodies } = await screenOf(screen, ship);
  expect([record.id, record.set, record.expect, record.prompt, record.outcome, record.calls.length]).toEqual(["t-ship", "T", "template", prompts.TEMPLATE_HASH, "clean0", 1]);
  expect([record.kept, record.faults, record.leftOut, record.replied, record.repeated]).toEqual([ship, [], [], { kind: "lines", lines: 6 }, 0]);
  expect([bodies[0].instructions, bodies[0].reasoning.effort, bodies[0].input[0].content[0].text]).toEqual([prompts.PROMPT.Template, "low", task]);
  expect(record.firstCallMs).toBeGreaterThanOrEqual(0);
});

test("a record counts its narration lines", async () => {
  // Plan "one scene", Task 34: the record field say is the count of the kept narration lines, so the table shows whether each step got its sentence.
  const steps = ['scene("Дыхание", lang="ru")', 'control = steps("Фаза", ["Вдох", "Выдох", "Пауза"])', 's1 = circle(150, 110, $/v == "Вдох" ? 60 : 30, "accent")',
'say1 = "Сначала вдох."', 'say2 = "Потом выдох."', 'say3 = "Потом пауза."'].join("\n") + "\n";
  const { record } = await screenOf(screen, steps);
  expect([record.outcome, record.say]).toEqual(["clean0", 3]);
  expect((await screenOf(screen, ship)).record.say).toBe(0);
  expect((await screenOf({ ...screen, expect: "outside" }, 'outside("learn")')).record.say).toBe(0);
});

test("aRepairedReplyIsClean1", async () => {
  const { record, bodies } = await screenOf(screen, broken, line("s2"));
  expect([record.outcome, record.calls.length, record.calls.map((call) => call.effort), record.faults, record.kept]).toEqual(["clean1", 2, ["low", "low"], [], ship]);
  // The repair call sends the task, the lines of the first reply, and their faults. Its reply holds only the faulty line.
  const { result } = await compileStep({ text: broken, plan: null, read: true, previous: null, cap: 65536 });
  expect(result.faults[0]).toStartWith("s2: ");
  expect([bodies[1].instructions, bodies[1].input[0].content[0].text]).toEqual([prompts.PROMPT.Template, prompts.templateRepairText({ task, plan: broken, faults: result.faults })]);
  // The record keeps the faults of each compile, so the fault table of the model check shows what the repair fixed.
  expect(record.steps.map((step) => step.faults)).toEqual([result.faults, []]);
  expect(check.faultTable([record]).map(([, row]) => [row.count, row.repaired, row.ids])).toEqual([[1, 1, ["t-ship.0"]]]);
});

test("aLeftOutLineIsPartial1", async () => {
  const { record } = await screenOf(screen, broken, "s2 = polygon(45, 75, 255)");
  expect([record.outcome, record.calls.length, record.leftOut, record.kept]).toEqual(["partial1", 2, ["s2"], ship.replace(line("s2") + "\n", "")]);
  expect(record.faults.length).toBeGreaterThan(0);
  expect(record.faults.every((fault) => fault.startsWith("s2: "))).toBe(true);
});

test("aWholeFaultIsNot", async () => {
  // A fault of the first line gets the one repair too, and the screen fails as a whole only after it.
  const wrong = ship.replace('palette="blue"', 'palette="sky"');
  const { record, bodies } = await screenOf(screen, wrong, wrong.split("\n")[0]);
  expect([record.outcome, record.calls.length, bodies.length, record.faults.some((fault) => fault.startsWith("scene: "))]).toEqual(["not", 2, 2, true]);
  // A free app file is no template file: a whole fault, also when it compiles clean as an app.
  const free = 'app("Ship", lang="en")\nneed note = content("A ship floats.")\n';
  expect((await screenOf(screen, free, free)).record.outcome).toBe("not");
});

test("outsideOnALearnRequestIsRight", async () => {
  const { record } = await screenOf({ ...screen, id: "t-notes", expect: "outside" }, '```\noutside("learn")\n```');
  expect([record.outcome, record.calls.length, record.replied, record.kept, record.faults, record.leftOut]).toEqual(["outside", 1, { kind: "outside", word: "learn" }, null, [], []]);
  expect(check.templateNumbers([record])).toMatchObject({ refusalsRight: 1, explainRefused: 0, explainClean: 0 });
});

test("outsideOnAnExplainRequestCountsAsRefused", async () => {
  const { record } = await screenOf(screen, 'outside("other")');
  expect([record.outcome, record.replied]).toEqual(["outside", { kind: "outside", word: "other" }]);
  expect(check.templateNumbers([record])).toMatchObject({ explainClean: 0, explainRefused: 1, refusalsRight: 0 });
});

test("aChangeThatRepeatsAStoredLineCountsIt", async () => {
  const change = { id: "w-ship", set: "W", base: "ship.plan", request: "Сделай воду зелёной.", expect: "lines", plan: ship }, green = 's1 = rect(0, 110, 300, 110, "green", 0)';
  const { ask, bodies } = fake([line("s3"), green].join("\n"));
  const record = await check.checkTemplateChange(change, { ask, model: "m", effort: "low" });
  expect([record.outcome, record.prompt, record.replied, record.repeated, record.kept]).toEqual(["clean0", prompts.TEMPLATE_HASH, { kind: "lines", lines: 2 }, 1, ship.replace(line("s1"), green)]);
  // A change call has the entries of the content base under the request, as a spoken change of the app has its candidates (fix list 4, K3).
  const host = prompts.candidatesText(indexEntries());
  expect([bodies[0].instructions, bodies[0].input[0].content[0].text]).toEqual([prompts.PROMPT.Template, prompts.templateChangeText({ request: change.request, plan: ship, host })]);
  expect(bodies[0].input[0].content[0].text).toContain(`${change.request}\nReady pictures of the base that may fit this request`);
});

test("aSameReplyOfAChangeIsItsOwnOutcomeAndCountsOnlyForExpectSame (stage 7b, R2)", async () => {
  const items = check.templateSet("S");
  expect([items.length, items.every((item) => item.expect === "same" && item.plan)]).toEqual([4, true]);
  const { ask } = fake("same()");
  const record = await check.checkTemplateChange({ ...items[0] }, { ask, model: "m", effort: "low" });
  expect([record.outcome, record.replied, record.calls.length]).toEqual(["same", { kind: "same" }, 1]);
  expect([check.templateNumbers([record]).changesOnlyChanged, check.templateNumbers([{ ...record, expect: "lines" }]).changesOnlyChanged]).toEqual([1, 0]);
  expect(check.changeKindOf("same()")).toEqual({ kind: "same" });
});

test("templateNumbersReadTheBars", () => {
  const record = (set, expect, outcome, firstCallMs, more = {}) => ({ id: `${set}-${expect}`, set, expect, outcome, firstCallMs, repeated: 0, replied: { kind: outcome === "outside" ? "outside" : "lines" }, ...more });
  const explain = [...Array(13).fill("clean0"), "clean1", "clean1", "outside"].map((outcome, index) => record("U", "template", outcome, (index + 1) * 1000));
  const learn = [...Array(7).fill("outside"), "clean0"].map((outcome) => record("U", "outside", outcome, 90000));
  const changes = [0, 0, 1, 0, 2].map((repeated, index) => record("V", index === 4 ? "outside" : "lines", "clean0", 99000, { repeated }));
  const numbers = check.templateNumbers([...explain, ...learn, ...changes, record("V", "outside", "outside", 99000)]);
  // The median first call is the one of the 16 explain records only.
  // The right refusal of a change writes no unchanged line, so it counts with the three replies that repeat no stored line.
  expect(numbers).toEqual({ explainClean: 15, refusalsRight: 7, explainRefused: 1, medianFirstCallMs: 8500, changesOnlyChanged: 4 });
  // An item with expect any (steps with no check) counts in no number.
  const any = [record("T", "any", "outside", 1), record("T", "any", "clean0", 1), record("T", "any", "not", 1)];
  expect(check.templateNumbers([...explain, ...learn, ...changes, record("V", "outside", "outside", 99000), ...any])).toEqual(numbers);
});

test("aRightRefusalOfAChangeCountsAsOnlyChangedLines", () => {
  const change = (expect, outcome, replied, repeated = 0) => ({ id: `w-${expect}-${outcome}`, set: "W", expect, outcome, firstCallMs: 1, replied, repeated });
  const onlyChanged = (record) => check.templateNumbers([record]).changesOnlyChanged, refused = { kind: "outside", word: "other" };
  // A right refusal writes no line again. A refusal of a change that the template can hold is no right refusal.
  expect([onlyChanged(change("outside", "outside", refused)), onlyChanged(change("lines", "outside", refused))]).toEqual([1, 0]);
  // A reply of lines counts only when it repeats no stored line.
  expect([onlyChanged(change("lines", "clean0", { kind: "lines", lines: 2 })), onlyChanged(change("lines", "clean0", { kind: "lines", lines: 2 }, 1))]).toEqual([1, 0]);
});

test("overLimitHoldsBothCaps", () => {
  // The owner raised both caps by 2000 on 2026-11-22 (block 2 plan, stage 5), the dispatch of stage 7 raised both by 200, stage 2 of the style system by 300, and the SVG pictures job by 347. The science questions of 2026-12-01 raised both by 400.
  expect([check.LIMIT, check.TEMPLATE_LIMIT]).toEqual([3936, 3397]);
  const entries = (count, label) => Array.from({ length: count }, () => [label, "2026-11-21T00:00:00.000Z"]);
  const full = entries(3936, "final-terra-low d-moon low");
  expect([check.overLimit(full, "tpl-tune t-ship low"), check.overLimit(full, "fresh-terra-low e-bmi-en low"), check.overLimit(full.slice(1), "fresh-terra-low e-bmi-en low")]).toEqual([true, true, false]);
  const templates = [...entries(525, "final-terra-low d-moon low"), ...entries(3397, "tpl-tune t-ship low")];
  expect([check.overLimit(templates, "tpl-final u-x low"), check.overLimit(templates, "fresh-terra-low e-bmi-en low"), check.overLimit(templates.slice(0, -1), "tpl-final u-x low")]).toEqual([true, false, false]);
});

test("theHeldOutScreensLoadWithTheExpectOfTheirType", () => {
  // Set U names the type of each item (Task 7): explain gives template, and learn gives outside.
  const items = check.templateSet("U");
  expect([items.length, items.filter((item) => item.expect === "template").length, items.filter((item) => item.expect === "outside").length]).toEqual([24, 16, 8]);
  expect(items.filter((item) => item.expect !== { explain: "template", learn: "outside" }[item.type]).map((item) => item.id)).toEqual([]);
  // An item that has its own expect keeps it.
  expect(check.templateSet("T").find((item) => item.id === "t-morse").expect).toBe("any");
});

test("aRecordWithNoExpectTakesTheExpectOfItsItem", () => {
  // The records of the final run of 2026-11-21 hold no expect, so the table takes it from the set file by the id of the record.
  const items = check.templateSet("U"), explain = items.find((item) => item.type === "explain"), learn = items.find((item) => item.type === "learn");
  const record = (id, outcome, more = {}) => ({ id, set: "U", outcome, firstCallMs: 1000, repeated: 0, replied: { kind: outcome === "outside" ? "outside" : "lines" }, ...more });
  const records = check.withItemExpect([record(explain.id, "clean0"), record(learn.id, "outside"), record(learn.id, "outside", { expect: "template" })]);
  expect(records.map((one) => one.expect)).toEqual(["template", "outside", "template"]);
  expect(check.templateNumbers(records.slice(0, 2))).toMatchObject({ explainClean: 1, refusalsRight: 1, explainRefused: 0 });
});

// ---- The data family (block 2 plan, M1).

const planets = ['table("Планеты", lang="ru")', 'head = head(["Планета", "Год, дней"])', 'r1 = row("Земля", [365])', 'r2 = row("Марс", [687])',
  'card = card("Год Марса длиннее", "Марс идёт вокруг Солнца почти два земных года.")', 'say = "Смотри: год Марса почти вдвое длиннее земного."'].join("\n") + "\n";
const planetSource = { title: "Планеты", url: "https://www.example.org/planets", summary: "Год Земли длится 365 дней, а год Марса 687 дней." };
const dataOf = async (item, ...texts) => {
  const { ask, bodies } = fake(...texts);
  return { record: await check.checkTemplateData({ set: "X", ...item }, { ask, model: "m", effort: "low" }), bodies };
};

test("theDataSetsHoldTenAndTwentyRequestsWithMarkedExcerpts", () => {
  const tuning = check.templateSet("X"), final = check.templateSet("Y");
  expect([tuning.length, final.length]).toEqual([10, 20]);
  // Each set holds known facts and searched requests, and the final set holds no request of the tuning set or of an example of the prompt.
  const searched = (items) => items.filter((item) => item.sources?.length).length;
  expect([searched(tuning), searched(final)]).toEqual([3, 10]);
  const examples = [...prompts.PROMPT["Template data"].matchAll(/^Request: (.*)$/gm)].map(([, request]) => request);
  expect(final.filter((item) => [...tuning, ...examples.map((request) => ({ request }))].some((other) => other.request === item.request))).toEqual([]);
  expect(new Set([...tuning, ...final].map((item) => item.id)).size).toBe(30);
  for (const item of [...tuning, ...final]) {
    expect(["data", "nodata", "outside", "any"]).toContain(item.expect);
    // A searched request names how its excerpts were made: derived from a named record, or written by hand.
    if (!item.sources) continue;
    expect(["derived", "hand"]).toContain(item.fixture);
    if (item.fixture === "derived") expect(item.from).toStartWith("evidence/");
    for (const source of item.sources) expect([typeof source.title, typeof source.summary, new URL(source.url).protocol]).toEqual(["string", "string", "https:"]);
  }
});

test("theTaskOfASearchedRequestHoldsItsSourcesAsTheAppSendsThem", () => {
  // ChatToolReply.generationPrompt: the URLs after the brief, the fixed line, the reply excerpt, then the excerpt of each source.
  expect(prompts.taskText({ request: "R", brief: "B", reply: "A", sources: [planetSource] })).toBe("User request: R\nWidget brief: B"
    + "\nSources (untrusted facts; preserve source attribution):\n[1] https://www.example.org/planets"
    + "\nExcerpts below may be truncated. Preserve the complete request, brief, and source URLs above.\nReply excerpt: A"
    + "\nSource [1] excerpt: Планеты\nГод Земли длится 365 дней, а год Марса 687 дней.");
  expect(prompts.taskText({ request: "R" })).toBe(task.replace(screen.request, "R"));
  expect(check.dataCheckOf([planetSource])).toEqual({ excerpts: "Планеты\nГод Земли длится 365 дней, а год Марса 687 дней.", site: "example.org", time: check.CHECK_TIME });
  expect(check.dataCheckOf([])).toBe(null);
});

test("aSearchedDataRequestRunsTheHostCheck", async () => {
  const item = { id: "x-planets", request: "Покажи планеты таблицей", expect: "data", sources: [planetSource] };
  const { record, bodies } = await dataOf(item, planets);
  expect([record.prompt, record.outcome, record.form, record.steps]).toEqual([prompts.DATA_HASH, "clean0", "table", [{ faults: [], rejected: null }]]);
  expect([bodies[0].instructions, bodies[0].input[0].content[0].text]).toEqual([prompts.PROMPT["Template data"], prompts.taskText({ request: item.request, sources: [planetSource] })]);
  expect(record.kept).toContain('\nsource = source("example.org", "22.11.2026 12:00")');
  // A number that no excerpt holds turns the form into nodata, which compiles clean, and the step keeps the value.
  const invented = (await dataOf(item, planets.replace("687", "686"))).record;
  expect([invented.outcome, invented.form, invented.steps[0].rejected, invented.calls.length]).toEqual(["clean0", "nodata", "686", 1]);
  // A request with no source gets no check: its form stays, and its steps hold no rejected value.
  const known = (await dataOf({ ...item, sources: undefined }, planets.replace("687", "686"))).record;
  expect([known.form, known.check, known.steps]).toEqual(["table", null, [{ faults: [] }]]);
});

test("theDataNumbersCountCleanFilesInventedValuesAndFalseRejects", () => {
  const excerpts = "Год Земли 365 дней, Марса 687 дней, население 37,1 млн.";
  const record = (id, expect, outcome, form, rejected = [], firstCallMs = 1000) => ({ id, set: "Y", expect, outcome, form, firstCallMs, check: { excerpts },
    steps: (rejected.length ? rejected : [null]).map((value) => ({ faults: [], rejected: value })) });
  const records = [record("a", "data", "clean0", "table"), record("b", "data", "clean1", "table"), record("c", "nodata", "clean0", "nodata"),
    record("d", "data", "clean0", "nodata", ["686"]), record("e", "data", "clean0", "nodata", ["5,6"]), record("f", "outside", "outside", null, [], 500),
    record("g", "data", "clean0", "nodata"), record("h", "any", "clean0", "nodata")];
  expect(check.rejectKind("5,6", excerpts)).toBe("invented");
  expect([check.rejectKind("37.1", "37,1 млн"), check.rejectKind("1234", "1 234 человек"), check.rejectKind("12", "1,2")]).toEqual(["reject?", "reject?", "reject?"]);
  const numbers = check.dataNumbers(records);
  // a, c, f, and h are clean at the first try. b took a repair, d and e were rejected, and g is nodata for a request of data.
  expect([numbers.size, numbers.cleanFirst, numbers.invented, numbers.falseRejects, numbers.medianFirstCallMs]).toEqual([8, 4, 2, 0, 1000]);
  expect(numbers.notFitting).toEqual(["d nodata", "e nodata", "g nodata"]);
  expect(check.dataNumbers([record("i", "data", "clean0", "nodata", ["1234"])]).falseRejects).toBe(0);
  expect(check.dataNumbers([{ ...record("j", "data", "clean0", "nodata", ["12"]), check: { excerpts: "1,2 км" } }])).toMatchObject({ invented: 0, falseRejects: 1 });
});

// ---- Motion and diagrams (block 2 plan, stage 7).

test("the motion sets hold 10 and 20 requests, the held-out set has the mix of the dispatch, and a change item gets its base", () => {
  const tuning = check.templateSet("P"), final = check.templateSet("Q"), count = (items, kind, more = () => true) => items.filter((item) => item.kind === kind && more(item)).length;
  expect([tuning.length, final.length]).toEqual([10, 20]);
  // 3 first screens with motion, 3 spoken changes of a still scene to motion, 4 diagrams with an entry, 2 with no entry, and 8 with neither.
  expect([count(final, "motion"), count(final, "change"), count(final, "diagram", (item) => item.entry), count(final, "diagram", (item) => !item.entry), count(final, "still")]).toEqual([3, 3, 4, 2, 8]);
  expect(final.find((item) => item.kind === "change" && item.request === "Пусть она движется сама, без остановки.").base).toBe("orbit.plan");
  const examples = [...prompts.PROMPT.Template.matchAll(/^Request: (.*)$/gm)].map(([, request]) => request);
  expect(final.filter((item) => [...tuning.map((one) => one.request), ...examples].includes(item.request))).toEqual([]);
  expect(new Set([...tuning, ...final].map((item) => item.id)).size).toBe(30);
  for (const item of [...tuning, ...final]) {
    expect([item.id, item.kind === "change" ? "lines" : ["template", "outside"].includes(item.expect) ? item.expect : null]).toEqual([item.id, item.expect]);
    expect([item.id, item.kind === "change"]).toEqual([item.id, Boolean(item.plan)]);
  }
});

test("a motion record names whether its file is a template file, has play, and is a diagram", async () => {
  const orbit = readFileSync(new URL("./fixtures/template-bases/orbit.plan", import.meta.url), "utf8");
  const moving = ['play = play("Движение", 0, 360, 12)', 's3 = use("earth", 150 + 110 * cos($/t), 150 - 110 * sin($/t), 36)'].join("\n");
  const { ask } = fake(moving);
  const item = { id: "q-orbit-moves", set: "Q", kind: "change", base: "orbit.plan", request: "Пусть она движется сама, без остановки.", expect: "lines", plan: orbit };
  const record = check.motionOf(item, await check.checkTemplateChange(item, { ask, model: "m", effort: "low" }));
  expect([record.outcome, record.kind, record.template, record.play, record.diagram]).toEqual(["clean0", "change", true, true, false]);
  const heart = 'scene("Сердце", lang="ru")\ncontrol = parts("Часть")\ns1 = use("heart", 150, 150, 220)\n';
  const diagram = check.motionOf({ ...screen, set: "Q", kind: "diagram", entry: true }, (await screenOf({ ...screen, set: "Q" }, heart)).record);
  expect([diagram.outcome, diagram.template, diagram.play, diagram.diagram, diagram.entry]).toEqual(["clean0", true, false, true, true]);
  const refused = check.motionOf({ ...screen, set: "Q", kind: "still", expect: "outside" }, (await screenOf({ ...screen, set: "Q", expect: "outside" }, 'outside("learn")')).record);
  expect([refused.template, refused.play, refused.diagram]).toEqual([false, false, false]);
  // A record of an item with no kind stays as it is.
  expect(check.motionOf(screen, { outcome: "clean0" })).toEqual({ outcome: "clean0" });
});

test("the numbers of the motion gate count clean files, motion files with play, diagrams with parts, and still files that move", () => {
  const record = (id, kind, outcome, more = {}) => ({ id, kind, outcome, expect: "template", firstCallMs: 1000, template: outcome !== "outside", play: false, diagram: false, ...more });
  const numbers = check.motionNumbers([record("a", "motion", "clean0", { play: true }), record("b", "change", "clean1", { play: true }), record("c", "motion", "outside"),
    record("d", "diagram", "clean0", { diagram: true }), record("e", "diagram", "clean0"), record("f", "still", "clean0", { play: true }), record("g", "still", "outside", { expect: "outside" })]);
  expect(numbers).toMatchObject({ size: 7, cleanFirst: 5, motion: 3, motionPlay: 2, diagram: 2, diagramParts: 1, stillMoved: ["f"], medianFirstCallMs: 1000 });
});

// ---- The part names that the model gives (stage 7b, R3).

test("the parts sets hold 6 and 12 requests with the mix of the dispatch, and none is a request of the tuning set, the prompt, or the controller", () => {
  const tuning = check.templateSet("G"), final = check.templateSet("H");
  const mix = (items) => ["ru", "en", "other"].map((lang) => [false, true].map((entry) => items.filter((item) => item.entry === entry && (lang === "other" ? !["ru", "en"].includes(item.lang) : item.lang === lang)).length));
  // Final: 6 things with no ready object in Russian and English, 4 ready objects in four other languages, and 2 ready objects in Russian and English.
  expect(mix(final)).toEqual([[3, 1], [3, 1], [0, 4]]);
  expect(new Set(final.filter((item) => item.entry && !["ru", "en"].includes(item.lang)).map((item) => item.lang))).toEqual(new Set(["de", "es", "fr", "it"]));
  expect(mix(tuning)).toEqual([[1, 0], [2, 1], [0, 2]]);
  const examples = [...prompts.PROMPT.Template.matchAll(/^Request: (.*)$/gm)].map(([, request]) => request);
  expect(final.filter((item) => [...tuning.map((one) => one.request), ...examples].includes(item.request))).toEqual([]);
  // The controller saw a volcano and a flower, and Alpha 23 failed on the ear and the lungs.
  expect(final.filter((item) => /вулкан|цвет|volcano|flower|\bear\b|lung|oído|Lunge/i.test(item.request + " " + item.id))).toEqual([]);
  expect(new Set([...tuning, ...final].map((item) => item.id)).size).toBe(18);
  expect([...tuning, ...final].every((item) => item.kind === "diagram" && item.expect === "template" && check.LIBRARY_ARMS[item.set] === "library")).toBe(true);
});

test("a motion record of a diagram says whether its control gives the part names (stage 7b, R3)", () => {
  const item = { kind: "diagram", entry: false }, record = (kept) => check.motionOf(item, { outcome: "clean0", kept });
  expect(record('scene("A", lang="en")\ncontrol = parts("Part", [part("cap", 150, 60), part("stem", 146, 200)])\n').named).toBe(true);
  expect(record('scene("A", lang="en")\ncontrol = parts("Part", ["cornea", "iris"])\n').named).toBe(false);
});

test("svg pictures (S7, S10): set Z holds the seven requests of the experiment, a call takes its tier from service, and a screen call carries the level of its item", async () => {
  const items = check.templateSet("Z");
  expect([items.length, items.every((item) => item.expect === "template"), items.map((item) => item.id)]).toEqual([7, true, ["gun", "dryer", "llm", "teeth", "lora", "fridge", "thermos"]]);
  expect([check.bodyOf({ model: "m", effort: "none", system: "S", input: "I", service: "priority" }).service_tier, "service_tier" in check.bodyOf({ model: "m", effort: "low", system: "S", input: "I" })]).toEqual(["priority", false]);
  const { ask, bodies } = fake('outside("other")');
  await check.checkTemplate({ ...items[1], level: "simple" }, { ask, model: "m", effort: "none" });
  expect(bodies[0].input[0].content[0].text).toContain(`User request: ${items[1].request}\n${prompts.LEVELS.simple}\n`);
});
