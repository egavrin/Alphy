// The template file of a voice screen (docs/superpowers/specs/2026-11-21-stage-templates-stream-design.md, sections 1 and 2): named lines
// in a fixed order, which the kit checks, fixes, and fills into the ready plan of its template, an app file of today's kinds. compile.js
// branches here for a template text, plan, or stored app file.
//
//   scene("Почему корабль не тонет?", lang="ru", palette="blue")      the first line: the template, the title, the language, the palette
//   control = choice("Предмет", ["Корабль", "Гвоздь"])                 the one control. A part reads its value as $/v
//   s1 = rect(0, 110, 300, 110, "water", 0)                            the parts: s1 to s20 are shapes (scene), i1 to i6 items (items)
//   caption = "Полый корабль вытесняет много воды."                    the caption under the controls
//   say = "Выбери предмет и смотри на воду."                           the narration: say for one sentence, say1 to sayN for steps
//
// This module is the engine: it names no template and no line of one. Each template is a ready plan with its line table (ready.js,
// kit/README.md section "Ready plans"), and what the line tables use is in form-base.js and form-data.js.

import { DslError, parseExpression, parseLine, show } from "./dsl.js";
import { BUDGET, SENTENCE_END, cut, cutOf, formFault, formOf, headFault, isText, nodesIn, numberOf, optionCap, optionsFault, sentenceCount } from "./form-base.js";
import { cutLabel } from "./form-data.js";
import { FORMS, READY } from "./ready.js";
import { missOf } from "./library.js";

export { BUDGET, WALKS } from "./form-base.js";
export { TEMPLATE_HEAD } from "./ready.js";

/** The word of a first line of a template file whose ready plan the registry has, else undefined. */
const wordOf = (line) => { const word = /^\s*(\w+)\s*\(/.exec(line)?.[1]; return word && Object.hasOwn(READY, word) ? word : undefined; };
export const isTemplateFile = (text) => typeof text === "string" && Boolean(wordOf(text.split("\n").find((line) => line.trim()) ?? ""));

/** The template blocks of a screen file as {blocks: [{line, text, lang}], faults}, with source line numbers from 1. */
export function blocksOf(text) {
  const lines = text.split("\n"), starts = [], blocks = [], faults = [], languages = new Set();
  lines.forEach((line, index) => { if (isTemplateFile(line)) starts.push(index); });
  lines.slice(0, starts[0] ?? lines.length).forEach((line, index) => {
    if (line.trim()) faults.push(`file: line ${index + 1} is not inside a template file`);
  });
  if (!starts.length) faults.push("file: it has no template file");
  for (const [index, start] of starts.entries()) {
    let end = starts[index + 1] ?? lines.length, head;
    while (end > start && !lines[end - 1].trim()) end--;
    try { head = parseExpression(lines[start]); } catch { head = null; }
    const value = head?.named?.lang, lang = value?.k === "lit" && typeof value.v === "string" && /^[a-z]{2}$/.test(value.v) ? value.v : null;
    if (!lang) faults.push(`file: the block at line ${start + 1} has no lang=`);
    else if (languages.has(lang)) faults.push(`file: two blocks have lang "${lang}"`);
    if (lang) languages.add(lang);
    blocks.push({ line: start + 1, text: lines.slice(start, end).join("\n") + "\n", lang });
  }
  return { blocks, faults };
}

/**
 * Whether the line name is a line of the entry: its name, a name of a list entry with its number (NAME1 to NAMEn), or a narration line (say
 * and say1 to sayN). loose takes each number of a list, as the merge places a line of any template by its name.
 */
function named(entry, name, loose = false) {
  if (name === entry.name) return !entry.count;
  const tail = name.startsWith(entry.name) ? name.slice(entry.name.length) : "";
  if (entry.narration) return /^[1-9]\d*$/.test(tail);
  return Boolean(entry.count) && (loose ? /^\d+$/.test(tail) : /^[1-9]\d*$/.test(tail) && Number(tail) <= entry.count);
}
/** The entry of the line table of ready for the line name, else undefined. */
const entryNamed = (ready, name) => ready.lines.find((entry) => named(entry, name));
/** The entry that the line $/NAME = VALUE stands for (held), such as the control. */
const heldOf = (ready) => ready.lines.find((entry) => entry.held);
/** The entry of the narration lines. */
const narrationOf = (ready) => ready.lines.find((entry) => entry.narration);
/** Whether a node reads the value $/name. */
const reads = (name) => (node) => node.k === "path" && node.abs && node.segs.length === 1 && node.segs[0] === name;

/**
 * The place of a new line of a reply in the merge, by the line tables of each template: 3 for a part, 1 for a line that goes after the first
 * line (the control), 2 for a line that goes after it (play), and 0 for a line at the end.
 */
function placeOf(name) {
  for (const ready of Object.values(READY)) {
    const entry = ready.lines.find((one) => named(one, name, true));
    if (entry) return entry.part ? 3 : entry.merge ?? 0;
  }
  return 0;
}

/**
 * A line of a template file or of a reply: {name, raw}, a first line with head, a delete as {gone}, or null for a line with no name. The line
 * $/NAME = VALUE is the line of the entry that it stands for (held), such as $/v of the control.
 */
function lineOf(raw) {
  const line = raw.trim(), word = wordOf(line), gone = /^delete\s+(\S+)$/.exec(line)?.[1], block = blockOf(line.split("\n")[0]);
  const [, value, plain] = /^(?:\$\/([\p{L}_][\p{L}\p{N}_]*)|([\p{L}_][\p{L}\p{N}_]*))\s*=(?!=)/u.exec(line) ?? [];
  const name = plain ?? (value && Object.values(READY).map(heldOf).find((entry) => entry?.sets === value)?.name);
  return word ? { name: word, head: true, raw: line } : gone ? { gone } : name ? { name, raw: line } : block ? { name: block.name, raw: line } : null;
}
/** The entry of a line table whose block starts at this line, such as the SVG block of picture, else undefined. */
const blockOf = (line) => Object.values(READY).flatMap((ready) => ready.lines).find((entry) => entry.block?.test(line.trim()));
/**
 * The rows of the lines of a text: each line, and each block (blockOf) as one row with its lines, from its first line to its end line, or to
 * the next line with a name when the end does not come.
 */
function rowsOf(lines) {
  const rows = [];
  let open = null;
  for (const line of lines) {
    if (open && !lineOf(line)) { rows[rows.length - 1] += `\n${line}`; if (open.end.test(line.trim())) open = null; continue; }
    open = blockOf(line) ?? null;
    if (open?.end.test(line.trim())) open = null;
    rows.push(line);
  }
  return rows;
}
/**
 * A narration line: its whole sentence with each run of space as one space, as say = "<JSON string>", so the host reads it as JSON. The kit never
 * cuts it, because a cut can end a line inside its reasoning (the telling plan of 2026-12-02, T5): a line past the walk of its listener is a
 * fault of a new screen instead (walkFaults). Null for a line that is no text or does not end with a sentence end: a narration line draws
 * nothing, so it is left out with no fault.
 */
function narrationLine(name, raw) {
  let tree;
  try { tree = parseLine(raw.trim())?.tree; } catch (failure) { if (failure instanceof DslError) return null; throw failure; }
  const text = isText(tree) ? tree.v.replace(/\s+/gu, " ").trim() : "";
  return SENTENCE_END.test(text) ? `${name} = ${JSON.stringify(text)}` : null;
}

/**
 * The faults of a walk past the caps of its listener (form-base.js WALKS) in the kept text of a new screen: each narration line past walk.say
 * characters, and a steps control (a form that its line table names in told) past walk.steps steps. They never leave a line out, so a reply
 * that the repair call does not fix stays as it is, and the voice says each line whole.
 */
export function walkFaults(kept, walk) {
  const read = readTemplate(kept), ready = READY[read.word], held = heldOf(ready), narration = narrationOf(ready), faults = [];
  const control = held && read.lines.find((line) => line.name === held.name && line.tree?.k === "call");
  const steps = control && held.told?.includes(control.tree.name) ? held.walk(control.tree, contextOf(read, new Set())) : 0;
  if (steps > walk.steps) faults.push(`${held.name}: the walk has ${steps} steps, and its cap for this listener is ${walk.steps}. Join two steps into one, and keep each link of the reasoning`);
  // A diagram with narration walks its parts as a how or why walk walks its steps, so it gets the checks of a told walk too (G9).
  const walked = steps || (control?.tree.name === "parts" && held.told ? held.walk(control.tree, contextOf(read, new Set())) ?? 0 : 0);
  const told = read.lines.filter((one) => narration && one.tree && entryNamed(ready, one.name) === narration)
    .map((line) => [line.name, JSON.parse(line.raw.slice(line.raw.indexOf("=") + 1))]).sort(([one], [two]) => Number(one.replace(/\D/gu, "")) - Number(two.replace(/\D/gu, "")));
  if (walked && walk.questions !== undefined && told.length) faults.push(...tellingFaults(told, walk, Boolean(steps)));
  // A child line has the sentences of its listener (the longer telling of 2026-12-04), so its repair keeps them.
  const shape = walk.sentences ? `${walk.sentences} short sentences of at most ${walk.say} characters in all` : `one sentence of at most ${walk.say} characters`;
  for (const line of read.lines.filter((one) => narration && one.tree && entryNamed(ready, one.name) === narration)) {
    const text = JSON.parse(line.raw.slice(line.raw.indexOf("=") + 1)), length = [...text].length, count = sentenceCount(text);
    if (length > walk.say) faults.push(`${line.name}: the line has ${length} characters, and its cap for this listener is ${walk.say}. ` +
      `Write it again as ${shape}: keep the link of the reasoning, and leave a detail out`);
    else if (walked && count < (walk.least ?? 1)) faults.push(floorFault(line.name, text, walk));
  }
  return faults;
}

/**
 * The fault of a step [name] whose [text] has fewer sentences than the floor of its walk (walk.least), or null. The host check of a spoken
 * answer (TellingCheck.kt) gives the same, and the shared cases (app/src/androidTest/assets/telling/cases.json) hold both to it.
 */
export function floorFault(name, text, walk) {
  const count = sentenceCount(text);
  return count < (walk.least ?? 1) ? `${name}: the line has ${count} ${count === 1 ? "sentence" : "sentences"}, and a step for this listener is ` +
    `${walk.sentences} short sentences, never fewer than ${walk.least}. Write it again as ${walk.sentences} short sentences: one says the link of the reasoning, ` +
    "and each other one adds a new thought or one more concrete detail of the picture" : null;
}

/** The sentences of a text: a sentence ends at an end mark and the quote marks or brackets after it, before a space (SENTENCE_END). */
const sentencesOf = (text) => text.split(/(?<=[.!?…。！？]["'»”’)\]}」』）]*)\s+/u).filter(Boolean);

/**
 * The faults of the telling of a child walk (the telling research of 2026-12-04, F, and round 3, G3 and G6), for its steps in order as
 * [name, text] pairs. A how or why walk asks exactly walk.questions questions: none and more each get a repair, and a question is never the
 * first sentence of the walk and never its last, so the next sentence always answers it. The app does not hear the child, so no question
 * waits. With walk.repeat, the last step says a key thought again in the same words: 4 words in a row of an earlier sentence. The host makes
 * the same check of a spoken answer with no screen (TellingCheck.kt), and the model check uses it for that path.
 * Implementation choice: the question and the repeat are required only for a how or why walk (howWhy: a steps walk, not a diagram of parts)
 * whose steps have the shape of a child telling (2 or more sentences each). A walk of one-sentence steps gets the floor of its listener.
 * before holds earlier texts that the repeat may take its words from, such as the direct answer of a spoken answer.
 */
export function tellingFaults(steps, walk, howWhy = true, before = []) {
  const said = steps.flatMap(([name, text]) => sentencesOf(text).map((sentence) => [name, sentence]));
  const required = howWhy && steps.every(([, text]) => sentencesOf(text).length > 1);
  const questions = said.map(([name, sentence], index) => ({ name, index, question: /\?["'»”’)]*$/u.test(sentence) })).filter((one) => one.question), faults = [];
  const most = walk.questions;
  if (required && !questions.length && said.length) faults.push(`${steps[0][0]}: the walk has no question, and this listener gets one question that the next sentence answers. ` +
    "After the plain words of a link, write one sentence of a step as a question about the cause, and answer it in the next sentence");
  if (questions[0]?.index === 0) faults.push(`${questions[0].name}: the walk starts with a question. Start with the link of the reasoning, and write the question again as a plain sentence`);
  for (const one of questions.slice(most)) faults.push(`${one.name}: the walk has ${questions.length} questions, and this listener gets at most one, which the next sentence answers. Write this question again as a plain sentence`);
  const last = questions.at(-1);
  if (last?.index === said.length - 1 && questions.indexOf(last) < most) faults.push(`${last.name}: the last sentence of the walk is a question with no answer after it. Write it again as a plain sentence that ties the end of the chain to the first picture`);
  if (required && walk.repeat && steps.length > 1) {
    const words = (text) => text.toLowerCase().match(/[\p{L}\p{N}]+/gu) ?? [], runs = (text) => words(text).map((_, index, all) => all.slice(index, index + 4).join(" ")).filter((run) => run.split(" ").length === 4);
    const earlier = new Set([...before, ...steps.slice(0, -1).map(([, text]) => text)].flatMap(runs)), [name, end] = steps.at(-1);
    if (!runs(end).some((run) => earlier.has(run))) faults.push(`${name}: the last step says no key thought again in the same words. Say the key thought of the walk again in one sentence, ` +
      "with the same words as the sentence that said it first, not in other words");
  }
  return faults;
}

/**
 * The rows of a template file with the step names of its steps control cut to their cap (the longer telling of 2026-12-04, T6): a long name
 * no longer costs the whole walk. Each long name is cut at a word (cutLabel) in each row that names it, so a line that compares $/v with it
 * still compares, and its fault stays for the one repair call. Names that cut to one name keep the rows, and the control keeps its fault.
 */
function cutSteps(rows, ready) {
  const held = ready && heldOf(ready), at = held ? rows.findIndex((raw) => lineOf(raw)?.name === held.name) : -1;
  let tree = null;
  try { tree = at >= 0 ? parseLine(rows[at].trim())?.tree : null; } catch (failure) { if (!(failure instanceof DslError)) throw failure; }
  const names = tree?.k === "call" && tree.name === "steps" && tree.args[1]?.k === "list" ? nodesIn(tree.args[1], (node) => typeof node.k === "string" && node !== tree.args[1]) : [];
  const fault = names.length && names.every(isText) ? optionsFault("step", names) : null, short = names.map((name) => cutLabel(name.v, optionCap(names.length)));
  if (!fault || new Set(short).size < short.length || short.some((name) => !name.trim())) return { rows, fault: null };
  return { rows: rows.map((raw) => names.reduce((row, name, index) => row.replaceAll(JSON.stringify(name.v), JSON.stringify(short[index])), raw)), fault: `${held.name}: ${fault}` };
}

/**
 * The lines of a template file in the order of its line table (the first line, then the lines of each entry), and the fault of each line as
 * "NAME: message", where NAME is the template word for the first line and for a line with no name. A line of a known name has the tree of its
 * value, as the entry draws it (such as the kit's color for each color name), or null when it has a fault. A second line of a name, a line
 * of a name that the line table does not have, and a line with no name are faults and not lines. The line $/NAME = VALUE is the line of its entry.
 * misses names each library name that a line places and the library does not have (library.js missOf): the miss log of spec 12.8.
 */
export function readTemplate(text) {
  const [first = "", ...given] = rowsOf(text.split("\n").filter((line) => line.trim() && !line.trim().startsWith("#"))), word = wordOf(first), ready = READY[word];
  const { rows: rest, fault: named } = cutSteps(given, ready);
  const faults = named ? [named] : [], lines = [], misses = [], fault = (name, message) => { faults.push(`${name}: ${message}`); return message; };
  // A line reads only the values of its template, and a value of a line only beside that line, such as $/t beside play.
  const values = ready.values.filter((value) => !value.line || rest.some((raw) => lineOf(raw)?.name === value.line));
  const readable = (node) => node.k === "path" && node.abs && node.segs.length === 1 && values.some((value) => value.name === node.segs[0]);
  const read = (raw, parse) => { try { return parse(raw.trim()); } catch (failure) { if (failure instanceof DslError) return failure; throw failure; } };
  const head = read(first, parseExpression), headless = head instanceof DslError ? head.message : headFault(head, word, ready.head, ready.cutTitle);
  if (headless) fault(word, headless);
  lines.push({ name: word, raw: first.trim(), tree: headless ? null : head });
  const context = { lines, lang: head?.named?.lang?.v };
  for (const raw of rest) {
    const one = lineOf(raw), name = one?.name, entry = name && !one.head ? entryNamed(ready, name) : undefined;
    if (!one || one.head) { fault(word, `${JSON.stringify(raw.trim().slice(0, 40))} is not a line of the template. Its lines are the first line, ${ready.text}`); continue; }
    if (one.gone) { fault(one.gone, "a template file has no delete line. Only a repair or a change reply deletes a line"); continue; }
    // A narration line has no fault: one that the kit cannot keep is left out, and a second line of a name goes.
    if (entry?.narration) {
      if (lines.some((line) => line.name === name)) continue;
      const kept = narrationLine(name, raw);
      lines.push({ name, raw: kept ?? raw.trim(), tree: kept && { k: "lit", v: name } });
      continue;
    }
    if (!entry) { fault(name, `the template ${word} has no line ${name}. Its lines are ${ready.text}`); continue; }
    if (lines.some((line) => line.name === name)) { fault(name, `this is a second line ${name}. Each line has its own name`); continue; }
    // A block, such as the SVG of picture, is read by its entry and has no tree of a plan line.
    if (entry.block) {
      const tree = entry.read(raw), message = entry.fault(tree);
      if (message) fault(name, message);
      lines.push({ name, raw: raw.trim(), tree: message ? null : tree });
      continue;
    }
    const parsed = read(raw, parseLine);
    let tree = parsed instanceof DslError ? null : parsed.tree, message = parsed instanceof DslError ? parsed.message : null, source = raw.trim();
    if (missOf(tree)) misses.push(missOf(tree));
    if (tree && entry.held && parsed.kind === "state") message = isText(tree) || numberOf(tree) !== undefined ? null : `$/${entry.sets} = VALUE takes a number or a text in quotes`;
    else if (tree) {
      // The kept line has the cut text, so the stored file and a later change have it too.
      const short = cutOf(entry, tree);
      if (show(short) !== show(tree)) { tree = short; source = `${name} = ${show(tree)}`; }
      // A line that sets a value, such as the control, reads no value.
      const path = !entry.sets && nodesIn(tree, (node) => node.k === "path" && !readable(node))[0];
      message = (entry.fault ? entry.fault(tree, context) : formFault(entry, tree))
        ?? (path ? `a line reads only ${values.map((value) => `$/${value.name}, ${value.what}`).join(", and ")}, and this line reads ${show(path)}` : null);
      if (!message && entry.draw) tree = entry.draw(tree);
      if (!message && entry.check) message = entry.check(tree, context);
    }
    if (message) fault(name, message);
    lines.push({ name, raw: source, tree: message ? null : tree });
  }
  // The faults that need more than one line, such as a row with fewer values than the columns of the form.
  for (const [name, message] of ready.context?.(lines) ?? []) {
    const line = lines.find((one) => one.name === name && one.tree);
    if (line) { fault(name, message); line.tree = null; }
  }
  // The kit's own fixes of a picture, such as a text in the middle of its box (scene.js tidyShapes): the kept line has them, as a cut text.
  for (const [name, edits] of ready.tidy?.(lines) ?? []) {
    const line = lines.find((one) => one.name === name), edit = (tree) => ({ ...tree, args: tree.args.map((arg, index) => (index in edits ? { k: "lit", v: edits[index] } : arg)) });
    line.tree = edit(line.tree);
    line.raw = `${name} = ${show(edit(parseLine(line.raw).tree))}`;
  }
  // The voice of a template with voice says a text of a line, such as the card of nodata (D5): a file with no narration line gets say with it.
  // The kit takes its whole sentences up to BUDGET.say, because a card is no walk of reasons: its first sentence says what is missing.
  const narration = narrationOf(ready), [from, at] = ready.voice ?? [], said = lines.find((line) => line.name === from && line.tree)?.tree.args[at];
  if (ready.voice && !lines.some((line) => entryNamed(ready, line.name)?.narration) && isText(said)) {
    const say = narrationLine(narration.name, `${narration.name} = ${JSON.stringify(cut(said.v.replace(/\s+/gu, " ").trim(), BUDGET.say))}`);
    if (say) lines.push({ name: narration.name, raw: say, tree: { k: "lit", v: narration.name } });
  }
  const rank = (name) => (name === word ? 0 : ready.lines.indexOf(entryNamed(ready, name)) + 1);
  // Each line keeps its place in the text (at) before the lines go in the order of the table.
  lines.forEach((line, index) => { line.at = index; });
  lines.sort((a, b) => rank(a.name) - rank(b.name));
  return { word, lines, faults, misses };
}

/**
 * The template file after a repair or a change reply: a line of a name that the file has goes in its place, a new part after the last part,
 * a new control after the first line, a new play line after the control, and each other new line at the end (placeOf). A delete removes the
 * line of its name, and a new first line replaces the first line. A line with no name, such as prose or a fence, goes.
 */
export function mergeTemplate(stored, reply) {
  let lines = rowsOf(stored.split("\n")).map(lineOf).filter((line) => line && !line.gone);
  const last = (test) => lines.reduce((found, line, index) => (test(line) ? index : found), -1), at = (place) => (line) => !line.head && placeOf(line.name) === place;
  for (const line of rowsOf(reply.split("\n")).map(lineOf).filter(Boolean)) {
    if (line.gone) { lines = lines.filter((one) => one.head || one.name !== line.gone); continue; }
    const same = lines.findIndex((one) => (line.head ? one.head : !one.head && one.name === line.name));
    if (same >= 0) { lines[same] = line; continue; }
    const head = last((one) => one.head), control = last(at(1)), place = line.head ? null : placeOf(line.name);
    lines.splice(line.head ? 0 : place === 3 ? Math.max(last(at(3)), control, last(at(2)), head) + 1 : place === 1 ? head + 1 : place === 2 ? Math.max(control, head) + 1 : lines.length, 0, line);
  }
  return lines.map((line) => line.raw).join("\n") + "\n";
}

/**
 * The host check of a searched data form (block 2 plan, decision 3) by the check of its line table (form-data.js checkSource). A form that passes
 * gets the host line source = source(SITE, TIME), so it shows its source. A form with a number that no excerpt holds becomes a nodata file with
 * the reason (rejected is that value). A file of a template with no check stays as it is.
 */
export function checkData(text, data) {
  const read = isTemplateFile(text) ? readTemplate(text) : null, check = read?.lines[0].tree && READY[read.word].check;
  if (!check) return { text, rejected: null };
  const out = check(read, data);
  return out.line ? { text: mergeTemplate(text, out.line), rejected: null } : out;
}

/** The parts of a template that are drawn: each line of a part entry with no fault that is not left out. */
const drawnParts = (read, leftOut) => read.lines.filter((line) => line.tree && !leftOut.has(line.name) && entryNamed(READY[read.word], line.name)?.part);
/**
 * What a line table reads to fill its ready plan: the lines (line gives a drawn line by its name), the first line, its language, the drawn parts,
 * call (the line of the control as a call when it is drawn), and tree (the tree of that line, also one with a fault or one that is left out).
 */
function contextOf(read, leftOut, preview) {
  const held = heldOf(READY[read.word]), head = read.lines[0].tree, line = (name) => read.lines.find((one) => one.name === name && one.tree && !leftOut.has(name));
  const own = held && read.lines.find((one) => one.name === held.name), drawn = held && line(held.name)?.tree;
  let tree = own?.tree;
  try { tree ??= own && parseLine(own.raw)?.tree; } catch { tree = null; }
  return { read, preview, line, head, lang: head?.named?.lang?.v ?? "en", parts: drawnParts(read, leftOut), call: drawn?.k === "call" ? drawn : undefined, tree };
}
/**
 * The value that the held line keeps when its line is left out: the start of the line table, else the argument of the slot start of the form
 * of its line, else the value of its line $/NAME = VALUE, or 0.
 */
function startOf(context) {
  const ready = READY[context.read.word];
  if (ready.start) return ready.start(context);
  const form = formOf(heldOf(ready) ?? {}, context.tree), at = Array.isArray(form) ? form.findIndex((spec) => spec.slot === "start") : -1;
  const start = at >= 0 ? context.tree.args[at] : context.tree?.k === "call" ? undefined : context.tree;
  return isText(start) || numberOf(start) !== undefined ? start : { k: "lit", v: 0 };
}

/** The ready plan with each slot {{name}} filled: a line with a slot that has no value goes, and so does a line that is empty after the fill. */
const filled = (plan, slots) => plan.split("\n").flatMap((line) => {
  let gone = false;
  const text = line.replace(/\{\{(\w+)\}\}/g, (_, name) => { gone ||= slots[name] == null; return slots[name] ?? ""; });
  return gone || !text.trim() ? [] : [text];
}).join("\n") + "\n";

/**
 * The app file of a template with each line of leftOut left out: its ready plan with the slots that the line table gives. The first line gives
 * title, lang, and palette. Each argument of the form of a line with a slot gives that slot, the value of an entry with slot gives it, and a list
 * entry gives what its fill gives. The held line gives start, and held (the value of $/NAME = VALUE) when it is no call or is left out. The fill
 * of the line table comes last. Null when the first line has a fault: a stored file with one then fails the change rules as a mismatch
 * (change.js). preview is true for the lines so far of a stream.
 */
export function expandTemplate(read, leftOut, preview = false) {
  const ready = READY[read.word], [{ tree: head }] = read.lines;
  if (!head) return null;
  // The style of the surface of the drawing tells the host which rules of the one style it takes (ready.js FORMS, SurfaceStyle.kt).
  const context = contextOf(read, leftOut, preview), slots = { title: show(head.args[0]), lang: show(head.named.lang), palette: show(head.named.palette ?? { k: "lit", v: "blue" }), style: JSON.stringify(FORMS[read.word]) };
  for (const entry of ready.lines) {
    const drawn = read.lines.filter((line) => line.tree && !leftOut.has(line.name) && entryNamed(ready, line.name) === entry), tree = drawn[0]?.tree, form = formOf(entry, tree);
    if (entry.fill) Object.assign(slots, entry.fill(drawn, context));
    else if (!drawn.length) Object.assign(slots, entry.absent);
    if (Array.isArray(form)) form.forEach((spec, index) => { if (spec.slot && tree.args[index]) slots[spec.slot] = show(tree.args[index]); });
    if (entry.slot && tree) slots[entry.slot] = show(tree);
  }
  const held = heldOf(ready), value = held && context.line(held.name)?.tree;
  if (held) slots.start = show(startOf(context));
  if (held && value?.k !== "call") slots.held = value ? show(value) : slots.start;
  return filled(ready.plan, { ...slots, ...ready.fill?.(context) });
}

/** The text to store: each line with no fault that is not left out, and $/NAME = START in the place of a held line that is left out or has a fault. */
function keptOf(read, leftOut) {
  const held = heldOf(READY[read.word]);
  return read.lines.flatMap((line) => (line.name === held?.name && (!line.tree || leftOut.has(line.name)) ? [`$/${held.sets} = ${show(startOf(contextOf(read, leftOut)))}`]
    : line.tree && !leftOut.has(line.name) ? [line.raw] : [])).join("\n") + "\n";
}

/**
 * The owner of each fault of the compile of an expansion, as a map of a line name to its faults. A fault of a need belongs to the line whose entry
 * owns that need, such as need v to the control and need caption to the caption. Each other fault belongs to each part whose compile with the first
 * line and the control alone has faults, and the faults of that compile name the part in the place of the need. A line table with owner gives
 * the faults of the first line and the control alone to that line.
 */
function ownersOf(read, leftOut, faults, build) {
  const ready = READY[read.word], owners = new Map(), rest = [];
  const add = (name, fault) => owners.set(name, [...(owners.get(name) ?? []), `${name}: ${fault.replace(/^need \w+: /, "")}`]);
  const needs = ready.lines.flatMap((entry) => [entry.owner ?? []].flat().map((need) => [new RegExp(`\\bneed ${need}\\b`), entry.name]));
  for (const fault of faults) { const owner = needs.find(([need]) => need.test(fault)); if (owner) add(owner[1], fault); else rest.push(fault); }
  if (!rest.length) return owners;
  const parts = drawnParts(read, leftOut).map((part) => part.name), cards = ready.lines.filter((entry) => entry.holds === "card").map((entry) => entry.name);
  const alone = (names) => build(expandTemplate(read, new Set([...leftOut, ...owners.keys(), ...cards, ...names]))).faults;
  if (ready.owner && !owners.has(ready.owner)) alone(parts).forEach((fault) => add(ready.owner, fault));
  for (const part of parts) alone(parts.filter((other) => other !== part)).forEach((fault) => add(part, fault));
  return owners;
}

/**
 * The compile of a template file, with build, the compile of compile.js, which comes after this module in the bundle (as change.js nextState
 * takes it). stored is the template file of the stored app of a change, or null for a new screen.
 * A line with a fault is left out: a change takes the stored version of that line instead. A held line whose value no line reads changes
 * nothing (unread), so it is left out too. When the expansion has kit faults, each owner (ownersOf) is left out and the kit compiles once more.
 * Returns {built, word, kept, expanded, leftOut, holds, misses}, where misses are the library names that the file placed and the library does not
 * have. built is the result of build for expanded, the expansion of kept, with each fault of a line that was left out. A whole fault gives built
 * with no definition and expanded null: a fault of the first line, fewer lines of an entry than the whole rule of its line table, or a kit fault
 * of the last compile.
 * preview is true for the lines so far of a stream (compile.js previewStep): an unread control stays, and only a fault of the first line or a
 * kit fault of the last compile is whole, so the first line alone gives the frame. holds is what kept draws: "card" (the text of the screen,
 * such as a caption or a card), "parts" (a part, or a line of an entry that holds parts, such as the control of cells), or "frame" (the first
 * line, maybe the control).
 */
export function buildTemplate(text, stored, build, preview = false) {
  const old = stored === null ? null : readTemplate(stored), faults = [], out = new Set();
  let read, leftOut, kept, expanded = null, built = null;
  const settle = () => {
    const back = old ? old.lines.filter((line) => line.tree && out.has(line.name)) : [];
    if (back.length) { text = mergeTemplate(text, back.map((line) => line.raw).join("\n")); read = readTemplate(text); faults.push(...read.faults); }
    leftOut = new Set([...read.lines.filter((line) => !line.tree).map((line) => line.name), ...[...out].filter((name) => !back.some((line) => line.name === name))]);
    const ready = READY[read.word], held = heldOf(ready), line = held && read.lines.find((one) => one.name === held.name);
    const call = line?.tree?.k === "call" && !leftOut.has(line.name) ? line.tree : null;
    if (!preview && call && held.unread?.forms.includes(call.name) && !read.lines.some((one) => one.tree && one.name !== line.name && !leftOut.has(one.name) && nodesIn(one.tree, reads(held.sets)).length)) {
      faults.push(`${line.name}: ${held.unread.fault}`);
      leftOut.add(line.name);
    }
    // A narration line of the wrong kind is left out with no fault: say beside a walk, sayK beside another control, or sayK above the count of steps.
    const narration = narrationOf(ready), steps = line?.tree && !leftOut.has(line.name) ? held.walk?.(line.tree, contextOf(read, leftOut, preview)) ?? null : null;
    for (const one of read.lines.filter((each) => narration && entryNamed(ready, each.name) === narration)) {
      const index = Number(one.name.slice(narration.name.length));
      if (index === 0 ? steps !== null : index > (steps ?? 0)) leftOut.add(one.name);
    }
    kept = keptOf(read, leftOut);
  };
  // A line drawn in kept that passes test with its entry.
  const drawn = (test) => read.lines.some((line) => line.tree && !leftOut.has(line.name) && test(line, entryNamed(READY[read.word], line.name)));
  // The first line's own fault is in faults already.
  const whole = () => {
    if (!read.lines[0].tree) return faults[0];
    const ready = READY[read.word];
    // A template with parts that come with later lines gives its first preview frame only when those lines are read (first), so each part of the
    // screen is in its place from the first frame and none moves when a later line comes (stage B, fix round 1, R6). With after, the first line
    // counts only after that many lines of that entry: a set reply with its choice before its pictures gets no frame until the end (job C2).
    // first can name more lines: the first of them that comes gives the frame, such as the control or the caption of read.
    if (preview) {
      const firsts = [ready.first ?? []].flat(), { line: before, count = 0 } = ready.after ?? {};
      const firstRead = read.lines.some((first) => first.tree && firsts.includes(entryNamed(ready, first.name)?.name)
        && read.lines.filter((line) => line.tree && line.at < first.at && entryNamed(ready, line.name)?.name === before).length >= count);
      return firsts.length && !firstRead ? `${read.word}: the preview waits for the line ${firsts.join(" or ")}` : null;
    }
    const { line: name, count, fault } = ready.whole, entry = ready.lines.find((one) => one.name === name);
    return read.lines.filter((line) => line.tree?.k === "call" && !leftOut.has(line.name) && entryNamed(ready, line.name) === entry).length >= count ? null : fault;
  };
  read = readTemplate(text);
  const misses = read.misses;
  faults.push(...read.faults);
  read.lines.filter((line) => !line.tree).forEach((line) => out.add(line.name));
  settle();
  const compile = () => build(expanded = expandTemplate(readTemplate(kept), new Set(), preview));
  if (!whole()) {
    built = compile();
    if (built.faults.length) {
      for (const [name, list] of ownersOf(read, leftOut, built.faults, build)) { faults.push(...list); out.add(name); }
      settle();
      built = whole() ? null : compile();
    }
  }
  const lacking = whole();
  faults.push(...(lacking ? [lacking] : built.faults.map((fault) => `${read.word}: ${fault}`)));
  const unique = [...new Set(faults)], broken = Boolean(lacking) || built.faults.length > 0;
  // A held line holds its kind only as a call: $/v = VALUE in its place draws no control. A text line, such as a caption, holds it as a text.
  const holding = (kind) => drawn((line, entry) => entry?.holds === kind && (line.tree.k === "call" || !entry.held));
  const holds = holding("card") ? "card" : drawnParts(read, leftOut).length || holding("parts") ? "parts" : "frame";
  return { built: broken ? { faults: unique, notes: built?.notes ?? [], definition: null, language: null, hole: false } : { ...built, faults: unique },
    word: read.word, kept, expanded: broken ? null : expanded, leftOut: [...leftOut], holds, misses };
}
