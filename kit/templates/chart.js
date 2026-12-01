// The line table of the ready plan chart.plan of the data family (block 2 plan, D4): 2 to 8 points with a label and a number each, as bars or
// a line, one marked point, and a card with the caption. The native chart shows a label and a value at each point (ToolUiCatalog).

import { show } from "../src/dsl.js";
import { CONTROL_VALUE, NARRATION, isText, numberOf } from "../src/form-base.js";
import { DATA_BUDGET, cardLine, SOURCE_LINE, checkSource, contextFaults, cutLabels, dataFill, markLine, markStart } from "../src/form-data.js";

function partFault(tree) {
  if (tree.k !== "call" || tree.name !== "point" || tree.args.length !== 2 || Object.keys(tree.named).length) return "a point is point(LABEL, NUMBER)";
  if (!isText(tree.args[0]) || !tree.args[0].v.trim()) return "the label is a text in quotes";
  return !Number.isFinite(numberOf(tree.args[1])) ? "the value of a point is a number with no quotes and no unit, such as 88" : null;
}

/** The cap of a point label: the mark and the label of the point are cut the same way, so the mark names the point. */
const LABEL = DATA_BUDGET.pointLabel;

export const CHART = {
  word: "chart",
  family: "data",
  head: [{ name: "kind", values: ["bar", "line"] }, { name: "scale", values: ["log"] }],
  text: "control, p1 to p8 (at most 8 points), and card",
  values: [CONTROL_VALUE],
  whole: { line: "p", count: 2, fault: "chart: the form needs 2 points with no fault" },
  lines: [markLine(), { name: "p", count: DATA_BUDGET.points, part: true, fault: partFault, cut: (tree) => cutLabels(tree, tree.name === "point" ? [0] : [], -1, LABEL) },
    cardLine("chart"), SOURCE_LINE, NARRATION],
  context: (lines) => contextFaults(lines, lines.filter((line) => line.tree?.name === "point").map((line) => line.tree.args[0].v), undefined, [], LABEL),
  start: ({ call }) => markStart(call, LABEL),
  check: checkSource,
  fill: dataFill((head, parts) => {
    // The host draws the values of data= (run.js chart). The state field of the values holds them within 2^53 (rows.js cast).
    const values = parts.map(({ tree: { args: [, value] } }) => numberOf(value)), labels = parts.map(({ tree: { args: [label] } }, index) => `{label: ${show(label)}, value: ${values[index]}}`);
    const scale = head.named.scale ? `, scale: ${show(head.named.scale)}` : "";
    return labels.length ? `Chart([${labels.join(", ")}], $label, $value, label=${show(head.args[0])}, kind=${show(head.named.kind ?? { k: "lit", v: "bar" })}, bind=$/v, `
      + `data={lang: ${show(head.named.lang)}${scale}, series: [{text: ${show(head.args[0])}, values: [${values.join(", ")}]}]})` : null;
  }, LABEL),
};
