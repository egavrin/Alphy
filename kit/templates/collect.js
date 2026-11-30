// The line table of the ready plan collect.plan (kit/README.md, section "Ready plans"; ready plans plan, stage B, B2): a task to collect a
// count. The picture has a place for each piece of the target, in rows of five, and a ball with a gradient for each piece that the counter
// gives. The counter (less and more) and the check button are in the ready plan, so the reply gives only the target and the texts. The caption
// is the hint (the narration sentence) until a check, then the right or the wrong text of the checked count. A change of the count after a
// check shows the hint again.

import { BUDGET, NARRATION, narrationText } from "../src/form-base.js";
import { show } from "../src/dsl.js";
import { wordOf } from "../src/words.js";

/** The most places and pieces: two rows of five. */
const MOST = 10;
const text = (what) => ({ type: "text", what, cap: BUDGET.caption, long: true });

export const COLLECT = {
  word: "collect",
  text: "target, check, and say",
  values: [],
  whole: { line: "target", count: 1, fault: "collect: the picture needs a line target = target(COUNT) with no fault" },
  lines: [
    { name: "target", holds: "parts", form: `the target is target(COUNT) or target(COUNT, START) with whole numbers: COUNT from 2 to ${MOST}, and START (the pieces at the start, 0 by default) from 0 to ${MOST}`,
      forms: { target: [{ type: "whole", what: "COUNT", least: 2, most: MOST }, { type: "whole", what: "START", least: 0, most: MOST, optional: true }] } },
    { name: "check", holds: "card", owner: "caption", form: "the check is check(RIGHT_TEXT, WRONG_TEXT)",
      forms: { check: [text("the right text"), text("the wrong text")] } },
    NARRATION,
  ],
  /**
   * Each slot comes from the lines so far, and a missing line gives an empty value: so the frame of the first line has each part of the
   * screen in its place (B5), and a later line only fills it. The button label is the kit's word in the language of the screen.
   */
  fill({ line, lang }) {
    const [count, start] = line("target")?.tree.args ?? [], check = line("check")?.tree.args ?? [], target = count ? show(count) : "0";
    // The rows of places and the count under them stand in the middle of the box (fix round 1, L5): one row at 125, two rows at 95 and 161.
    const two = Number(target) > 5, top = two ? 95 : 125, under = top + (two ? 66 : 0) + 62, at = `34 + $index % 5 * 58, ${top} + floor($index / 5) * 66`;
    // The host gives the drawing the one style of a card of shapes (ready.js FORMS, SurfaceStyle.kt).
    const shapes = `each(${target}, circle(${at}, 25, "surface@60")), each(${target}, circle(${at}, 25, "accent+1", stroke=true)), `
      + `each($/v, circle(${at}, 19, "accent+1", gradient="accent-2", radial=1)), text(150, ${under}, text($/v) + " / ${target}", "ink", 28, visible=${target} > 0)`;
    return { target, start: start ? show(start) : "0", shapes, right: check[0] ? show(check[0]) : '""',
      wrong: check[1] ? show(check[1]) : '""', hint: narrationText(line("say")) ?? '""', button: JSON.stringify(wordOf(lang, "Check")) };
  },
};
