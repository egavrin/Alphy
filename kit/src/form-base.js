// What each line table of a ready plan uses (kit/templates, kit/README.md section "Ready plans"): the budget, the drawing size, the faults of
// a text and of the first line, the check of a value by the forms of its line (formFault), the cut of a long text, the colors of a shape, and
// the lines that most templates share. template.js reads, merges, fills, and builds a template file with the line tables.

import { show } from "./dsl.js";
import { TONES, isColor } from "./core.js";
import { colorOf } from "./draw.js";
import { KINDS } from "./kinds.js";

/**
 * The content budget of each template: texts in characters, lists in items. A text inside the picture (a shape text, a sign) has no fault up to
 * floor(1.25 × cap), because it cannot change the height of the screen. A caption or an item text past its cap is cut after its last whole
 * sentence inside the cap (cut). Each other text past its cap, a long text with no sentence end inside its cap, and a list past its cap are faults.
 * A narration line (say) is never cut (the telling plan of 2026-12-02, T5): one with no sentence end at its end is left out with no fault
 * (template.js), and a line or a walk past the caps of its listener (WALKS) is a fault of a new screen that keeps the line whole (compile.js).
 * steps is the most steps of a steps control, the walk of the longest listener.
 */
export const BUDGET = { title: 30, control: 28, caption: 110, option: 12, fewOption: 16, sign: 14, text: 28, options: 6, items: 6, shapes: 20, cells: 100, say: 110, steps: 8,
  // A diagram walks up to 8 parts (block 2 plan, C2), and the name of a part with no entry has at most 16 characters: the stepper shows no name.
  // Stage 7b (R3): a name that the model gives has at most 20 characters, so that "intestino delgado" or "rechte Herzkammer" fits. The kit
  // writes it on one line in the name chip of its part (stage A, K3), and a chip of 20 wide letters fits the width of the picture.
  parts: 8, part: 20 };
/**
 * The walk of each listener of the Settings choice «Кто слушает» (the telling plan of 2026-12-02, T5): the most steps of a steps control and the
 * most characters of a narration line. A small child gets more and shorter steps, and an adult fewer and longer ones. The host gives the key of
 * the listener with each compile of a new screen (compileStep listener), and build.js writes the caps into the host line of a screen call.
 * The longer telling of 2026-12-04: a child line has the sentences of its listener (sentences), and a small child never fewer than least. The
 * caps of a child line are the caps that the accepted examples of the owner were told (their longest line had 225 characters).
 */
export const WALKS = { child4: { steps: 8, say: 420, sentences: 4, least: 3, questions: 1, repeat: true }, child7: { steps: 7, say: 340, sentences: 3, questions: 1, repeat: true }, teen: { steps: 6, say: 125 }, adult: { steps: 6, say: 140 } };
/**
 * A sign as the host shows it: never an emoji (C5). A sign with an emoji gives "", so the caller puts the number of the item or the first
 * letter of the name in its place. A word, a number, or a symbol such as "∅" stays.
 */
export const plainSign = (text) => (/\p{Extended_Pictographic}|\p{Regional_Indicator}|\u20E3|\uFE0F/u.test(text) ? "" : text.trim());
/** The common color names that the kit takes with no call, by their small letters: the template check had one repair for a color name. */
export const COLOR_NAMES = { red: "#dc2626", orange: "#ea580c", yellow: "#facc15", green: "#16a34a", blue: "#2563eb", purple: "#9333ea", violet: "#7c3aed", pink: "#db2777",
  brown: "#a16207", gray: "#64748b", grey: "#64748b", cyan: "#0891b2", teal: "#0d9488", indigo: "#4f46e5", amber: "#d97706", graphite: "#4b5563", black: "ink", white: "surface" };
const PALETTES = ["teal", "green", "blue", "amber", "orange", "red", "pink", "purple", "indigo", "brown", "graphite"];
const NAMED_COLOR = new RegExp(`^(${Object.keys(COLOR_NAMES).join("|")})([+-][123])?(?:@(\\d{1,2}|100))?$`);
/**
 * A color name (COLOR_NAMES, each name of palette= too) in any case, with a tone step and an alpha as for a role, such as "red+2", "orange-1",
 * or "red@40", as a color of the kit, else null (fix list 3, H1). A name is a fixed hex, so "red" is red in each palette and in both themes, and
 * the kit mixes its tone as for the hex roles (draw.js toneColor). black and white stay the roles ink and surface.
 */
export function namedColor(text) {
  const [, name, step = "", alpha = "100"] = NAMED_COLOR.exec(String(text).toLowerCase()) ?? [];
  if (!name) return null;
  return toneColor(COLOR_NAMES[name], step, Number(alpha));
}
/**
 * A color with a tone step ("+1" to "+3", "-1" to "-3", or "") and an alpha in percent: a hex color mixed as draw.js colorOf mixes a tone of a
 * hex role, and a role as its tone text, such as "ink+1@40". It reuses colorOf with a role of that color, so the run-time keeps one mix.
 */
export const toneColor = (base, step, alpha) => colorOf(`ink${step}@${alpha}`, { ink: base });
/** The place of the color among the arguments of a shape kind (kinds.js), or undefined for a library line, which names its color. */
const colorAt = (name) => (Object.hasOwn(KINDS, name) ? KINDS[name].args.length : undefined);
/**
 * The drawing of each template, fixed from the first line: the picture has its final size before its first part. It is square (stage 6, L3):
 * on a phone the picture fills the width and grows into the empty zone under the app, and the fold keeps it in its column.
 */
export const WIDTH = 300;
export const HEIGHT = 300;

export const isText = (node) => node?.k === "lit" && typeof node.v === "string";
/** A number in the line, also a negative one, else undefined. */
export const numberOf = (node) => (node?.k === "lit" && typeof node.v === "number" ? node.v : node?.k === "un" && node.op === "-" && typeof node.arg?.v === "number" ? -node.arg.v : undefined);
/** Each node of a tree for which test is true. */
export const nodesIn = (node, test) => (!node || typeof node !== "object" ? [] : [...(test(node) ? [node] : []), ...Object.values(node).flatMap((inner) => nodesIn(inner, test))]);

/** The factor of the cap of a text inside the picture (BUDGET). */
export const INSIDE = 1.25;
/** The fault of a text of a line: a text in quotes, or a formula of texts where formula is true, with no text past floor(factor × cap). */
export function textFault(what, node, cap, formula = false, factor = 1) {
  if (!node || (!formula && !isText(node))) return `${what} is a text in quotes`;
  if (isText(node) && !node.v.trim()) return `${what} is empty`;
  const long = nodesIn(node, isText).find((text) => [...text.v].length > Math.floor(cap * factor));
  return long ? `${what} has ${[...long.v].length} characters, and its cap is ${cap}. Write it shorter` : null;
}
/** The most options of a choice whose options have the cap BUDGET.fewOption, else BUDGET.option (optionFault). */
export const FEW_OPTIONS = 4;
/**
 * The cap of each option of a choice, or each step of a steps control, of count items (fix list 3, H3, and fix list 5, L2). A steps control is
 * a choice on the stage. A choice of 2 to 4 has the cap BUDGET.fewOption: by the widths of the labels, two options fit one row on the phone,
 * and three or four wrap into two rows of whole cells (the fit gate holds scene-caps4 and steps-caps4). 5 or 6 keep BUDGET.option. A label
 * is never cut: a line of the scene compares $/v with it.
 */
export const optionCap = (count) => (count <= FEW_OPTIONS ? BUDGET.fewOption : BUDGET.option);
/** The hint of a fault of labels from BUDGET.option to BUDGET.fewOption long in a list of more than FEW_OPTIONS. */
const fewer = (count, lengths, word) => (count > FEW_OPTIONS && lengths.every((length) => length <= BUDGET.fewOption) ? `, or keep at most ${FEW_OPTIONS} ${word}s: their cap is ${BUDGET.fewOption}` : "");
/** The fault of one label of a list of count labels, such as an item label of items, which is an option of its choice. */
export function optionFault(what, node, count, word = "option") {
  const fault = textFault(what, node, optionCap(count));
  return fault && isText(node) && [...node.v].length > optionCap(count) ? fault + fewer(count, [[...node.v].length], word) : fault;
}
/** "1", "1 and 2", or "1, 2, and 3". */
const listed = (values) => (values.length < 3 ? values.join(" and ") : `${values.slice(0, -1).join(", ")}, and ${values.at(-1)}`);
/**
 * One fault for the labels of one line, such as the options of a choice (fix list 5, L1): it names each label over its cap with its number and
 * its length, so one repair can correct each of them. A label that is no text in quotes, or an empty one, is the fault. Null with no fault.
 */
export function labelsFault(word, labels, cap, hint = () => "") {
  const wrong = labels.map((label, index) => (isText(label) && label.v.trim() ? null : textFault(`${word} ${index + 1}`, label, cap))).find(Boolean);
  if (wrong) return wrong;
  const over = labels.map((label, index) => [index + 1, [...label.v].length]).filter(([, length]) => length > cap), lengths = over.map(([, length]) => length);
  if (!over.length) return null;
  const tail = hint(lengths);
  if (over.length === 1) return `${word} ${over[0][0]} has ${over[0][1]} characters, and its cap is ${cap}. Write it shorter${tail}`;
  const same = lengths.every((length) => length === lengths[0]);
  return `${word}s ${listed(over.map(([number, length]) => (same ? number : `${number} (${length} characters)`)))} ${same ? `have ${lengths[0]} characters, and their cap is` : "are over their cap of"} ${cap}. Write each one shorter${tail}`;
}
/** The fault of the options of a choice or the steps of a steps control: each label over the cap of their number (optionCap), in one text. */
export const optionsFault = (word, options) => labelsFault(word, options, optionCap(options.length), (lengths) => fewer(options.length, lengths, word));

/** A sentence end: . ! ? or …, or 。！？ of Chinese and Japanese, with the closing quote marks and brackets after it. */
export const SENTENCE_END = /[.!?…。！？]["'»”’)\]}」』）]*$/u;
/**
 * A text past its cap cut after its last whole sentence inside the cap, or the text itself when it fits or no sentence ends inside the cap.
 * A sentence end counts only before a space, so 3.5 ends no sentence, except 。！？, which no space follows. The space after the cut goes.
 */
export function cut(text, cap) {
  const chars = [...text];
  for (let end = chars.length > cap ? cap : 0; end > 0; end--) {
    const head = chars.slice(0, end).join(""), mark = SENTENCE_END.exec(head)?.[0];
    if (mark && (/\s/u.test(chars[end]) || /[。！？]/u.test(mark))) return head;
  }
  return text;
}
/** The count of the sentences of a text: each sentence end before a space or at the end, as cut reads one. */
export const sentenceCount = (text) => [...text].filter((_, index, chars) => SENTENCE_END.test(chars.slice(0, index + 1).join("")) && (index + 1 === chars.length || /\s/u.test(chars[index + 1]))).length;
/** The node with each text in it given again by map. */
const textsMapped = (node, map) => (!node || typeof node !== "object" ? node : isText(node) ? map(node)
  : Array.isArray(node) ? node.map((inner) => textsMapped(inner, map)) : Object.fromEntries(Object.entries(node).map(([key, inner]) => [key, textsMapped(inner, map)])));
/** The node with each text in it cut to cap (cut), such as a caption: each text of a formula is cut by itself. */
export const cutTexts = (node, cap) => textsMapped(node, (text) => ({ ...text, v: cut(text.v, cap) }));
/**
 * The call with each text of its argument at cut to cap (cut), such as an item text or a card text of a data form. The same tree when no
 * text changes.
 */
export function cutLong(tree, at, cap) {
  const long = tree.args[at], short = long && cutTexts(long, cap);
  return !long || show(short) === show(long) ? tree : { ...tree, args: tree.args.map((arg, index) => (index === at ? short : arg)) };
}

/**
 * The fault of the first line. head lists the named arguments of a template beyond lang= and palette=, such as [{name: "kind", values: ["bar",
 * "line"]}] of chart: the value of each one is one of its values, or a text in quotes for {text: true}, which its line table cuts to its cap.
 * Each one is optional. cutTitle is true for a template whose fill cuts a long title with "…" (plot), so a long title is no fault there.
 */
export function headFault(tree, word, head = [], cutTitle = false) {
  const extra = head.map((spec) => spec.name), [title, ...more] = tree.args ?? [], { lang, palette, ...other } = tree.named ?? {};
  if (tree.k !== "call" || more.length || Object.keys(other).some((name) => !extra.includes(name))) {
    return `the first line is ${word}(TITLE, lang=CODE, palette=NAME${extra.map((name) => `, ${name}=…`).join("")}), and palette= is optional`;
  }
  if (!(isText(lang) && /^[a-z]{2}$/.test(lang.v))) return 'lang= is the two-letter code of the language of the request, such as "en"';
  if (palette && !(isText(palette) && PALETTES.includes(palette.v))) return `palette= is one of ${PALETTES.join(", ")}, and ${show(palette)} is not one`;
  const named = head.map((spec) => [spec, other[spec.name]]).filter(([, node]) => node), wrong = named.find(([spec, node]) => (spec.text ? !isText(node) || !node.v.trim() : !(isText(node) && spec.values.includes(node.v))));
  return textFault("the title", title, cutTitle ? Infinity : BUDGET.title)
    ?? (wrong ? (wrong[0].text ? `${wrong[0].name}= is a text in quotes` : `${wrong[0].name}= is ${wrong[0].values.map((value) => JSON.stringify(value)).join(" or ")}, and ${show(wrong[1])} is not one`) : null);
}

/** The form of a value in the forms of a line entry: a list of argument kinds, a function that checks the value, or null for no call of a form. */
export const formOf = (entry, tree) => (tree?.k === "call" && Object.hasOwn(entry.forms ?? {}, tree.name) ? entry.forms[tree.name] : null);
/** Whether a node fits an argument kind before its caps: a number (with is, that number), a whole number, a word (a text in quotes), or a list. */
const fits = (spec, node) => (!node ? Boolean(spec.optional) : spec.type === "number" ? numberOf(node) !== undefined && (spec.is === undefined || numberOf(node) === spec.is)
  : spec.type === "whole" ? numberOf(node) !== undefined : spec.type === "word" ? isText(node) : spec.type === "list" ? node.k === "list" : true);
/**
 * The fault of a value by the forms of its line entry (kit/README.md, section "Ready plans"): entry.form for a value that is no call of a form,
 * the fault of a form that is a function, else the first fault of the arguments. The count and the kinds of the arguments come first, then a
 * whole number out of its range, a list past its counts or with a label past its cap (optionsFault), and a text past its cap (textFault).
 */
export function formFault(entry, tree) {
  const form = formOf(entry, tree), args = tree.args ?? [];
  if (typeof form === "function") return form(tree);
  if (!form || Object.keys(tree.named).length || args.length > form.length || form.some((spec, index) => !fits(spec, args[index]))) return entry.form;
  const given = (type) => form.map((spec, index) => [spec, args[index]]).filter(([spec, node]) => spec.type === type && node);
  for (const [spec, node] of given("whole")) {
    const value = numberOf(node);
    if (!(Number.isInteger(value) && value >= spec.least && value <= spec.most)) return `${spec.what} is a whole number from ${spec.least} to ${spec.most}, and ${show(node)} is not one`;
  }
  for (const [spec, { items }] of given("list")) {
    if (items.length > spec.most) return `the ${spec.what} has ${items.length} ${spec.word}s, and its cap is ${spec.most}. Keep the ones that matter most`;
    if (items.length < spec.least) return `a ${spec.what} needs at least ${spec.least} ${spec.word}s`;
    const fault = optionsFault(spec.word, items);
    if (fault) return fault;
  }
  return given("text").map(([spec, node]) => textFault(spec.what, node, spec.cap, spec.formula, spec.inside ? INSIDE : 1)).find(Boolean) ?? null;
}
/** The tree of a line with each long text of its form cut to its cap (cutLong), then with the cut of its entry, such as the cut of a label. */
export function cutOf(entry, tree) {
  const form = formOf(entry, tree), short = Array.isArray(form) ? form.reduce((one, spec, index) => (spec.long ? cutLong(one, index, spec.cap) : one), tree) : tree;
  return entry.cut ? entry.cut(short) : short;
}

// The lines and the arguments that most line tables share.

/** The value of the control, which a line reads as $/v. */
export const CONTROL_VALUE = { name: "v", what: "the value of the control" };
/** The control line: the line $/v = VALUE stands for it, it sets $/v, a new one goes after the first line, and it owns the faults of need v. */
export const CONTROL_LINE = { name: "control", held: true, sets: "v", merge: 1, owner: "v" };
export const CONTROL_LABEL = { slot: "label", type: "text", what: "the label", cap: BUDGET.control };
/**
 * The caption line caption = TEXT of an explain screen (stage A, K1): one or two short sentences under the controls, a text in quotes or a
 * formula of texts that reads $/v. The kit cuts each text past BUDGET.caption after its last whole sentence, so only a long text with no
 * sentence end inside the cap is a fault. It holds the text of a frame, and it owns the faults of need caption.
 */
export const CAPTION = { name: "caption", slot: "caption", holds: "card", owner: "caption", cut: (tree) => cutTexts(tree, BUDGET.caption),
  fault: (tree) => textFault("the caption", tree, BUDGET.caption, true) };
/** The narration lines: say for one sentence, and say1 to sayN for the steps of a walk. They draw nothing, so they have no fault. */
export const NARRATION = { name: "say", narration: true };
/** The sentence of a kept narration line (template.js keeps it as say = "<JSON string>") as a text in quotes of the app file, else null. */
export const narrationText = (line) => (line?.tree ? line.raw.slice(line.raw.indexOf("=") + 1).trim() : null);

/** The values of a color: the color, or each value of a choice (test ? a : b, or if(test, a, b)), as choices in parts.js reads them. map gives each value again. */
const colorValues = (node, map) => node?.k === "if" ? { ...node, yes: colorValues(node.yes, map), no: colorValues(node.no, map) }
  : node?.k === "call" && node.name === "if" && node.args.length === 3 ? { ...node, args: [node.args[0], ...node.args.slice(1).map((value) => colorValues(value, map))] } : map(node);
/** A color node with each color name (namedColor) of its values as the kit's color: a text that a choice compares stays a text. */
export const namedColors = (node) => colorValues(node, (one) => (isText(one) && namedColor(one.v) ? { k: "lit", v: namedColor(one.v) } : one));
/** A shape with each color name of its color and of gradient= as the kit's color (namedColors). A text of a text shape stays a text. */
export function colored(tree) {
  const at = colorAt(tree.name), named = tree.named.gradient ? { ...tree.named, gradient: namedColors(tree.named.gradient) } : tree.named;
  return { ...tree, args: tree.args.map((arg, index) => (index === at ? namedColors(arg) : arg)), named };
}
export const colorFault = (tree) => {
  const values = [];
  if (colorAt(tree.name) !== undefined) colorValues(tree.args[colorAt(tree.name)], (node) => values.push(node));
  if (tree.named.gradient) colorValues(tree.named.gradient, (node) => values.push(node));
  const wrong = values.find((node) => isText(node) && !isColor(node.v));
  return wrong ? `the color ${show(wrong)} is not a color of the kit. Use one of ${Object.keys(TONES).join(", ")}, a tone of one such as "water+1" or "accent-1@50", one of ${Object.keys(COLOR_NAMES).join(", ")}, or a hex such as "#336699"` : null;
};
