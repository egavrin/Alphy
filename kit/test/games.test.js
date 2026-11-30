import { expect, test } from "bun:test";
import { readdirSync, readFileSync } from "node:fs";
import { built, every, press } from "./helpers.js";
import { indexEntries } from "../../content/build.js";
import { compileStep } from "../src/compile.js";
import { parseExpression } from "../src/dsl.js";
import { kitOf } from "../src/run.js";

const folder = new URL("./fixtures/template/", import.meta.url);
const read = (name) => readFileSync(new URL(name + ".plan", folder), "utf8");
const step = async (text, input = {}) => (await compileStep({ text, plan: null, read: true, previous: null, cap: 65536, ...input })).result;

for (const file of readdirSync(folder).filter((name) => name.startsWith("game-") && name.endsWith(".plan"))) {
  test(file + ": a round, a wrong answer, and a tap after the end", async () => {
    const source = read(file.slice(0, -5)), result = await step(source);
    expect(result.faults).toEqual([]);
    expect(Buffer.byteLength(result.definition.source)).toBeLessThanOrEqual(65536);
    const { app, definition } = await built(...result.expanded.split("\n").filter(Boolean));
    let state = definition.initialState;
    const panel = every(definition.ui).find((node) => node.type === "dialog");
    expect(panel).toBeDefined();
    expect(state.choices_open).toBe(false);
    const controls = every(panel).filter((node) => node.type === "button");
    expect(controls.every(({ text }) => text !== "—" && text !== "")).toBe(true);
    const act = (label) => {
      const previous = state;
      state = press(state, app, controls.find((one) => one.text === label).action).state;
      return previous;
    };
    const values = (letter) => source.split("\n").filter((line) => new RegExp("^" + letter + "\\d+ = ").test(line))
      .map((line) => parseExpression(line.split(" = ")[1]).args.map((arg) => arg.v));
    const pictures = values("i");
    if (source.startsWith("quiz")) {
      const right = parseExpression(source.match(/^answer = (.*)$/m)[1]).args[0].v;
      const [, wrong] = pictures.find(([, label]) => label !== right);
      act(wrong);
      expect([state.event, state.tries, state.finished]).toEqual(["wrong", 1, false]);
      act(wrong);
      expect([state.event, state.tries]).toEqual(["wrong", 2]);
      act(right);
      expect([state.event, state.tries, state.finished]).toEqual(["done", 3, true]);
      const before = act(wrong);
      expect([state.event, state.tries, state.finished]).toEqual([before.event, before.tries, before.finished]);
      return;
    }
    const groups = values("g").map(([label], index) => ["g" + (index + 1), label]);
    const partners = values("p").map(([, label], index) => ["p" + (index + 1), label]);
    const places = new Map([...groups, ...partners, ...pictures.filter(([, , target]) => /^\d+$/.test(target))
      .map(([, , target]) => [target, "#" + target])]);
    const [, first, target] = pictures[0], wrong = [...places.keys()].find((value) => value !== target);
    act(first);
    expect([state.selection !== "", state.event]).toEqual([true, "pick"]);
    act(places.get(wrong));
    const marks = () => kitOf(app, state).state.marked;
    expect([state.selection, state.event, state.tries, marks()]).toEqual(["", "wrong", 2, pictures.map(() => false)]);
    for (const [index, [, label, target]] of pictures.entries()) {
      act(label);
      act(places.get(target));
      expect([marks()[index], state.selection, state.event]).toEqual([true, "", index === pictures.length - 1 ? "done" : "right"]);
    }
    expect([marks(), state.tries]).toEqual([pictures.map(() => true), 2 + 2 * pictures.length]);
    const before = act(first);
    expect([state.event, state.tries, marks()]).toEqual([before.event, before.tries, pictures.map(() => true)]);
  });
}

test("a game gives a repairable fault for a missing picture, answer, or destination", async () => {
  const quiz = read("game-pick-1-en"), place = read("game-sort-1-en");
  for (const [text, message] of [
    [quiz.replace(/^i[12] = .*\n/gm, ""), "at least 2 pictures"],
    [quiz.replace(/^i2 = .*\n/m, ""), "at least 2 pictures"],
    [quiz.replace("world.food.carrot", "world.food.not_a_picture"), "the base has no picture"],
    [quiz.replace('answer("Carrot"', 'answer("Radish"'), "one of the picture labels"],
    [place.replace('"g2")', '"g9")'), "give this picture a group"],
  ]) {
    const { faults } = await step(text);
    expect(faults.join("\n")).toContain(message);
  }
});

test("a board with more than eight different pictures gives a repairable fault", async () => {
  const sort = read("game-sort-2-en").replace(/^(g3 = group\("Grain foods", ).*$/m, '$1"world.plants.wheat")');
  const next = read("game-next-2-en").replace(/^r[1-5] = .*$/gm, (line) => {
    const animals = ["cow", "duck", "cat", "chicken", "dog"];
    return `r${line[1]} = picture("world.animals.${animals[Number(line[1]) - 1]}")`;
  });
  for (const plan of [sort, next]) {
    const { faults } = await step(plan);
    expect(faults.join("\n")).toContain("at most 8 different pictures");
  }
});

test("a picture that arrives after the answer keeps the drawn tiles in place", async () => {
  const start = read("game-pick-1-en"), next = start + 'i3 = picture("world.food.pear", "Pear")\n';
  const [before, after] = await Promise.all([step(start), step(next)]);
  expect(after.faults).toEqual(["i3: write the pictures and places before the feedback line"]);
  expect(after.frame.drawing).toEqual(before.frame.drawing);
});

test("a number can be a label of a quiz picture", async () => {
  const result = await step(read("game-pick-1-en").replaceAll('"Carrot"', '"2"'));
  expect(result.faults).toEqual([]);
  const { app, definition } = await built(result.expanded);
  const answer = every(definition.ui).find((node) => node.type === "button" && node.text === "2");
  expect(press(definition.initialState, app, answer.action).state.event).toBe("done");
});

test("eight labels fit the source limit, and seven pictures fit in one group", async () => {
  const names = ["Сочная морковь", "Спелый банан", "Зелёный огурец", "Зелёная груша", "Ржаной хлеб", "Сладкий апельсин", "Красное яблоко", "Пшеничная мука"];
  const text = read("game-sort-2-ru").replace(/^g3.*\n/m, "").replace(
    /^(i([1-8]) = picture\("[^"]+", )"[^"]+", "g\d"\)$/gm,
    (_, head, i) => head + JSON.stringify(names[Number(i) - 1]) + (i === "1" ? ', "g2")' : ', "g1")'),
  );
  const result = await step(text);
  expect(result.faults).toEqual([]);
  expect(Buffer.byteLength(result.definition.source)).toBeLessThanOrEqual(65536);
  const places = [...result.expanded.matchAll(/image\([\d.]+, ([\d.]+), [\d.]+, ([\d.]+), "[^"]+", visible=\$\/marked\[\d+\]\)/g)];
  expect(places).toHaveLength(8);
  const [{ height }] = result.definition.surfaces;
  expect(height).toBeLessThan(400);
  expect(Math.max(...places.map(([, y, h]) => Number(y) + Number(h)))).toBeLessThanOrEqual(height);
});

test("a two-picture quiz fills a short board", async () => {
  const { definition, expanded, faults } = await step(read("game-pick-1-en"));
  expect(faults).toEqual([]);
  expect(definition.surfaces[0].height).toBeLessThan(200);
  const taps = [...expanded.matchAll(/\{x:[\d.]+, y:[\d.]+, w:([\d.]+), h:([\d.]+), value:"i[12]"\}/g)];
  expect(taps).toHaveLength(2);
  expect(taps.every(([, width, height]) => Number(width) >= 138 && Number(height) >= 120)).toBe(true);
});

test("sort group names use the theme text color", async () => {
  const result = await step(read("game-sort-2-ru"));
  expect(result.faults).toEqual([]);
  const commands = Object.values(result.frame.drawing)[0].commands;
  for (const name of ["Фрукты", "Овощи", "Из зерна"]) {
    expect(commands.find((one) => one.type === "text" && one.text === name)?.color).toBe("default");
  }
});

test("a rejected fifth picture leaves the four pairs on the board", async () => {
  const good = read("game-pairs-2-en"), changed = good + 'i5 = picture("world.food.pear", "Pear", "p1")\n';
  const [before, after] = await Promise.all([step(good), step(changed)]);
  expect(after.faults).toEqual(["i5: write the pictures and places before the feedback line"]);
  expect(after.frame.drawing).toEqual(before.frame.drawing);
});

test("a picture added to a finished game can be placed", async () => {
  const text = read("game-sort-1-en"), original = await step(text);
  const { app, definition } = await built(original.expanded);
  const controls = every(definition.ui).filter((node) => node.type === "button");
  const tap = (state, label) => press(state, app, controls.find((node) => node.text === label).action).state;
  let state = definition.initialState;
  for (const [label, group] of [["Carrot", "Vegetables"], ["Banana", "Fruit"], ["Cucumber", "Vegetables"], ["Pear", "Fruit"]]) state = tap(tap(state, label), group);
  expect(state.event).toBe("done");
  const changed = await step('i5 = picture("world.food.apple", "Apple", "g1")\n', { plan: text,
    previous: { appFile: text, stateSchema: JSON.stringify(definition.stateSchema), state: JSON.stringify(state) } });
  expect(changed.faults).toEqual([]);
  expect(changed.state).toBeTruthy();
  const newGame = await built(changed.expanded);
  expect(kitOf(newGame.app, changed.state).state.finished).toBe(false);
});

test("deleting the selected piece disables each destination", async () => {
  const text = read("game-sort-2-en"), result = await step(text);
  const { app, definition } = await built(result.expanded);
  const buttons = every(definition.ui).filter((node) => node.type === "button");
  const flour = buttons.find((node) => node.text === "Flour");
  const selected = press(definition.initialState, app, flour.action).state;
  const edit = await step("delete i8\n", { plan: text, previous: {
    appFile: text, stateSchema: JSON.stringify(definition.stateSchema), state: JSON.stringify(selected),
  } });
  expect(edit.faults).toEqual([]);
  const { app: edited, definition: next } = await built(edit.expanded);
  const target = every(next.ui).find((node) => node.text === "Grain foods");
  const nextState = press(edit.state, edited, target.action).state;
  expect([nextState.event, nextState.tries]).toEqual([selected.event, selected.tries]);
});

test("an oversized game can report a fault when a destination is left out", async () => {
  const entries = indexEntries();
  const pictures = entries.filter(({kind, file}) => kind === "picture" && file).sort((a, b) => b.id.length - a.id.length);
  const mapped = new Map();
  let i = 0;
  const text = read("game-sort-2-ru").replace(/(?:group\("[^"]+", |picture\()"([a-z.0-9_]+)"/g, (match, id) => {
    if (!mapped.has(id)) mapped.set(id, pictures[mapped.size].id);
    return match.replace(JSON.stringify(id), JSON.stringify(mapped.get(id)));
  }).replace(/^(i[1-8] = picture\("[^"]+", )"[^"]+"/gm, (_, head) => head + JSON.stringify("М".repeat(15) + String.fromCharCode(1040 + i++)))
    .replace(/^done = .*$/m, 'done = done("' + "М".repeat(109) + '", "' + "Н".repeat(109) + '", "' + "П".repeat(109) + '")');
  const result = await step(text, { entries });
  expect(result.faults.join("\n")).toContain("Alphy keeps at most 65536 bytes");
});
