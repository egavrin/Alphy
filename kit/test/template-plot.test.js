// The data form plot and the numbers of the data forms (brief-plot, the science questions of 2026-11-30): values on two number axes as a line,
// dots, or a curve that the kit samples, notes, the caps and cuts, the host check of a searched plot, a number that keeps its value, and the
// one number format of the data parts.

import { expect, test } from "bun:test";
import { readFileSync } from "node:fs";
import { nodes } from "./helpers.js";
import { compileAppFile } from "../src/compile.js";
import { checkData } from "../src/template.js";
import { DATA_HEAD } from "../src/ready.js";
import { dataNumber, numbersIn } from "../src/form-data.js";
import { PLOT_BUDGET } from "../templates/plot.js";

const nodeOf = (ui, type) => nodes(ui, (node) => node.type === type)[0];
/** The value that the host check of a searched form refuses for these source excerpts, or null. */
const refused = (text, excerpts) => checkData(text, { excerpts, site: "s.org", time: "t" }).rejected;
const HEAD = 'plot("Рост и функции", lang="ru", palette="teal", x="Время, с", y="Путь, м")';
const CARD = 'card = card("Главное", "Путь растёт быстрее времени.")';
const file = (...lines) => [HEAD, ...lines, CARD].join("\n") + "\n";
const named = (faults, name) => faults.filter((fault) => fault.startsWith(`${name}: `));

test("a plot takes a line, dots, and a curve, and the node holds the series with their points, the notes, the axes, and the language", async () => {
  const text = file('s1 = line("Ряд", [[1, 2], [2, 4.5], [3, 9]])', 's2 = dots("Точки", [[1, 1], [2, 3]])', 's3 = curve("Парабола", pow(x, 2) / 2, 0, 4)', 'n1 = note(2, 4.5, "Середина")');
  const { definition, faults } = await compileAppFile(text), plot = nodeOf(definition.ui, "plot");
  expect(faults).toEqual([]);
  expect([plot.text, plot.xTitle, plot.yTitle, plot.xScale, plot.yScale, plot.lang]).toEqual(["Рост и функции", "Время, с", "Путь, м", "linear", "linear", "ru"]);
  expect(plot.series.map((series) => [series.kind, series.text, series.points.length])).toEqual([["line", "Ряд", 3], ["dots", "Точки", 2], ["curve", "Парабола", PLOT_BUDGET.samples]]);
  expect(plot.series[0].points).toEqual([[1, 2], [2, 4.5], [3, 9]]);
  // The kit samples a curve from FROM to TO at equal steps.
  expect([plot.series[2].points[0], plot.series[2].points.at(-1)]).toEqual([[0, 0], [4, 8]]);
  expect(plot.notes).toEqual([{ x: 2, y: 4.5, text: "Середина" }]);
  // A plot holds its points in the node, so the state has no field of them.
  expect(JSON.stringify(definition.initialState)).not.toContain("4.5");
});

test("a curve: sin and cos take degrees, pi is a name, a value that is not finite is left out, and a log x axis samples at equal ratios", async () => {
  const text = 'plot("Функции", lang="en", x="x", y="y", xscale="log")\ns1 = curve("sin", sin(x), 1, 1000)\ns2 = curve("root", sqrt(x - 10), 1, 1000)\ns3 = curve("circle", 2 * pi * x, 1, 1000)\ncard = card("Main", "Three curves.")\n';
  const { definition, faults } = await compileAppFile(text), [sine, root, circle] = nodeOf(definition.ui, "plot").series;
  expect(faults).toEqual([]);
  const [x, y] = sine.points[20];
  expect(y).toBeCloseTo(Math.sin((x * Math.PI) / 180), 5);
  // sqrt of a negative number is NaN: those samples are left out, and the rest stay.
  expect(root.points.every(([x]) => x >= 10)).toBe(true);
  expect(root.points.length).toBeLessThan(PLOT_BUDGET.samples);
  expect(circle.points[0]).toEqual([1, Number((2 * Math.PI).toPrecision(6))]);
  // The samples of a log x axis stand at equal ratios.
  const xs = sine.points.map(([x]) => x);
  expect(xs[2] / xs[1]).toBeCloseTo(xs[1] / xs[0], 3);
});

test("each fault of a series line and a note names the line and the rule, and a form with no valid series is a fault of the whole", async () => {
  const text = file('s1 = line("А", [[2, 1], [1, 2]])', 's2 = curve("Б", $x * 2, 0, 1)', 's3 = dots("В", [[1, 2]])', 'n1 = note(1, "2", "т")');
  const { faults, definition } = await compileAppFile(text);
  expect(definition).toBe(null);
  expect(named(faults, "s1")[0]).toContain("go by X from the smallest");
  expect(named(faults, "s2")[0]).toMatch(/formula of a curve|reads only/);
  expect(named(faults, "s3")[0]).toContain("2 to 40 points");
  expect(named(faults, "n1")[0]).toContain("numbers");
  expect(faults).toContain("plot: the form needs 1 series with no fault");
  const more = await compileAppFile(file('s1 = curve("Г", log10(x), 5, 1)', 's2 = curve("Д", sqrt(0 - x - 1), 0, 4)', 's3 = curve("Е", foo(x), 0, 1)', 's4 = line("Ж", [[1, 1], [2, 2]])'));
  expect(named(more.faults, "s1")[0]).toContain("FROM of a curve is smaller than TO");
  expect(named(more.faults, "s2")[0]).toContain("has no value from 0 to 4");
  expect(named(more.faults, "s3")[0]).toContain("formula of a curve uses x, pi");
  expect(named(more.faults, "s4")[0]).toContain("has no line s4");
  const many = `[${Array.from({ length: PLOT_BUDGET.points + 1 }, (_, index) => `[${index}, ${index}]`).join(", ")}]`;
  expect(named((await compileAppFile(file(`s1 = line("З", ${many})`))).faults, "s1")[0]).toContain("Keep every second point");
});

test("a plot at its caps compiles clean, a series name of two words stays whole in the legend, and a longer title, series name, axis title, and note are cut with an ellipsis after a whole word", async () => {
  const notes = Array.from({ length: PLOT_BUDGET.notes }, (_, index) => `n${index + 1} = note(${index}, ${index}, "Очень длинная подпись ${index}")`);
  const points = `[${Array.from({ length: PLOT_BUDGET.points }, (_, index) => `[${index}, ${index * index}]`).join(", ")}]`;
  const text = 'plot("Очень длинное название графика данных", lang="ru", x="Очень длинная подпись оси икс", y="Ось")\n'
    + `s1 = line("Очень длинное имя ряда данных за год", ${points})\ns2 = dots("Наземная ветровая", ${points})\ns3 = curve("В", x, 0, 39)\n${notes.join("\n")}\n${CARD}\n`;
  const { definition, faults } = await compileAppFile(text), plot = nodeOf(definition.ui, "plot");
  expect(faults).toEqual([]);
  expect([plot.text, plot.xTitle, plot.series[0].text, plot.notes[0].text]).toEqual(["Очень длинное название…", "Очень длинная подпись…", "Очень длинное имя ряда данных…", "Очень длинная…"]);
  // The cut legend of the text check (sci-u-s11 step 5): the legend wraps, so a name of 17 letters was cut for no reason.
  expect(plot.series[1].text).toBe("Наземная ветровая");
  expect([plot.series.length, plot.notes.length, plot.series[0].points.length]).toEqual([3, 6, PLOT_BUDGET.points]);
  expect(named((await compileAppFile(text.replace(CARD, 'n7 = note(1, 1, "Лишняя")\n' + CARD))).faults, "n7")[0]).toContain("has no line n7");
});

test("the host check of a searched plot: each X and Y of a line, dots, and a note is in the excerpts, a curve has none, and a scale word counts", () => {
  const text = 'plot("Модели", lang="ru", x="Год", y="Параметры", scale="log")\ns1 = line("Модели", [[2018, 110000000], [2019, 1500000000]])\n'
    + 's2 = curve("Тренд", pow(10, x - 2010), 2018, 2019)\nn1 = note(2019, 1500000000, "GPT-2")\ncard = card("Рост", "Модели выросли.")\n';
  const excerpts = "BERT-Base (2018) — 110 млн параметров. GPT-2 (2019) — 1,5 млрд параметров.";
  expect(refused(text, excerpts)).toBe(null);
  expect(refused(text, excerpts.replace("1,5 млрд", "1,6 млрд"))).toBe("1500000000");
  expect(refused(text.replace("n1 = note(2019,", "n1 = note(2020,"), excerpts)).toBe("2020");
  expect(numbersIn("1,5 млрд и 110 миллионов, 42 million", true)).toEqual(["1.5", "1500000000", "110", "110000000", "42", "42000000"]);
});

test("a curve formula divides by x and by pi: the plan language reads / pi as a field, and a curve reads it as a division", async () => {
  // The live reply of 2026-12-01 for a sine and a cosine on an axis in radians.
  const out = await compileAppFile(file('s1 = curve("sin", sin(x * 180 / pi), 0, 6.283185307)', 's2 = curve("1/x", 1 / x, 1, 4)', 's3 = curve("half", x / pi / 2, 0, 4)'));
  expect(out.faults).toEqual([]);
  const [sine, inverse, half] = nodeOf(out.definition.ui, "plot").series.map((series) => series.points);
  // sin(pi / 2) is 1 at the sample nearest to 1.5708, and 1 / x goes from 1 to 0.25.
  expect(Math.max(...sine.map(([, y]) => y))).toBeGreaterThan(0.99);
  expect([inverse[0], inverse.at(-1)]).toEqual([[1, 1], [4, 0.25]]);
  expect(half.at(-1)[1]).toBeCloseTo(4 / Math.PI / 2, 4);
  // A field of another name is still no part of a formula.
  const wrong = await compileAppFile(file('s1 = curve("f", x / rate, 0, 1)'));
  expect(named(wrong.faults, "s1")[0]).toContain("formula of a curve uses x, pi");
});

test("a whole year on the X axis of a searched plot passes inside the span of the years of the excerpts, and each Y stays checked", () => {
  // The live reply of 2026-12-01: the source gives the first and the last year and the values in their order.
  const excerpts = 'Ряд годовых средних с 1959 по 2025 год. x-axis "Год" 1959 --> 2025, line [315.98, 316.91, 317.64, 427.35]';
  const plot = (points, note = "") => `plot("CO₂", lang="ru", x="Год", y="ppm")\ns1 = line("Мауна-Лоа", [${points}])\n${note}card = card("Рост", "Концентрация растёт.")\n`;
  const check = (text) => refused(text, excerpts);
  expect(check(plot("[1959, 315.98], [1960, 316.91], [1961, 317.64], [2025, 427.35]"))).toBe(null);
  expect(check(plot("[1959, 315.98], [1960, 316.91]", 'n1 = note(1960, 316.91, "1960")\n'))).toBe(null);
  // A year outside the span, a value that no excerpt holds, and an X that is no year are still refused.
  expect(check(plot("[1959, 315.98], [2030, 427.35]"))).toBe("2030");
  expect(check(plot("[1959, 315.98], [1960, 316.5]"))).toBe("316.5");
  expect(check(plot("[5, 315.98], [1960, 316.91]"))).toBe("5");
});

test("a scale letter straight after a number of an excerpt counts: 340M, 1.5B, 1T", () => {
  // The live run of 2026-12-01: the source wrote "| 2018 | BERT-Large | 340M |", the plot wrote 340000000, and the check turned it into "no data".
  expect(numbersIn("340M, 1.5B, 174.6B, 1T total, 10k", true)).toEqual(["340", "340000000", "1.5", "1500000000", "174.6", "174600000000", "1", "1000000000000", "10", "10000"]);
  // A unit that starts with such a letter is no scale, and a letter counts only for the excerpts.
  expect(numbersIn("5 MB, 3 m, 2 Tesla, 7 Bq", true)).toEqual(["5", "3", "2", "7"]);
  expect(numbersIn("340M")).toEqual(["340"]);
  const text = 'plot("Модели", lang="ru", x="Год", y="Параметры", scale="log")\ns1 = line("Модели", [[2018, 340000000], [2019, 1500000000]])\ncard = card("Рост", "Модели выросли.")\n';
  expect(refused(text, "| 2018 | BERT-Large | 340M |\n| 2019 | GPT-2 | 1.5B |")).toBe(null);
  expect(refused(text, "| 2018 | BERT-Large | 340M |\n| 2019 | GPT-2 | 1.6B |")).toBe("1500000000");
});

test("addendum 2: a searched date inside a year is X as a year with a fraction, and the host check reads its year", () => {
  const text = 'plot("Цена генома", lang="ru", x="Год", y="Доллары", scale="log")\ns1 = line("Геном", [[2001.67, 95263072], [2002.17, 70175437]])\n'
    + 'n1 = note(2001.67, 95263072, "Начало")\ncard = card("Цена", "Геном подешевел.")\n';
  const excerpts = "сентябрь 2001 — 95 263 072\nмарт 2002 — 70 175 437";
  expect(refused(text, excerpts)).toBe(null);
  expect(refused(text.replace("70175437", "70175438"), excerpts)).toBe("70175438");
  expect(refused(text.replace("2002.17", "2003.17"), excerpts)).toBe("2003");
  // The live run of 2026-12-01: a source that writes the date itself as 2015.9 holds that X, so the check reads the year only for an X that no excerpt holds.
  const read = 'plot("ImageNet", lang="ru", x="Год", y="%")\ns1 = line("По графику", [[2013, 63.5], [2015.9, 78.5]])\ncard = card("Рост", "Точность росла.")\n';
  expect(refused(read, "| 2013 | 63.5% |\n| 2015.9 | 78.5% |")).toBe(null);
});

test("a source mark in a cell is no value of the host check (fault 6), and a number in the exponent form is one number", () => {
  const text = 'table("Электроэнергия", lang="ru")\nhead = head(["Кто", "ТВт·ч", "Источник"])\nr1 = row("Дата-центры", [415, "IEA [1]"])\nr2 = row("Франция", ["449,2 [1, 2]", "RTE [2]"])\ncard = card("Главное", "Дата-центры как страна.")\n';
  expect(refused(text, "Дата-центры — 415 ТВт·ч, Франция — 449,2 ТВт·ч.")).toBe(null);
  expect(numbersIn("1.8982e+27")).toEqual(["1.8982e+27"]);
});

test("A1: a chart of the masses of the planets keeps each written value in its node, and the state keeps each number within 2^53", async () => {
  const text = 'chart("Массы планет, кг", lang="ru", palette="blue", kind="bar")\ncontrol = mark("Юпитер")\np1 = point("Меркурий", 3.3011e23)\np2 = point("Венера", 4.8675e24)\n'
    + 'p3 = point("Юпитер", 1.8982e27)\np4 = point("Сатурн", 5.6834e26)\ncard = card("Разброс масс", "Юпитер тяжелее всех.")\n';
  const { definition, faults } = await compileAppFile(text), chart = nodeOf(definition.ui, "chart");
  expect(faults).toEqual([]);
  expect(chart.series).toEqual([{ text: "Массы планет, кг", values: [3.3011e23, 4.8675e24, 1.8982e27, 5.6834e26] }]);
  expect([chart.lang, chart.scale]).toEqual(["ru", undefined]);
  expect(definition.initialState[chart.categories]).toEqual(["Меркурий", "Венера", "Юпитер", "Сатурн"]);
  expect(JSON.stringify(definition.initialState).match(/\d+(\.\d+)?(e\+?\d+)?/g).map(Number).every((n) => n <= Number.MAX_SAFE_INTEGER)).toBe(true);
  // scale="log" of the first line reaches the node.
  const log = await compileAppFile(text.replace('kind="bar")', 'kind="bar", scale="log")'));
  expect([log.faults, nodeOf(log.definition.ui, "chart").scale]).toEqual([[], "log"]);
});

test("A2: one number format for the data parts, with the case table that the host reads too, and never the exponent form", () => {
  const cases = JSON.parse(readFileSync(new URL("./fixtures/data-numbers.json", import.meta.url), "utf8"));
  expect(cases.map(([lang, x]) => [lang, x, dataNumber(lang, x)])).toEqual(cases);
  expect(cases.filter(([, , shown]) => /e/i.test(shown.replace(/[a-z]+$/i, "")))).toEqual([]);
});

test("the prompt holds the form plot, and the data head of the host takes plot(", () => {
  const prompt = JSON.parse(readFileSync(new URL("../../app/src/main/assets/appfile/prompt.json", import.meta.url), "utf8"));
  expect(prompt.templateData).toContain("Form plot: values on two number axes");
  expect(prompt.templateData).toContain("Write no source mark such as [1]");
  expect(new RegExp(prompt.dataHead).test('plot("T", lang="en")')).toBe(true);
  expect(DATA_HEAD.test('  plot ("T", lang="en")')).toBe(true);
});
