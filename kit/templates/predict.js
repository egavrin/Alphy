// The line table of the ready plan predict.plan (kit/README.md, section "Ready plans"; ready plans plan, stage B, B3): a task to predict, then
// test. The picture is shapes that read the value of the control $/v and the run value $/t. The person changes the control, selects an answer
// of the question, and presses the button, which runs $/t from FROM to TO once. The button is ready only after a selection. The caption is the
// hint (the narration sentence) until a run ends, then the right or the wrong text of the answer of that run. A new selection shows the hint again.

import { show } from "../src/dsl.js";
import { BUDGET, CONTROL_LABEL, CONTROL_LINE, CONTROL_VALUE, NARRATION, isText, narrationText, nodesIn, numberOf, textFault } from "../src/form-base.js";
import { SHAPES, controlStart, tidyShapes } from "./scene.js";

const CONTROL = "slider(LABEL, MIN, MAX, STEP, START) with numbers, or choice(LABEL, [OPTION, …], START)";
const RUN = "run(LABEL, FROM, TO, SECONDS): the button LABEL runs $/t from FROM to TO in SECONDS, once. SECONDS is a number or a formula of $/v";
/** The longest run in seconds. */
const RUN_SECONDS = 120;
const number = (slot) => ({ slot, type: "number" });
const text = (what, cap = BUDGET.caption) => ({ type: "text", what, cap, long: cap === BUDGET.caption });
/** The cap of the question, which stands above its answers. */
const QUESTION = 48;

/** The fault of the run line: FROM and TO are numbers, and SECONDS is a number above 0 and at most RUN_SECONDS, or a formula of $/v. */
function runFault(tree) {
  const args = tree.args ?? [], [label, from, to, seconds] = args;
  if (tree.k !== "call" || tree.name !== "run" || Object.keys(tree.named).length || args.length !== 4 || numberOf(from) === undefined || numberOf(to) === undefined) return `the run line is ${RUN}`;
  if (numberOf(from) === numberOf(to)) return "FROM and TO of run are the same number, so nothing moves";
  const time = numberOf(seconds), other = (node) => isText(node) || (node.k === "path" && !(node.abs && node.segs.length === 1 && node.segs[0] === "v"));
  if (time !== undefined ? !(time > 0 && time <= RUN_SECONDS) : nodesIn(seconds, other).length) return `SECONDS of run is a number above 0 and at most ${RUN_SECONDS}, or a formula of $/v such as 8 / $/v`;
  return textFault("the label", label, BUDGET.control);
}

export const PREDICT = {
  word: "predict",
  text: `control, ask, run, s1 to s${BUDGET.shapes} (at most ${BUDGET.shapes} shapes), and say`,
  values: [CONTROL_VALUE, { name: "t", what: "the value of run", line: "run" }],
  whole: { line: "s", count: 1, fault: "predict: the picture needs a shape with no fault" },
  // The control, the question, and the button come with the first lines after the first line, so the first frame waits for the run line (R6).
  first: "run",
  owner: "control",
  lines: [
    { ...CONTROL_LINE, form: `the control of predict is ${CONTROL}`,
      forms: { slider: [CONTROL_LABEL, number("min"), number("max"), number("step"), number("start")],
        choice: [CONTROL_LABEL, { slot: "options", type: "list", what: "choice control", word: "option", least: 2, most: BUDGET.options }, { slot: "start", type: "word", optional: true }] },
      unread: { forms: ["slider", "choice"], fault: "the control changes nothing on the screen, because no line reads $/v. Make a shape read $/v, such as a size or a place" } },
    { name: "ask", owner: "pick", form: "the question is ask(QUESTION, [ANSWER, …], RIGHT, RIGHT_TEXT, WRONG_TEXT) with 2 to 4 answers, and RIGHT is one of them",
      forms: { ask: [text("the question", QUESTION), { type: "list", what: "question", word: "answer", least: 2, most: 4 }, { type: "word" }, text("the right text"), text("the wrong text")] },
      check: (tree) => (tree.args[1].items.some((item) => item.v === tree.args[2].v) ? null : `RIGHT ${show(tree.args[2])} is not one of the answers`) },
    { name: "run", sets: "t", merge: 2, owner: "go", fault: runFault },
    SHAPES,
    NARRATION,
  ],
  start: controlStart,
  tidy: tidyShapes,
  /**
   * The slots of the question, the run, and the hint from the lines so far. A missing question or run leaves out its part, which comes after
   * the parts before it, and the caption is in its place from the first line with empty texts (B5).
   */
  fill({ line }) {
    const ask = line("ask")?.tree.args, run = line("run")?.tree.args, slot = (node) => (node ? show(node) : undefined);
    return { question: slot(ask?.[0]), answers: slot(ask?.[1]), right: slot(ask?.[2]) ?? '""', rightText: slot(ask?.[3]) ?? '""', wrongText: slot(ask?.[4]) ?? '""',
      button: slot(run?.[0]), from: slot(run?.[1]), to: slot(run?.[2]), seconds: slot(run?.[3]), hint: narrationText(line("say")) ?? '""',
      // B3: the verdict comes when the run ends at TO. With no run line, no run starts and nothing sets $/t, so the caption reads no $/t.
      ended: run?.[2] ? `$/t == ${show(run[2])}` : "false",
      // With no question, the button is ready at once, so a fault of the question leaves the run line on the screen.
      ready: ask ? '$/pick != ""' : "true" };
  },
};
