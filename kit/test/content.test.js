// The build of the content base (content base plan, C1.2, tests T1 and T2): the checks of each entry, the index, the coverage, and the copies.

import { expect, test } from "bun:test";
import { spawnSync } from "node:child_process";
import { createHash } from "node:crypto";
import { cpSync, existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { PICTURE, SCENE, SOUND, catalogEntries, checkBase, checkEntries, indexEntries, oggInfo, outputs, sheetPages, statusOf, writeOutputs } from "../../content/build.js";
import "./helpers.js";
import { compileStep } from "../src/compile.js";
import { LIBRARY, useEntries } from "../src/library.js";
import { candidatesText } from "../prompt.js";
import { TEST_CONTENT } from "../build.js";

const TEST = join(TEST_CONTENT, "entries/test");
const noFfmpeg = !Bun.which("ffmpeg");
/** Writes a sine tone of the given seconds as an Ogg Vorbis file, with more ffmpeg arguments before the codec. */
function tone(file, seconds, ...more) {
  const made = spawnSync("ffmpeg", ["-y", "-f", "lavfi", "-i", `sine=frequency=440:duration=${seconds}`, ...more, "-c:a", "libvorbis", "-ac", "1", file], { encoding: "utf8" });
  expect(made.status, made.stderr).toBe(0);
}
/** A new base with the given test folders and its assets folder. A picture keeps sound only when the base includes its folder. */
function base(...dirs) {
  const root = mkdtempSync(join(tmpdir(), "content-")), assets = join(root, "assets");
  for (const dir of dirs) {
    const folder = join(root, "entries/test", dir);
    cpSync(join(TEST, dir), folder, { recursive: true });
    const path = join(folder, "entry.json"), entry = read(path);
    if (entry.sound && !dirs.includes(entry.sound.split(".").slice(1).join("/"))) {
      delete entry.sound;
      write(path, entry);
    }
  }
  return { root, assets, at: (dir) => join(root, "entries/test", dir, "entry.json") };
}
const read = (path) => JSON.parse(readFileSync(path, "utf8"));
const write = (path, value) => writeFileSync(path, JSON.stringify(value, null, 1) + "\n");
function copyEntry(root, template, fields) {
  const folder = join(root, "entries", ...fields.id.split("."));
  cpSync(join(TEST, template), folder, { recursive: true });
  const path = join(folder, "entry.json");
  write(path, { ...read(path), ...fields });
  return folder;
}

test("a country entry uses its country folder and keeps its code in the catalog", () => {
  const { root, assets } = base();
  try {
    for (const [id, country] of [["ru", "ru"], ["us", "ru"], ["jp", undefined], ["zz", "zz"]]) {
      copyEntry(root, "things/kite", { id: id + ".things.kite", country });
    }
    const results = checkEntries(root);
    const byId = new Map(results.map((row) => [row.entry.id, row]));
    expect(byId.get("ru.things.kite")).toMatchObject({ faults: [], index: { country: "ru" } });
    for (const id of ["us.things.kite", "jp.things.kite", "zz.things.kite"]) {
      expect(byId.get(id).faults.some((fault) => fault.startsWith("country:")), id).toBe(true);
      expect(byId.get(id).index).toBeNull();
    }
    mkdirSync(join(root, "countries"));
    write(join(root, "countries/ru.json"), { ru: ["Россия"], en: ["Russia", "Russian"] });
    writeOutputs(outputs(results, root, assets));
    expect(read(join(assets, "catalog.json")).countries).toEqual({ ru: ["Russia", "Russian", "Россия"] });
  } finally { rmSync(root, { recursive: true }); }
});

test("a country screen accepts global and local pictures and refuses a foreign picture or alias", async () => {
  const { root } = base("things/kite");
  try {
    copyEntry(root, "things/kite", { id: "ru.things.kite", country: "ru", alias: "local_kite" });
    copyEntry(root, "things/kite", { id: "jp.things.kite", country: "jp", alias: "foreign_kite" });
    const folder = copyEntry(root, "screens/kite_wind", { id: "ru.screens.kite_wind", country: "ru" });
    const plan = join(folder, "screen.plan"), original = readFileSync(plan, "utf8");
    for (const name of ["test.things.kite", "ru.things.kite", "local_kite", "jp.things.kite", "foreign_kite"]) {
      writeFileSync(plan, original.replaceAll('"test.things.kite"', JSON.stringify(name)));
      const row = (await checkBase(root)).find((one) => one.entry.id === "ru.screens.kite_wind");
      if (name === "jp.things.kite" || name === "foreign_kite") {
        expect(row.index).toBeNull();
        expect(row.faults.some((fault) => fault.includes(name)), name).toBe(true);
      } else expect(row).toMatchObject({ faults: [], index: { country: "ru" } });
    }
  } finally { rmSync(root, { recursive: true }); }
});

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
/** An Ogg page with one packet and the given granule position. The parser does not read its CRC. */
function oggPage(packet, granule) {
  const page = Buffer.alloc(28 + packet.length);
  page.write("OggS"); page.writeBigInt64LE(BigInt(granule), 6); page[26] = 1; page[27] = packet.length;
  packet.copy(page, 28);
  return page;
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
    [(entry) => { entry.sound = "wrong"; }, "sound: "],
    [(entry) => { entry.kind = "sound"; entry.file = "sound.ogg"; entry.sound = "test.sounds.doorbell"; }, "sound: this field is not allowed here"],
    [(entry) => { entry.kind = "screen"; entry.file = "screen.plan"; entry.sound = "test.sounds.doorbell"; }, "sound: this field is not allowed here"],
  ];
  for (const [change, fault] of cases) {
    const faults = faultsAfter(change);
    expect([fault, faults.some((one) => one.startsWith(fault) || (fault === "file" && one.includes("file")))]).toEqual([fault, true]);
  }
});

test("T1: the id names its folder, an alias is unique and no element name, a bad sound stays filled, and a screen waits for compile", () => {
  expect(faultsAfter((entry) => { entry.id = "test.things.barn"; })).toEqual(['id: it is "test.things.barn", and the folder gives test.things.house']);
  expect(faultsAfter((entry) => { entry.alias = "thermometer"; })).toEqual(["alias: thermometer is the name of an element of the kit"]);
  const { root, at } = base("things/house", "things/kite");
  for (const dir of ["things/house", "things/kite"]) write(at(dir), { ...read(at(dir)), alias: "pet" });
  expect(checkEntries(root).map((one) => one.faults)).toEqual([[], ["alias: pet is the alias of test.things.house too"]]);
  const sound = { ...read(at("things/house")), kind: "sound", file: "sound.ogg", alias: undefined };
  write(at("things/house"), sound);
  writeFileSync(join(root, "entries/test/things/house/sound.ogg"), "OggS");
  expect(checkEntries(root)[0].faults).toEqual(["file: it is not an Ogg file"]);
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

test("C2: the three sounds have measured lengths, file metadata, asset copies, and no picture sheets", async () => {
  expect(SOUND).toEqual({ bytes: 256 * 1024, least: 0.4, most: 10, loudness: [-24, -12], peak: -1 });
  const { root, assets, at } = base("sounds/doorbell", "sounds/bubbles", "sounds/foghorn");
  try {
    const results = checkEntries(root);
    expect(results.flatMap((one) => one.faults)).toEqual([]);
    for (const [name, seconds] of [["doorbell", 1.2], ["bubbles", 0.9], ["foghorn", 3]]) {
      const entry = read(at(`sounds/${name}`)), path = `entries/test/sounds/${name}/sound.ogg`, bytes = readFileSync(join(root, path));
      const { status, recipe, file, ...kept } = entry;
      expect(results.find((one) => one.entry.id === entry.id).index).toEqual({ ...kept, seconds,
        file: { path, bytes: bytes.length, sha256: createHash("sha256").update(bytes).digest("hex") } });
    }
    expect(await sheetPages(results, [], root)).toEqual([]);
    writeOutputs(outputs(results, root, assets));
    for (const name of ["doorbell", "bubbles", "foghorn"]) {
      const path = `entries/test/sounds/${name}/sound.ogg`;
      expect(readFileSync(join(assets, path))).toEqual(readFileSync(join(root, path)));
      expect(read(at(`sounds/${name}`)).status).toBe("checked");
    }
    expect(writeOutputs(outputs(checkEntries(root), root, assets))).toEqual([]);
  } finally { rmSync(root, { recursive: true }); }
});

test("C2: pictures keep checked sounds and omit faulty or planned sounds without a picture fault", () => {
  const { root, at } = base("animals/fish", "things/house", "things/lighthouse", "sounds/bubbles", "sounds/doorbell", "sounds/foghorn");
  try {
    const results = checkEntries(root);
    expect(results.flatMap((one) => one.faults)).toEqual([]);
    for (const one of results.filter((one) => one.entry.kind === "picture")) expect(one.index.sound).toBe(one.entry.sound);
    writeOutputs(outputs(results, root, join(root, "assets")));
    cpSync(join(root, "entries/test/animals/fish/picture.webp"), join(root, "entries/test/sounds/bubbles/sound.ogg"));
    let changed = checkEntries(root);
    expect(changed.find((one) => one.entry.id === "test.sounds.bubbles")).toMatchObject({ faults: ["file: it is not an Ogg file"], index: null });
    let fish = changed.find((one) => one.entry.id === "test.animals.fish");
    expect(fish.faults).toEqual([]);
    expect(Object.hasOwn(fish.index, "sound")).toBe(false);
    expect(fish.entry.sound).toBe("test.sounds.bubbles");
    writeOutputs(outputs(changed, root, join(root, "assets")));
    expect(read(at("sounds/bubbles")).status).toBe("filled");
    expect(existsSync(join(root, "assets/entries/test/sounds/bubbles/sound.ogg"))).toBe(false);
    const { file, ...sound } = read(at("sounds/bubbles"));
    write(at("sounds/bubbles"), { ...sound, status: "planned" });
    changed = checkEntries(root);
    fish = changed.find((one) => one.entry.id === "test.animals.fish");
    expect(fish.faults).toEqual([]);
    expect(Object.hasOwn(fish.index, "sound")).toBe(false);
    writeOutputs(outputs(changed, root, join(root, "assets")));
    expect(read(at("animals/fish")).status).toBe("checked");
    expect(read(at("sounds/bubbles")).status).toBe("planned");
  } finally { rmSync(root, { recursive: true }); }
});

test("C2: a picture needs a sound entry for its sound id", () => {
  for (const id of ["test.sounds.missing", "test.things.kite"]) {
    const { root, at } = base("things/house", "things/kite");
    try {
      write(at("things/house"), { ...read(at("things/house")), sound: id });
      expect(checkEntries(root).find((one) => one.entry.id === "test.things.house")).toMatchObject({
        faults: [`sound: the base has no sound entry ${id}`], index: null,
      });
    } finally { rmSync(root, { recursive: true }); }
  }
});

test("C2: Ogg pages give the codec, channels, and length, and reject incomplete pages", () => {
  const fault = { fault: "it is not an Ogg file" };
  expect(oggInfo(Buffer.from("not an Ogg file"))).toEqual(fault);
  expect(oggInfo(Buffer.from("OggS"))).toEqual(fault);
  for (const [name, seconds] of [["doorbell", 1.2], ["bubbles", 0.9], ["foghorn", 3]]) {
    const bytes = readFileSync(join(TEST, `sounds/${name}/sound.ogg`));
    expect(oggInfo(bytes)).toEqual({ codec: "vorbis", channels: 1, seconds });
    expect(oggInfo(bytes.subarray(0, bytes.length - 1))).toEqual(fault);
  }
  const header = Buffer.alloc(19);
  header.write("OpusHead"); header[9] = 2; header.writeUInt16LE(312, 10);
  expect(oggInfo(Buffer.concat([oggPage(header, 0), oggPage(Buffer.alloc(0), 48312), oggPage(Buffer.alloc(0), 12000), oggPage(Buffer.alloc(0), -1)])))
    .toEqual({ codec: "opus", channels: 2, seconds: 1 });
  header[9] = 3;
  expect(oggInfo(oggPage(header, 48312))).toEqual({ fault: "it has 3 channels, and a sound has 1 or 2" });
  expect(oggInfo(oggPage(Buffer.from("unknown codec"), 0))).toEqual({ fault: "an Ogg sound is Vorbis or Opus" });
  const truncated = oggPage(header, 0);
  truncated[26] = 255;
  expect(oggInfo(truncated)).toEqual(fault);
});

test("C2: a sound needs its file and stays inside the byte and length caps", () => {
  const { root } = base("sounds/doorbell"), file = join(root, "entries/test/sounds/doorbell/sound.ogg"), bytes = readFileSync(file);
  try {
    rmSync(file);
    expect(checkEntries(root)[0].faults).toEqual(["file: the folder has no sound.ogg"]);
    const large = Buffer.concat(Array.from({ length: Math.ceil((SOUND.bytes + 1) / bytes.length) }, () => bytes));
    writeFileSync(file, large);
    expect(checkEntries(root)[0].faults).toContain(`file: it has ${large.length} bytes, and its cap is ${SOUND.bytes}`);
    const short = Buffer.from(bytes);
    for (let offset = 0; offset < short.length;) {
      short.writeBigInt64LE(0n, offset + 6);
      const count = short[offset + 26], table = short.subarray(offset + 27, offset + 27 + count);
      offset += 27 + count + table.reduce((sum, size) => sum + size, 0);
    }
    writeFileSync(file, short);
    expect(checkEntries(root)[0].faults).toContain("file: it is 0 s long, and a sound is from 0.4 to 10 s long");
  } finally { rmSync(root, { recursive: true }); }
});

test.skipIf(noFfmpeg)("C2: a sound that is too loud gets a loudness or peak fault", () => {
  const { root, at } = base("sounds/doorbell"), file = join(root, "entries/test/sounds/doorbell/sound.ogg");
  try {
    write(at("sounds/doorbell"), { ...read(at("sounds/doorbell")), seconds: 1 });
    tone(file, 1, "-af", "volume=12dB");
    expect(checkEntries(root)[0].faults.some((fault) => /^file: the (loudness|true peak) is /.test(fault))).toBe(true);
  } finally { rmSync(root, { recursive: true }); }
});

test.skipIf(noFfmpeg)("C2: a sound of 12 seconds gets a length fault", () => {
  const { root } = base("sounds/doorbell");
  try {
    tone(join(root, "entries/test/sounds/doorbell/sound.ogg"), 12);
    expect(checkEntries(root)[0].faults).toContain("file: it is 12 s long, and a sound is from 0.4 to 10 s long");
  } finally { rmSync(root, { recursive: true }); }
});

test("C2: the stated seconds stay within 0.1 seconds of the file length", () => {
  const { root, at } = base("sounds/doorbell"), entry = read(at("sounds/doorbell"));
  try {
    write(at("sounds/doorbell"), { ...entry, seconds: 1.5 });
    expect(checkEntries(root)[0].faults).toEqual(["seconds: the entry says 1.5, and the file is 1.2 s long"]);
    write(at("sounds/doorbell"), { ...entry, seconds: 1.3 });
    expect(checkEntries(root)[0].faults).toEqual([]);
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

// Stored 3D scenes (views plan, stage 1, R1 and R2).
const GLOBE = "scenes/globe";
/** The faults and the catalog item of the test globe after a change of its folder: change(folder, entry) edits files and returns the entry. */
function globeAfter(change) {
  const { root, assets, at } = base(GLOBE), folder = join(root, "entries/test", GLOBE);
  write(at(GLOBE), change(folder, read(at(GLOBE))) ?? read(at(GLOBE)));
  try {
    const results = checkEntries(root);
    return { row: results[0], status: statusOf(results[0]), list: outputs(results, root, assets), root, assets };
  } finally { rmSync(root, { recursive: true }); }
}
const sceneCode = (folder) => readFileSync(join(folder, "scene.js"), "utf8");
const editCode = (folder, edit) => writeFileSync(join(folder, "scene.js"), edit(sceneCode(folder)));
const texture = (slot, file = `${slot}.webp`) => ({ slot, file, source: { made: "drawn", credit: "Alphy test drawing", link: "" } });

test("R1: a checked scene goes to the catalog with its actions, its textures, and the hash of its files, and its files go to the assets", () => {
  const { row, status, list, root, assets } = globeAfter(() => null);
  expect([row.faults, status]).toEqual([[], "checked"]);
  const bytes = (name) => readFileSync(join(TEST, GLOBE, name)), hash = (data) => createHash("sha256").update(data).digest("hex");
  const item = catalogEntries(list.find(([path]) => path === join(root, "index/catalog.json"))[1])[0];
  expect(item).toMatchObject({ id: "test.scenes.globe", kind: "scene", contract: 1, opener: { en: "Do you want to turn the globe?" },
    actions: [{ id: "tilt", names: { ru: "Наклонить", en: "Tilt" } }],
    file: { path: "entries/test/scenes/globe/scene.js", bytes: bytes("scene.js").length, sha256: hash(bytes("scene.js")) },
    textures: [{ slot: "surface", source: { made: "drawn", credit: "Alphy test drawing", link: "" },
      file: { path: "entries/test/scenes/globe/surface.webp", bytes: bytes("surface.webp").length, sha256: hash(bytes("surface.webp")), width: 256, height: 128 } }] });
  expect(item.hash).toBe(hash(`${hash(bytes("scene.js"))} surface:${hash(bytes("surface.webp"))}`));
  expect([Object.hasOwn(item, "status"), Object.hasOwn(item, "recipe")]).toEqual([false, false]);
  const copied = list.filter(([path]) => path.startsWith(join(assets, "entries"))).map(([path]) => path.slice(assets.length + 1)).sort();
  expect(copied).toEqual(["entries/test/scenes/globe/scene.js", "entries/test/scenes/globe/surface.webp"]);
});

test("R1: a scene with one fault stays filled, and the build names the fault", () => {
  const big = (folder, name, ...size) => writeFileSync(join(folder, name), webp(...size));
  const cases = [
    ["scene.js over its cap", (folder) => editCode(folder, (code) => code + `// ${"x".repeat(SCENE.code)}\n`), "file: it has "],
    ["no scene.js", (folder) => rmSync(join(folder, "scene.js")), "file: the folder has no scene.js"],
    ["not a module", (folder) => editCode(folder, (code) => code.replace("export async function createScene(", "export async function createScene((")), "file: it does not parse as a module"],
    ["no createScene", (folder) => editCode(folder, (code) => code.replace("createScene", "makeScene")), "file: it does not export createScene"],
    ["an import", (folder) => editCode(folder, (code) => `import * as more from "./more.js";\n${code}`), "file: it imports ./more.js"],
    ["a dynamic import", (folder) => editCode(folder, (code) => code.replace("const scene =", "const name = [\"./more\", \"js\"].join(\".\");\n  const more = await import(name);\n  const scene =")), "file: it imports a module"],
    ["fetch", (folder) => editCode(folder, (code) => code.replace("const scene =", "await fetch(\"surface.webp\");\n  const scene =")), "file: it uses fetch"],
    ["a DOM name", (folder) => editCode(folder, (code) => code.replace("const scene =", "document.title = \"globe\";\n  const scene =")), "file: it uses document"],
    ["a web address", (folder) => editCode(folder, (code) => code.replace("const scene =", "const page = \"https://example.org/globe\";\n  const scene =")), "file: it has a web address"],
    ["a slot with no texture", (folder) => editCode(folder, (code) => code.replace("scene.add(globe);", "scene.add(globe);\n  await bindTexture(\"clouds\", globe);")), "textures: scene.js binds the slot clouds, and the entry has no texture for it"],
    ["a texture with no slot", (folder, entry) => { big(folder, "night.webp", 256, 128); return { ...entry, textures: [...entry.textures, texture("night")] }; }, "textures.night: scene.js binds no slot night"],
    ["a slot that is not a quoted name", (folder) => editCode(folder, (code) => code.replace("bindTexture(\"surface\", globe)", "bindTexture(\"sur\" + \"face\", globe)")), "file: each bindTexture call names its slot in quotes"],
    ["a texture that is not WebP", (folder) => writeFileSync(join(folder, "surface.webp"), "text"), "textures.surface: it is not a WebP file"],
    ["a texture file that is gone", (folder) => rmSync(join(folder, "surface.webp")), "textures.surface: the folder has no surface.webp"],
    ["a texture over its bytes", (folder) => big(folder, "surface.webp", 256, 128, SCENE.texture + 2), `textures.surface: it has ${SCENE.texture + 2} bytes, and its cap is ${SCENE.texture}`],
    ["a texture over its pixels", (folder) => big(folder, "surface.webp", 4096, 2048), "textures.surface: it is 4096 x 2048 pixels, and a texture has at most 2048 x 1024 pixels"],
    ["three textures over the scene cap", (folder, entry) => {
      for (const slot of ["a", "b", "c"]) big(folder, `${slot}.webp`, 256, 128, 360 * 1024);
      editCode(folder, (code) => code.replace("scene.add(globe);", "scene.add(globe);\n  await bindTexture(\"a\", globe);\n  await bindTexture(\"b\", globe);\n  await bindTexture(\"c\", globe);"));
      return { ...entry, textures: [...entry.textures, ...["a", "b", "c"].map((slot) => texture(slot))] };
    }, "the scene has "],
    ["an action that scene.js does not name", (folder, entry) => ({ ...entry, actions: [...entry.actions, { ...entry.actions[0], id: "spin" }] }), "actions.spin: scene.js has no string \"spin\""],
    ["two textures in one slot", (folder, entry) => ({ ...entry, textures: [...entry.textures, texture("surface")] }), "textures: two textures have the slot surface"],
    ["a wrong contract", (folder, entry) => ({ ...entry, contract: 2 }), "contract: it must be 1"],
    ["a scene field on a picture", (folder, entry) => ({ ...entry, kind: "picture", file: "picture.webp" }), "contract: this field is not allowed here"],
  ];
  for (const [name, change, fault] of cases) {
    const { row, status } = globeAfter(change);
    expect([name, status, row.index, row.faults.some((one) => one.startsWith(fault)) || row.faults]).toEqual([name, "filled", null, true]);
  }
});

test("R2: the example scene of content/GUIDE.md is the test globe, byte for byte", () => {
  const guide = readFileSync(join(import.meta.dir, "../../content/GUIDE.md"), "utf8");
  const section = guide.slice(guide.indexOf("\n## A scene\n"));
  const example = section.match(/```js\n([\s\S]*?)```/);
  expect([section.length > 12, Boolean(example)]).toEqual([true, true]);
  expect(example[1]).toBe(readFileSync(join(TEST, GLOBE, "scene.js"), "utf8"));
  expect(section).toContain(JSON.stringify(read(join(TEST, GLOBE, "entry.json")).textures[0].slot));
});

const TWIN = "scenes/globe_twin", SKY = "screens/sky_steps", WALK = "paths/walk", SHORT = "paths/short";
const PATH_VIEWS = [GLOBE, TWIN, "things/kite", "screens/kite_wind", SKY];

test("a scene shares the checked code and copies its own texture and data", async () => {
  const { root, assets } = base(GLOBE, TWIN);
  try {
    const results = await checkBase(root), list = outputs(results, root, assets);
    const twin = results.find((one) => one.dir === `test/${TWIN}`);
    expect([twin.faults, statusOf(twin)]).toEqual([[], "checked"]);
    const [globe, item] = catalogEntries(list.find(([path]) => path === join(root, "index/catalog.json"))[1]);
    const hash = (data) => createHash("sha256").update(data).digest("hex");
    const bytes = readFileSync(join(TEST, TWIN, "molecule.json"));
    expect(item).toMatchObject({ id: "test.scenes.globe_twin", code: globe.id, file: globe.file, data: [
      { source: { made: "written", credit: "Alphy test data", link: "" },
        file: { path: "entries/test/scenes/globe_twin/molecule.json", bytes: bytes.length, sha256: hash(bytes) } },
    ] });
    const surface = item.textures[0].file;
    expect(surface.path).toBe("entries/test/scenes/globe_twin/surface.webp");
    expect(item.hash).toBe(hash(`${globe.file.sha256} surface:${hash(readFileSync(join(TEST, TWIN, "surface.webp")))} data:molecule.json:${hash(bytes)}`));
    const copied = list.filter(([path]) => path.startsWith(join(assets, "entries"))).map(([path]) => path.slice(assets.length + 1)).sort();
    expect(copied).toEqual(["entries/test/scenes/globe/scene.js", "entries/test/scenes/globe/surface.webp",
      "entries/test/scenes/globe_twin/molecule.json", "entries/test/scenes/globe_twin/surface.webp"]);
  } finally { rmSync(root, { recursive: true }); }
});

test("a shared scene with bad code or data stays filled and names the fault", async () => {
  const cases = [
    ["code: the base has no checked scene test.scenes.missing", (root, at) => write(at(TWIN), { ...read(at(TWIN)), code: "test.scenes.missing" })],
    ["code: the base has no checked scene test.scenes.globe", (root, at) => {
      const { file, ...entry } = read(at(GLOBE));
      write(at(GLOBE), { ...entry, status: "planned" });
    }],
    ["code: it names this entry", (root, at) => write(at(TWIN), { ...read(at(TWIN)), code: "test.scenes.globe_twin" })],
    ["code: test.scenes.globe_twin takes its code from another entry", (root) => {
      copyEntry(root, TWIN, { id: "test.scenes.first_twin", code: "test.scenes.globe_twin" });
      return "test.scenes.first_twin";
    }],
    ["data.molecule.json: the folder has no molecule.json", (root) => rmSync(join(root, "entries/test", TWIN, "molecule.json"))],
    ["data.molecule.json: it is not JSON", (root) => writeFileSync(join(root, "entries/test", TWIN, "molecule.json"), "{")],
    [`data.molecule.json: it has ${SCENE.data + 1} bytes, and its cap is ${SCENE.data}`, (root) => {
      writeFileSync(join(root, "entries/test", TWIN, "molecule.json"), "0".padEnd(SCENE.data + 1));
    }],
    ["data.molecule.json: two data files have this name", (root, at) => {
      const entry = read(at(TWIN)), [data] = entry.data;
      entry.data.push({ ...data, source: { ...data.source, credit: "Duplicate data" } });
      write(at(TWIN), entry);
    }],
  ];
  for (const [fault, change] of cases) {
    const { root, at } = base(GLOBE, TWIN);
    try {
      const id = change(root, at) ?? "test.scenes.globe_twin";
      const row = (await checkBase(root)).find((one) => one.entry.id === id);
      expect([statusOf(row), row.index, row.faults]).toEqual(["filled", null, [fault]]);
    } finally { rmSync(root, { recursive: true }); }
  }
});

test("checked paths keep their stops and crosses in the catalog and copy no file", async () => {
  const { root, assets, at } = base(...PATH_VIEWS, WALK, SHORT);
  try {
    const results = await checkBase(root), list = outputs(results, root, assets);
    const items = catalogEntries(list.find(([path]) => path === join(root, "index/catalog.json"))[1]);
    for (const dir of [WALK, SHORT]) {
      const { status, recipe, file, ...entry } = read(at(dir));
      const row = results.find((one) => one.entry.id === entry.id);
      expect([row.faults, statusOf(row)]).toEqual([[], "checked"]);
      expect(items.find((one) => one.id === entry.id)).toEqual({ ...entry, ...read(join(root, "entries/test", dir, "path.json")) });
    }
    expect(list.filter(([path]) => path.startsWith(join(assets, "entries/test/paths")))).toEqual([]);
  } finally { rmSync(root, { recursive: true }); }
});

test("a path with a bad stop or cross stays filled and names the fault", async () => {
  const cases = [
    [WALK, "stops.globe: the base has no checked view test.scenes.missing", (path) => { path.stops[0].entry = "test.scenes.missing"; }],
    [WALK, "stops.globe: it needs a bridge to the next stop", (path) => { delete path.stops[0].bridge; }],
    [WALK, "stops.twin: the last stop has no bridge", (path) => { path.stops.at(-1).bridge = path.stops[0].bridge; }],
    [SHORT, "crosses.0: the path test.paths.walk has no stop missing", (path) => { path.crosses[0].stop = "missing"; }],
  ];
  for (const [dir, fault, change] of cases) {
    const { root } = base(...PATH_VIEWS, WALK, SHORT);
    try {
      const file = join(root, "entries/test", dir, "path.json"), path = read(file);
      change(path);
      write(file, path);
      const row = (await checkBase(root)).find((one) => one.dir === `test/${dir}`);
      expect([statusOf(row), row.index, row.faults]).toEqual(["filled", null, [fault]]);
    } finally { rmSync(root, { recursive: true }); }
  }
});

test("a path with only scene stops is checked without screens", async () => {
  const { root } = base(GLOBE, TWIN, WALK);
  try {
    const file = join(root, "entries/test", WALK, "path.json"), { stops } = read(file);
    write(file, { stops: [stops[0], stops[3]] });
    const row = (await checkBase(root)).find((one) => one.dir === `test/${WALK}`);
    expect([row.faults, statusOf(row), row.index?.stops]).toEqual([[], "checked", [stops[0], stops[3]]]);
  } finally { rmSync(root, { recursive: true }); }
});

test("a misfiled entry cannot replace a scene or path with the same id", async () => {
  const { root, at } = base(GLOBE, TWIN, WALK);
  try {
    const file = join(root, "entries/test", WALK, "path.json"), { stops } = read(file);
    write(file, { stops: [stops[0], stops[3]] });
    for (const [dir, id] of [[GLOBE, "test.scenes.wrong"], [WALK, "test.paths.wrong"]]) {
      const entry = read(at(dir)), folder = copyEntry(root, dir, { id });
      write(join(folder, "entry.json"), entry);
      const [area, topic, name] = entry.id.split(".");
      cpSync(join(TEST, dir), join(root, "entries", `${area}.${topic}`, name), { recursive: true });
    }
    const results = await checkBase(root);
    const twin = results.find((one) => one.dir === `test/${TWIN}`), walk = results.find((one) => one.dir === `test/${WALK}`);
    expect(twin.index?.file.path).toBe("entries/test/scenes/globe/scene.js");
    expect(walk.index?.stops).toEqual([stops[0], stops[3]]);
  } finally { rmSync(root, { recursive: true }); }
});

test("a scene that lists its entry.json as data copies the checked bytes", async () => {
  const { root, assets, at } = base(GLOBE, TWIN);
  try {
    const entry = read(at(TWIN));
    entry.data.push({ file: "entry.json", source: entry.data[0].source });
    write(at(TWIN), entry);
    const results = await checkBase(root);
    writeOutputs(outputs(results, root, assets));
    const bytes = readFileSync(at(TWIN)), file = readFileSync(join(assets, "entries/test", TWIN, "entry.json"));
    const twin = results.find((one) => one.dir === `test/${TWIN}`);
    expect(read(at(TWIN)).status).toBe("checked");
    expect(file).toEqual(bytes);
    expect(twin.index?.data[1].file.sha256).toBe(createHash("sha256").update(bytes).digest("hex"));
    expect(writeOutputs(outputs(await checkBase(root), root, assets))).toEqual([]);
  } finally { rmSync(root, { recursive: true }); }
});

test("a ready picture screen compiles both language blocks and keeps its opener", async () => {
  const { root, at } = base(SKY);
  try {
    const [row] = await checkBase(root);
    expect([row.faults, statusOf(row), row.index?.opener]).toEqual([[], "checked", read(at(SKY)).opener]);
  } finally { rmSync(root, { recursive: true }); }
});
