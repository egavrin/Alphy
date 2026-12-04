// What the line tables of the data family use (docs/superpowers/plans/2026-11-22-block-2-forms-library-motion.md, stage 5): compare, table,
// chart, and nodata. Their call starts after the routing call, with the section "Template data" of prompt.md. A data form shows its rows or
// points in a native table or chart, and the marked row or point is the value $/v: a tap on a row or a point moves it (decision 2). The host
// check of decision 3 (checkSource, template.js checkData) compares each number of a searched form with the source excerpts.

import { show } from "./dsl.js";
import { CONTROL_LINE, SENTENCE_END, isText, labelsFault, numberOf } from "./form-base.js";
/**
 * The caps of the data forms, in characters and items. A label (a row label, a thing name, a column head, a point label) past its cap is cut
 * with "…", because a cut label keeps its meaning. A value past its cap is a fault, because a cut number is a wrong number. A card text past
 * its cap is cut after its last whole sentence inside the cap (form-base.js cut).
 */
export const DATA_BUDGET = { things: 3, compareRows: 6, columns: 4, tableRows: 12, visibleRows: 8, points: 8, label: 16, value: 12, sign: 4, nodataSentences: 2,
  cardTitle: 32, cardText: 140, pointLabel: 32, rowLabel: 32 };
// A point label has its own larger cap: the host places it and shortens it at a word only when a narrow screen has no room (DataTextPlace.kt).
// A row label of a comparison has one too: it takes the whole width of its row, and the host wraps it to a second line (NativeCompare).
const CARD_TITLE = { slot: "cardTitle", type: "text", what: "the card title", cap: DATA_BUDGET.cardTitle, formula: true };
/** The card text: the kit cuts a long one after its last whole sentence inside the cap. */
const CARD_TEXT = { slot: "cardText", type: "text", what: "the card text", cap: DATA_BUDGET.cardText, formula: true, long: true };
/** The card line card(TITLE, TEXT) of the data form word: it holds the card of a frame, and it owns the faults of need card. */
export const cardLine = (word) => ({ name: "card", holds: "card", owner: "card", form: `the card of ${word} is card(TITLE, TEXT)`, forms: { card: [CARD_TITLE, CARD_TEXT] } });

/**
 * A label past cap cut after its last whole word inside cap - 1 characters, with "…" (the text check of the host). A label is never cut
 * inside a word (stage S4 of docs/superpowers/plans/2026-12-01-system-fixes.md): a first word longer than the cap stays whole, past the cap.
 */
export function cutLabel(text, cap = DATA_BUDGET.label) {
  const chars = [...text];
  if (chars.length <= cap) return text;
  const head = chars.slice(0, cap - 1).join(""), end = chars[cap - 1] === " " ? head.length : head.lastIndexOf(" ");
  if (end > 0) return head.slice(0, end).trimEnd() + "…";
  const first = text.trimStart().split(/\s+/u)[0];
  return first === text.trim() ? first : first + "…";
}
/** The node of a label cut to cap, or the node itself. */
const cutNode = (node, cap) => (isText(node) ? { ...node, v: cutLabel(node.v, cap) } : node);
/** The tree of a call with the labels at the indexes of at cut to cap, and each text of the list at index list cut too (a head). */
export function cutLabels(tree, at, list, cap = DATA_BUDGET.label) {
  if (tree.k !== "call") return tree;
  return { ...tree, args: tree.args.map((arg, index) => (at.includes(index) ? cutNode(arg, cap) : index === list && arg?.k === "list" ? { ...arg, items: arg.items.map((item) => cutNode(item, cap)) } : arg)) };
}

/** The text of a value of a cell: a text in quotes as it is, or a number. Undefined for each other node. */
export const cellText = (node) => (isText(node) ? node.v : numberOf(node) !== undefined ? String(numberOf(node)) : undefined);

/** The languages whose decimal mark is a comma (core.js SIGNS), and the words of 10^6, 10^9, and 10^12 of the languages that have them. */
const COMMA = new Set(["de", "es", "it", "pt", "tr", "ru", "fr", "pl", "uk"]);
const WORDS = { ru: ["млн", "млрд", "трлн"], en: ["million", "billion", "trillion"] };
const SUPER = "⁰¹²³⁴⁵⁶⁷⁸⁹";
/**
 * A number of a data part as a person reads it (brief-plot A2), never in the exponent form with "E". The host has the same function
 * (NativePlot.kt dataNumber), and both read the case table kit/test/fixtures/data-numbers.json. A whole number under 10^6 is its digits, in
 * groups of three from 5 digits ("12 742"). From 10^6 to 10^15 it is 3 significant digits and the word of ru or en («1,08 млрд»), and each
 * other language gets its whole digits. Above that and below 10^-4 it is 2 significant digits times a power of ten («1,9·10²⁷»). Each other
 * number has at most 4 significant digits. The decimal mark follows the language.
 */
export function dataNumber(lang, x) {
  if (!Number.isFinite(x) || x === 0) return x === 0 ? "0" : String(x);
  const point = COMMA.has(lang) ? "," : ".", sign = x < 0 ? "-" : "", a = Math.abs(x);
  const plain = (value) => String(value).replace(".", point).replace(/^\d{5,}/, (whole) => whole.replace(/\B(?=(\d{3})+$)/g, " "));
  if (a >= 1e6 && a < 1e15 && !WORDS[lang]) return sign + plain(Math.round(a));
  if (a >= 1e6 && a < 1e15) {
    let step = Math.floor(Math.log10(a) / 3) - 2, shown = Number((a / Number(`1e${(step + 2) * 3}`)).toPrecision(3));
    if (shown >= 1000) { step++; shown = Number((shown / 1000).toPrecision(3)); }
    if (step < 3) return sign + plain(shown) + " " + WORDS[lang][step];
  }
  if (a >= 1e6 || a < 1e-4) {
    let power = Math.floor(Math.log10(a)), shown = Number((a / Number(`1e${power}`)).toPrecision(2));
    if (shown >= 10) { power++; shown = Number((shown / 10).toPrecision(2)); }
    return sign + plain(shown) + "·10" + [...String(power)].map((char) => (char === "-" ? "⁻" : SUPER[char])).join("");
  }
  return sign + plain(Number.isInteger(a) ? a : Number(a.toPrecision(4)));
}

/** The fault of a label: a text in quotes that is not empty. A long one is cut (cutLabels), so it has no fault. */
const labelFault = (what, node) => (!isText(node) ? `${what} is a text in quotes` : !node.v.trim() ? `${what} is empty` : null);

/** The fault of the line row(LABEL, [VALUE, …]): a label and 1 to max values, each a text in quotes of at most DATA_BUDGET.value characters or a number. */
export function rowFault(tree, max) {
  if (tree.k !== "call" || tree.name !== "row" || tree.args.length !== 2 || Object.keys(tree.named).length || tree.args[1]?.k !== "list") return "a row is row(LABEL, [VALUE, …])";
  const values = tree.args[1].items;
  if (!values.length || values.length > max) return `a row has 1 to ${max} values, and this one has ${values.length}`;
  const wrong = values.map((value, index) => (cellText(value) === undefined ? `value ${index + 1} is a text in quotes or a number` : !cellText(value).trim() ? `value ${index + 1} is empty` : null)).find(Boolean);
  // Each value over the cap in one fault (fix list 5, L1), a number by its text.
  return labelFault("the label", tree.args[0]) ?? wrong ?? labelsFault("value", values.map((value) => ({ k: "lit", v: cellText(value) })), DATA_BUDGET.value,
    () => ", such as with a unit in the label");
}

/** The fault of the control mark(ROW) of a form, or mark(ROW, COLUMN) when column is true. ROW and COLUMN name a row or a column of the form. */
export function markFault(tree, column = false) {
  const form = column ? "mark(ROW) or mark(ROW, COLUMN)" : "mark(LABEL)";
  if (tree.k !== "call" || tree.name !== "mark" || Object.keys(tree.named).length || !tree.args.length || tree.args.length > (column ? 2 : 1)) return `the control of this template is ${form}: it marks one row or point`;
  return tree.args.map((arg) => labelFault("the mark", arg)).find(Boolean) ?? null;
}

/**
 * The faults that need more than one line, as [name, message]: the mark must name a row (or a point) and a column of the form, and each row
 * needs one value for each column. labels are the labels that the mark can name, count is the count of values of each row, and columns are the
 * heads that a cell mark can name (the heads after the first one).
 */
export function contextFaults(lines, labels, count, columns = [], cap = DATA_BUDGET.label) {
  const out = [], mark = lines.find((line) => line.name === "control" && line.tree?.k === "call"), labelled = lines.filter((one) => one.tree && ["row", "point"].includes(one.tree.name));
  for (const line of labelled.filter((one) => one.tree.name === "row" && count !== undefined && one.tree.args[1].items.length !== count)) {
    out.push([line.name, `this row has ${line.tree.args[1].items.length} values, and the form has ${count} columns of values. Give each row one value for each column`]);
  }
  // The label of a row or a point is its id, and a tap or a spoken mark names it, so each one is different.
  labelled.forEach((line, index) => {
    const twin = labelled.slice(0, index).find((one) => one.tree.args[0].v === line.tree.args[0].v);
    if (twin) out.push([line.name, `the label ${show(line.tree.args[0])} is the label of ${twin.name} too. Each label is different`]);
  });
  const [row, column] = mark?.tree.args ?? [];
  if (row && !labels.includes(cutLabel(row.v, cap))) out.push(["control", `the mark ${show(row)} names no row. Name the label of one row, such as ${show({ k: "lit", v: labels[0] ?? "" })}`]);
  else if (column && !columns.includes(cutLabel(column.v))) out.push(["control", `the column ${show(column)} names no column of values. Name one of ${columns.map((text) => JSON.stringify(text)).join(", ")}`]);
  return out;
}

/** The control line mark(ROW) of a data form, or mark(ROW, COLUMN) when column is true (markFault). */
export const markLine = (column = false) => ({ ...CONTROL_LINE, fault: (tree) => markFault(tree, column) });
/** The host line source(SITE, TIME) of a searched form: two texts in quotes. */
export const SOURCE_LINE = { name: "source", form: "the source is source(SITE, TIME), and only the host writes it",
  forms: { source: [{ type: "text", what: "the site", cap: 100 }, { type: "text", what: "the time", cap: 100 }] } };

/**
 * The fill of a data form (template.js expandTemplate): main is the line of its table or chart from the first line, the parts, and the mark, or
 * null with no row or point yet. The ready plan shows the mark $/v and main only with main, the source only with a source line, and the
 * divider data_wait only when the screen shows nothing else.
 */
export const dataFill = (mainOf, cap = DATA_BUDGET.label) => ({ head, parts, call, line }) => {
  const main = mainOf?.(head, parts, call) ?? null, source = line("source")?.tree;
  const top = [main && "data_view", line("card") && "card_view", source && "data_source"].filter(Boolean);
  // The source line is one small muted line with a link icon (stage 5 look).
  return { main: main ?? undefined, mark: main ? show(markStart(call, cap)) : undefined, source: source && show({ k: "lit", v: `${source.args[0].v} · ${source.args[1].v}` }),
    top: (top.length ? top : ["data_wait"]).join(", "), wait: top.length ? undefined : "" };
};

/** A text that is a plain number, as a cell of a number has it (cellText): its figures, a point, and an exponent, with a sign. */
const PLAIN_NUMBER = /^[-−]?(?:\d+\.?\d*|\.\d+)(?:e[+-]?\d+)?$/i;
/**
 * The line Table(TITLE, COLUMNS, ROWS, $/v) of the table of a form, with column= for a marked cell (its index among the columns, from 0).
 * signs= makes the table a comparison: one sign for each thing, "" for none (stage 5 look).
 */
export function tableLine(head, columns, rows, column, signs) {
  const list = (items) => `[${items.map((text) => show({ k: "lit", v: text })).join(", ")}]`;
  // A value that is a whole number of 5 or more digits shows a thin space between groups of three ("12 742"). The file keeps the value.
  // Only a data form does this: in another app, such digits can be a code. The label of a row is its id, so it stays as written. A number in
  // the exponent form shows in the data number format («1,9·10²⁷»): no E on the screen (brief-plot A2).
  const lang = head.named.lang?.v, grouped = (text) => text.replace(/^([-−]?)(\d{5,})$/, (all, sign, digits) => sign + digits.replace(/\B(?=(\d{3})+$)/g, " "));
  const shown = ([label, ...values]) => [label, ...values.map((text) => (PLAIN_NUMBER.test(text) && /e/i.test(text) ? dataNumber(lang, Number(text.replace("−", "-"))) : grouped(text)))];
  return `Table(${show(head.args[0])}, ${list(columns)}, [${rows.map(shown).map(list).join(", ")}], $/v${column > 0 ? `, column=${column}` : ""}${signs ? `, signs=${list(signs)}` : ""})`;
}

/** The value that $/v keeps: the label of the marked row, or "" for no mark. */
export const markStart = (control, cap = DATA_BUDGET.label) => (control?.k === "call" && isText(control.args[0]) ? { k: "lit", v: cutLabel(control.args[0].v, cap) } : { k: "lit", v: "" });

/** The text cut to its first count sentences, or the text itself. */
export function sentences(text, count) {
  let seen = 0;
  for (let end = 1; end <= text.length; end++) {
    if (SENTENCE_END.test(text.slice(0, end)) && (end === text.length || /\s/u.test(text[end])) && ++seen === count) return text.slice(0, end);
  }
  return text;
}

// The host check of decision 3: each number of a data cell or of a point of a searched form is in the source excerpts.

/**
 * The numbers of a text by their digits: a decimal comma equals a decimal point, and a space or a comma between groups of three digits is
 * dropped, so "12 742", "12,742", and "12742" are one number, and "3,5" is 3.5. A score such as "2:1" is its two numbers. The sign is not read:
 * "−5" and "5" are one number. Each number is its value as a text, such as "3.5", so "3.50" and "3.5" are one number.
 */
export function numbersIn(text, scaled = false) {
  const out = [], figures = /\d+(?:[    ,]\d{3}(?!\d))*(?:[.,]\d+)?(?:e[+-]?\d+)?/giu;
  for (const match of String(text).matchAll(figures)) {
    const plain = match[0].replace(/[    ]/gu, "").replace(/,(?=\d{3}(?!\d))/gu, "").replace(",", ".");
    out.push(String(Number(plain)));
    // An excerpt that writes "1,5 млрд" holds 1500000000 too, the value that a plot writes on one axis.
    const rest = scaled ? String(text).slice(match.index + match[0].length) : "", word = SCALE.exec(rest)?.[1].toLowerCase(), letter = !word && LETTER.exec(rest)?.[1];
    if (word) out.push(String(Number(`${plain}e${SCALES.find(([start]) => word.startsWith(start))[1]}`)));
    if (letter) out.push(String(Number(`${plain}e${LETTERS[letter.toLowerCase()]}`)));
  }
  return out;
}
/** The words of a scale after a number of an excerpt, and the power of ten of each one by its start. */
const SCALE = /^[\s ]*(тыс|млн|млрд|трлн|миллион|миллиард|триллион|thousand|million|billion|trillion)/iu;
const SCALES = [["тыс", 3], ["млн", 6], ["млрд", 9], ["трлн", 12], ["миллион", 6], ["миллиард", 9], ["триллион", 12], ["thousand", 3], ["million", 6], ["billion", 9], ["trillion", 12]];
/**
 * A scale letter straight after a number of an excerpt, such as 340M, 1.5B, 1T, or 10k, with no letter or digit after it: "5 MB", "3 m", and
 * "2 Tesla" hold no scale. A table of model sizes wrote "340M", and the plot wrote 340000000 (live run of 2026-12-01).
 */
const LETTER = /^(k|K|M|B|T|bn|mn)(?![\p{L}\p{N}])/u;
const LETTERS = { k: 3, m: 6, b: 9, t: 12, bn: 9, mn: 6 };
/** A source mark of a reply, such as [1], [12], or [1, 2]: it is no value (fault 6 of the science questions). */
const SOURCE_MARK = /\[\d+(?:\s*[,–-]\s*\d+)*\]/gu;

/**
 * The values of the cells and points of a data form that the host check reads: no label, no head, and no column that only counts the rows.
 * A point of a plot series of the kind line or dots and a note give their X and Y. A curve has no value to check: a formula gives it.
 */
function checkedValues(read, span, known) {
  // An X from 1000 to 3000 with a fraction is a date inside a year, such as 2001.67 for «сентябрь 2001»: the check reads its year (addendum 2).
  // An X that an excerpt holds as written, such as 2015.9 of a source that read its points from a graph, stays as written.
  // A whole year inside the span of the years of the excerpts is a place on the axis, with no check: a source that writes "1959 to 2025" and
  // its values in their order writes no year between. Each Y stays checked.
  const year = (node) => {
    const x = numberOf(node), dated = x >= 1000 && x < 3000;
    if (dated && Number.isInteger(x) && span && x >= span[0] && x <= span[1]) return undefined;
    return dated && !Number.isInteger(x) && !known.has(String(x)) ? String(Math.floor(x)) : cellText(node);
  };
  const rows = read.lines.filter((line) => line.tree?.k === "call" && line.tree.name === "row").map((line) => line.tree.args[1].items.map(cellText));
  const points = read.lines.filter((line) => line.tree?.k === "call" && line.tree.name === "point").map((line) => cellText(line.tree.args[1]));
  const plotted = read.lines.filter((line) => line.tree?.k === "call" && ["line", "dots", "note"].includes(line.tree.name))
    .flatMap(({ tree }) => (tree.name === "note" ? [tree.args.slice(0, 2)] : tree.args[1].items.map((pair) => pair.items))).flatMap(([x, y]) => [year(x), cellText(y)]);
  // A column whose values are 1, 2, 3, … in the order of the rows is a rank that the model adds, not a data value.
  const width = Math.max(0, ...rows.map((row) => row.length));
  const rank = (index) => rows.length > 1 && rows.every((row, at) => numbersIn(row[index] ?? "").join() === String(at + 1));
  const cells = [...Array(width).keys()].filter((index) => !rank(index)).flatMap((index) => rows.map((row) => row[index] ?? ""));
  return [...cells, ...points, ...plotted].filter((text) => text !== undefined);
}

/**
 * The host check of a searched data form (block 2 plan, decision 3): {line} with the host line source = source(SITE, TIME) when each number of
 * a cell or a point is in the source excerpts, else {text, rejected}: the nodata file with the reason, and the value that no excerpt holds.
 * A source mark in a value is no number of it.
 */
export function checkSource(read, { excerpts, site, time }) {
  const known = new Set(numbersIn(excerpts, true)), years = [...known].map(Number).filter((year) => Number.isInteger(year) && year >= 1000 && year < 3000);
  const span = years.length > 1 ? [Math.min(...years), Math.max(...years)] : null;
  const rejected = checkedValues(read, span, known).find((value) => numbersIn(value.replace(SOURCE_MARK, "")).some((number) => !known.has(number)));
  if (rejected !== undefined) return { text: rejectFile(read.lines[0].tree, rejected), rejected };
  return { line: `source = source(${show({ k: "lit", v: site })}, ${show({ k: "lit", v: time })})` };
}

/** The words of the nodata card that the host check writes, by the language of the form. Each other language gets en. */
const REJECT = {
  ru: ["Нет точных данных", (value) => `Источники не подтверждают значение ${value}. Скажи «найди ещё раз» или спроси по-другому.`],
  en: ["No exact data", (value) => `The sources do not hold the value ${value}. Say «search again» or ask another way.`],
};
/** The nodata file of a form whose value is in no excerpt: the title of the form, the reason, and the same sentences for the voice. */
function rejectFile(head, value) {
  const [title, reason] = REJECT[head.named.lang?.v] ?? REJECT.en, text = reason(value);
  const palette = head.named.palette ? `, palette=${show(head.named.palette)}` : "";
  return `nodata(${show(head.args[0])}, lang=${show(head.named.lang ?? { k: "lit", v: "en" })}${palette})\ncard = card(${show({ k: "lit", v: title })}, ${show({ k: "lit", v: text })})\nsay = ${JSON.stringify(text)}\n`;
}
