// The held-out sets of the template check (stage templates plan, Task 7): their shape, not their answers.

import { expect, test } from "bun:test";
import { existsSync, readdirSync, readFileSync } from "node:fs";

const read = (name) => JSON.parse(readFileSync(new URL(`./fixtures/${name}`, import.meta.url), "utf8"));
const BASES = new URL("./fixtures/template-bases/", import.meta.url);
const words = (text) => text.trim().split(/\s+/).length;

test("theHoldoutSetHas16ExplainAnd8LearnSpokenRequestsWithNewTexts", () => {
  const items = read("template-holdout.json"), tuning = read("template-tuning.json").map(({ request }) => request.trim());
  expect(items.length).toBe(24);
  expect(items.filter(({ type }) => type === "explain").length).toBe(16);
  expect(items.filter(({ type }) => type === "learn").length).toBe(8);
  expect(new Set(items.map(({ id }) => id)).size).toBe(24);
  for (const { id, request } of items) {
    expect([id, /^u-[a-z]+$/.test(id)]).toEqual([id, true]);
    expect([id, tuning.includes(request.trim())]).toEqual([id, false]);
    expect([id, words(request) >= 5 && words(request) <= 20]).toEqual([id, true]);
  }
  // A request with no Cyrillic letter is in English.
  expect(items.filter(({ request }) => !/[а-яё]/i.test(request)).length).toBeGreaterThanOrEqual(4);
});

test("theChangeSetHas2RequestsOnEachOfThe8BasesAndAtLeast13FitInLines", () => {
  const items = read("template-changes.json"), all = readdirSync(BASES).filter((name) => name.endsWith(".plan")).sort();
  const bases = [...new Set(items.map((item) => item.base))].sort();
  expect(bases.length).toBe(8);
  // The other bases are the still scenes of the motion changes of sets P and Q (block 2 plan, stage 7).
  expect(all.filter((name) => !bases.includes(name))).toEqual(["clock.plan", "orbit.plan", "wheel.plan", "windmill.plan"]);
  expect(items.length).toBe(16);
  expect(new Set(items.map(({ id }) => id)).size).toBe(16);
  for (const { id, base, request, expect: kind } of items) {
    expect([id, existsSync(new URL(base, BASES))]).toEqual([id, true]);
    expect([id, id.startsWith(`v-${base.replace(/\.plan$/, "")}-`)]).toEqual([id, true]);
    expect([id, ["lines", "outside"].includes(kind)]).toEqual([id, true]);
    expect([id, request.trim().length > 0]).toEqual([id, true]);
  }
  for (const base of bases) expect([base, items.filter((item) => item.base === base).length]).toEqual([base, 2]);
  expect(items.filter((item) => item.expect === "lines").length).toBeGreaterThanOrEqual(13);
});

test("the library check has 10 tuning, 20 final, and 10 no-entry requests, and its library arm sends the candidates", async () => {
  // Stage 6, M1: the final set runs in two arms over the same requests, free shapes (N) and the library (M).
  const { LIBRARY_ARMS, libraryNames, templateSet } = await import("../modelcheck.js");
  const [tuning, final, free, none] = ["L", "M", "N", "O"].map(templateSet);
  expect([tuning.length, final.length, none.length]).toEqual([10, 20, 10]);
  expect(free.map(({ id, request }) => [id, request])).toEqual(final.map(({ id, request }) => [id, request]));
  // The motion sets P and Q of stage 7, and the parts sets G and H of stage 7b, send the candidates too.
  expect(LIBRARY_ARMS).toEqual({ L: "library", M: "library", N: "free", O: "library", P: "library", Q: "library", G: "library", H: "library", J: "library", K: "library",
    A: "stand", B: "stand", I: "stand", R: "library" });
  // The reading check: 18 reading requests in Russian, English, Chinese, Japanese, Arabic, and Spanish, and 6 requests that must not give read.
  const read = templateSet("R");
  expect([read.length, read.filter((item) => item.word === "read").length, new Set(read.map(({ id }) => id)).size]).toEqual([24, 18, 24]);
  const all = [...tuning, ...final, ...none];
  expect(new Set(all.map(({ id }) => id)).size).toBe(40);
  expect(new Set(all.map(({ request }) => request.trim())).size).toBe(40);
  for (const { id, expect: wanted, request } of all) expect([id, wanted, words(request) >= 4 && words(request) <= 20]).toEqual([id, "template", true]);
  expect(libraryNames('s1 = use("heart", 90, 150, 160)\ns2 = circle(1, 2, 3, "ink")\ns3 = use("formula", 150, 270, 160, label="x")')).toEqual(["heart", "formula"]);
  expect(libraryNames('show("Кот", lang="ru", palette="amber")\npicture = picture("test.animals.cat")')).toEqual(["test.animals.cat"]);
});

test("the stand of the content base: small requests in Russian and English, a right entry of the base or none, and its report counts found and used entries", async () => {
  // Content base plan, C1.9 and C3: set A tunes the prompt, and set B runs one time at the end. Fix round 1 added picture and screen pairs.
  const { standNumbers, templateOf, templateSet } = await import("../modelcheck.js"), { PROMPT } = await import("../prompt.js");
  const { indexEntries } = await import("../../content/build.js"), { TEST_CONTENT } = await import("../build.js");
  const [tuning, final] = ["A", "B"].map(templateSet), all = [...tuning, ...final], ids = new Set([...indexEntries(), ...indexEntries(TEST_CONTENT)].map((entry) => entry.id));
  const examples = [...PROMPT.Template.matchAll(/^Request: (.*)$/gm)].map(([, request]) => request);
  // Job C2 added in each set two requests for set and two for the sound of a thing: one with a sound in the test base and one with none.
  expect([tuning.length, final.length, new Set(all.map((item) => item.id)).size, new Set(all.map((item) => item.request)).size]).toEqual([40, 42, 82, 82]);
  for (const items of [tuning, final]) expect(items.filter((item) => item.word === "set").length).toBe(2);
  for (const item of all) expect([item.id, examples.includes(item.request), item.entry === null || ids.has(item.entry), item.expect === "outside" ? item.entry : "-"]).toEqual([item.id, false, true, item.expect === "outside" ? null : "-"]);
  for (const items of [tuning, final]) expect([items.some((item) => /[а-я]/i.test(item.request)), items.some((item) => /^[a-z ,.:?'!]+$/i.test(item.request)), items.some((item) => item.word === "show"), items.some((item) => item.word === "scene")]).toEqual([true, true, true, true]);
  // A right entry is found at its rank, and used when the file names it, by its id or its short name, in the right template.
  const record = (id, more) => ({ id, expect: "template", outcome: "clean0", firstCallMs: 3000, found: ["test.animals.cat", "body.human.heart"], names: [], template: "show", entry: null, word: null, ...more });
  const numbers = standNumbers([record("a", { entry: "test.animals.cat", word: "show", names: ["test.animals.cat"] }), record("b", { entry: "body.human.heart", word: "scene", template: "scene", names: ["heart"] }),
    record("c", { entry: "space.sky.moon", word: "show", names: ["test.animals.cat"] }), record("d", { template: "cells" }), record("e", { expect: "outside", outcome: "outside", template: null })]);
  expect([numbers.foundRight, numbers.withEntry, numbers.usedRight, numbers.size, numbers.rows.map((row) => row.found)]).toEqual([2, 3, 4, 5, [1, 2, 0, null, null]]);
  expect([templateOf('show("Кот", lang="ru")\npicture = picture("x")'), templateOf(null)]).toEqual(["show", null]);
});

test("the task sets hold practice requests of both tasks and practice requests that stay outside, and none is a request of the other set or the prompt", async () => {
  // Ready plans, stage B, B7: counting and a number from parts (ages 5 to 7), a prediction and its test (ages 12 to 18), and outside("learn").
  const { templateSet } = await import("../modelcheck.js"), { PROMPT } = await import("../prompt.js");
  const [tuning, final] = ["J", "K"].map(templateSet), count = (items, word) => items.filter((item) => item.word === word).length;
  expect([tuning, final].map((items) => [count(items, "collect"), count(items, "predict"), count(items, null)])).toEqual([[4, 5, 3], [4, 5, 5]]);
  for (const item of [...tuning, ...final]) expect([item.id, item.expect]).toEqual([item.id, item.word ? "template" : "outside"]);
  const examples = [...PROMPT.Template.matchAll(/^Request: (.*)$/gm)].map(([, request]) => request), all = [...tuning, ...final];
  expect(all.filter((item) => examples.includes(item.request) || tuning.some((one) => one !== item && one.request === item.request))).toEqual([]);
  expect(new Set(all.map((item) => item.id)).size).toBe(26);
  expect(new Set(final.filter((item) => item.word).map((item) => item.lang))).toEqual(new Set(["ru", "en", "it", "de"]));
});

test("the game stand rejects pictures outside the candidate list for every reply", async () => {
  const { libraryNames, standNumbers } = await import("../modelcheck.js");
  const kept = 'set("Fruit", lang="en")\ni1 = picture( "world.food.carrot", "Carrot")';
  const names = libraryNames(kept);
  expect(names).toEqual(["world.food.carrot"]);
  const record = { set: "I", id: "game-control-set-en", template: "set", outcome: "clean0", kept, names };
  expect(standNumbers([{ ...record, found: ["world.food.apple"] }]).usedRight).toBe(0);
  expect(standNumbers([{ ...record, found: ["world.food.carrot"] }]).usedRight).toBe(1);
});
