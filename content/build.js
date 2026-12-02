// The build command of the content base (content/GUIDE.md): it checks each entry, sets its status, and writes the index and the assets of the app.
//   bun content/build.js            checks content/entries, writes content/index/catalog.json and coverage.md, copies the index and the files of
//                                   the checked entries to app/src/main/assets/content/, and writes the review sheets of the new and changed
//                                   entries to evidence/content/sheets/ (outside Git). It exits 1 when an entry has a fault.
//   bun content/build.js --check    writes nothing, and exits 1 when an entry has a fault or a file that the build writes differs.
// The build checks pictures, Ogg sounds, screen templates, 3D scenes, and guided paths. Sound checks need ffmpeg on the path.
// A second run with no change writes the same bytes: the index holds no time, loudness, or peak, and each list follows id order.

import { spawnSync } from "node:child_process";
import { createHash } from "node:crypto";
import { existsSync, mkdirSync, readFileSync, readdirSync, rmSync, statSync, writeFileSync } from "node:fs";
import { dirname, join, relative, sep } from "node:path";
import { fileURLToPath } from "node:url";
import { TONES, settings } from "../kit/src/core.js";
import { compileAppFile } from "../kit/src/compile.js";
import { ELEMENTS } from "../kit/src/elements.js";
import { runtime } from "../kit/src/emit.js";
import { LIBRARY, SEGMENTS, segmentsOfEntry, useEntries } from "../kit/src/library.js";
import { blocksOf } from "../kit/src/template.js";

const at = (path) => fileURLToPath(new URL(path, import.meta.url));
/** The folder of the base, the app assets that the build fills, and the folder of the review sheets. */
export const ROOT = at(".");
export const ASSETS = at("../app/src/main/assets/content");
export const SHEETS = at("../evidence/content/sheets");
/** The version of the format of index/catalog.json. The app reads only this version. */
export const FORMAT = 1;
/** The limits of a picture file: a WebP file, its longer side in pixels, its shorter side, and its bytes. The base holds at most TOTAL bytes. */
export const PICTURE = { side: 1024, least: 256, bytes: 256 * 1024 };
/** The limits of a sound: its byte cap, shortest and longest length in seconds, integrated loudness range in LUFS, and true peak cap in dBTP. */
export const SOUND = { bytes: 256 * 1024, least: 0.4, most: 10, loudness: [-24, -12], peak: -1 };
/** The byte cap of a screen.plan file. */
export const SCREEN = { bytes: 16384 };
/** The limits of a scene (content/GUIDE.md, section "A scene"): code, a texture, a data file, and all files together. */
export const SCENE = { code: 64 * 1024, texture: 400 * 1024, long: 2048, short: 1024, data: 256 * 1024, total: 1024 * 1024 };
/** Names that a scene does not use: the page, the network, storage, and other workers. A property after a dot is another name. */
const SCENE_NAMES = ["fetch", "document", "window", "self", "globalThis", "localStorage", "sessionStorage", "indexedDB", "caches", "XMLHttpRequest", "WebSocket",
  "EventSource", "navigator", "location", "importScripts", "postMessage", "Worker", "eval", "Function"];
export const TOTAL = 500 * 1024 * 1024;
export const SCHEMA = JSON.parse(readFileSync(at("schema/entry.schema.json"), "utf8"));
const PATH_SCHEMA = JSON.parse(readFileSync(at("schema/path.schema.json"), "utf8"));
const COUNTRY_CODES = new Set(SCHEMA.properties.country.enum);

/**
 * The faults of value against a JSON Schema, each as "PATH: message". The validator knows local $ref, type,
 * enum, const, pattern, the lengths and the counts, minimum, maximum, properties, required, additionalProperties, propertyNames, allOf, and if
 * with then. A schema false refuses each value.
 */
export function validate(schema, value, path = "", root = schema) {
  if (schema === true) return [];
  if (schema === false) return [`${path || "entry"}: this field is not allowed here`];
  if (schema.$ref) return validate(schema.$ref.split("/").slice(1).reduce((node, key) => node[key], root), value, path, root);
  const out = [], name = path || "entry", fault = (message) => out.push(`${name}: ${message}`);
  const type = Array.isArray(value) ? "array" : value === null ? "null" : typeof value;
  const types = { string: type === "string", number: type === "number", integer: Number.isInteger(value), array: type === "array", object: type === "object", boolean: type === "boolean" };
  if (schema.type && !types[schema.type]) return [`${name}: it is ${type}, and it must be ${schema.type === "integer" ? "a whole number" : `${/^[ao]/.test(schema.type) ? "an" : "a"} ${schema.type}`}`];
  if (schema.const !== undefined && value !== schema.const) fault(`it must be ${JSON.stringify(schema.const)}`);
  if (schema.enum && !schema.enum.includes(value)) fault(`it must be one of ${schema.enum.map((one) => JSON.stringify(one)).join(", ")}`);
  if (type === "string") {
    if (schema.minLength !== undefined && [...value].length < schema.minLength) fault(`it has fewer than ${schema.minLength} characters`);
    if (schema.maxLength !== undefined && [...value].length > schema.maxLength) fault(`it has more than ${schema.maxLength} characters`);
    if (schema.pattern && !new RegExp(schema.pattern, "u").test(value)) fault(`${JSON.stringify(value)} does not match ${schema.pattern}`);
  }
  if (type === "number") {
    if (schema.minimum !== undefined && value < schema.minimum) fault(`it is below ${schema.minimum}`);
    if (schema.maximum !== undefined && value > schema.maximum) fault(`it is above ${schema.maximum}`);
  }
  if (type === "array") {
    if (schema.minItems !== undefined && value.length < schema.minItems) fault(`it has fewer than ${schema.minItems} items`);
    if (schema.maxItems !== undefined && value.length > schema.maxItems) fault(`it has more than ${schema.maxItems} items`);
    if (schema.items) value.forEach((item, index) => out.push(...validate(schema.items, item, `${name}[${index}]`, root)));
  }
  if (type === "object") {
    const keys = Object.keys(value), known = schema.properties ?? {};
    if (schema.minProperties !== undefined && keys.length < schema.minProperties) fault(`it has fewer than ${schema.minProperties} fields`);
    for (const key of schema.required ?? []) if (!Object.hasOwn(value, key)) fault(`it needs the field ${key}`);
    for (const key of keys) {
      const at = path ? `${path}.${key}` : key;
      if (schema.propertyNames) out.push(...validate(schema.propertyNames, key, `${at} (the key)`, root));
      if (Object.hasOwn(known, key)) out.push(...validate(known[key], value[key], at, root));
      else if (schema.additionalProperties === false) out.push(`${at}: an entry has no field ${key}`);
      else if (schema.additionalProperties) out.push(...validate(schema.additionalProperties, value[key], at, root));
    }
  }
  for (const part of schema.allOf ?? []) {
    if (part.if && validate(part.if, value, path, root).length) continue;
    out.push(...validate(part.then ?? part, value, path, root));
  }
  return out;
}

/**
 * The pixels and the alpha of a WebP file as {width, height, alpha}, or {fault}. The header of the first chunk gives them: VP8X (extended, with
 * its alpha flag), VP8 (lossy, no alpha), or VP8L (lossless, with its alpha hint).
 */
export function pictureInfo(bytes) {
  const text = (from, to) => String.fromCharCode(...bytes.subarray(from, to)), u24 = (at) => bytes[at] | (bytes[at + 1] << 8) | (bytes[at + 2] << 16);
  if (bytes.length < 30 || text(0, 4) !== "RIFF" || text(8, 12) !== "WEBP") return { fault: "it is not a WebP file" };
  const chunk = text(12, 16);
  if (chunk === "VP8X") return { width: 1 + u24(24), height: 1 + u24(27), alpha: Boolean(bytes[20] & 0x10) };
  if (chunk === "VP8 " && bytes[23] === 0x9d && bytes[24] === 0x01 && bytes[25] === 0x2a) return { width: (bytes[26] | (bytes[27] << 8)) & 0x3fff, height: (bytes[28] | (bytes[29] << 8)) & 0x3fff, alpha: false };
  if (chunk === "VP8L" && bytes[20] === 0x2f) {
    const bits = bytes[21] | (bytes[22] << 8) | (bytes[23] << 16) | (bytes[24] << 24);
    return { width: 1 + (bits & 0x3fff), height: 1 + ((bits >>> 14) & 0x3fff), alpha: Boolean((bits >>> 28) & 1) };
  }
  return { fault: "its first chunk is not VP8X, VP8, or VP8L" };
}

/** The codec, channels, and length in seconds of an Ogg sound, or {fault}. Opus uses a granule rate of 48000. */
export function oggInfo(bytes) {
  const invalid = { fault: "it is not an Ogg file" }, unsupported = { fault: "an Ogg sound is Vorbis or Opus" };
  if (bytes.length < 4 || bytes.toString("latin1", 0, 4) !== "OggS") return invalid;
  let codec, channels, rate, skip = 0, granule = 0n;
  for (let offset = 0; offset < bytes.length;) {
    if (offset + 27 > bytes.length || bytes.toString("latin1", offset, offset + 4) !== "OggS" || bytes[offset + 4] !== 0) return invalid;
    const count = bytes[offset + 26], start = offset + 27 + count;
    if (start > bytes.length) return invalid;
    const table = bytes.subarray(offset + 27, start), end = start + table.reduce((sum, size) => sum + size, 0);
    if (end > bytes.length) return invalid;
    if (offset === 0) {
      let size = 0, complete = false;
      for (const segment of table) {
        size += segment;
        if (segment < 255) { complete = true; break; }
      }
      if (!complete) return unsupported;
      const packet = bytes.subarray(start, start + size);
      if (packet.length >= 16 && packet.toString("latin1", 0, 7) === "\x01vorbis") {
        codec = "vorbis"; channels = packet[11]; rate = packet.readUInt32LE(12);
      } else if (packet.length >= 12 && packet.toString("latin1", 0, 8) === "OpusHead") {
        codec = "opus"; channels = packet[9]; skip = packet.readUInt16LE(10); rate = 48000;
      } else return unsupported;
      if (channels !== 1 && channels !== 2) return { fault: `it has ${channels} channels, and a sound has 1 or 2` };
      if (!rate) return unsupported;
    }
    const position = bytes.readBigInt64LE(offset + 6);
    if (position !== -1n && position > granule) granule = position;
    offset = end;
  }
  return { codec, channels, seconds: Math.round(((Number(granule) - skip) / rate) * 100) / 100 };
}

/** The last integrated loudness and true peak from ffmpeg, as {loudness, peak}, or {fault}. */
function loudnessOf(path) {
  const result = spawnSync("ffmpeg", ["-hide_banner", "-nostats", "-i", path, "-af", "ebur128=peak=true", "-f", "null", "-"], { encoding: "utf8" });
  if (result.error) return { fault: "the build needs ffmpeg to measure the loudness of a sound" };
  const loudness = [...result.stderr.matchAll(/\bI:\s+(-?[\d.]+) LUFS/g)].at(-1)?.[1];
  const peak = [...result.stderr.matchAll(/Peak:\s+(-?[\d.]+|-inf) dBFS/g)].at(-1)?.[1];
  if (result.status !== 0 || loudness === undefined || peak === undefined) return { fault: "ffmpeg gave no loudness" };
  return { loudness: Number(loudness), peak: peak === "-inf" ? -Infinity : Number(peak) };
}

/** The box of a picture with no box of its own: the picture in a square of 100 units, its longer side 100. */
export const boxOf = ({ width, height }) => (width >= height ? [100, Math.round((1000 * height) / width) / 10] : [Math.round((1000 * width) / height) / 10, 100]);
const sha256 = (bytes) => createHash("sha256").update(bytes).digest("hex");

/** Each folder of entries/ with an entry.json, as {dir, path, text}: dir is AREA/TOPIC/NAME with "/", in the order of the paths. */
export function entryFiles(root = ROOT) {
  const base = join(root, "entries"), out = [];
  const walk = (dir) => {
    for (const name of readdirSync(dir).sort()) {
      const path = join(dir, name);
      if (statSync(path).isDirectory()) walk(path);
      else if (name === "entry.json") out.push({ dir: relative(base, dir).split(sep).join("/"), path, text: readFileSync(path, "utf8") });
    }
  };
  if (existsSync(base)) walk(base);
  return out;
}
const hasFolderId = ({ dir, entry }) => typeof entry?.id === "string" && entry.id.replaceAll(".", "/") === dir;

/** The limits of a picture: its file or its layers, its box, its parts, and its focus (kit/README.md, section "The library"). */
function pictureFaults(entry, folder) {
  const out = [], parts = entry.parts ?? [], ids = parts.map((part) => part.id);
  let info = null;
  if (entry.file) {
    const path = join(folder, entry.file);
    if (!existsSync(path)) return { faults: [`file: the folder has no ${entry.file}`] };
    const bytes = readFileSync(path);
    info = pictureInfo(bytes);
    if (info.fault) return { faults: [`file: ${info.fault}`] };
    const [long, short] = [Math.max(info.width, info.height), Math.min(info.width, info.height)];
    if (long > PICTURE.side || short < PICTURE.least) out.push(`file: it is ${info.width} x ${info.height} pixels, and a picture has at most ${PICTURE.side} and at least ${PICTURE.least} pixels on a side`);
    if (bytes.length > PICTURE.bytes) out.push(`file: it has ${bytes.length} bytes, and its cap is ${PICTURE.bytes}`);
    info = { ...info, bytes: bytes.length, sha256: sha256(bytes) };
  }
  if (entry.layers && segmentsOfEntry(entry) > SEGMENTS) out.push(`layers: they draw ${segmentsOfEntry(entry)} path segments, and the cap is ${SEGMENTS}`);
  const steps = (layer) => [layer.tone, layer.outline, ...(layer.gradient ?? []).slice(0, 2)].filter((step) => step !== undefined);
  (entry.layers ?? []).forEach((layer, index) => {
    if (!Object.hasOwn(TONES, layer.role)) out.push(`layers[${index}].role: it must be one of ${Object.keys(TONES).join(", ")}`);
    if (!steps(layer).every((step) => Number.isInteger(step) && Math.abs(step) <= 3)) out.push(`layers[${index}]: a tone step is a whole number from -3 to 3`);
    if (layer.part && !ids.includes(layer.part)) out.push(`layers[${index}].part: the entry has no part ${layer.part}`);
  });
  const box = entry.box ?? (info ? boxOf(info) : [100, 100]), [w, h] = box;
  if (new Set(ids).size !== ids.length) out.push("parts: two parts have one id");
  for (const part of parts) {
    const [x, y] = part.label, ring = part.ring ?? 0;
    if (Math.abs(x) + ring > w / 2 + 0.01 || Math.abs(y) + ring > h / 2 + 0.01) out.push(`parts.${part.id}: its label point and its ring are not inside the box ${w} x ${h}`);
    if (entry.file && !part.ring) out.push(`parts.${part.id}: a part of a picture file needs ring, the radius of its mark`);
    if (entry.layers && !entry.layers.some((layer) => layer.part === part.id)) out.push(`parts.${part.id}: no layer draws this part`);
  }
  return { faults: out, info, box };
}

/** The file, bytes, length, loudness, and true peak of a sound. Only its length and file metadata go into the index. */
function soundFaults(entry, folder) {
  const path = join(folder, entry.file), out = [], number = (value) => Math.round(value * 10) / 10;
  if (!existsSync(path)) return { faults: [`file: the folder has no ${entry.file}`] };
  const bytes = readFileSync(path), info = oggInfo(bytes);
  if (info.fault) return { faults: [`file: ${info.fault}`] };
  if (bytes.length > SOUND.bytes) out.push(`file: it has ${bytes.length} bytes, and its cap is ${SOUND.bytes}`);
  if (info.seconds < SOUND.least || info.seconds > SOUND.most) out.push(`file: it is ${number(info.seconds)} s long, and a sound is from ${SOUND.least} to ${SOUND.most} s long`);
  if (entry.seconds !== undefined && Math.abs(entry.seconds - info.seconds) > 0.1 + Number.EPSILON * Math.max(1, info.seconds)) out.push(`seconds: the entry says ${number(entry.seconds)}, and the file is ${number(info.seconds)} s long`);
  const measured = loudnessOf(path);
  if (measured.fault) return { faults: [...out, `file: ${measured.fault}`] };
  if (measured.loudness < SOUND.loudness[0] || measured.loudness > SOUND.loudness[1]) out.push(`file: the loudness is ${number(measured.loudness)} LUFS, and a sound is from ${SOUND.loudness[0]} to ${SOUND.loudness[1]} LUFS`);
  if (measured.peak > SOUND.peak) out.push(`file: the true peak is ${number(measured.peak)} dBTP, and its cap is ${SOUND.peak} dBTP`);
  return { faults: out, info: { seconds: info.seconds, bytes: bytes.length, sha256: sha256(bytes) } };
}

/** Checks a local scene.js and returns its faults, file metadata, code, and texture slots. */
function sceneModule(folder) {
  const path = join(folder, "scene.js");
  if (!existsSync(path)) return { faults: ["file: the folder has no scene.js"] };
  const bytes = readFileSync(path), text = bytes.toString("utf8"), out = [];
  if (bytes.length > SCENE.code) return { faults: [`file: it has ${bytes.length} bytes, and its cap is ${SCENE.code}`] };
  const transpiler = new Bun.Transpiler({ loader: "js" });
  let scan, code;
  try { scan = transpiler.scan(text); code = transpiler.transformSync(text); } catch { return { faults: ["file: it does not parse as a module"] }; }
  if (!scan.exports.includes("createScene")) out.push("file: it does not export createScene");
  for (const one of scan.imports) out.push(`file: it imports ${one.path}`);
  // Names and calls count only outside strings, and the transpiled code has no comments.
  const bare = code.replace(/(["'`])(?:\\.|(?!\1)[^\\])*\1/g, '""');
  if (/(?<![\w$.])import\s*\(/.test(bare) && !scan.imports.some((one) => one.kind === "dynamic-import")) out.push("file: it imports a module");
  for (const name of SCENE_NAMES) if (new RegExp(`(?<![\\w$.])${name}(?![\\w$])`).test(bare)) out.push(`file: it uses ${name}`);
  if (/[a-z][a-z0-9+.-]*:\/\//i.test(text)) out.push("file: it has a web address; a link goes into the entry, not into scene.js");
  const calls = [...bare.matchAll(/(?<![\w$.])bindTexture\s*\(/g)].length, slots = [...code.matchAll(/(?<![\w$.])bindTexture\s*\(\s*(["'])([^"'\\]+)\1\s*,/g)].map((one) => one[2]);
  if (slots.length !== calls) out.push("file: each bindTexture call names its slot in quotes");
  return { faults: out, file: { bytes: bytes.length, sha256: sha256(bytes) }, code, slots };
}

/** Checks a scene's textures, actions, data files, and total bytes against its module. */
function sceneFaults({ entry, path, text }, module) {
  const folder = dirname(path);
  const { file: script, code, slots } = module, out = [...module.faults], dataFiles = [], dataTexts = [];
  if (!script) return { faults: out };
  const listed = (entry.textures ?? []).map((one) => one.slot), files = [];
  for (const slot of new Set(listed.filter((slot, index) => listed.indexOf(slot) !== index))) out.push(`textures: two textures have the slot ${slot}`);
  for (const slot of new Set(slots)) if (!listed.includes(slot)) out.push(`textures: scene.js binds the slot ${slot}, and the entry has no texture for it`);
  let total = script.bytes;
  for (const one of entry.textures ?? []) {
    const name = `textures.${one.slot}`, file = join(folder, one.file);
    if (!slots.includes(one.slot)) out.push(`${name}: scene.js binds no slot ${one.slot}`);
    if (!existsSync(file)) { out.push(`${name}: the folder has no ${one.file}`); continue; }
    const data = readFileSync(file), info = pictureInfo(data);
    total += data.length;
    if (info.fault) { out.push(`${name}: ${info.fault}`); continue; }
    if (data.length > SCENE.texture) out.push(`${name}: it has ${data.length} bytes, and its cap is ${SCENE.texture}`);
    if (Math.max(info.width, info.height) > SCENE.long || Math.min(info.width, info.height) > SCENE.short) out.push(`${name}: it is ${info.width} x ${info.height} pixels, and a texture has at most ${SCENE.long} x ${SCENE.short} pixels`);
    files.push({ slot: one.slot, source: one.source, file: { name: one.file, bytes: data.length, sha256: sha256(data), width: info.width, height: info.height } });
  }
  for (const one of entry.data ?? []) {
    const name = `data.${one.file}`, path = join(folder, one.file);
    const stat = statSync(path, { throwIfNoEntry: false });
    if (!stat?.isFile()) { out.push(`${name}: the folder has no ${one.file}`); continue; }
    const manifest = one.file === "entry.json" ? checkedEntryBytes(text) : null, size = manifest?.length ?? stat.size;
    total += size;
    if (size > SCENE.data) { out.push(`${name}: it has ${size} bytes, and its cap is ${SCENE.data}`); continue; }
    const bytes = manifest ?? readFileSync(path);
    try { JSON.parse(bytes.toString("utf8")); } catch { out.push(`${name}: it is not JSON`); continue; }
    dataFiles.push({ source: one.source, file: { name: one.file, bytes: bytes.length, sha256: sha256(bytes) } });
    dataTexts.push(bytes.toString("utf8"));
  }
  if (total > SCENE.total) out.push(`the scene has ${total} bytes in its files, and its cap is ${SCENE.total}`);
  // A scene with shared code takes its actions from its data file, so the id of an action stands in the code or in a data file.
  for (const action of entry.actions ?? []) {
    const named = new RegExp(`(["'])${action.id}\\1`);
    if (![code, ...dataTexts].some((one) => named.test(one))) out.push(`actions.${action.id}: scene.js has no string "${action.id}"`);
  }
  return { faults: out, textures: files, data: dataFiles };
}

/** Sets the scene's catalog item when its module and local files have no faults. */
function checkScene(one, module, sharedFile) {
  const { entry, dir, path } = one, folder = dirname(path);
  if (sharedFile && existsSync(join(folder, "scene.js"))) one.faults.push("file: a scene with code has no scene.js of its own");
  const scene = sceneFaults(one, module);
  one.faults.push(...scene.faults);
  if (one.faults.length) return;
  const { status, recipe, file, ...kept } = entry;
  const local = ({ name, ...meta }) => ({ path: `entries/${dir}/${name}`, ...meta });
  const textures = scene.textures.map((item) => ({ ...item, file: local(item.file) }));
  const data = scene.data.map((item) => ({ ...item, file: local(item.file) }));
  const codeFile = sharedFile ?? local({ name: file, ...module.file });
  const hash = sha256(Buffer.from([codeFile.sha256, ...textures.map((item) => `${item.slot}:${item.file.sha256}`),
    ...scene.data.map((item) => `data:${item.file.name}:${item.file.sha256}`)].join(" ")));
  one.index = { ...kept, textures, ...(entry.data && { data }), hash, file: codeFile };
}

/**
 * The check of each entry file: the JSON, the schema, the id against its folder, the alias, and the limits of its kind. Returns [{dir, entry, faults,
 * index}]. A screen with no fault gets screen true for checkBase. checkBase also checks paths after screens.
 * A picture keeps its sound reference only when the sound has an index item.
 */
export function checkEntries(root = ROOT) {
  const files = entryFiles(root), aliases = new Map();
  const out = files.map(({ dir, path, text }) => {
    let entry;
    try { entry = JSON.parse(text); } catch (failure) { return { dir, path, text, entry: null, faults: [`entry.json: ${failure.message}`], index: null }; }
    const faults = validate(SCHEMA, entry);
    if (typeof entry?.id === "string" && !hasFolderId({ dir, entry })) {
      const id = dir.replaceAll("/", ".");
      faults.push(entry.id === id ? "id: the folder must have three segments without dots" : `id: it is ${JSON.stringify(entry.id)}, and the folder gives ${id}`);
    }
    const countryFolder = dir.split("/")[0];
    if (entry?.country !== undefined && entry.country !== countryFolder) faults.push(`country: it must match the folder ${countryFolder}`);
    else if (entry?.country === undefined && COUNTRY_CODES.has(countryFolder)) faults.push(`country: the folder ${countryFolder} needs a country code`);
    if (entry?.alias) {
      if (Object.hasOwn(ELEMENTS, entry.alias)) faults.push(`alias: ${entry.alias} is the name of an element of the kit`);
      if (aliases.has(entry.alias)) faults.push(`alias: ${entry.alias} is the alias of ${aliases.get(entry.alias)} too`);
      aliases.set(entry.alias, entry.id);
    }
    if (!faults.length && entry.data) {
      const names = entry.data.map((one) => one.file);
      for (const name of new Set(names.filter((name, index) => names.indexOf(name) !== index))) faults.push(`data.${name}: two data files have this name`);
    }
    if (faults.length || entry.status === "planned") return { dir, path, text, entry, faults, index: null };
    if (entry.kind === "screen") return { dir, path, text, entry, faults: [], index: null, screen: true };
    if (entry.kind === "scene" || entry.kind === "path") return { dir, path, text, entry, faults, index: null };
    const { status, recipe, file, ...kept } = entry;
    if (entry.kind === "sound") {
      const sound = soundFaults(entry, dirname(path));
      if (sound.faults.length) return { dir, path, text, entry, faults: sound.faults, index: null };
      const index = { ...kept, seconds: sound.info.seconds, file: { path: `entries/${dir}/${file}`, bytes: sound.info.bytes, sha256: sound.info.sha256 } };
      return { dir, path, text, entry, faults: [], index };
    }
    const picture = pictureFaults(entry, dirname(path));
    if (picture.faults.length) return { dir, path, text, entry, faults: picture.faults, index: null };
    const index = { ...kept, box: picture.box, ...(picture.info && { file: { path: `entries/${dir}/${file}`, bytes: picture.info.bytes, sha256: picture.info.sha256, width: picture.info.width, height: picture.info.height, alpha: picture.info.alpha } }) };
    return { dir, path, text, entry, faults: [], index };
  });
  const byId = new Map(out.filter(hasFolderId).map((one) => [one.entry.id, one]));
  const scenes = out.filter(({ entry, faults }) => entry?.kind === "scene" && entry.status !== "planned" && !faults.length);
  const modules = new Map();
  for (const one of scenes.filter(({ entry }) => !entry.code)) {
    const module = sceneModule(dirname(one.path));
    checkScene(one, module);
    if (one.index) modules.set(one, module);
  }
  for (const one of scenes.filter(({ entry }) => entry.code)) {
    const { code, id } = one.entry, base = byId.get(code);
    if (code === id) one.faults.push("code: it names this entry");
    else if (base?.entry.kind === "scene" && base.entry.code) one.faults.push(`code: ${code} takes its code from another entry`);
    else if (base?.index?.kind !== "scene") one.faults.push(`code: the base has no checked scene ${code}`);
    else checkScene(one, modules.get(base), base.index.file);
  }
  for (const one of out) {
    if (one.index?.kind !== "picture" || !one.entry.sound) continue;
    const sound = byId.get(one.entry.sound);
    if (sound?.entry.kind !== "sound") {
      one.faults.push(`sound: the base has no sound entry ${one.entry.sound}`);
      one.index = null;
    } else if (!sound.index) delete one.index.sound;
  }
  return capped(out);
}

/** The files of a catalog item, including the textures and data of a scene. */
const filesOf = (item) => [item?.file, ...(item?.textures ?? []).map((one) => one.file), ...(item?.data ?? []).map((one) => one.file)].filter(Boolean);
/** A shared module belongs to the entry that supplies it. */
const ownFiles = (one) => filesOf(one.index).filter((file) => file.path.startsWith(`entries/${one.dir}/`));
/** The cap of all files of the base: over it, each entry of the index gets the fault and leaves the index. */
function capped(results) {
  const total = results.reduce((sum, one) => sum + ownFiles(one).reduce((all, file) => all + file.bytes, 0), 0);
  if (total > TOTAL) results.forEach((one) => { if (one.index) { one.faults.push(`the files of the base have ${total} bytes, and its cap is ${TOTAL}`); one.index = null; } });
  return results;
}

/** Checks the stored screen templates in id order. */
async function checkScreens(results, screens, extra) {
  const before = new Map(LIBRARY.entries), gate = settings.gate;
  try {
    runtime.text ||= await (await import("../kit/build.js")).runtimeText();
    const pictures = [...results.filter((one) => one.index?.kind === "picture").map((one) => one.index), ...extra];
    let activeCountry = null;
    settings.gate = "smoke";
    for (const one of screens) {
      const country = one.entry.country ?? "";
      if (country !== activeCountry) {
        useEntries(country ? pictures.filter((item) => !item.country || item.country === country) : pictures);
        activeCountry = country;
      }
      if (one.entry.file !== "screen.plan") {
        one.faults.push("file: a screen file is screen.plan in this stage; screen.json and an app file are not checked yet");
        continue;
      }
      const path = join(dirname(one.path), "screen.plan");
      if (!existsSync(path)) { one.faults.push("file: the folder has no screen.plan"); continue; }
      const bytes = readFileSync(path);
      if (bytes.length > SCREEN.bytes) { one.faults.push(`file: it has ${bytes.length} bytes, and its cap is ${SCREEN.bytes}`); continue; }
      const { blocks, faults } = blocksOf(bytes.toString("utf8"));
      one.faults.push(...faults);
      if (faults.length) continue;
      for (const block of blocks) {
        const result = await compileAppFile(block.text);
        const faults = [...result.faults, ...(result.leftOut ?? []), ...(result.misses ?? []), ...(!result.definition ? ["the compile gives no definition"] : [])];
        one.faults.push(...faults.map((fault) => `file (${block.lang}): ${fault}`));
      }
      if (one.faults.length) continue;
      const { status, recipe, file, ...kept } = one.entry;
      one.index = { ...kept, file: { path: `entries/${one.dir}/${file}`, bytes: bytes.length, sha256: sha256(bytes) } };
    }
  } finally {
    LIBRARY.entries = before;
    settings.gate = gate;
  }
}

/** Reads the path document so a cross can name a stop before that path is checked. */
function readPath(one) {
  const file = join(dirname(one.path), "path.json");
  if (!statSync(file, { throwIfNoEntry: false })?.isFile()) return { fault: "path.json: the folder has no path.json" };
  try { return { path: JSON.parse(readFileSync(file, "utf8")) }; } catch (failure) { return { fault: `path.json: ${failure.message}` }; }
}

/** Checks each path against the checked views and the parsed path documents. */
function checkPaths(results) {
  const paths = results.filter((one) => one.entry?.kind === "path" && hasFolderId(one));
  const ready = paths.filter((one) => !one.faults.length && one.entry.status !== "planned");
  if (!ready.length) return;
  const docs = new Map(paths.map((one) => [one.entry.id, readPath(one)]));
  const views = new Set(results.filter((one) => ["scene", "screen"].includes(one.index?.kind)).map((one) => one.index.id));
  for (const one of ready) {
    const { path, fault } = docs.get(one.entry.id), { faults } = one;
    if (fault) { faults.push(fault); continue; }
    faults.push(...validate(PATH_SCHEMA, path, "path.json"));
    if (faults.length) continue;
    const { stops, crosses } = path, ids = new Set();
    for (const [index, stop] of stops.entries()) {
      const name = `stops.${stop.id}`, last = index === stops.length - 1;
      if (ids.has(stop.id)) faults.push(`${name}: two stops have this id`);
      ids.add(stop.id);
      if (!views.has(stop.entry)) faults.push(`${name}: the base has no checked view ${stop.entry}`);
      if (!last && !stop.bridge) faults.push(`${name}: it needs a bridge to the next stop`);
      if (last && stop.bridge) faults.push(`${name}: the last stop has no bridge`);
    }
    for (const [index, cross] of (crosses ?? []).entries()) {
      const name = `crosses.${index}`, target = docs.get(cross.path);
      if (!ids.has(cross.from)) faults.push(`${name}: this path has no stop ${cross.from}`);
      if (cross.path === one.entry.id) faults.push(`${name}: it leads into this path`);
      else if (!target || target.fault) faults.push(`${name}: the base has no path ${cross.path}`);
      else if (!Array.isArray(target.path?.stops) || !target.path.stops.some((stop) => stop?.id === cross.stop)) faults.push(`${name}: the path ${cross.path} has no stop ${cross.stop}`);
    }
    if (faults.length) continue;
    const { status, recipe, file, ...kept } = one.entry;
    one.index = { ...kept, ...path };
  }
}

/** Checks entries, then screens, then paths. extra gives screens more catalog items that they can name. */
export async function checkBase(root = ROOT, extra = []) {
  const results = checkEntries(root), screens = results.filter((one) => one.screen).sort((a, b) => (a.entry.id < b.entry.id ? -1 : 1));
  if (screens.length) {
    await checkScreens(results, screens, extra);
    capped(results);
  }
  checkPaths(results);
  return results;
}

/** The status that the build sets: planned stays planned, an entry with no fault is checked, and a filled or checked entry with a fault is filled. */
export const statusOf = ({ entry, faults }) => (entry?.status === "planned" ? "planned" : faults.length ? "filled" : "checked");
/** The text of entry.json with its status set: only the value of the field status changes, so the other bytes stay. */
export const withStatus = (text, status) => text.replace(/("status"\s*:\s*")[a-z]+(")/, `$1${status}$2`);
/** A scene can list its manifest as data. Use the bytes that the build will write. */
const checkedEntryBytes = (text) => Buffer.from(withStatus(text, "checked"));

/** The country names in all supported languages, for the search catalog. */
export function countryNames(root = ROOT) {
  const folder = join(root, "countries");
  if (!existsSync(folder)) return {};
  return Object.fromEntries(readdirSync(folder).filter((file) => file.endsWith(".json")).sort().map((file) => {
    const code = file.slice(0, -5), path = join(folder, file), names = JSON.parse(readFileSync(path, "utf8"));
    if (!COUNTRY_CODES.has(code)) throw new Error(`${path}: invalid ISO country code`);
    const faults = validate(SCHEMA.$defs.wordLists, names, "names", SCHEMA);
    if (faults.length) throw new Error(`${path}: ${faults.join(", ")}`);
    return [code, Object.keys(names).sort().flatMap((lang) => names[lang])];
  }));
}

/** The format version, country names when present, and one checked entry on each line in id order. */
export const catalogText = (checked, countries = {}) => {
  const names = Object.keys(countries).length ? `,"countries":${JSON.stringify(countries)}` : "";
  const entries = checked.map((one) => one.index).sort((a, b) => (a.id < b.id ? -1 : 1));
  return `{"format":${FORMAT}${names},"entries":[\n${entries.map((item) => JSON.stringify(item)).join(",\n")}\n]}\n`;
};

/** The text of index/coverage.md: for each topic and each kind, the entries that are planned, filled, and checked. */
export function coverageText(results) {
  const rows = new Map(), add = (key, status) => { const row = rows.get(key) ?? { planned: 0, filled: 0, checked: 0 }; row[status]++; rows.set(key, row); };
  for (const one of results.filter((each) => each.entry)) for (const topic of one.entry.topics ?? ["(no topic)"]) add(`${topic} | ${one.entry.kind}`, statusOf(one));
  const keys = [...rows.keys()].sort(), sum = (status) => [...rows.values()].reduce((all, row) => all + row[status], 0);
  return ["# Coverage of the content base", "", "Written by `bun content/build.js`. Do not edit.", "",
    "| Topic | Kind | Planned | Filled | Checked |", "| --- | --- | --- | --- | --- |",
    ...keys.map((key) => { const row = rows.get(key); return `| ${key} | ${row.planned} | ${row.filled} | ${row.checked} |`; }),
    `| All | | ${sum("planned")} | ${sum("filled")} | ${sum("checked")} |`, ""].join("\n");
}

/** The entries of a catalog text as a list of catalog items (the kit takes them with useEntries, kit/src/library.js). */
export const catalogEntries = (text) => JSON.parse(text).entries;
/** The entries of index/catalog.json of a base, with screen text for the sources, or null when a screen file is gone. */
export const indexEntries = (root = ROOT) => (existsSync(join(root, "index/catalog.json")) ? catalogEntries(readFileSync(join(root, "index/catalog.json"), "utf8"))
  .map((item) => item.kind === "screen" ? { ...item, text: existsSync(join(root, item.file.path)) ? readFileSync(join(root, item.file.path), "utf8") : null } : item) : []);

/**
 * Each file that a build of root writes, as [path, bytes or text], and null for a copied file whose entry is gone. The index goes to root/index
 * and to assets, each file of a checked entry to assets/<its path>, and the new status into each entry.json whose status changes.
 */
export function outputs(results, root = ROOT, assets = ASSETS) {
  const checked = results.filter((one) => one.index), catalog = catalogText(checked, countryNames(root));
  const files = checked.flatMap((one) => ownFiles(one).map((file) => {
    const path = join(root, file.path), bytes = path === one.path ? checkedEntryBytes(one.text) : readFileSync(path);
    return [join(assets, file.path), bytes];
  }));
  const kept = new Set(files.map(([path]) => path)), base = join(assets, "entries"), gone = [];
  const walk = (dir) => { for (const name of readdirSync(dir)) { const path = join(dir, name); if (statSync(path).isDirectory()) walk(path); else if (!kept.has(path)) gone.push([path, null]); } };
  if (existsSync(base)) walk(base);
  return [[join(root, "index/catalog.json"), catalog], [join(root, "index/coverage.md"), coverageText(results)], [join(assets, "catalog.json"), catalog], ...files, ...gone,
    ...results.filter((one) => one.entry && one.entry.status !== statusOf(one)).map((one) => [one.path, withStatus(one.text, statusOf(one))])];
}

/** Writes each output that differs (null deletes the file), and returns the paths that differ. With check, it writes nothing. */
export function writeOutputs(list, check = false) {
  const differs = [];
  for (const [path, data] of list) {
    if (data === null ? !existsSync(path) : existsSync(path) && (Buffer.isBuffer(data) ? readFileSync(path).equals(data) : readFileSync(path, "utf8") === data)) continue;
    differs.push(path);
    if (check) continue;
    if (data === null) { rmSync(path); continue; }
    mkdirSync(dirname(path), { recursive: true });
    writeFileSync(path, data);
  }
  return differs;
}

/**
 * The review sheets of the checked entries whose catalog item is new or changed against before (the items of the last index): each picture with
 * its parts, its first part marked, and at the smallest size of a scene, in the light and the dark theme (kit/sheet.js). [] when none is new.
 */
export async function sheetPages(results, before, root = ROOT) {
  const old = new Set(before.map((item) => JSON.stringify(item))), fresh = results.filter((one) => one.index?.kind === "picture" && !old.has(JSON.stringify(one.index))).map((one) => one.index);
  if (!fresh.length) return [];
  const { useEntries } = await import("../kit/src/library.js"), sheet = await import("../kit/sheet.js");
  useEntries(results.filter((one) => one.index).map((one) => one.index));
  sheet.IMAGES.href = (id) => new URL(`file://${join(root, "entries", ...id.split("."), "picture.webp")}`).href;
  return sheet.sheetPages(sheet.objectCells(fresh), "content");
}

if (import.meta.main) {
  const check = process.argv.includes("--check"), before = indexEntries(), results = await checkBase();
  for (const one of results) for (const fault of one.faults) console.error(`${relative(process.cwd(), one.path)}: ${fault}`);
  const differs = writeOutputs(outputs(results), check);
  for (const path of differs) console.log(`${check ? "differs" : "wrote"} ${relative(process.cwd(), path)}`);
  if (!check) for (const [name, html] of await sheetPages(results, before)) {
    mkdirSync(SHEETS, { recursive: true });
    writeFileSync(join(SHEETS, name), html);
    console.log(`wrote ${relative(process.cwd(), join(SHEETS, name))}`);
  }
  const faulty = results.filter((one) => one.faults.length).length;
  console.log(`${results.filter((one) => one.index).length} checked, ${results.filter((one) => statusOf(one) === "planned").length} planned, ${faulty} with a fault`);
  if (faulty || (check && differs.length)) process.exit(1);
}
