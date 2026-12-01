// The line table of the ready plan plot.plan of the data family (brief-plot B, the science questions of 2026-11-30): values on two number axes.
// 1 to 3 series, each a line of points, dots with no line (a scatter), or a curve of a formula in x that the kit samples, up to 6 notes at
// points, and a card. The native plot draws both axes with round ticks, a legend for 2 or 3 series, and the notes (NativePlot.kt).
//
//   plot("Число параметров", lang="ru", x="Год", y="Параметры", scale="log")
//   s1 = line("Модели", [[2018, 110000000], [2019, 1500000000]])
//   s2 = dots("Рост и вес", [[150, 45], [180, 80]])
//   s3 = curve("Синус", sin(x), 0, 360)
//   n1 = note(2019, 1500000000, "GPT-2")

import { show } from "../src/dsl.js";
import { PLAIN } from "../src/core.js";
import { BUDGET, NARRATION, isText, nodesIn, numberOf } from "../src/form-base.js";
import { DATA_BUDGET, SOURCE_LINE, cardLine, checkSource, cutLabel, dataFill } from "../src/form-data.js";

/** The caps of a plot: series, points of a line or dots, samples of a curve, notes, and the characters of an axis title. */
// A series name has its own cap: the legend wraps, so a name of two words stays whole (the cut legend of the text check).
export const PLOT_BUDGET = { series: 3, points: 40, samples: 48, notes: 6, axis: 24, legend: 32 };
/** The functions of the plan language that a curve takes: sin and cos take degrees, as everywhere in the plan language. */
const CURVE_FUNCTIONS = ["pow", "sqrt", "exp", "ln", "log10", "sin", "cos", "abs", "min", "max", "round", "floor", "ceil", "clamp"];
const CURVE_FORM = `the formula of a curve uses x, pi, numbers, + - * /, and ${CURVE_FUNCTIONS.join(", ")}, such as pow(x, 2) or 2 * pi * sqrt(x / 9.81)`;

/** The plan language reads "A / x" and "A / pi" as the field x or pi of A (dsl.js). In the formula of a curve it is a division. */
const divided = (node) => node.k === "field" && ["x", "pi"].includes(node.name);
/** True for a node of the formula of a curve. */
const curveNode = (node) => (node.k === "lit" && typeof node.v === "number") || (node.k === "ref" && ["x", "pi"].includes(node.name))
  || (node.k === "un" && node.op === "-") || (node.k === "bin" && "+-*/%".includes(node.op)) || divided(node)
  || (node.k === "call" && CURVE_FUNCTIONS.includes(node.name) && !Object.keys(node.named).length);
/** The value of the formula of a curve at x. */
function curveValue(node, x) {
  if (node.k === "lit") return node.v;
  if (node.k === "ref") return node.name === "x" ? x : Math.PI;
  if (node.k === "un") return -curveValue(node.arg, x);
  if (divided(node)) return curveValue(node.of, x) / (node.name === "x" ? x : Math.PI);
  if (node.k === "call") return PLAIN[node.name](...node.args.map((arg) => curveValue(arg, x)));
  const [a, b] = [curveValue(node.left, x), curveValue(node.right, x)];
  return { "+": a + b, "-": a - b, "*": a * b, "/": a / b, "%": a % b }[node.op];
}
/**
 * The points of a curve from FROM to TO: PLOT_BUDGET.samples points at equal steps, or at equal ratios on a log x axis. A value that is not
 * finite is left out. Each value keeps 6 significant digits, so the line of the plan stays short.
 */
export function curvePoints(tree, logX = false) {
  const [, formula, from, to] = tree.args, [low, high] = [numberOf(from), numberOf(to)], last = PLOT_BUDGET.samples - 1;
  return [...Array(PLOT_BUDGET.samples).keys()].map((index) => {
    const x = logX && low > 0 ? low * (high / low) ** (index / last) : low + ((high - low) * index) / last, y = curveValue(formula, x);
    return [Number(x.toPrecision(6)), Number.isFinite(y) ? Number(y.toPrecision(6)) : null];
  }).filter(([, y]) => y !== null);
}

/** The fault of a series line: line(NAME, [[X, Y], …]), dots(NAME, [[X, Y], …]), or curve(NAME, EXPR, FROM, TO). */
function seriesFault(tree) {
  const form = "a series is line(NAME, [[X, Y], …]), dots(NAME, [[X, Y], …]), or curve(NAME, FORMULA, FROM, TO)";
  if (tree.k !== "call" || !["line", "dots", "curve"].includes(tree.name) || Object.keys(tree.named).length) return form;
  if (!isText(tree.args[0]) || !tree.args[0].v.trim()) return "the name of a series is a text in quotes";
  if (tree.name === "curve") {
    if (tree.args.length !== 4 || !Number.isFinite(numberOf(tree.args[2])) || !Number.isFinite(numberOf(tree.args[3]))) return "a curve is curve(NAME, FORMULA, FROM, TO): FROM and TO are numbers";
    if (!(numberOf(tree.args[2]) < numberOf(tree.args[3]))) return "FROM of a curve is smaller than TO";
    if (nodesIn(tree.args[1], (node) => typeof node.k === "string" && !curveNode(node)).length) return CURVE_FORM;
    return curvePoints(tree).length < 2 ? `the formula of the curve has no value from ${show(tree.args[2])} to ${show(tree.args[3])}` : null;
  }
  const points = tree.args[1];
  if (tree.args.length !== 2 || points?.k !== "list") return form;
  if (points.items.length < 2 || points.items.length > PLOT_BUDGET.points) return `a series has 2 to ${PLOT_BUDGET.points} points, and this one has ${points.items.length}. ${points.items.length > PLOT_BUDGET.points ? "Keep every second point" : "Give more points"}`;
  const wrong = points.items.findIndex((pair) => pair.k !== "list" || pair.items.length !== 2 || pair.items.some((value) => !Number.isFinite(numberOf(value))));
  if (wrong >= 0) return `point ${wrong + 1} is [X, Y]: two numbers with no quotes and no unit`;
  const xs = points.items.map((pair) => numberOf(pair.items[0])), back = xs.findIndex((x, index) => index > 0 && x <= xs[index - 1]);
  return tree.name === "line" && back > 0 ? `the points of a line go by X from the smallest, and point ${back + 1} has X ${xs[back]} after ${xs[back - 1]}` : null;
}
/** The fault of a note line: note(X, Y, TEXT). A long text is cut. */
function noteFault(tree) {
  if (tree.k !== "call" || tree.name !== "note" || tree.args.length !== 3 || Object.keys(tree.named).length) return "a note is note(X, Y, TEXT)";
  if (tree.args.slice(0, 2).some((value) => !Number.isFinite(numberOf(value)))) return "X and Y of a note are numbers with no quotes";
  return isText(tree.args[2]) && tree.args[2].v.trim() ? null : "the text of a note is a text in quotes";
}
/** The tree with its text at index at cut to cap with "…". */
const cutAt = (tree, at, cap) => (tree.k === "call" && isText(tree.args[at]) ? { ...tree, args: tree.args.map((arg, index) => (index === at ? { ...arg, v: cutLabel(arg.v, cap) } : arg)) } : tree);

const text = (value) => show({ k: "lit", v: value });
/** The line Plot(TITLE, SERIES, NOTES, …) of the plot: each curve sampled, each text cut to its cap, and the first line's axes and scales. */
function plotLine(head, parts) {
  const named = (name) => head.named[name]?.v, logX = named("xscale") === "log";
  const series = parts.filter((part) => /^s\d$/.test(part.name)).map(({ tree }) => {
    const points = tree.name === "curve" ? curvePoints(tree, logX) : tree.args[1].items.map((pair) => pair.items.map(numberOf));
    return `{kind: ${text(tree.name)}, text: ${text(tree.args[0].v)}, points: [${points.map(([x, y]) => `[${x}, ${y}]`).join(", ")}]}`;
  });
  const notes = parts.filter((part) => /^n\d$/.test(part.name)).map(({ tree: { args: [x, y, note] } }) => `{x: ${numberOf(x)}, y: ${numberOf(y)}, text: ${text(note.v)}}`);
  const axis = (name) => text(cutLabel(named(name) ?? "", PLOT_BUDGET.axis));
  return series.length ? `Plot({type: "plot", text: ${text(cutLabel(head.args[0].v, BUDGET.title))}, xTitle: ${axis("x")}, yTitle: ${axis("y")}, xScale: ${text(named("xscale") ?? "linear")}, `
    + `yScale: ${text(named("scale") ?? "linear")}, lang: ${show(head.named.lang)}, series: [${series.join(", ")}], notes: [${notes.join(", ")}]})` : null;
}

export const PLOT = {
  word: "plot",
  family: "data",
  head: [{ name: "x", text: true }, { name: "y", text: true }, { name: "scale", values: ["log"] }, { name: "xscale", values: ["log"] }],
  cutTitle: true,
  text: `s1 to s${PLOT_BUDGET.series} (1 to ${PLOT_BUDGET.series} series), n1 to n${PLOT_BUDGET.notes} (at most ${PLOT_BUDGET.notes} notes), and card`,
  values: [],
  whole: { line: "s", count: 1, fault: "plot: the form needs 1 series with no fault" },
  lines: [{ name: "s", count: PLOT_BUDGET.series, part: true, fault: seriesFault, cut: (tree) => cutAt(tree, 0, PLOT_BUDGET.legend) },
    { name: "n", count: PLOT_BUDGET.notes, part: true, fault: noteFault, cut: (tree) => cutAt(tree, 2, DATA_BUDGET.label) },
    cardLine("plot"), SOURCE_LINE, NARRATION],
  check: checkSource,
  // The title of the app is the cut title too (cutTitle).
  fill: (context) => ({ ...dataFill((head, parts) => plotLine(head, parts))(context), title: text(cutLabel(context.head.args[0].v, BUDGET.title)) }),
};
