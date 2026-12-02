// The line table of the ready plan picture.plan (docs/superpowers/specs/2026-11-30-svg-pictures-design.md, section 4): a picture that the model
// writes as an SVG block, one element on each line, which the reader of the kit (svg.js) turns into the drawing commands of the app. A steps
// control shows a group <g data-step="K"> at step K only and a group <g data-from="K"> from step K on. A caption, or the narration of the steps.
//
//   picture("Как работает фен", lang="ru")
//   control = steps("Этап", ["Воздух", "Нагрев", "Поток"], "Нагрев")
//   <svg viewBox="0 0 300 300">
//   <desc>…</desc>
//   …one element on each line…
//   </svg>
//   say1 = "…"

import { BUDGET, CAPTION, CONTROL_LABEL, CONTROL_LINE, CONTROL_VALUE, NARRATION } from "../src/form-base.js";
import { readSvg } from "../src/svg.js";
import { controlStart, walkCaption } from "./scene.js";

/** The least count of drawn elements of a picture (spec section 4, Faults). */
const LEAST = 3;
const STEPS = "steps(LABEL, [STEP, …], ANSWER)";
/** The path data of each segment, as the run-time reads it (kinds.js commands): a letter, then each number after a space. */
const PATH = { move: (s) => `M ${s.x} ${s.y}`, line: (s) => `L ${s.x} ${s.y}`, quad: (s) => `Q ${s.cx} ${s.cy} ${s.x} ${s.y}`,
  cubic: (s) => `C ${s.cx1} ${s.cy1} ${s.cx2} ${s.cy2} ${s.x} ${s.y}`, close: () => "Z" };

/**
 * The commands of a picture as the text of the shape commands (kinds.js): JSON with ' in the place of ", each ' and " of a text as a \u escape,
 * and the segments of each path as path data. The source of an app holds the lines of its plan, and this form takes about 60 % of the bytes
 * of plain JSON there (the measure of 105 replies of the experiments, 2026-11-30).
 */
export function packed(commands) {
  const pack = (command) => (command.children ? { ...command, children: command.children.map(pack) }
    : command.segments ? { ...command, segments: command.segments.map((segment) => PATH[segment.type](segment)).join(" ") } : command);
  return JSON.stringify(commands.map(pack)).replace(/"(?:[^"\\]|\\.)*"/g, (text) => `'${text.slice(1, -1).replace(/'/g, "\\u0027").replace(/\\"/g, "\\u0022")}'`);
}

/** The labels of the steps of the control line, also of one with a fault, else null. */
function stepsOf({ call, tree }) {
  const control = call ?? (tree?.k === "call" ? tree : null), items = control?.name === "steps" ? control.args?.[1]?.items : null;
  return items?.length && items.every((item) => item.k === "lit" && typeof item.v === "string") ? items.map((item) => item.v) : null;
}

/**
 * The SVG block: what the reader gives, as a tree that is a call (a drawn part) from LEAST drawn elements on. A block with no drawn element
 * is a fault of the line. Each chunk of one condition is one shape commands(...), with visible= for the steps where it shows.
 */
const SVG = { name: "svg", part: true, block: /^<(?:svg\b|\?xml\b|!DOCTYPE\b)/i, end: /<\/svg>\s*$/i,
  read(raw) {
    const picture = readSvg(raw);
    return { k: picture.drawn >= LEAST ? "call" : "few", name: "svg", args: [], named: {}, picture };
  },
  fault: (tree) => (tree.picture.drawn ? null : "the picture has no element that draws. Write one element on each line: rect, circle, ellipse, line, polyline, polygon, path, or text"),
  fill(drawn, context) {
    const picture = drawn[0]?.tree.picture, labels = stepsOf(context);
    if (!picture) return { shapes: "" };
    const shapes = picture.chunks.flatMap(({ when, commands }) => {
      const shown = labels && labels.filter((_, index) => when.every(({ step, from }) => (step ? index + 1 === step : index + 1 >= from)));
      if (shown && !shown.length) return [];
      const visible = shown && shown.length < labels.length ? `, visible=${shown.map((label) => `$/v == ${JSON.stringify(label)}`).join(" || ")}` : "";
      return [`commands(${JSON.stringify(packed(commands))}${visible})`];
    });
    return { shapes: shapes.join(", ") };
  } };

export const PICTURE = {
  word: "picture",
  text: "control, svg (the block from <svg> to </svg>), and caption",
  values: [CONTROL_VALUE],
  whole: { line: "svg", count: 1, fault: `picture: the picture needs at least ${LEAST} drawn elements` },
  owner: "control",
  lines: [
    { ...CONTROL_LINE, form: `the control of picture is ${STEPS}`,
      forms: { steps: [CONTROL_LABEL, { slot: "options", type: "list", what: "steps control", word: "step", least: 2, most: BUDGET.steps }, { slot: "start", type: "word", optional: true }] },
      told: ["steps"],
      walk: (tree) => (tree.name === "steps" ? tree.args[1].items.length : null) },
    SVG,
    CAPTION,
    NARRATION,
  ],
  start: controlStart,
  /** A walk: the caption is the narration sentence of the present step (scene.js walkCaption). */
  fill: ({ read, call }) => (call?.name === "steps" ? { caption: walkCaption(read, call.args[1].items.map((item) => item.v)) } : {}),
};
