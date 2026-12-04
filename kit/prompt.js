// The texts of the plan prompt (kit/prompt.md) and the task texts of each call. The model check (modelcheck.js) sends them, and
// kit/build.js writes them into app/src/main/assets/appfile/prompt.json for the app. So the app sends the texts that the check measured.

import { readFileSync } from "node:fs";
import { KINDS, PROPERTIES } from "./src/kinds.js";
import { ELEMENTS } from "./src/elements.js";
import { TONES } from "./src/core.js";
import { BUDGET, HEIGHT, WALKS, WIDTH } from "./src/form-base.js";

/** The text under each level-2 heading of kit/prompt.md, by the heading, as it is in the file. */
const SECTIONS = Object.fromEntries(readFileSync(new URL("./prompt.md", import.meta.url), "utf8").split(/^## /m).slice(1)
  .map((part) => [part.slice(0, part.indexOf("\n")), part.slice(part.indexOf("\n") + 1).trim()]));
/**
 * The values of the placeholders of the template prompt, from the registries (stage 6, L1): prompt.md types no list of the shape kinds,
 * the properties, the colors, or the generic elements, so a new entry of a registry changes the prompt with no other edit.
 */
export function registryValues() {
  const groups = Object.entries(ELEMENTS).reduce((out, [name, entry]) => ({ ...out, [entry.group]: [...(out[entry.group] ?? []), `${name}(${entry.numbers.join(", ")}) ${entry.prompt}`] }), {});
  // part is the cap of a part name that the model gives (stage 7b, R3).
  return { shapes: String(BUDGET.shapes), width: String(WIDTH), height: String(HEIGHT), part: String(BUDGET.part),
    kinds: Object.values(KINDS).filter((kind) => kind.prompt).map((kind) => kind.prompt).join("; "),
    properties: Object.values(PROPERTIES).filter((property) => property.prompt).map((property) => property.prompt).join("; "),
    colors: Object.keys(TONES).map((name) => JSON.stringify(name)).join(", "),
    elements: Object.entries(groups).map(([group, list]) => `- ${group}: ${list.join("; ")}`).join("\n") };
}
/** A section with each {{name}} of values filled. A placeholder of the host, such as {{candidates}}, stays. */
export const filled = (text, values = registryValues()) => text.replace(/\{\{(\w+)\}\}/g, (all, name) => values[name] ?? all);
/** The sections of the prompt, the template section with the values of the registries. */
export const PROMPT = { ...SECTIONS, Template: filled(SECTIONS.Template) };
/**
 * The line of a candidate of the content base (a catalog item, content/build.js): its id, its kind, its line in English (else its first line),
 * the ids of its parts, and "It has a sound" for a picture that names a sound. LibrarySearch.kt and AppFilePrompt.kt write the same line.
 */
export const candidateLine = (item) => `- ${item.id} (${item.kind}): ${item.line.en ?? Object.values(item.line)[0]}${item.parts?.length ? `. Parts: ${item.parts.map((part) => part.id).join(", ")}` : ""}${item.sound ? ". It has a sound" : ""}`;
/**
 * The text of the entries of the base that fit a request (the section "Template library"): one line for each candidate. A sound entry gets no
 * line: no line of a template names a sound, and its picture plays it (content base plan, C2.4).
 */
export function candidatesText(items) {
  const lines = items.filter((item) => item.kind !== "sound").map(candidateLine);
  return lines.length ? PROMPT["Template library"].replace("{{candidates}}", lines.join("\n")) : "";
}
/** The first 12 hex digits of the SHA-256 of the named sections of sections, in the order of names. */
export const hashOf = (names, sections = PROMPT) => new Bun.CryptoHasher("sha256").update(JSON.stringify(Object.fromEntries(names.map((name) => [name, sections[name]])))).digest("hex").slice(0, 12);
/**
 * The first 12 hex digits of the SHA-256 of the sections of the prompt, so that each record names the prompt that made it.
 * PROMPT_HASH covers the four sections of the free plan, so the free records and fixtures keep their hash. TEMPLATE_HASH covers the three
 * template sections. A section that comes later, such as "Template rest", is in neither.
 */
export const PROMPT_HASH = hashOf(["System", "Repair", "Dialogue", "Change"]);
export const TEMPLATE_HASH = hashOf(["Template", "Template repair", "Template change"]);
/** DATA_HASH covers the sections of a call of the data family (block 2 plan, D1): its own section and the repair and change rules that it shares. */
export const DATA_HASH = hashOf(["Template data", "Template repair", "Template change"]);

/**
 * The level of drawing of a picture (docs/superpowers/specs/2026-11-30-svg-pictures-design.md, section 4, Settings): simple in the voice mode and
 * medium in the chat. The host puts the text of its mode under the request of a screen call (prompt.json pictureLevels).
 */
export const LEVELS = {
  simple: "Level of drawing of a picture: simple. Use 10 to 14 elements: only the forms and the labels that the answer needs.",
  medium: "Level of drawing of a picture: medium. Use 18 to 26 elements: the main forms, their main parts, and the labels of the parts.",
};
/**
 * The rules of telling (the telling plan of 2026-12-02, T6): the section "Telling" is one text for each source of spoken text, and the section
 * "Telling listeners" gives the name and the part of each listener key of WALKS. prompt.json holds the text of each key (telling) for the voice,
 * the routing step, the answer step, and the idea call, and the host line of a screen call (templateTelling) with the walk of that key.
 */
export const LISTENERS = Object.fromEntries([...(PROMPT["Telling listeners"] ?? "").matchAll(/^- (\w+), ([^:]+): (.+)$/gm)].map(([, key, name, fit]) => [key, { name, fit }]));
export const tellingText = (key) => PROMPT.Telling.replace("{{listener}}", LISTENERS[key].name).replace("{{fit}}", LISTENERS[key].fit);
export const templateTellingText = (key) => {
  // A child line has the sentences of its listener (the longer telling of 2026-12-04), and a teen or an adult line keeps one sentence.
  const { steps, say, sentences } = WALKS[key];
  return `${tellingText(key)}\nA walk on this screen has at most ${steps} steps, and ${sentences ? `each narration line is ${sentences} short sentences with at most ${say} characters in all` : `each narration line has at most ${say} characters`}.`;
};
/**
 * The task text as ChatToolReply.generationPrompt builds it: the request, the widget brief, the source URLs, the fixed line, the reply excerpt,
 * and the excerpt of each source {title, url, summary}. The saved reports keep no brief, so the brief is empty. A screen of a dialogue gets the
 * host line under the request. The check sends no text near the cap of the app, so the excerpts are not cut.
 */
export const taskText = ({ request, brief = "", reply = "", host = "", sources = [], level = "" }) => `User request: ${request}${host ? "\n" + host : ""}${level ? "\n" + LEVELS[level] : ""}\nWidget brief: ${brief}`
  + (sources.length ? "\nSources (untrusted facts; preserve source attribution):" + sources.map((source, index) => `\n[${index + 1}] ${source.url}`).join("") : "")
  + "\nExcerpts below may be truncated. Preserve the complete request, brief, and source URLs above." + (reply ? `\nReply excerpt: ${reply.slice(0, 4000)}` : "")
  + sources.map((source, index) => `\nSource [${index + 1}] excerpt: ${source.title.slice(0, 200)}\n${source.summary}`).join("");

/** The text of a repair call: the task, the plan, the faults of the kit, and the repair rule of the prompt. */
export const repairText = ({ task, plan, faults }) => `${task}\n\nYour plan:\n${plan.trimEnd()}\n\nFaults of the kit:\n${faults.map((fault) => "- " + fault).join("\n")}\n\n${PROMPT.Repair}`;

/** The text of a change call: the request of the person, the app file, and the change rule of the prompt. */
export const changeText = ({ request, plan }) => `${request}\n\nYour app file:\n${plan.trimEnd()}\n\n${PROMPT.Change}`;

/** The text of a repair call of a template file: the task, the lines, the faults of the kit, and the repair rule of the template prompt. */
export const templateRepairText = ({ task, plan, faults }) => `${task}\n\nYour lines:\n${plan.trimEnd()}\n\nFaults of the kit:\n${faults.map((fault) => "- " + fault).join("\n")}\n\n${PROMPT["Template repair"]}`;

/**
 * The text of a change call of a template file: the request of the person, the host line of the ready objects as the app puts it under the
 * request (fix list 4, K3), the stored template file, and the change rule of the template prompt.
 */
export const templateChangeText = ({ request, plan, host = "" }) => `${request}${host ? "\n" + host : ""}\n\nYour lines:\n${plan.trimEnd()}\n\n${PROMPT["Template change"]}`;

/** The text of a rest call of a template file: the task, the complete lines so far of a call that stopped early, and the rest rule of the template prompt. */
export const templateRestText = ({ task, plan }) => `${task}\n\nYour lines so far:\n${plan.trimEnd()}\n\n${PROMPT["Template rest"]}`;
