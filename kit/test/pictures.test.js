// The picture command of the content base: selection, budgets, saved PNGs, conversion, and alpha bounds, with no live API call.

import { afterAll, afterEach, beforeAll, expect, test } from "bun:test";
import { cpSync, existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { ROOT, checkEntries } from "../../content/build.js";
import { STYLE_OF, boxOf, promptOf, run, selected } from "../../content/pictures.js";

const folders = [];
let fixture, png;
const read = (path) => JSON.parse(readFileSync(path, "utf8"));
const write = (path, value) => writeFileSync(path, JSON.stringify(value, null, 1) + "\n");
const noCall = () => { throw new Error("unexpected fetch or key read"); };

beforeAll(() => {
  fixture = mkdtempSync(join(tmpdir(), "pictures-png-"));
  const path = join(fixture, "fish.png");
  const result = Bun.spawnSync(["dwebp", "-quiet", join(import.meta.dir, "fixtures/content/entries/test/animals/fish/picture.webp"), "-o", path]);
  if (result.exitCode !== 0) throw new Error(Buffer.from(result.stderr).toString());
  png = readFileSync(path);
});
afterAll(() => { if (fixture) rmSync(fixture, { recursive: true, force: true }); });
afterEach(() => { for (const folder of folders.splice(0)) rmSync(folder, { recursive: true, force: true }); });

/** A temporary base and evidence folder. Only names and lines have language maps: the schema makes recipe a string. */
function base() {
  const folder = mkdtempSync(join(tmpdir(), "pictures-")), root = join(folder, "content"), evidence = join(folder, "evidence");
  folders.push(folder);
  mkdirSync(join(root, "entries"), { recursive: true });
  cpSync(join(ROOT, "GUIDE.md"), join(root, "GUIDE.md"));
  const path = (name) => join(root, "entries/test/things", name, "entry.json");
  const add = (name, fields = {}) => {
    const entry = { id: `test.things.${name}`, kind: "picture", status: "planned", names: { ru: ["предмет"], en: [name] },
      line: { ru: "Один предмет целиком", en: `One whole ${name}` }, topics: ["test.things"], ages: [3, 12],
      source: { made: "image model", credit: "", link: "" }, recipe: `One whole ${name}, centered.`, ...fields };
    mkdirSync(dirname(path(name)), { recursive: true });
    write(path(name), entry);
    return entry;
  };
  const logs = [];
  return { root, evidence, path, add, logs, log: (line) => logs.push(line) };
}

function api() {
  const requests = [];
  return { requests, fetch: async (url, options) => {
    requests.push({ url, method: options.method, body: JSON.parse(options.body), signal: options.signal, redirect: options.redirect });
    return { ok: true, status: 200, json: async () => ({ data: [{ b64_json: png.toString("base64") }], usage: { total_tokens: 10 } }) };
  } };
}

test("selection keeps planned image model pictures in id order and applies the prefix", () => {
  const b = base();
  b.add("zebra");
  b.add("drawn", { source: { made: "drawn", credit: "Test drawing", link: "" } });
  b.add("filled", { status: "filled", file: "picture.webp" });
  cpSync(join(import.meta.dir, "fixtures/content/entries/test/animals/fish/picture.webp"), join(dirname(b.path("filled")), "picture.webp"));
  b.add("apple");
  const list = selected(b.root);
  expect(list.map((one) => one.id)).toEqual(["test.things.apple", "test.things.zebra"]);
  expect(list[0]).toEqual({ id: "test.things.apple", dir: dirname(b.path("apple")), path: b.path("apple"), entry: read(b.path("apple")) });
  expect(selected(b.root, "test.things.z").map((one) => one.id)).toEqual(["test.things.zebra"]);
  b.add("broken");
  writeFileSync(b.path("broken"), "{broken");
  expect(selected(b.root).map((one) => one.id)).toEqual(list.map((one) => one.id));
});

test("the guide supplies the style and the prompt adds one space and the recipe", () => {
  const b = base(), entry = b.add("apple"), style = STYLE_OF(readFileSync(join(b.root, "GUIDE.md"), "utf8"));
  expect(style.startsWith("A single object on a fully transparent background.")).toBe(true);
  expect(promptOf(style, entry)).toBe(style + " " + entry.recipe);
  expect(STYLE_OF("### The one style text\n\n```text\n  first style  \n```\n```\nsecond style\n```\n")).toBe("first style");
  expect(() => STYLE_OF("No style section here.")).toThrow();
  expect(() => STYLE_OF("### The one style text\nNo fenced block.\n### Another section\n```\nUnrelated\n```\n")).toThrow();
});

test("dry logs every id and prompt without a key, a call, or any file change", async () => {
  const b = base();
  b.add("zebra"); b.add("apple");
  const before = selected(b.root).map((one) => [one.path, readFileSync(one.path)]);
  const result = await run({ ...b, dry: true, fetch: noCall, key: noCall });
  expect(result).toEqual({ made: [], converted: [], skipped: [], calls: [] });
  expect(b.logs).toHaveLength(2);
  const style = STYLE_OF(readFileSync(join(b.root, "GUIDE.md"), "utf8"));
  for (const [index, one] of selected(b.root).entries()) expect(b.logs[index]).toContain(`${one.id}\n${promptOf(style, one.entry)}`);
  for (const [path, bytes] of before) expect(readFileSync(path).equals(bytes)).toBe(true);
  expect(existsSync(b.evidence)).toBe(false);
});

test("one allowed call saves its PNG, converts the first id, and records its usage", async () => {
  const b = base(), fake = api();
  b.add("zebra"); const first = b.add("apple");
  let keys = 0;
  const result = await run({ ...b, ...fake, key: () => { keys++; return "test-key"; }, limit: 1, cap: 5 });
  expect(keys).toBe(1);
  expect(fake.requests).toHaveLength(1);
  expect(fake.requests[0]).toMatchObject({ url: "https://api.openai.com/v1/images/generations", method: "POST", redirect: "error", body: {
    model: "gpt-image-2.6-sunburst", prompt: promptOf(STYLE_OF(readFileSync(join(b.root, "GUIDE.md"), "utf8")), first),
    size: "1024x1024", background: "transparent", output_format: "png", quality: "medium", n: 1,
  } });
  expect(fake.requests[0].signal).toBeInstanceOf(AbortSignal);
  const entry = read(b.path("apple"));
  expect(entry).toMatchObject({ status: "filled", file: "picture.webp" });
  expect(entry.box).toHaveLength(2);
  for (const side of entry.box) { expect(side).toBeGreaterThanOrEqual(1); expect(side).toBeLessThanOrEqual(100); }
  expect(checkEntries(b.root).find((one) => one.entry.id === first.id).faults).toEqual([]);
  expect(read(b.path("zebra")).status).toBe("planned");
  expect(result.made).toEqual([first.id]);
  expect(result.converted).toEqual([first.id]);
  expect(result.skipped).toEqual([{ id: "test.things.zebra", reason: "limit" }]);
  expect(readFileSync(join(b.evidence, "png", `${first.id}.png`)).equals(png)).toBe(true);
  const counter = read(join(b.evidence, "picture-calls.json"));
  expect(counter.total).toBe(1);
  expect(counter.calls).toEqual(result.calls);
  expect(counter.calls[0]).toMatchObject({ id: first.id, model: "gpt-image-2.6-sunburst", status: "ok", usage: { total_tokens: 10 } });
  expect(Number.isFinite(Date.parse(counter.calls[0].at))).toBe(true);
  expect(counter.calls[0].ms).toBeGreaterThanOrEqual(0);
  expect(Object.keys(entry)).toEqual(["id", "kind", "status", "names", "line", "topics", "ages", "file", "source", "recipe", "box"]);
  expect(readFileSync(b.path("apple"), "utf8")).toBe(JSON.stringify(entry, null, 1) + "\n");
  expect(b.logs.some((line) => /^test\.things\.apple made box [\d.]+ x [\d.]+ \d+ bytes(?: EDGE)?$/.test(line))).toBe(true);
  expect(b.logs.some((line) => line.includes("test.things.zebra") && line.includes("limit"))).toBe(true);
});

test("the saved cap permits one more call and blocks every call of the next run", async () => {
  const b = base(), fake = api();
  b.add("apple"); b.add("zebra");
  const old = Array.from({ length: 4 }, (_, n) => ({ id: `old.${n}`, model: "old-model", at: "2026-11-29T00:00:00.000Z", ms: 1, status: "ok", usage: null }));
  mkdirSync(b.evidence, { recursive: true });
  write(join(b.evidence, "picture-calls.json"), { total: 4, calls: old });
  const result = await run({ ...b, ...fake, key: () => "test-key", cap: 5, limit: 3 });
  expect(fake.requests).toHaveLength(1);
  expect(result.skipped).toEqual([{ id: "test.things.zebra", reason: "cap" }]);
  const counter = read(join(b.evidence, "picture-calls.json"));
  expect(counter.total).toBe(5);
  expect(counter.calls.slice(0, 4)).toEqual(old);
  b.logs.length = 0;
  const again = await run({ ...b, fetch: noCall, key: noCall, cap: 5, limit: 3 });
  expect(again.calls).toEqual([]);
  expect(read(join(b.evidence, "picture-calls.json")).total).toBe(5);
  expect(b.logs).toContain("cap 5 reached");
});

test("an existing PNG converts without a key or a call", async () => {
  const b = base(), entry = b.add("apple");
  mkdirSync(join(b.evidence, "png"), { recursive: true });
  writeFileSync(join(b.evidence, "png", `${entry.id}.png`), png);
  const result = await run({ ...b, fetch: noCall, key: noCall, limit: 1, cap: 1 });
  expect(result).toEqual({ made: [], converted: [entry.id], skipped: [], calls: [] });
  expect(read(b.path("apple")).status).toBe("filled");
  expect(existsSync(join(dirname(b.path("apple")), "picture.webp"))).toBe(true);
  expect(existsSync(join(b.evidence, "picture-calls.json"))).toBe(false);
  expect(b.logs.some((line) => line.startsWith(`${entry.id} kept box `))).toBe(true);
});

test("alpha bounds are symmetric, detect edges, ignore alpha 16, and handle empty pixels", () => {
  const rgba = Buffer.alloc(8 * 8 * 4);
  for (let y = 1; y <= 6; y++) for (let x = 2; x <= 5; x++) rgba[(y * 8 + x) * 4 + 3] = 255;
  expect(boxOf(rgba, 8, 8)).toEqual({ box: [50, 75], edge: false });
  rgba[3] = 16;
  expect(boxOf(rgba, 8, 8)).toEqual({ box: [50, 75], edge: false });
  rgba[3] = 17;
  expect(boxOf(rgba, 8, 8)).toEqual({ box: [100, 100], edge: true });
  expect(boxOf(Buffer.alloc(8 * 8 * 4), 8, 8)).toEqual({ box: [100, 100], edge: false });
  const odd = Buffer.alloc(7 * 7 * 4);
  odd[(3 * 7 + 3) * 4 + 3] = 255;
  expect(boxOf(odd, 7, 7)).toEqual({ box: [14.3, 14.3], edge: false });
  const small = Buffer.alloc(1024 * 1024 * 4);
  small[(512 * 1024 + 512) * 4 + 3] = 255;
  expect(boxOf(small, 1024, 1024)).toEqual({ box: [1, 1], edge: false });
});

test("the command without budgets exits 2 and prints usage", () => {
  const b = base();
  const result = Bun.spawnSync(["bun", join(ROOT, "pictures.js")], { cwd: b.root });
  expect(result.exitCode).toBe(2);
  expect(Buffer.from(result.stderr).toString()).toContain("bun content/pictures.js --limit N --cap N [--model MODEL] [--dry] [PREFIX]");
  expect(existsSync(b.evidence)).toBe(false);
});

test("invalid budgets fail before a key read, a call, or an evidence write", async () => {
  const b = base(); b.add("apple");
  for (const options of [{}, { limit: 1 }, { cap: 1 }, { limit: 0, cap: 1 }, { limit: 1, cap: -1 }, { limit: 1.5, cap: 2 }]) {
    await expect(run({ ...b, ...options, fetch: noCall, key: noCall })).rejects.toThrow();
  }
  expect(existsSync(b.evidence)).toBe(false);
});

test("four workers reserve calls before fetch and stop at the run limit", async () => {
  const b = base(), fake = api();
  for (const name of ["a", "b", "c", "d", "e", "f", "g"]) b.add(name);
  let active = 0, peak = 0, keys = 0;
  const fetch = async (url, options) => {
    const counter = read(join(b.evidence, "picture-calls.json"));
    expect(counter.total).toBeLessThanOrEqual(6);
    expect(counter.calls.at(-1).status).toBe("sent");
    expect(counter.calls.at(-1).id).toBe(`test.things.${JSON.parse(options.body).prompt.match(/One whole (\w+),/)[1]}`);
    peak = Math.max(peak, ++active);
    await new Promise((resolve) => setTimeout(resolve, 5));
    active--;
    return fake.fetch(url, options);
  };
  const result = await run({ ...b, fetch, key: () => { keys++; return "test-key"; }, limit: 6, cap: 10, model: "test-image-model" });
  expect(keys).toBe(1);
  expect(peak).toBe(4);
  expect(fake.requests).toHaveLength(6);
  expect(fake.requests.every((one) => one.body.model === "test-image-model")).toBe(true);
  expect(result.calls.every((one) => one.status === "ok")).toBe(true);
  expect(result.converted).toHaveLength(6);
  expect(result.skipped).toEqual([{ id: "test.things.g", reason: "limit" }]);
  const counter = read(join(b.evidence, "picture-calls.json"));
  expect(counter.total).toBe(6);
  expect(counter.calls).toEqual(result.calls);
});

test("HTTP, missing-image, and network errors stay counted and their logs mask key-like text", async () => {
  const b = base();
  for (const name of ["http", "missing", "network"]) b.add(name);
  const fetch = async (url, options) => {
    const prompt = JSON.parse(options.body).prompt;
    if (prompt.endsWith("One whole network, centered.")) throw new Error("sk-test-secret " + "x".repeat(400));
    const http = prompt.endsWith("One whole http, centered.");
    return { ok: !http, status: http ? 429 : 200, json: async () => http
      ? { error: { message: "sk-test-secret " + "x".repeat(400) } } : { data: [], usage: { total_tokens: 2 } } };
  };
  const result = await run({ ...b, fetch, key: () => "test-key", limit: 3, cap: 3 });
  expect(result.made).toEqual([]);
  expect(result.converted).toEqual([]);
  expect(result.skipped).toHaveLength(3);
  expect(result.calls.map((one) => one.status)).toEqual(["http 429", "no image", "error"]);
  expect(result.calls.map((one) => one.usage)).toEqual([null, { total_tokens: 2 }, null]);
  expect(read(join(b.evidence, "picture-calls.json")).total).toBe(3);
  expect(b.logs.join("\n")).not.toContain("sk-test-secret");
  expect(b.logs.join("\n")).toContain("sk-…");
  for (const one of result.skipped) {
    expect(one.reason.length).toBeLessThanOrEqual(300);
    expect(read(b.path(one.id.split(".").at(-1))).status).toBe("planned");
  }
  expect(readFileSync(join(b.evidence, "picture-calls.json"), "utf8")).not.toContain("test-key");
});

test("a conversion error preserves the planned entry and the saved PNG for a later run", async () => {
  const b = base(), entry = b.add("apple"), before = readFileSync(b.path("apple"));
  mkdirSync(join(b.evidence, "png"), { recursive: true });
  const path = join(b.evidence, "png", `${entry.id}.png`);
  writeFileSync(path, "invalid PNG");
  const result = await run({ ...b, fetch: noCall, key: noCall, limit: 1, cap: 1 });
  expect(result.converted).toEqual([]);
  expect(result.skipped).toHaveLength(1);
  expect(result.skipped[0].reason).toContain("Error");
  expect(readFileSync(b.path("apple")).equals(before)).toBe(true);
  expect(readFileSync(path, "utf8")).toBe("invalid PNG");
  expect(result.calls).toEqual([]);
});
