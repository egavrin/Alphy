import { BUDGET, NARRATION } from "../src/form-base.js";
import { entryOf, pictureBox } from "../src/library.js";
import { wordOf } from "../src/words.js";
import { pictureFault } from "./set.js";

const q = JSON.stringify;
const text = (what, cap = BUDGET.caption) => ({ type: "text", what, cap });
const id = text("the picture ID", 80);
const label = text("the label", 16);
const count = { type: "whole", what: "the number of pictures in a group", least: 1, most: 6, optional: true };
const line = (name, count, form, args) => ({ name, count, part: true, form, forms: args });
const picture = (name, cap, word, args) => ({
  ...line(name, cap, "write picture(ID, LABEL) with an ID from the list under the request", { picture: [id, ...args] }),
  check: (tree) => pictureFault(tree, word),
});
const items = (lines) => lines.filter((one) => one.tree && /^i[1-8]$/.test(one.name));
const value = (one, index) => one?.tree.args[index]?.v;
const kindOf = (lines, fallback) => lines[0].tree?.named.kind?.v ?? fallback;
const late = (lines, end) => {
  const start = lines.indexOf(end);
  return start < 0 ? [] : lines.slice(start + 1).filter((one) => one.tree && /^[igrp]\d+$/.test(one.name))
    .map(({ name }) => [name, "write the pictures and places before the feedback line"]);
};
const sameLabels = (lines, indexOf) => {
  const seen = new Set();
  return lines.flatMap((one) => {
    const label = value(one, indexOf(one));
    if (seen.has(label)) return [[one.name, "each choice needs a different label"]];
    seen.add(label);
    return [];
  });
};
// Android validates the number of distinct library IDs with LibraryImages.MAX_IN_DRAWING.
const tooManyPictures = (ids) => new Set(ids).size > 8;
const pictureLimit = "use at most 8 different pictures on the board";

const rect = (x, y, w, h, tone, radius = 12, extra = "") => `rect(${x}, ${y}, ${w}, ${h}, ${q(tone)}, ${radius}${extra})`;
const image = (id, x, y, side, visible = "") => {
  const [w, h] = pictureBox(entryOf(id).entry).map((part) => Math.round(part * side) / 100);
  return `image(${rounded(x + (side - w) / 2)}, ${rounded(y + (side - h) / 2)}, ${w}, ${h}, ${q(id)}${visible ? ", visible=" + visible : ""})`;
};
const caption = (x, y, label, size, tone = "ink", extra = "") => `text(${x}, ${y}, ${q(label)}, ${q(tone)}, ${size}${extra})`;
const rounded = (value) => Math.round(value * 10) / 10;
const region = (x, y, w, h, label) => `{x:${x}, y:${y}, w:${w}, h:${h}, value:${q(label)}}`;
const choice = (label, play, enabled = "!$/finished") => `Button(${q(label)}, [${play}], variant="text", enabled=${enabled})`;
const GAP = 6, EDGE = 7;
const widthOf = (columns) => Math.floor((300 - 2 * EDGE - (columns - 1) * GAP) / columns);
const points = (count, columns, width, top, height) => Array.from({ length: count }, (_, index) => {
  const row = Math.floor(index / columns), rowCount = Math.min(columns, count - row * columns);
  const left = (300 - rowCount * width - (rowCount - 1) * GAP) / 2;
  return [left + (index % columns) * (width + GAP), top + row * (height + GAP)];
});
const bottomOf = (top, count, columns, height) => top + Math.ceil(count / columns) * (height + GAP) - GAP;
const reward = (y) => caption(150, `${y} - 8 * $/reward`, "✦ ★ ✦", 24, "sun-1", ", visible=$/finished");
const finish = 'set($/choices_open, false), animate($/reward, 1, 450)';
const fitting = (name, width) => {
  const limit = Math.floor((width - 8) / 8), letters = Array.from(name);
  return letters.length <= limit ? name : letters.slice(0, limit - 1).join("") + "…";
};

const quizKinds = ["pick", "odd", "compare", "next"];
export const QUIZ = {
  word: "quiz",
  text: "r1 to r5 for a next row, i1 to i6, answer, and say",
  head: { name: "kind", values: quizKinds },
  values: [],
  whole: { line: "answer", count: 1, fault: "quiz: the screen needs an answer after at least 2 pictures" },
  first: "answer",
  after: { line: "i", count: 2 },
  lines: [
    picture("r", 5, "quiz", []),
    picture("i", 6, "quiz", [label, count]),
    { name: "answer", form: "write answer(RIGHT_LABEL, RIGHT_TEXT, WRONG_TEXT)", forms: { answer: [label, text("the right text"), text("the wrong text")] } },
    NARRATION,
  ],
  context(lines) {
    const tiles = items(lines), answer = lines.find((one) => one.name === "answer" && one.tree);
    const kind = kindOf(lines, "pick"), row = lines.filter((one) => one.tree && /^r[1-5]$/.test(one.name));
    const faults = [...late(lines, answer), ...sameLabels(tiles, () => 1)];
    if (kind !== "next") faults.push(...row.map(({ name }) => [name, "only a next quiz has a picture row"]));
    if (kind === "compare") faults.push(...tiles.filter((one) => value(one, 2) === undefined).map(({ name }) => [name, "write the count in each comparison tile"]));
    const valid = tiles.filter((one) => !faults.some(([name]) => name === one.name));
    const validRow = row.filter((one) => !faults.some(([name]) => name === one.name));
    if (answer) {
      if (valid.length < 2) faults.push(["answer", "quiz needs at least 2 pictures"]);
      else if (!valid.some((one) => value(one, 1) === value(answer, 0))) faults.push(["answer", "RIGHT_LABEL must be one of the picture labels"]);
      else if (kind === "next" && validRow.length < 2) faults.push(["answer", "a next quiz needs at least 2 pictures in its row"]);
      else if (tooManyPictures([...valid, ...validRow].map((one) => value(one, 0)))) faults.push(["answer", pictureLimit]);
    }
    return faults;
  },
  fill({ line, parts, head, lang }) {
    const kind = head.named.kind?.v ?? "pick", answer = line("answer");
    const tiles = items(parts), names = tiles.map((one) => value(one, 1));
    const columns = tiles.length <= 4 ? 2 : 3, width = widthOf(columns);
    const row = parts.filter((one) => /^r[1-5]$/.test(one.name));
    const clue = Math.min(62, widthOf(row.length + 1)), top = row.length ? EDGE + clue + GAP : EDGE;
    const height = Math.min(width, tiles.length === 2 ? 126 : 104), taps = [];
    const xy = points(tiles.length, columns, width, top, height);
    const shapes = tiles.flatMap((one, index) => {
      const [x, y] = xy[index], name = names[index], chosen = `$/last == ${q(one.name)}`;
      const box = `rect(${x - 3}, ${y - 3}, ${width + 6}, ${height + 6}, $/finished ? "success" : "warning+1", 15, visible=${chosen})`;
      taps.push(region(x, y, width, height, one.name));
      const copies = kind === "compare" ? value(one, 2) : 1;
      const columns = Math.min(copies, 3);
      const rows = Math.ceil(copies / columns);
      const side = Math.floor(Math.min((width - 8) / columns, (height - 24) / rows));
      const pictures = Array.from({ length: copies }, (_, copy) => image(value(one, 0),
        x + (width - side * columns) / 2 + (copy % columns) * side,
        y + (height - 19 - side * rows) / 2 + Math.floor(copy / columns) * side, side));
      return [box, rect(x, y, width, height, "surface"), ...pictures, caption(x + width / 2, y + height - 11, fitting(name, width), 12),
        caption(x + width - 12, y + 13, "✓", 17, "success", `, visible=${chosen} && $/finished`)];
    });
    if (row.length) {
      const boxes = points(row.length + 1, row.length + 1, clue, EDGE, clue);
      boxes.forEach(([x, y], index) => {
        shapes.push(rect(x, y, clue, clue, "surface", 7), index < row.length ? image(value(row[index], 0), x + 3, y + 3, clue - 6)
          : caption(x + clue / 2, y + clue / 2, "?", 23));
      });
    }
    shapes.push(reward(top + 20));
    const correct = tiles.find((one) => value(one, 1) === value(answer, 0))?.name;
    const note = (key, right) => `inc($/tries), set($/last, ${key}), set($/finished, ${right}), set($/event, $/finished ? "done" : "wrong"), when($/finished, [${finish}])`;
    return { height: bottomOf(top, tiles.length, columns, height) + EDGE,
      shapes: shapes.join(", "), taps: taps.join(", "),
      choices: tiles.map((one) => choice(value(one, 1), note(q(one.name), one.name === correct))).join(", "),
      choose: q(wordOf(lang, "Your answer")),
      right: q(value(answer, 1) ?? ""), wrong: q(value(answer, 2) ?? ""),
      play: `when(!$/finished && $/tap != "", [${note("$/tap", `$/tap == ${q(correct ?? "")}`)}]), set($/tap, "")` };
  },
};

const placeKinds = ["sort", "order", "pairs"];
const groupsOf = (lines) => lines.filter((one) => one.tree && /^g[1-3]$/.test(one.name));
const partnersOf = (lines) => lines.filter((one) => one.tree && /^p[1-4]$/.test(one.name));
const byNumber = (a, b) => Number(a.name.slice(1)) - Number(b.name.slice(1));
const colors = ["land@23", "water@25", "sun@28"];
function placesOf(kind, parts, size) {
  if (kind === "order") return Array.from({ length: size }, (_, i) => ({ key: String(i + 1), choice: "n" + (i + 1), label: "#" + (i + 1), color: "accent@22" }));
  return (kind === "sort" ? groupsOf(parts) : partnersOf(parts)).sort(byNumber).map((one, i) => kind === "sort"
    ? { key: one.name, choice: one.name, label: value(one, 0), picture: value(one, 1), color: colors[i] }
    : { key: one.name, choice: one.name, label: value(one, 1), picture: value(one, 0), color: "accent@22" });
}

export const PLACE = {
  word: "place",
  text: "g1 to g3 for groups, p1 to p4 for partners, i1 to i8, done, and say",
  head: { name: "kind", values: placeKinds },
  values: [],
  whole: { line: "done", count: 1, fault: "place: the screen needs its done line and pictures with a place" },
  first: "done",
  after: { line: "i", count: 2 },
  lines: [
    { ...line("g", 3, "write group(LABEL, PICTURE_ID) with a picture from the list under the request", { group: [label, id] }),
      check: (tree) => pictureFault({ args: [tree.args[1]] }, "place") },
    picture("p", 4, "place", [label]),
    picture("i", 8, "place", [label, text("the place", 2)]),
    { name: "done", form: "write done(DONE_TEXT, WRONG_TEXT, RIGHT_TEXT)", forms: { done: [text("the end text"), text("the wrong text"), { ...text("the right text"), optional: true }] } },
    NARRATION,
  ],
  context(lines) {
    const kind = kindOf(lines, "sort"), done = lines.find((one) => one.name === "done" && one.tree), tiles = items(lines);
    const groups = groupsOf(lines), partners = partnersOf(lines), [min, max] = kind === "sort" ? [4, 8] : kind === "order" ? [3, 5] : [2, 4];
    const faults = late(lines, done);
    if (kind !== "sort") faults.push(...groups.map(({ name }) => [name, "only a sort game has group lines"]));
    if (kind !== "pairs") faults.push(...partners.map(({ name }) => [name, "only a pairs game has partner lines"]));
    faults.push(...sameLabels([...groups, ...partners, ...tiles], (one) => one.name.startsWith("g") ? 0 : 1));
    const good = (one) => !faults.some(([name]) => name === one.name);
    const places = placesOf(kind, lines.filter((one) => one.tree && good(one)), tiles.filter(good).length);
    const seen = new Set();
    for (const one of tiles.filter(good)) {
      const to = value(one, 2);
      if (!places.some(({ key }) => key === to)) faults.push([one.name, `give this picture a ${kind === "sort" ? "group" : "place"} from the game`]);
      else if (kind !== "sort" && seen.has(to)) faults.push([one.name, "use each numbered place or partner for one picture"]);
      else if (kind === "order" && places.some(({ label }) => label === value(one, 1))) faults.push([one.name, "a picture label must differ from the place numbers"]);
      else seen.add(to);
    }
    if (done) {
      const accepted = tiles.filter(good);
      if (accepted.length < min || accepted.length > max) faults.push(["done", `a ${kind} game needs ${min} to ${max} pictures with a place`]);
      else if (kind !== "order" && (places.length < 2 || seen.size !== places.length)) faults.push(["done", "use every group or partner, and give the game at least two"]);
      else if (tooManyPictures([...accepted.map((one) => value(one, 0)), ...places.map(({ picture }) => picture).filter(Boolean)])) {
        faults.push(["done", pictureLimit + "; a group clue can reuse a picture from its group"]);
      }
    }
    return faults;
  },
  fill({ line, parts, head, lang }) {
    const kind = head.named.kind?.v ?? "sort", feedback = line("done"), drawn = items(parts);
    const places = placesOf(kind, parts, drawn.length), byKey = new Map(places.map((one) => [one.key, one])), taps = [];
    const tiles = drawn.filter((one) => byKey.has(value(one, 2)));
    const cols = Math.max(1, Math.min(tiles.length, kind === "order" ? 3 : 4)), width = widthOf(cols);
    const tileHeight = Math.min(width + 8, 104), side = Math.min(width, tileHeight) - 8;
    const xy = points(tiles.length, cols, width, EDGE, tileHeight);
    const shapes = tiles.flatMap((one, i) => {
      const [x, y] = xy[i], selected = `$/selection == ${q(one.name)}`, kept = `$/marked[${i}]`;
      taps.push(region(x, y, width, tileHeight, one.name));
      return [rect(x - 3, y - 3, width + 6, tileHeight + 6, "accent-1", 14, `, visible=${selected}`),
        rect(x, y, width, tileHeight, "surface"), image(value(one, 0), x + (width - side) / 2, y + (tileHeight - side) / 2, side, `!${kept}`),
        caption(x + width / 2, y + tileHeight / 2, "✓", 22, "success", `, visible=${kept}`)];
    });
    const wide = widthOf(places.length || 1), clue = kind === "order" ? 0 : Math.min(wide - 12, kind === "sort" ? 48 : 78);
    const top = bottomOf(EDGE, tiles.length, cols, tileHeight) + 2 * GAP;
    const landing = top + clue + 24;
    const lanes = places.map(({ key }) => {
      const hits = tiles.flatMap((one, i) => value(one, 2) === key ? [i] : []);
      const columns = Math.min(hits.length || 1, kind === "sort" ? (places.length === 2 ? 3 : 2) : 1);
      const side = Math.min(62, Math.floor((wide - 10) / columns));
      return { hits, columns, side, height: Math.ceil(hits.length / columns) * side };
    });
    const landingHeight = Math.max(40, ...lanes.map((lane) => lane.height));
    const targetHeight = clue + 24 + landingHeight + 5;
    const labelSpace = kind === "sort" ? 20 : 0;
    const targets = points(places.length, places.length || 1, wide, top, targetHeight);
    places.forEach(({ choice, label, picture, color }, i) => {
      const [x, y] = targets[i];
      taps.push(region(x, y, wide, targetHeight, choice));
      shapes.push(rect(x, y, wide, targetHeight, color), rect(x + 4, landing - labelSpace, wide - 8, landingHeight + labelSpace, "surface", 8));
      if (picture) shapes.push(image(picture, x + (wide - clue) / 2, y + 3, clue));
      shapes.push(caption(x + wide / 2, y + clue + 14, kind === "order" ? label.slice(1) : fitting(label, wide), kind === "order" ? 16 : 12));
      const { hits, columns, side } = lanes[i], left = (wide - columns * side) / 2;
      hits.forEach((index, slot) => shapes.push(image(value(tiles[index], 0),
        x + left + (slot % columns) * side, landing + Math.floor(slot / columns) * side, side, `$/marked[${index}]`)));
    });
    shapes.push(reward(EDGE + tileHeight / 2));
    const pick = (key) => `inc($/tries), set($/selection, ${key}), set($/event, "pick")`;
    const land = (key) => `inc($/tries), set($/event, $/selected/to == ${key} ? "right" : "wrong"), when($/event == "right", set($/kept, $/kept + $/selected/key)), set($/selection, ""), when($/finished, [set($/event, "done"), ${finish}])`;
    const play = [
      `when(!$/finished && $/tapped != null && !at($/marked, $/tapped/i), [${pick("$/tap")}])`,
      `when(!$/finished && $/selected != null && $/place != null, [${land("$/place")}])`,
      'set($/tap, "")',
    ].join(", ");
    const placed = tiles.map((one, i) => {
      const { choice, picture } = byKey.get(value(one, 2));
      return { id: one.name, to: choice, key: `|${one.name}:${value(one, 0)}:${choice}:${picture ?? ""}|`, i };
    });
    return { play, height: top + targetHeight + EDGE, items: q(placed), places: q(places.map(({ choice }) => choice)), shapes: shapes.join(", "), taps: taps.join(", "),
      choose: q(wordOf(lang, "Your answer")),
      choices: [...tiles.map((one, index) => choice(value(one, 1), pick(q(one.name)), `!$/finished && !$/marked[${index}]`)),
        ...places.map(({ choice: key, label }) => choice(label, land(q(key)), "!$/finished && $/selected != null"))].join(", "),
      done: q(value(feedback, 0) ?? ""),
      wrong: q(value(feedback, 1) ?? ""), right: q(value(feedback, 2) ?? "") };
  },
};
