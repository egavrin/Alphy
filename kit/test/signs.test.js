// The signs of a list and of a comparison (docs/superpowers/specs/2026-11-30-style-system-design.md, stages 3 and 4, C5): a sign is never an
// emoji. The kit gives a short word or a number that the model gave, else the number of the item (items) or "" (compare). The host shows a
// ready picture by the name of the thing in place of the sign, else the sign, else the first letter of the name (ItemSignsTest).

import { expect, test } from "bun:test";
import { compileAppFile } from "../src/compile.js";
import { every } from "./helpers.js";

const file = (...lines) => lines.join("\n") + "\n";
const choiceOf = (result) => every(result.definition.ui).find((node) => node.action === "v_field");

test("C5: an emoji sign of an item gives the number of the item, and a word, a number, or a symbol stays", async () => {
  // The signs of his phone (🎯), of compare-caps (☿️ and 🌍🌎), a flag, and a keycap digit, beside the signs that stay.
  const signs = ["🎯", "☿️", "🌍🌎", "🇷🇺", "1️⃣", "∅"];
  const emoji = await compileAppFile(file('items("Signs", lang="ru")', 'control = choice("Знак")',
    ...signs.map((sign, index) => `i${index + 1} = item("Метка ${index + 1}", ${JSON.stringify(sign)}, "Текст.")`)));
  expect(emoji.faults).toEqual([]);
  expect(choiceOf(emoji).signs).toEqual(["1", "2", "3", "4", "5", "∅"]);
  const kept = await compileAppFile(file('items("История", lang="ru")', 'control = steps("Шаг", "Война")', 'i1 = item("Война", "1914", "Началась война.")',
    'i2 = item("Февраль", "февраль 1917", "Революция.")', 'i3 = item("Постфикс", "-ся", "После окончания.")'));
  expect([kept.faults, choiceOf(kept).signs]).toEqual([[], ["1914", "февраль 1917", "-ся"]]);
});

test("C5: an emoji sign of a thing of a comparison gives \"\", which leaves the picture or the first letter to the host", async () => {
  const result = await compileAppFile(file('compare("Планеты земной группы", lang="ru")', 'control = mark("Диаметр")', 't1 = thing("Меркурий", "☿️")',
    't2 = thing("Венера", "♀️")', 't3 = thing("Рыжик", "Ры")', 'r1 = row("Диаметр", ["4 879 км", "12 104 км", "5 км"])', 'card = card("Разные", "Они разные.")'));
  expect(result.faults).toEqual([]);
  const table = every(result.definition.ui).find((node) => node.type === "table");
  expect([table.variant, table.signs]).toEqual(["compare", ["", "", "Ры"]]);
});
