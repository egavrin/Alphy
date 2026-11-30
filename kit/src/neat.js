// The neatness check of a drawn template screen (docs/superpowers/specs/2026-11-30-style-system-design.md, stage 2, section 5a). A prompt
// cannot promise a neat picture, so the kit reads the drawing commands of the screen at each control value and at a few times of play or run,
// as the run-time draws them, and finds what is not neat. compile.js gives the faults to the one repair call that a template plan already has,
// and the screen stays with each fault that is left. The kit fixes what it can fix with no risk to the meaning itself (scene.js tidyShapes).
// The measures of a text follow Papermorph (github.com/DozenTwelve/Papermorph, scripts/overlap.py, MIT): the ink box of a text, a margin of
// one unit, a line sampled along its length and widened by half its width, and no shape or text under 15 % opacity.

import { dataOf } from "./emit.js";
import { handle } from "./run.js";
import { numberOf } from "./form-base.js";
import { wound } from "./draw.js";

/**
 * The bars of the check, in units of the box of 300 (form-base.js WIDTH):
 * - margin: how far two ink boxes, or a line and an ink box, overlap before they collide (Papermorph: 4 px of 1600, about 0.75 unit).
 * - up, down: the ink of a text above and under its anchor, in em: Nunito with the middle baseline of the host (SurfaceDrawing.kt) puts
 *   the baseline 0.33 em under the anchor, and the glyphs reach 0.72 em above the baseline and 0.17 em under it.
 * - contrast: the least contrast of a text and the shape under it in the light theme of the style sheet, as a ratio to 1.
 * - faint: the least opacity of a shape or a text that counts. step: the distance of the samples along a line. times: the samples of play or run.
 * - through: the least length of a line inside a shape that it passes through, and near: how near an end of a line is to a shape that it starts or ends at.
 */
export const NEAT = { margin: 1, up: 0.4, down: 0.5, contrast: 3, faint: 0.15, step: 1.5, times: 4, through: 3, near: 2 };
const SIDE = 300;
/**
 * The width of a character in em, on the wide side: the advance of Nunito at weight 800 to the nearest 0.05 em. Weight 800 is 0 to 9 % wider than
 * weight 700, the weight of the style sheet (evidence/design-system-2026-11-30/mock.html), and Roboto, the font of the host now, is narrower. A character with no entry, such as a letter of another script, takes 1 em, and an emoji 1.25 em.
 */
const WIDTHS = new Map(Object.entries({ 25: "ij.,:;!'·\u2009\u202f", 30: "I |\u00a0", 35: "lJ/\\", 40: "frt()[]{}°²³", 45: "г?-*", 50: "cszстэ\"–_•↑↓\u2002",
  55: "aekvxyFLаеёзухьяГ«»", 60: "0123456789bdghnopquEZбвийклнопчЕЁ+×÷=<>#^~$€₽", 65: "PSTYдрцъЗРТУ", 70: "BCKRXмБВКСХЧЬЭЯ", 75: "ADGNUVАИЙЛП&",
  80: "HOQыДНОЦЪ…", 85: "wжфшю", 90: "mMщМФ", 95: "Ы%@½", 100: "—→←★\u2003", 105: "ЖЮ", 110: "WШ№", 115: "Щ" }).flatMap(([width, chars]) => [...chars].map((char) => [char, width / 100])));
export const widthOf = (text) => [...text].reduce((sum, char) => sum + (WIDTHS.get(char) ?? (char.codePointAt(0) >= 0x1f000 ? 1.25 : 1)), 0);
/** The template forms whose model draws its own shapes: their new screens get the check (compile.js compileAppFile). */
export const NEAT_FORMS = ["scene", "predict"];

/** The colors of the light theme of the style sheet (AlphaTheme.kt AlphaStyle.light) for the roles of a drawing (draw.js ROLES), and the stage under a picture. neat.test.js pins both to the sheet. */
const LIGHT = { default: "#1e2b28", muted: "#5f6a65", accent: "#0e6b5b", surface: "#fffdf8", success: "#19743c", warning: "#835400", error: "#ba1a1a" };
const STAGE = [243, 235, 220];
/** Both for the test that pins them. The bundle has one scope for the names of all modules, so the two short names stay inside. */
export const NEAT_SHEET = { LIGHT, STAGE };
/** The alpha of a muted shape of the host (SurfaceDrawing.kt MUTED_SHAPE_ALPHA). */
const MUTED = 56 / 255;
/** A color of a command as [red, green, blue, alpha from 0 to 1]: a hex, or a tone of a role in the light theme, mixed as draw.js colorOf mixes a tone. */
function rgbaOf(color) {
  const hex = /^#([0-9a-f]{6}|[0-9a-f]{8})$/i.exec(color ?? "");
  if (hex) { const digits = hex[1].length === 6 ? "ff" + hex[1] : hex[1], [a, r, g, b] = [0, 2, 4, 6].map((at) => parseInt(digits.slice(at, at + 2), 16)); return [r, g, b, a / 255]; }
  const [, name = "default", step = "0", alpha = "100"] = /^([a-z]+)([+-]\d)?(?:@(\d+))?$/.exec(color ?? "") ?? [], n = Number(step), mix = n > 0 ? 0.3 * n : -0.25 * n;
  const base = rgbaOf(LIGHT[name] ?? LIGHT.default);
  return [...base.slice(0, 3).map((value) => value + ((n > 0 ? 255 : 0) - value) * mix), Number(alpha) / 100];
}
/** The colors of the paint of a command: its color, or the stops of its gradient. The host draws a shape of the color "muted" with the alpha MUTED. */
const paintOf = (command) => {
  const faded = command.type !== "text" && command.color === "muted" ? MUTED : 1;
  return (command.gradient ? command.gradient.stops.map((stop) => stop.color) : [command.color ?? "default"]).map(rgbaOf).map(([r, g, b, a]) => [r, g, b, a * faded]);
};
/** A color as the eye sees it on the stage: the alpha mixes it with the stage. */
const seen = ([r, g, b, a]) => [r, g, b].map((value, index) => value * a + STAGE[index] * (1 - a));
const luminance = (rgb) => rgb.reduce((sum, value, index) => { const c = value / 255; return sum + [0.2126, 0.7152, 0.0722][index] * (c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4); }, 0);
const contrastOf = (a, b) => { const [high, low] = [luminance(a), luminance(b)].sort((x, y) => y - x); return (high + 0.05) / (low + 0.05); };

// ---- Geometry: a matrix [a, b, c, d, e, f] maps x, y to a x + c y + e, b x + d y + f, as a group of draw.js transformOf does.
const ID = [1, 0, 0, 1, 0, 0];
const apply = ([a, b, c, d, e, f], [x, y]) => [a * x + c * y + e, b * x + d * y + f];
const compose = ([a1, b1, c1, d1, e1, f1], [a2, b2, c2, d2, e2, f2]) => [a1 * a2 + c1 * b2, b1 * a2 + d1 * b2, a1 * c2 + c1 * d2, b1 * c2 + d1 * d2, a1 * e2 + c1 * f2 + e1, b1 * e2 + d1 * f2 + f1];
const scaleOf = ([a, b, c, d]) => Math.sqrt(Math.abs(a * d - b * c));
const boxOf = (points) => { const xs = points.map(([x]) => x), ys = points.map(([, y]) => y); return { left: Math.min(...xs), top: Math.min(...ys), right: Math.max(...xs), bottom: Math.max(...ys) }; };
const corners = ({ left, top, right, bottom }) => [[left, top], [right, top], [right, bottom], [left, bottom]];
/** The points of a list of path segments, with each curve sampled at 6 points. */
function flatOf(segments) {
  const out = [];
  for (const one of segments) {
    const from = out.at(-1) ?? [one.x, one.y];
    if (one.type === "quad") for (let i = 1; i <= 6; i++) { const t = i / 6, u = 1 - t; out.push([u * u * from[0] + 2 * u * t * one.cx + t * t * one.x, u * u * from[1] + 2 * u * t * one.cy + t * t * one.y]); }
    else if (one.type === "cubic") for (let i = 1; i <= 6; i++) { const t = i / 6, u = 1 - t; out.push([0, 1].map((k) => u ** 3 * from[k] + 3 * u * u * t * [one.cx1, one.cy1][k] + 3 * u * t * t * [one.cx2, one.cy2][k] + t ** 3 * [one.x, one.y][k])); }
    else if (one.type !== "close") out.push([one.x, one.y]);
  }
  return out;
}
/** Points along a polyline, one each NEAT.step. */
function along(points) {
  const out = [points[0]];
  for (let i = 1; i < points.length; i++) {
    const [[x1, y1], [x2, y2]] = [points[i - 1], points[i]], count = Math.max(1, Math.ceil(Math.hypot(x2 - x1, y2 - y1) / NEAT.step));
    for (let k = 1; k <= count; k++) out.push([x1 + ((x2 - x1) * k) / count, y1 + ((y2 - y1) * k) / count]);
  }
  return out;
}
/** True when the point is inside the region of a solid: a circle, or a polygon by the non-zero rule of an Android Path. */
function within(region, [X, Y]) {
  if (region.circle) return Math.hypot(X - region.circle[0], Y - region.circle[1]) <= region.circle[2];
  return wound(region.points, X, Y);
}
/** The distance of a point to the edge of a region. */
function edgeOf(region, [X, Y]) {
  if (region.circle) return Math.abs(Math.hypot(X - region.circle[0], Y - region.circle[1]) - region.circle[2]);
  return Math.min(...region.points.map(([x2, y2], index) => {
    const [x1, y1] = region.points.at(index - 1), dx = x2 - x1, dy = y2 - y1, t = Math.max(0, Math.min(1, ((X - x1) * dx + (Y - y1) * dy) / (dx * dx + dy * dy || 1)));
    return Math.hypot(X - x1 - t * dx, Y - y1 - t * dy);
  }));
}
/** A grid of points over a box less the margin: 9 across and 3 down. */
const gridOf = ({ left, top, right, bottom }) => [0, 1, 2].flatMap((row) => Array.from({ length: 9 }, (_, column) => [left + NEAT.margin + ((right - left - 2 * NEAT.margin) * column) / 8, top + NEAT.margin + ((bottom - top - 2 * NEAT.margin) * row) / 2]));

/**
 * The drawn items of the commands of a surface in their order: a text with its ink box, a solid with its region, and a line with its points
 * and its width. A group gives its children with its matrix and the number of its top group, so the parts of one ready thing are one group.
 * A picture of the library has no item: its box is not its outline.
 */
export function itemsOf(commands) {
  const items = [];
  let groups = 0;
  const walk = (list, matrix, group, local) => {
    for (const command of list) {
      if (command.type === "group") { walk(command.children ?? [], compose(matrix, command.transform ?? ID), group ?? ++groups, group ? local : command); continue; }
      const item = itemOf(command, matrix);
      if (item) items.push({ ...item, at: items.length, group, top: local, command, alpha: Math.min(...paintOf(command).map((rgba) => rgba[3])) });
    }
  };
  walk(commands, ID, null, null);
  return items;
}
function itemOf(command, matrix) {
  const { type } = command, scale = scaleOf(matrix), points = (list) => list.map((point) => apply(matrix, point));
  if (type === "text") {
    const size = command.size ?? 14, width = widthOf(command.text) * size;
    const left = command.align === "start" ? command.x : command.align === "end" ? command.x - width : command.x - width / 2;
    const box = boxOf(points(corners({ left, top: command.y - NEAT.up * size, right: left + width, bottom: command.y + NEAT.down * size })));
    return command.text.trim() ? { kind: "text", box, text: command.text, center: [(box.left + box.right) / 2, (box.top + box.bottom) / 2] } : null;
  }
  if (type === "rect" || type === "roundRect") return { kind: "solid", box: true, region: { points: points(corners({ left: command.x, top: command.y, right: command.x + command.width, bottom: command.y + command.height })) } };
  if (type === "circle") {
    const [a, b, c, d] = matrix, round = Math.abs(a - d) < 1e-6 && Math.abs(b + c) < 1e-6;
    return { kind: "solid", region: round ? { circle: [...apply(matrix, [command.x, command.y]), command.radius * scale] }
      : { points: points(Array.from({ length: 16 }, (_, i) => [command.x + command.radius * Math.cos((i * Math.PI) / 8), command.y + command.radius * Math.sin((i * Math.PI) / 8)])) } };
  }
  if (type === "polygon") return { kind: "solid", region: { points: points(command.points) } };
  if (type === "line") return { kind: "line", width: (command.stroke ?? 2) * scale, points: along(points([[command.x, command.y], [command.x2, command.y2]])) };
  if (type === "polyline") return { kind: "line", width: (command.stroke ?? 2) * scale, points: along(points(command.points)) };
  if (type === "arc") {
    const [rx, ry] = [command.width / 2, command.height / 2], count = Math.max(2, Math.ceil(Math.abs(command.sweep) / 6));
    const list = Array.from({ length: count + 1 }, (_, i) => { const angle = ((command.start + (command.sweep * i) / count) * Math.PI) / 180; return [command.x + rx + rx * Math.cos(angle), command.y + ry + ry * Math.sin(angle)]; });
    return { kind: "line", width: (command.stroke ?? 2) * scale, points: along(points(list)) };
  }
  if (type !== "path") return null;
  const quads = command.segments.filter((one) => one.type === "quad");
  // The solid arrow of kinds.js: seven rounded corners, whose controls are the corners of its outline, from one side of the tail to the other.
  if (command.stroke === undefined && quads.length === 7) {
    const q = quads.map((one) => [one.cx, one.cy]), tail = [(q[0][0] + q[6][0]) / 2, (q[0][1] + q[6][1]) / 2];
    return { kind: "line", arrow: true, width: Math.hypot(q[0][0] - q[6][0], q[0][1] - q[6][1]) * scale, ends: points([tail, q[3]]), points: along(points([tail, q[3]])).concat(along(points([q[2], q[3], q[4]]))) };
  }
  const list = points(flatOf(command.segments));
  if (list.length < 2) return null;
  return command.stroke === undefined ? { kind: "solid", region: { points: list } } : { kind: "line", width: command.stroke * scale, points: along(list) };
}

/**
 * The line of the plan that draws an item: by the text of a text, else by the plain numbers of the place of its own command (a turned shape keeps
 * them inside its group), else by the place of its top group (a library line use(NAME, X, Y, SIZE)). Null for a mark of the kit or a place of a formula.
 */
function ownerOf(item, parts) {
  const close = (values, wanted) => wanted && values.every((value, index) => Math.abs(value - wanted[index]) <= 0.5);
  const nums = (tree, count) => { const out = tree.args.slice(0, count).map(numberOf); return out.every((value) => value !== undefined) ? out : null; };
  const { command } = item;
  const keyOf = (tree) => {
    if (tree.name === "rect") { const n = nums(tree, 4); return n && [Math.min(n[0], n[0] + n[2]), Math.min(n[1], n[1] + n[3]), Math.abs(n[2]), Math.abs(n[3])]; }
    if (tree.name === "arrow" || tree.name === "line" || tree.name === "circle" || tree.name === "text") return nums(tree, tree.name === "circle" ? 3 : tree.name === "text" ? 2 : 4);
    const list = tree.args[0]?.k === "list" ? tree.args[0].items.slice(0, 2).map(numberOf) : null;
    return list?.every((value) => value !== undefined) ? list : null;
  };
  // A rect with stroke=true draws its outline as a closed polyline of five points.
  const outline = command.type === "polyline" && command.points.length === 5 && boxOf(command.points);
  const own = command.type === "rect" || command.type === "roundRect" ? ["rect", [command.x, command.y, command.width, command.height]]
    : outline ? ["rect", [outline.left, outline.top, outline.right - outline.left, outline.bottom - outline.top]]
    : command.type === "circle" ? ["circle", [command.x, command.y, command.radius]] : command.type === "line" ? ["line", [command.x, command.y, command.x2, command.y2]]
      : command.type === "text" ? ["text", [command.x, command.y]] : command.type === "polygon" ? ["polygon", command.points[0]]
        : item.arrow && !item.group ? ["arrow", [...item.ends[0], ...item.ends[1]]] : command.type === "path" ? ["path", [command.segments[0].x, command.segments[0].y]] : null;
  const found = own && parts.find((line) => line.tree.name === own[0] && close(own[1], keyOf(line.tree)));
  // A text of a label or of a place that is a formula has no plain place of its own: its text names its line, and its place picks one of two same texts.
  const texts = item.kind === "text" ? parts.filter((line) => line.raw.includes(JSON.stringify(item.text))) : [];
  if (texts.length) return (texts.includes(found) ? found : texts[0]).name;
  if (found) return found.name;
  if (item.top?.transform) return parts.find((line) => line.tree.name === "use" && close([item.top.transform[4], item.top.transform[5]], [1, 2].map((at) => numberOf(line.tree.args[at]))))?.name ?? null;
  return null;
}

/** The faults of the items of one state, as texts that start with the name of the line that the model should write again. */
function faultsOf(items) {
  const out = [], counts = (item) => item.alpha >= NEAT.faint && (item.kind !== "text" || (item.box.right > 0 && item.box.left < SIDE && item.box.bottom > 0 && item.box.top < SIDE));
  const texts = items.filter((one) => one.kind === "text" && counts(one)), solids = items.filter((one) => one.kind === "solid" && counts(one)), lines = items.filter((one) => one.kind === "line" && counts(one));
  const apart = (a, b) => (a.group && a.group === b.group) || (a.owner && a.owner === b.owner);
  // The holder of a text is the last shape under its middle: a box of a scheme, or a part of a thing that carries a label.
  const holderOf = (t) => solids.filter((one) => one.at < t.at && within(one.region, t.center)).at(-1), holders = new Set(texts.map(holderOf).filter(Boolean));
  const q = (text) => JSON.stringify(text), shape = (one) => (one.owner ? `the shape ${one.owner}` : "a shape"), of = (one) => (one.owner ? ` of ${one.owner}` : "");
  // An opaque solid between two items that holds the whole box hides the lower item there, such as a chip of a part name over a line.
  const hidden = (low, high, box) => solids.some((one) => one.at > low.at && one.at < high.at && one.alpha >= 0.9 && corners(box).every((point) => within(one.region, point)));
  for (const [index, b] of texts.entries()) {
    for (const a of texts.slice(0, index)) {
      if (apart(a, b) || hidden(a, b, a.box)) continue;
      const x = Math.min(a.box.right, b.box.right) - Math.max(a.box.left, b.box.left), y = Math.min(a.box.bottom, b.box.bottom) - Math.max(a.box.top, b.box.top);
      if (x > NEAT.margin && y > NEAT.margin && (b.owner || a.owner)) out.push(`${b.owner ?? a.owner}: the text ${q(b.text)} lies on the text ${q(a.text)}${b.owner ? of(a) : ""}. Move one of them, so that the two texts do not touch`);
    }
  }
  for (const t of texts.filter((one) => one.owner)) {
    const { box } = t, cut = box.left < -NEAT.margin || box.top < -NEAT.margin || box.right > SIDE + NEAT.margin || box.bottom > SIDE + NEAT.margin;
    if (cut) out.push(`${t.owner}: the edge of the picture cuts the text ${q(t.text)}. Keep each text inside the box from 0 to ${SIDE}`);
    const under = holderOf(t);
    // The host makes a text in a box, a disk, or a polygon read in both themes when the text or the shape has a role color (SurfaceDrawing.kt
    // readableOn): no fault for the model there. A text larger than its shape, and a hex text on a hex shape, stay with this check.
    const role = (command) => [command.color, ...(command.gradient?.stops.map((stop) => stop.color) ?? [])].some((color) => color && !color.startsWith("#"));
    const guarded = under && /^(rect|roundRect|circle|polygon)$/.test(under.command.type) && (role(t.command) || role(under.command)) && corners(box).every((point) => within(under.region, point));
    if (under && !apart(under, t) && !guarded) {
      const text = seen(paintOf(t.command)[0]), best = Math.max(...paintOf(under.command).map((rgba) => contrastOf(text, seen(rgba))));
      // An emoji draws in its own colors, so the color of its text gives no contrast.
      if (best < NEAT.contrast && ![...t.text].some((char) => char.codePointAt(0) >= 0x1f000)) out.push(`${t.owner}: the text ${q(t.text)} is hard to read on ${shape(under)} under it. Give the text a light color, such as "surface", on a dark shape, and a dark color, such as "ink", on a light shape`);
    }
    const grid = gridOf(box);
    // A shape with no line of its own, such as a mark of the kit or a shape whose place is a formula, cuts no text: the model cannot move it.
    for (const s of solids.filter((one) => one.owner)) {
      if (apart(s, t) || (s.at < t.at && hidden(s, t, box))) continue;
      const inside = grid.filter((point) => within(s.region, point)).length;
      if (s.at > t.at && inside) out.push(`${t.owner}: ${shape(s)} covers a part of the text ${q(t.text)}. Move the text off the shape, or draw the text after it`);
      else if (s.at < t.at && inside && inside < grid.length) {
        out.push(within(s.region, t.center) ? `${t.owner}: the text ${q(t.text)} is wider than ${shape(s)} that holds it. Write a shorter text, use a smaller size, or make the shape wider`
          : `${t.owner}: the edge of ${shape(s)} cuts the text ${q(t.text)}. Put the text fully on the shape or fully beside it`);
      }
    }
  }
  for (const l of lines) {
    const kind = l.arrow ? "arrow" : "line", half = l.width / 2;
    for (const t of texts) {
      if (apart(l, t) || !(l.owner || t.owner) || (l.at < t.at && hidden(l, t, t.box))) continue;
      const { left, top, right, bottom } = t.box;
      if (l.points.some(([x, y]) => x > left - half + NEAT.margin && x < right + half - NEAT.margin && y > top - half + NEAT.margin && y < bottom + half - NEAT.margin)) {
        out.push(l.owner ? `${l.owner}: the ${kind} passes through the text ${q(t.text)}${of(t)}. Move the ${kind} or the text, so that the ${kind} goes past the text`
          : `${t.owner}: a line passes through the text ${q(t.text)}. Move the text off the line`);
      }
    }
    if (!l.owner) continue;
    for (const s of [...holders].filter((one) => one.box && one.at < l.at && !apart(one, l) && one.owner)) {
      const near = (point) => within(s.region, point) || edgeOf(s.region, point) <= half + NEAT.near, flags = l.points.map((point) => within(s.region, point));
      if (near(l.points[0]) || near(l.points.at(-1))) continue;
      let run = 0, longest = 0;
      for (const flag of flags) { run = flag ? run + 1 : 0; longest = Math.max(longest, run); }
      if (longest * NEAT.step >= NEAT.through) out.push(`${l.owner}: the ${kind} passes through ${shape(s)}. Start or end the ${kind} at the edge of a shape, or lead it around the shape`);
    }
  }
  // Two boxes of a scheme, each with a word in it, touch or overlap when neither holds the other. The parts of a thing with a letter or a number on
  // them, such as the two poles of a magnet, may touch.
  const words = new Set(texts.filter((t) => /\p{L}{2}/u.test(t.text)).map(holderOf));
  const boxes = [...holders].filter((one) => one.box && one.owner && words.has(one)).map((one) => ({ ...one, rect: boxOf(one.region.points) }));
  for (const [index, b] of boxes.entries()) {
    for (const a of boxes.slice(0, index)) {
      const [r, s] = [a.rect, b.rect], holds = (x, y) => x.left <= y.left && x.top <= y.top && x.right >= y.right && x.bottom >= y.bottom;
      const touch = Math.min(r.right, s.right) - Math.max(r.left, s.left) > -NEAT.margin && Math.min(r.bottom, s.bottom) - Math.max(r.top, s.top) > -NEAT.margin;
      if (!apart(a, b) && touch && !holds(r, s) && !holds(s, r)) out.push(`${b.owner}: the box touches the box ${a.owner}. Keep a gap between the boxes, or put one inside the other`);
    }
  }
  return out;
}

/** Each node of a ui. */
const nodesOf = (node) => [node, ...(node.children ?? []).flatMap(nodesOf)];
const request = (state, event) => ({ artifactId: "neat", revision: 0, state, event });
/** A still run of each value that play or run moves: the time samples set the value itself. */
const STILL = { from: 0, to: 0, start: 0, end: 0, at: 0, loop: 0 };

/**
 * The states that the check draws: the first state, each option of a choice or a steps control, the two ends of a slider, and NEAT.times
 * values of $/t from FROM to TO of a play or a run line at the first value of the control.
 */
function statesOf(definition, app, read) {
  const first = definition.initialState, control = nodesOf(definition.ui).find((node) => node.action === "v_field"), states = [first];
  const values = control?.options?.map((option) => option.value) ?? (control?.type === "slider" ? [control.min, control.max] : []);
  for (const value of values) states.push(handle(request(first, { type: control.type === "slider" ? "liveInput" : "action", actionId: "v_field", value }), app).state);
  const time = read.lines.find((line) => (line.name === "play" || line.name === "run") && line.tree), field = app.fields.find(([root]) => root === "t")?.[1];
  if (time && app.anim && field && !field.includes(".")) {
    const [from, to] = [1, 2].map((at) => numberOf(time.tree.args[at]));
    const still = Object.fromEntries(app.anim.keys.map(([, key]) => [key, STILL]));
    for (let k = 1; k <= NEAT.times; k++) states.push({ ...first, [field]: from + ((to - from) * k) / NEAT.times, [app.anim.field]: still });
  }
  return states;
}

/**
 * The neatness faults of a compiled template screen whose model draws shapes: definition is its definition, and read is the read of its kept
 * text (template.js readTemplate), whose part lines own the faults. Each fault is a text "NAME: message", once for all states.
 */
export function neatFaults(definition, read) {
  const app = dataOf(definition), parts = read.lines.filter((line) => line.tree?.k === "call" && /^s\d+$/.test(line.name)), out = new Set();
  for (const state of statesOf(definition, app, read)) {
    // A moving value shows the state at the start of its run, as compile.js frameOf draws it.
    const starts = app.anim ? Object.values(state?.[app.anim.field] ?? {}).map((run) => run?.start).filter((start) => Number.isFinite(start) && start > 0) : [];
    const surfaces = handle(request(state, { type: "open" }), app, Math.min(Date.now(), ...starts)).surfaces ?? {};
    for (const { commands = [] } of Object.values(surfaces)) {
      const items = itemsOf(commands);
      for (const item of items) item.owner = ownerOf(item, parts);
      faultsOf(items).forEach((fault) => out.add(fault));
    }
  }
  return [...out];
}
