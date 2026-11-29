// The build of the content base (content base plan, C1.2, tests T1 and T2): the checks of each entry, the index, the coverage, and the copies.

import { expect, test } from "bun:test";
import { cpSync, existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { PICTURE, catalogEntries, checkEntries, indexEntries, outputs, writeOutputs } from "../../content/build.js";
import "./helpers.js";
import { compileStep } from "../src/compile.js";
import { LIBRARY, useEntries } from "../src/library.js";
import { candidatesText } from "../prompt.js";
import { TEST_CONTENT } from "../build.js";

const TEST = join(TEST_CONTENT, "entries/test");
/** A new base in a temporary folder with the given test folders (AREA/TOPIC/NAME of kit/test/fixtures/content), and its assets folder. */
function base(...dirs) {
  const root = mkdtempSync(join(tmpdir(), "content-")), assets = join(root, "assets");
  for (const dir of dirs) cpSync(join(TEST, dir), join(root, "entries/test", dir), { recursive: true });
  return { root, assets, at: (dir) => join(root, "entries/test", dir, "entry.json") };
}
const read = (path) => JSON.parse(readFileSync(path, "utf8"));
const write = (path, value) => writeFileSync(path, JSON.stringify(value, null, 1) + "\n");
/** The faults of the one entry of a base after a change of its entry.json. */
function faultsAfter(change) {
  const { root, at } = base("things/house"), entry = read(at("things/house"));
  write(at("things/house"), change(entry) ?? entry);
  try { return checkEntries(root)[0].faults; } finally { rmSync(root, { recursive: true }); }
}
/** A WebP header of the extended form with its canvas size, padded to bytes. */
function webp(width, height, bytes = 64) {
  const out = Buffer.alloc(bytes);
  out.write("RIFF", 0); out.writeUInt32LE(bytes - 8, 4); out.write("WEBPVP8X", 8); out.writeUInt32LE(10, 16);
  out[20] = 0x10; out.writeUIntLE(width - 1, 24, 3); out.writeUIntLE(height - 1, 27, 3);
  return out;
}

test("T1: the schema gives a fault with the path of each wrong field", () => {
  expect(faultsAfter(() => null)).toEqual([]);
  const cases = [
    [(entry) => { delete entry.line; }, "entry: it needs the field line"],
    [(entry) => { entry.id = "Test.things.house"; }, 'id: "Test.things.house" does not match'],
    [(entry) => { entry.names = { rus: ["кошка"] }; }, "names.rus (the key): "],
    [(entry) => { entry.line.en = "Ca"; }, "line.en: it has fewer than 3 characters"],
    [(entry) => { entry.ages = [2, 8]; }, "ages[0]: it is below 3"],
    [(entry) => { entry.source.made = "camera"; }, "source.made: it must be one of "],
    [(entry) => { entry.source.link = "http://example.org/house"; }, "source.link: "],
    [(entry) => { entry.color = "red"; }, "color: an entry has no field color"],
    [(entry) => { entry.kind = "film"; }, "kind: it must be one of "],
    [(entry) => { entry.parts = [{ id: "head", names: { en: "head" }, label: [0, -60], ring: 5 }]; }, "parts[0].label[1]: it is below -50"],
    [(entry) => { delete entry.file; }, "file"],
    [(entry) => { entry.status = "planned"; }, "file"],
  ];
  for (const [change, fault] of cases) {
    const faults = faultsAfter(change);
    expect([fault, faults.some((one) => one.startsWith(fault) || (fault === "file" && one.includes("file")))]).toEqual([fault, true]);
  }
});

test("T1: the id names its folder, an alias is unique and no element name, a sound stays filled, and a screen waits for compile", () => {
  expect(faultsAfter((entry) => { entry.id = "test.things.barn"; })).toEqual(['id: it is "test.things.barn", and the folder gives test.things.house']);
  expect(faultsAfter((entry) => { entry.alias = "thermometer"; })).toEqual(["alias: thermometer is the name of an element of the kit"]);
  const { root, at } = base("things/house", "things/kite");
  for (const dir of ["things/house", "things/kite"]) write(at(dir), { ...read(at(dir)), alias: "pet" });
  expect(checkEntries(root).map((one) => one.faults)).toEqual([[], ["alias: pet is the alias of test.things.house too"]]);
  const sound = { ...read(at("things/house")), kind: "sound", file: "sound.ogg", alias: undefined };
  write(at("things/house"), sound);
  writeFileSync(join(root, "entries/test/things/house/sound.ogg"), "OggS");
  expect(checkEntries(root)[0].faults).toEqual(["kind: the build checks the files of a sound in a later stage, so this entry stays filled"]);
  try {
    write(at("things/house"), { ...sound, kind: "screen", file: "screen.plan" });
    expect(checkEntries(root)[0]).toMatchObject({ faults: [], index: null, screen: true });
  } finally { rmSync(root, { recursive: true }); }
});

test("T1: a picture file is a WebP file inside the limits of size and bytes", () => {
  const { root, at } = base("things/house"), file = join(root, "entries/test/things/house/picture.webp"), faults = () => checkEntries(root)[0].faults;
  try {
    writeFileSync(file, "not a picture of the base, only text");
    expect(faults()).toEqual(["file: it is not a WebP file"]);
    writeFileSync(file, webp(200, 200));
    expect(faults()).toEqual([`file: it is 200 x 200 pixels, and a picture has at most ${PICTURE.side} and at least ${PICTURE.least} pixels on a side`]);
    writeFileSync(file, webp(512, 512, PICTURE.bytes + 2));
    expect(faults()).toEqual([`file: it has ${PICTURE.bytes + 2} bytes, and its cap is ${PICTURE.bytes}`]);
    rmSync(file);
    expect(faults()).toEqual(["file: the folder has no picture.webp"]);
    write(at("things/house"), { ...read(at("things/house")), file: "picture.webp" });
  } finally { rmSync(root, { recursive: true }); }
});

test("T1: the index holds the checked entries in the order of the ids, a planned entry stays out, the coverage counts each status, and a second build writes the same bytes", () => {
  const { root, assets, at } = base("things/lighthouse", "things/house", "plants/sunflower");
  // The lighthouse is planned with no file, and the sunflower has a fault.
  write(at("things/lighthouse"), (({ file, ...rest }) => ({ ...rest, status: "planned" }))(read(at("things/lighthouse"))));
  rmSync(join(root, "entries/test/things/lighthouse/picture.webp"));
  write(at("plants/sunflower"), { ...read(at("plants/sunflower")), status: "filled", ages: [3, 30] });
  try {
    const results = checkEntries(root), list = outputs(results, root, assets);
    expect(results.map((one) => [one.dir, one.faults.length, Boolean(one.index)])).toEqual([["test/plants/sunflower", 1, false], ["test/things/house", 0, true], ["test/things/lighthouse", 0, false]]);
    const catalog = list.find(([path]) => path === join(root, "index/catalog.json"))[1];
    expect([JSON.parse(catalog).format, catalogEntries(catalog).map((item) => item.id), catalogEntries(catalog)[0].file]).toEqual([1, ["test.things.house"],
      { path: "entries/test/things/house/picture.webp", bytes: results[1].index.file.bytes, sha256: results[1].index.file.sha256, width: 1024, height: 683, alpha: false }]);
    // The catalog keeps no status and no recipe, and the entry files get their new status.
    expect([Object.hasOwn(catalogEntries(catalog)[0], "status"), Object.hasOwn(catalogEntries(catalog)[0], "recipe")]).toEqual([false, false]);
    const coverage = list.find(([path]) => path.endsWith("coverage.md"))[1];
    expect(coverage).toContain("| test.things | picture | 1 | 0 | 1 |");
    expect(coverage).toContain("| test.plants | picture | 0 | 1 | 0 |");
    expect(coverage).toContain("| All | | 1 | 1 | 1 |");
    writeOutputs(list);
    expect([read(at("things/house")).status, read(at("plants/sunflower")).status, read(at("things/lighthouse")).status]).toEqual(["checked", "filled", "planned"]);
    expect([existsSync(join(assets, "catalog.json")), existsSync(join(assets, "entries/test/things/house/picture.webp"))]).toEqual([true, true]);
    expect(writeOutputs(outputs(checkEntries(root), root, assets))).toEqual([]);
    // A copied file whose entry is gone is deleted from the assets.
    rmSync(join(root, "entries/test/things/house"), { recursive: true });
    const after = outputs(checkEntries(root), root, assets);
    expect(after.filter(([, data]) => data === null).map(([path]) => path)).toEqual([join(assets, "entries/test/things/house/picture.webp")]);
  } finally { rmSync(root, { recursive: true }); }
});

test("T2: a new picture folder and one build make an entry that the candidates name and a show screen and a scene draw, with no other file changed", async () => {
  const { root, assets } = base();
  mkdirSync(join(root, "entries/test/things"), { recursive: true });
  cpSync(join(TEST, "things/kite"), join(root, "entries/test/things/kite"), { recursive: true });
  const entryPath = join(root, "entries/test/things/kite/entry.json");
  write(entryPath, { ...read(entryPath), status: "filled" });
  const before = [...new Set(LIBRARY.entries.values())];
  try {
    const written = writeOutputs(outputs(checkEntries(root), root, assets));
    expect(written.map((path) => path.slice(root.length + 1)).sort()).toEqual(["assets/catalog.json", "assets/entries/test/things/kite/picture.webp", "entries/test/things/kite/entry.json",
      "index/catalog.json", "index/coverage.md"]);
    const [kite] = indexEntries(root);
    expect(candidatesText([kite]).split("\n")[1]).toBe("- test.things.kite (picture): A kite with a tail of bows");
    // The host gives the new entry with the call, and the kit draws it.
    const show = `show("Kite", lang="en", palette="blue")\npicture = picture("test.things.kite")\ncaption = "A kite flies on the wind."\nsay = "Look."\n`;
    const shown = await compileStep({ text: show, plan: null, read: true, previous: null, cap: 65536, entries: [kite] });
    expect([shown.result.faults, Object.values(shown.result.frame.drawing)[0].commands[0]]).toEqual([[], { type: "image", id: "test.things.kite", x: 0, y: 0, width: 225, height: 300 }]);
    const scene = `scene("Kite", lang="en", palette="blue")\ns1 = use("test.things.kite", 150, 150, 200)\ncaption = "A kite."\nsay = "Look."\n`;
    expect((await compileStep({ text: scene, plan: null, read: true, previous: null, cap: 65536, entries: [kite] })).result.faults).toEqual([]);
  } finally {
    useEntries(before);
    rmSync(root, { recursive: true });
  }
});
