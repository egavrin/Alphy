// The telling rules of the kit against the shared cases that the app test reads too (D4 of the talk fixes): a rule that drifts fails here or there.

import { test } from "bun:test";
import { readFileSync } from "node:fs";
import { floorFault, tellingFaults } from "../src/template.js";
import { same } from "./helpers.js";

const { cases } = JSON.parse(readFileSync(new URL("../../app/src/androidTest/assets/telling/cases.json", import.meta.url), "utf8"));
/** The kind of each fault message, by the words that only that fault says. */
const KINDS = [["has no question", "no-question"], ["starts with a question", "first-question"], ["listener gets at most one", "more-questions"],
  ["is a question with no answer", "last-question"], ["says no key thought again", "no-repeat"], ["never fewer than", "floor"]];
const kindOf = (fault) => `${fault.slice(0, fault.indexOf(":"))}: ${KINDS.find(([words]) => fault.includes(words))?.[1] ?? fault}`;

for (const one of cases) {
  test(`the shared telling case: ${one.name}`, () => {
    const steps = one.steps.map((text, index) => [`step ${index + 1}`, text]);
    const told = one.walk.questions === undefined ? [] : tellingFaults(steps, one.walk, true, [one.direct]);
    const floors = steps.map(([name, text]) => floorFault(name, text, one.walk)).filter(Boolean);
    same([...told, ...floors].map(kindOf).sort(), [...one.faults].sort(), one.name);
  });
}
