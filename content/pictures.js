// The picture command of the content base (content/GUIDE.md): it makes planned image model pictures and fills their entries.
//   bun content/pictures.js --limit N --cap N [--model MODEL] [--dry] [PREFIX]
// The PNGs and the call count stay in evidence/content/ (outside Git). A dry run prints prompts and writes nothing.

import { existsSync, mkdirSync, readFileSync, statSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { ROOT, checkEntries } from "./build.js";
import { openAiKey } from "../kit/key.js";

const USAGE = "bun content/pictures.js --limit N --cap N [--model MODEL] [--dry] [PREFIX]";
const FIELDS = ["id", "kind", "status", "alias", "names", "line", "words", "topics", "ages", "file", "source", "recipe", "box", "focus", "shadow", "layers", "parts", "seconds", "settings"];
const masked = (text) => String(text).replace(/sk-[\w*-]+/g, "sk-…").slice(0, 300);
const positive = (value) => Number.isSafeInteger(value) && value > 0;

/** The first fenced block in the style section, without the space around its text. */
export function STYLE_OF(guideText) {
  const heading = /^### The one style text[ \t]*\r?\n/m.exec(guideText);
  const section = heading && guideText.slice(heading.index + heading[0].length).split(/^#{1,3}[ \t]/m)[0];
  const block = section && /^```[^\r\n]*\r?\n([\s\S]*?)^```[ \t]*\r?$/m.exec(section);
  if (!block) throw new Error("GUIDE.md has no fenced block in The one style text");
  return block[1].trim();
}

/** Planned picture entries of the image model, with their entry folders, in id order. */
export function selected(root, prefix = "") {
  return checkEntries(root)
    .filter(({ entry }) => entry?.kind === "picture" && entry.status === "planned" && entry.source?.made === "image model"
      && typeof entry.id === "string" && entry.id.startsWith(prefix))
    .map(({ path, entry }) => ({ id: entry.id, dir: dirname(path), path, entry }))
    .sort((a, b) => a.id < b.id ? -1 : a.id > b.id ? 1 : 0);
}

export const promptOf = (style, entry) => style + " " + entry.recipe;

/** The symmetric bounds, in percent, of pixels whose alpha is above 16. */
export function boxOf(rgba, width, height) {
  let left = width, top = height, right = -1, bottom = -1;
  for (let y = 0; y < height; y++) for (let x = 0; x < width; x++) {
    if (rgba[(y * width + x) * 4 + 3] > 16) {
      left = Math.min(left, x); top = Math.min(top, y);
      right = Math.max(right, x); bottom = Math.max(bottom, y);
    }
  }
  if (right < 0) return { box: [100, 100], edge: false };
  const side = (low, high, size) => {
    const percent = 2 * Math.max(size / 2 - low, high + 1 - size / 2) / size * 100;
    return Math.max(1, Math.min(100, Math.round(percent * 10) / 10));
  };
  return { box: [side(left, right, width), side(top, bottom, height)],
    edge: left === 0 || top === 0 || right === width - 1 || bottom === height - 1 };
}

function tool(args) {
  const result = Bun.spawnSync(args, { stdout: "pipe", stderr: "pipe" });
  if (result.exitCode !== 0) throw new Error(Buffer.from(result.stderr).toString("utf8").trim() || `${args[0]} exited ${result.exitCode}`);
  return Buffer.from(result.stdout);
}

/** The 8-bit RGBA pixels of dwebp's PAM output. Refuse an incomplete header or pixel buffer. */
function pixelsOf(bytes) {
  const end = bytes.indexOf("\nENDHDR"), start = end < 0 ? 0 : bytes.indexOf("\n", end + 1) + 1;
  const header = bytes.subarray(0, start).toString("ascii");
  const field = (name) => Number(new RegExp(`^${name}[ \\t]+(\\d+)[ \\t]*\\r?$`, "m").exec(header)?.[1]);
  const width = field("WIDTH"), height = field("HEIGHT"), rgba = bytes.subarray(start);
  if (!/^P7\r?\n/.test(header) || !/\nENDHDR\r?\n$/.test(header) || !positive(width) || !positive(height)
    || field("DEPTH") !== 4 || field("MAXVAL") !== 255 || rgba.length !== width * height * 4) throw new Error("invalid RGBA PAM from dwebp");
  return { rgba, width, height };
}

/** Returns id lists made/converted, skipped as {id, reason}, and the call records of this run. */
export async function run({ root = ROOT, evidence = join(ROOT, "../evidence/content"), guide = join(root, "GUIDE.md"), prefix = "",
  limit, cap, model = "gpt-image-2.6-sunburst", dry = false, fetch = globalThis.fetch, key = openAiKey, log = console.log } = {}) {
  const style = STYLE_OF(readFileSync(guide, "utf8")), entries = selected(root, prefix);
  const result = { made: [], converted: [], skipped: [], calls: [] };
  if (dry) {
    for (const one of entries) log(`${one.id}\n${promptOf(style, one.entry)}\n`);
    return result;
  }
  if (!positive(limit) || !positive(cap)) throw new Error(`limit and cap must be whole numbers above 0\n${USAGE}`);

  const counter = join(evidence, "picture-calls.json"), pngOf = (id) => join(evidence, "png", `${id}.png`);
  const readCounter = () => {
    const state = existsSync(counter) ? JSON.parse(readFileSync(counter, "utf8")) : { total: 0, calls: [] };
    if (!Number.isSafeInteger(state.total) || state.total < 0 || !Array.isArray(state.calls)) throw new Error("invalid picture-calls.json");
    return state;
  };
  const writeCounter = (state) => {
    mkdirSync(evidence, { recursive: true });
    writeFileSync(counter, JSON.stringify(state, null, 1) + "\n");
  };
  const pending = entries.filter((one) => !existsSync(pngOf(one.id))), made = new Set(), reasons = new Map();
  let next = 0, token, capReached = false;

  async function generate(one) {
    const state = readCounter();
    if (state.total >= cap) {
      if (!capReached) log(`cap ${cap} reached`);
      capReached = true;
      reasons.set(one.id, "cap");
      return;
    }
    if (result.calls.length >= limit) { reasons.set(one.id, "limit"); return; }
    token ??= key();
    const started = Date.now(), slot = state.calls.length;
    const record = { id: one.id, model, at: new Date(started).toISOString(), ms: null, status: "sent", usage: null };
    // Synchronous reservation before the first await keeps all four workers inside both budgets.
    state.total++;
    state.calls.push(record);
    writeCounter(state);
    result.calls.push(record);
    try {
      const response = await fetch("https://api.openai.com/v1/images/generations", {
        method: "POST", redirect: "error", signal: AbortSignal.timeout(300000),
        headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
        body: JSON.stringify({ model, prompt: promptOf(style, one.entry), size: "1024x1024", background: "transparent", output_format: "png", quality: "medium", n: 1 }),
      });
      const body = await response.json().catch(() => ({}));
      record.usage = body?.usage ?? null;
      if (!response.ok) {
        record.status = `http ${response.status}`;
        throw new Error(`${record.status}: ${body?.error?.message ?? ""}`);
      }
      const data = body?.data?.[0]?.b64_json;
      if (typeof data !== "string" || !data) { record.status = "no image"; throw new Error("no image"); }
      mkdirSync(dirname(pngOf(one.id)), { recursive: true });
      writeFileSync(pngOf(one.id), Buffer.from(data, "base64"));
      made.add(one.id);
      record.status = "ok";
    } catch (failure) {
      if (record.status === "sent") record.status = "error";
      reasons.set(one.id, masked(failure.message ?? failure));
    } finally {
      record.ms = Date.now() - started;
      const current = readCounter();
      current.calls[slot] = record;
      writeCounter(current);
    }
  }

  await Promise.all(Array.from({ length: Math.min(4, pending.length) }, async () => {
    while (next < pending.length) await generate(pending[next++]);
  }));

  for (const one of entries) {
    if (made.has(one.id)) result.made.push(one.id);
    if (existsSync(pngOf(one.id))) {
      try {
        const file = join(one.dir, "picture.webp");
        tool(["cwebp", "-quiet", "-q", "80", "-alpha_q", "90", "-resize", "768", "768", pngOf(one.id), "-o", file]);
        const { rgba, width, height } = pixelsOf(tool(["dwebp", "-quiet", file, "-pam", "-o", "-"]));
        const { box, edge } = boxOf(rgba, width, height), bytes = statSync(file).size;
        const filled = { ...one.entry, status: "filled", file: "picture.webp", box }, ordered = {};
        for (const name of [...FIELDS, ...Object.keys(filled)]) if (Object.hasOwn(filled, name)) ordered[name] = filled[name];
        writeFileSync(one.path, JSON.stringify(ordered, null, 1) + "\n");
        result.converted.push(one.id);
        log(`${one.id} ${made.has(one.id) ? "made" : "kept"} box ${box[0]} x ${box[1]} ${bytes} bytes${edge ? " EDGE" : ""}`);
        continue;
      } catch (failure) { reasons.set(one.id, masked(failure.message ?? failure)); }
    }
    const reason = reasons.get(one.id);
    result.skipped.push({ id: one.id, reason });
    log(`${one.id} planned ${reason}`);
  }
  return result;
}

if (import.meta.main) {
  const args = process.argv.slice(2), options = {};
  try {
    for (let i = 0; i < args.length; i++) {
      const arg = args[i];
      if (arg === "--dry") options.dry = true;
      else if (["--limit", "--cap", "--model"].includes(arg)) {
        const value = args[++i];
        if (!value || value.startsWith("--")) throw new Error(USAGE);
        options[arg.slice(2)] = arg === "--model" ? value : Number(value);
      } else if (arg.startsWith("-") || options.prefix !== undefined) throw new Error(USAGE);
      else options.prefix = arg;
    }
    if (!options.dry && (!positive(options.limit) || !positive(options.cap))) throw new Error(USAGE);
  } catch {
    console.error(USAGE);
    process.exit(2);
  }
  try { await run(options); }
  catch (failure) { console.error(masked(failure.message ?? failure)); process.exitCode = 1; }
}
