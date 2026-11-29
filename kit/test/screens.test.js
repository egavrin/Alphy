// Job C3: the build, take, preview, and stand numbers of ready screens of the content base.

import { flat } from "./helpers.js";
import { expect, test } from "bun:test";
import { createHash } from "node:crypto";
import { cpSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, relative } from "node:path";
import { checkBase, checkEntries, SCREEN, outputs, writeOutputs, indexEntries, catalogEntries } from "../../content/build.js";
import { compileStep, previewStep, takeOf } from "../src/compile.js";
import { useEntries, LIBRARY } from "../src/library.js";
import { candidatesText } from "../prompt.js";
import { TEST_CONTENT } from "../build.js";
import { firstPictureOf, standNumbers } from "../modelcheck.js";

const TEST = join(TEST_CONTENT, "entries/test"), ID = "test.screens.kite_wind";
const screen = readFileSync(join(TEST, "screens/kite_wind/screen.plan"), "utf8");
const [ru, en] = screen.trimEnd().split("\n\n").map((block) => block + "\n");
const read = (path) => JSON.parse(readFileSync(path, "utf8"));
const write = (path, value) => writeFileSync(path, JSON.stringify(value, null, 1) + "\n");
const step = (text, entries, plan = null) => compileStep({ text, plan, read: true, previous: null, cap: 65536, entries });

/** Each test uses a copy of the base and restores the entries that the sources had. */
async function inBase(run) {
  const root = mkdtempSync(join(tmpdir(), "content-screens-")), assets = join(root, "assets");
  const folder = join(root, "entries/test/screens/kite_wind"), before = [...new Set(LIBRARY.entries.values())];
  try {
    for (const dir of ["animals/fish", "sounds/bubbles", "things/kite", "screens/kite_wind"]) cpSync(join(TEST, dir), join(root, "entries/test", dir), { recursive: true });
    return await run({ root, assets, folder, entryPath: join(folder, "entry.json"), screenPath: join(folder, "screen.plan") });
  } finally {
    useEntries(before);
    rmSync(root, { recursive: true });
  }
}

/** One build gives the host catalog items, with the text of each screen. */
async function entriesOf({ root, assets }) {
  const results = await checkBase(root);
  expect(results.flatMap((one) => one.faults.map((fault) => `${one.dir}: ${fault}`))).toEqual([]);
  writeOutputs(outputs(results, root, assets));
  return indexEntries(root);
}

test("C3: each screen file fault names its field or block and leaves the entry filled", async () => {
  expect(SCREEN).toEqual({ bytes: 16384 });
  const cases = [
    ["no file", null, "file: the folder has no screen.plan"],
    ["screen.json", "{}\n", "file: a screen file is screen.plan in this stage; screen.json and an app file are not checked yet", "screen.json"],
    ["too many bytes", " ".repeat(SCREEN.bytes + 1), "file: it has 16385 bytes, and its cap is 16384"],
    ["text before a block", "\nnot a template\n" + ru, "file: line 2 is not inside a template file"],
    ["no block", " \n\t\n", "file: it has no template file"],
    ["an app file", 'app("Wind", lang="ru")\n', "file: it has no template file"],
    ["no lang", ru.replace(', lang="ru"', ""), "file: the block at line 1 has no lang="],
    ["one language twice", ru + "\n" + ru, 'file: two blocks have lang "ru"'],
    ["a compile fault", ru.replace('slider("Ветер", 0, 10, 1, 3)', 'slider("Ветер", 10, 0, 1, 3)'), "file (ru): ", "screen.plan", "control"],
    ["a missing picture", ru.replace("test.things.kite", "test.things.missing"), "file (ru): ", "screen.plan", "test.things.missing"],
    ["a line left out", ru.replace(/^say = .*$/m, 'say = "No sentence end"'), "file (ru): ", "screen.plan", "say"],
  ];
  for (const [name, text, fault, file = "screen.plan", detail = ""] of cases) await inBase(async (base) => {
    write(base.entryPath, { ...read(base.entryPath), file });
    if (text === null) rmSync(base.screenPath);
    else writeFileSync(join(base.folder, file), text);
    const results = await checkBase(base.root), result = results.find((one) => one.entry?.id === ID);
    expect(result.faults.some((one) => one.startsWith(fault) && one.includes(detail)), `${name}: ${result.faults.join("; ")}`).toBe(true);
    expect(result.index, name).toBeNull();
    writeOutputs(outputs(results, base.root, base.assets));
    expect(read(base.entryPath).status, name).toBe("filled");
  });
});

test("C3: planned screens stay planned, checked screens have file metadata and copies, and a second build writes nothing", async () => inBase(async (base) => {
  const planned = join(base.root, "entries/test/screens/kite_wait/entry.json");
  mkdirSync(join(base.root, "entries/test/screens/kite_wait"), { recursive: true });
  const { file, ...entry } = read(base.entryPath);
  write(planned, { ...entry, id: "test.screens.kite_wait", status: "planned" });
  const results = await checkBase(base.root), list = outputs(results, base.root, base.assets);
  const firstBytes = list.map(([path, data]) => [relative(base.root, path), Buffer.from(data)]);
  const written = writeOutputs(list), savedBytes = written.map((path) => [path, readFileSync(path)]);
  const catalog = catalogEntries(readFileSync(join(base.root, "index/catalog.json"), "utf8"));
  expect(catalog.map((item) => item.id)).toEqual(["test.animals.fish", ID, "test.sounds.bubbles", "test.things.kite"]);
  const item = catalog.find((one) => one.id === ID), { status, recipe, ...fields } = entry;
  expect(item).toEqual({ ...fields, file: {
    path: "entries/test/screens/kite_wind/screen.plan", bytes: Buffer.byteLength(screen), sha256: createHash("sha256").update(screen).digest("hex"),
  } });
  expect(Object.hasOwn(item, "text")).toBe(false);
  expect(readFileSync(join(base.assets, item.file.path))).toEqual(readFileSync(base.screenPath));
  expect([read(base.entryPath).status, read(planned).status]).toEqual(["checked", "planned"]);
  expect(results.find((one) => one.entry?.id === "test.screens.kite_wait")).toMatchObject({ faults: [], index: null });
  expect(readFileSync(join(base.root, "index/coverage.md"), "utf8")).toContain("| test.screens | screen | 1 | 0 | 1 |");
  const second = outputs(await checkBase(base.root), base.root, base.assets);
  expect(second.map(([path, data]) => [relative(base.root, path), Buffer.from(data)])).toEqual(firstBytes);
  expect(writeOutputs(second)).toEqual([]);
  expect(written.map((path) => [path, readFileSync(path)])).toEqual(savedBytes);
}));

test("C3: indexEntries gives screen text while checkBase preserves the source entries", async () => inBase(async (base) => {
  const before = [...LIBRARY.entries], entries = await entriesOf(base);
  expect(entries.find((item) => item.id === ID).text).toBe(screen);
  expect(entries.filter((item) => item.kind === "picture").every((item) => !Object.hasOwn(item, "text"))).toBe(true);
  expect([...LIBRARY.entries]).toEqual(before);
  const result = checkEntries(base.root).find((one) => one.entry?.id === ID);
  expect(result).toMatchObject({ faults: [], index: null, screen: true });
}));

test("C3: take compiles the chosen block and defaults to the first language", async () => inBase(async (base) => {
  const entries = await entriesOf(base);
  for (const [reply, block, lang] of [[`take("${ID}", lang="en")\n`, en, "en"], [`\n take("${ID}")\n`, ru, "ru"]]) {
    const direct = await step(block, entries), taken = await step(reply, entries);
    expect(taken.kind).toBe("plan");
    expect(taken.text).toBe(block);
    expect(taken.result).toMatchObject({ template: "scene", taken: ID, faults: [], leftOut: [], misses: [], language: lang });
    expect(taken.result.definition).not.toBeNull();
    expect(taken.result.kept).toBe(direct.result.kept);
    expect(taken.result.expanded).toBe(direct.result.expanded);
    expect(takeOf(reply)).toMatchObject({ id: ID, text: block });
  }
  expect(takeOf(en)).toBeNull();
}));

test("C3: take merges a caption, title, number, picture, or narration and keeps each other line", async () => inBase(async (base) => {
  const entries = await entriesOf(base), original = ru.trimEnd().split("\n");
  const changes = [
    ["caption", 'caption = "Ветер поднимает змея."'],
    ["scene", 'scene("Новый заголовок", lang="ru", palette="blue")', ', title="Новый заголовок"'],
    ["control", 'control = slider("Ветер", 0, 10, 1, 8)'],
    ["s2", 's2 = use("test.animals.fish", 150, 200 - 15 * $/v, 90)'],
    ["say", 'say = "Подними змея выше."'],
  ];
  for (const [name, line, title = ""] of changes) {
    const reply = `take("${ID}", lang="ru"${title})\n` + (title ? "" : line + "\n");
    const expected = original.map((one) => one.startsWith(name === "scene" ? "scene(" : `${name} = `) ? line : one).join("\n") + "\n";
    const taken = await step(reply, entries);
    expect(taken.result.faults, name).toEqual([]);
    expect(taken.result.leftOut, name).toEqual([]);
    expect(taken.result.taken, name).toBe(ID);
    expect(taken.text, name).toBe(expected);
    expect(taken.result.kept, name).toBe(expected);
    expect(takeOf(reply).text, name).toBe(expected);
  }
}));

test("C3: a missing screen, wrong kind, missing language, or wrong take form gives one take fault", async () => inBase(async (base) => {
  const entries = await entriesOf(base), form = 'take: write take("ID"), take("ID", lang="xx"), or take("ID", lang="xx", title="TEXT")';
  const cases = [
    ['take("test.screens.nothing")', 'take: the base has no screen "test.screens.nothing"'],
    ['take("test.things.kite")', 'take: "test.things.kite" is a picture, not a screen'],
    [`take("${ID}", lang="de")`, `take: the screen "${ID}" has the languages ru, en`],
    ["take(7)", form],
    ["take()", form],
    [`take("${ID}", "en")`, form],
    [`take("${ID}", lang="EN")`, form],
    [`take("${ID}", title=7)`, form],
    [`take("${ID}", other="en")`, form],
    [`take("${ID}"`, form],
  ];
  for (const [reply, fault] of cases) {
    const taken = await step(reply + "\n", entries);
    expect(taken.kind, reply).toBe("plan");
    expect(taken.text, reply).toBe(reply + "\n");
    expect(taken.result, reply).toMatchObject({ faults: [fault], notes: [], definition: null, language: null, hole: false,
      blockedBySavedData: false, savedDataMismatch: false, state: null });
    expect(takeOf(reply).fault, reply).toBe(fault);
  }
  const withoutText = entries.map(({ text, ...item }) => item), reply = `take("${ID}")\n`;
  expect((await step(reply, withoutText)).result.faults).toEqual([`take: the screen "${ID}" has no file`]);
  expect(takeOf(reply)).toMatchObject({ id: ID, fault: `take: the screen "${ID}" has no file` });
}));

test("C3: a complete template repairs a faulty take without keeping the take line", async () => inBase(async (base) => {
  const entries = await entriesOf(base), direct = await step(en, entries);
  const repaired = await step(en, entries, '\n take("test.screens.nothing")\n');
  expect(repaired.text).toBe(en);
  expect(repaired.result.faults).toEqual([]);
  expect(repaired.result.definition).not.toBeNull();
  expect(repaired.result.kept).toBe(direct.result.kept);
  expect(repaired.result.expanded).toBe(direct.result.expanded);
}));

test("C3: the first take line previews the screen picture and a faulty take previews nothing", async () => inBase(async (base) => {
  const entries = await entriesOf(base);
  const preview = await previewStep({ text: `take("${ID}", lang="ru")\n`, plan: null, previous: null, entries });
  expect(preview.kind).toBe("preview");
  expect(preview.frame.holds).not.toBe("frame");
  // A library line draws its picture inside a group with the transform of its place.
  const commands = flat(Object.values(preview.frame.drawing).flatMap((drawing) => drawing.commands));
  expect(commands.some((command) => command.type === "image" && command.id === "test.things.kite")).toBe(true);
  expect(await previewStep({ text: 'take("test.screens.nothing")\n', plan: null, previous: null, entries })).toEqual({ kind: "none" });
}));

test("C3: a take inside a change reply compiles the taken screen with its start state", async () => inBase(async (base) => {
  const entries = await entriesOf(base), take = `take("${ID}", lang="ru")\n`;
  const start = (await step(take, entries)).result.definition.initialState;
  const show = 'show("Змей", lang="ru", palette="blue")\npicture = picture("test.things.kite")\ncaption = "Змей."\nsay = "Посмотри."\n';
  for (const stored of [show, en]) {
    const { definition } = (await step(stored, entries)).result, state = { ...definition.initialState };
    if (stored === en) {
      const field = Object.keys(state).find((key) => state[key] === 3);
      expect(field).toBeDefined();
      state[field] = 8;
    }
    const previous = { appFile: stored, stateSchema: JSON.stringify(definition.stateSchema), state: JSON.stringify(state) };
    const input = { text: take, plan: stored, previous, entries };
    const changed = await compileStep({ ...input, read: true, cap: 65536 });
    expect(changed.text).toBe(ru);
    expect(changed.result.faults).toEqual([]);
    expect(changed.result.taken).toBe(ID);
    expect(changed.result.state).toBeNull();
    expect(changed.result.definition.initialState).toEqual(start);
    const preview = await previewStep(input);
    expect(preview.kind).toBe("preview");
    expect(preview.frame.state).toEqual(start);
  }
}));

test("C3: a new screen folder and one build make a checked candidate that take compiles with no code change", async () => inBase(async (base) => {
  write(base.entryPath, { ...read(base.entryPath), status: "filled" });
  const results = await checkBase(base.root), written = writeOutputs(outputs(results, base.root, base.assets));
  expect(results.flatMap((one) => one.faults)).toEqual([]);
  expect(written.map((path) => relative(base.root, path)).sort()).toEqual([
    "assets/catalog.json", "assets/entries/test/animals/fish/picture.webp", "assets/entries/test/screens/kite_wind/screen.plan", "assets/entries/test/sounds/bubbles/sound.ogg",
    "assets/entries/test/things/kite/picture.webp", "entries/test/screens/kite_wind/entry.json", "index/catalog.json", "index/coverage.md",
  ]);
  const entries = indexEntries(base.root), item = entries.find((one) => one.id === ID);
  expect(read(base.entryPath).status).toBe("checked");
  expect(candidatesText([item]).split("\n")).toContain(`- ${ID} (screen): ${item.line.en}`);
  const taken = await step(`take("${ID}")\n`, entries);
  expect(taken.result.faults).toEqual([]);
  expect(taken.result.definition).not.toBeNull();
  expect(taken.result.taken).toBe(ID);
}));

test("C3: firstPictureOf records the take line or the first drawn line of a written scene", async () => inBase(async (base) => {
  useEntries(await entriesOf(base));
  expect(await firstPictureOf(`take("${ID}")\n`, [0.8], null, null)).toBe(0.8);
  // A reply of one line often ends with no newline: the end of the reply completes the line.
  expect(await firstPictureOf(`take("${ID}")`, [0.9], null, null)).toBe(0.9);
  const scene = 'scene("Circle", lang="en", palette="blue")\ns1 = circle(150, 150, 40, "accent")\ncaption = "A circle."\n';
  expect((await previewStep({ text: scene.split("\n")[0] + "\n" })).frame.holds).toBe("frame");
  expect(await firstPictureOf(scene, [0.5, 0.9, 1.4], null, null)).toBe(0.9);
  expect(await firstPictureOf(scene.split("\n")[0] + "\n", [0.5], null, null)).toBeNull();
}));

test("C3: standNumbers counts a taken screen as used and records the picture and screen times", async () => inBase(async (base) => {
  useEntries(await entriesOf(base));
  const record = { id: "taken-screen", entry: ID, found: [ID], word: "scene", template: "scene", names: [], expect: "template",
    outcome: "clean0", taken: ID, firstCallMs: 1200, firstPictureS: 0.8, screenS: 1.2 };
  const numbers = standNumbers([record, { ...record, id: "written-screen", taken: null, firstPictureS: null, screenS: null }]);
  expect([numbers.foundRight, numbers.usedRight]).toEqual([2, 1]);
  expect(numbers.rows).toMatchObject([
    { id: "taken-screen", taken: ID, used: true, pictureS: 0.8, screenS: 1.2 },
    { id: "written-screen", taken: null, used: false, pictureS: null, screenS: null },
  ]);
  expect([numbers.medianPictureS, numbers.medianScreenS]).toEqual([0.8, 1.2]);
  expect(standNumbers([{ ...record, outcome: "not" }]).usedRight).toBe(0);
  // A taken screen that needed a repair and kept faults is not used right.
  expect(standNumbers([{ ...record, outcome: "partial1" }]).usedRight).toBe(0);
}));
