// The one style of a template scene (docs/superpowers/specs/2026-11-30-one-style-design.md, section 5): the drawing of a scene(...) or a predict(...) plan takes
// the style of the ready pictures of the content base, soft 3D with the light from the upper left, round forms, and no outline. The kit writes
// the style into the shape lines of the expansion when it compiles the plan, so the lines that the model wrote (kept) and the prompt do not
// change, and the run-time of each app only reads soft=N of a shape (draw.js SOFT). The run-time is in the source of each app, and the source
// has a cap (emit.js MAX_SOURCE_BYTES), so the rules are here and not in the run-time.
//
// The pass reads each shape by its kind, its color, and its size. Each opaque filled shape of 8 units or more each way is a thing with a
// shading and a soft shadow in any tone (fix round of 2026-11-30: the cart of predict is accent and ink). A smaller one, and a part of a role
// tone at a part alpha, is a diagram part with a light shadow. A rule that needs the place or the size of a shape reads only plain numbers:
// a shape whose size is a formula is a thing.

import { parseExpression, show } from "./dsl.js";
import { HEX, TONE, isColor } from "./core.js";
import { KINDS, fixed } from "./kinds.js";
import { colorOf } from "./draw.js";
import { namedColor, numberOf, toneColor, isText } from "./form-base.js";
import { UNITS, ellipse, entryOf, pictureBox } from "./library.js";

/** The side of the box of a scene (form-base.js WIDTH and HEIGHT), and how near an edge of it a ground or a sky reaches. */
const SIDE = 300, NEAR = 5;
/** The least size each way of a thing with a shading, in scene units: a smaller filled shape is a dot of a diagram. */
const SMALL = 8;
/** How far the bottom of a picture may be from the top of a ground for its contact shadow, in scene units (section 5, rule 4). */
const STANDS = 14;
/** The switch of the pass: the tests of the shape kinds and of the library read the plain drawing with it off (soft.test.js tests the style). */
export const STYLE = { on: true };
/**
 * The style of each form head of templateHead (app/src/main/assets/appfile/prompt.json): a drawing of things is styled, and a data visual is
 * flat. soft.test.js pins the keys to templateHead, so a new head fails a test until it has a class here.
 */
export const FORMS = {
  scene: "styled", // the free shapes, the elements, and the pictures of a scene
  predict: "styled", // the free shapes of the experiment of a task
  items: "styled", // a sign and a label: texts, which stay flat
  collect: "styled", // the pieces to count and their places
  show: "styled", // one picture of the base
  set: "styled", // pictures in tiles
  read: "styled", // the tiles of the units of a word, and its picture
  cells: "flat", // a count of cells with its share in percent: a number visual
  compare: "flat", // rows of values: a data visual with no drawing
  table: "flat", // rows and columns of values, with no drawing
  chart: "flat", // a chart of values
  nodata: "flat", // a text that no source holds the values, with no drawing
};
/** True when the drawing of a form head takes the one style. */
export const styledForm = (word) => STYLE.on && FORMS[word] === "styled";
/** The codes of soft=N (draw.js SOFT). */
const THING = 1, THING_LINE = 2, PART = 3, PART_LINE = 4, AIR = 5, GROUND = 6, SKY = 7, EDGE = 8, CONTACT = 10;
/** A shape with its own shading: the soft shadow of a thing alone (code 2 rounds only the ends of a stroke). */
const SHADOWED = THING_LINE;
/** The role tones that the dark theme makes light (TONES of core.js). */
const LIGHT_IN_DARK = /^(ink|accent|success|warning|error)$/;
/**
 * The sky: the card is lighter at its top, and the whitening fades out toward the ground. It reaches far past the box, because a tall stage
 * of a phone shows the scene past its box (a sky from y -40 showed its edge there), and in the dark theme the host mixes it toward the card
 * (SKY in draw.js SOFT).
 */
const SKY_LINE = `rect(-150, -300, 600, 660, "#b3ffffff", 0, gradient="#00ffffff", soft=${SKY})`;

/** The color text of a shape (a plain text of the line, or the first color text of a formula such as a ? "water" : "land"), as Alphy's color. */
function colorOfTree(tree) {
  const at = KINDS[tree.name]?.args.length, node = at === undefined ? undefined : tree.args[at];
  const texts = [];
  const visit = (one) => { if (isText(one)) texts.push(one.v); else if (one && typeof one === "object") Object.values(one).forEach(visit); };
  visit(node);
  // The first text of a formula that is a color: a formula can compare the value with a text first (area_model of the base).
  const text = node === undefined ? "ink" : texts.find((one) => isColor(one) || namedColor(one));
  if (text === undefined) return null;
  return isColor(text) ? colorOf(text) : namedColor(text) ?? null;
}
const opaque = (color) => HEX.test(color) && (color.length === 7 || /^#ff/i.test(color));
/** A role tone that Alphy draws at a low alpha: muted (SurfaceDrawing MUTED_SHAPE_ALPHA), or a tone at 50 % or less. */
const faint = (color) => /^muted/.test(color) || Number(/@(\d+)$/.exec(color)?.[1] ?? 100) <= 50;
/** A water tone is blue, and water gets no hill. */
const blue = (hex) => { const [r, g, b] = [1, 3, 5].map((at) => parseInt(hex.slice(-6).slice(at - 1, at + 1), 16)); return b > r + 30 && b > g; };
const numbers = (nodes) => { const out = nodes.map(numberOf); return out.every((value) => value !== undefined) ? out : null; };
/** The box of a shape of plain numbers as {left, top, right, bottom}, else null. */
function boxOfTree(tree) {
  const { name, args } = tree;
  if (name === "rect") { const n = numbers(args.slice(0, 4)); return n && { left: Math.min(n[0], n[0] + n[2]), top: Math.min(n[1], n[1] + n[3]), right: Math.max(n[0], n[0] + n[2]), bottom: Math.max(n[1], n[1] + n[3]) }; }
  if (name === "circle") { const n = numbers(args.slice(0, 3)); return n && { left: n[0] - n[2], top: n[1] - n[2], right: n[0] + n[2], bottom: n[1] + n[2] }; }
  if ((name === "polygon" || name === "path") && args[0]?.k === "list") {
    const n = numbers(args[0].items);
    if (!n || n.length < 4) return null;
    const xs = n.filter((_, index) => index % 2 === 0), ys = n.filter((_, index) => index % 2 === 1);
    return { left: Math.min(...xs), top: Math.min(...ys), right: Math.max(...xs), bottom: Math.max(...ys) };
  }
  return null;
}
/** The size of a shape each way as [width, height] from plain numbers, also at a place that is a formula, else null. */
function sizeOfTree(tree) {
  const { name, args } = tree;
  if (name === "rect") return numbers(args.slice(2, 4))?.map(Math.abs) ?? null;
  if (name === "circle") { const r = numberOf(args[2]); return r === undefined ? null : [2 * r, 2 * r]; }
  const box = boxOfTree(tree);
  return box && [box.right - box.left, box.bottom - box.top];
}
const flag = (tree, key) => tree.named[key]?.k === "lit" && tree.named[key].v === true;
/** A shape that draws a filled area: a circle, a box, a polygon, a closed path, or a solid arrow, with no stroke=true. */
const filled = (tree) => !flag(tree, "stroke") && (["circle", "rect", "polygon", "arrow"].includes(tree.name) || (tree.name === "path" && flag(tree, "closed")));
/** A shape that draws a line: a line, an arc, an open path, or an outline. */
const lined = (tree) => ["line", "arc"].includes(tree.name) || (tree.name === "path" && !flag(tree, "closed")) || flag(tree, "stroke");
/** A shape that you can see through: opacity= below 1, or a formula of it. */
const seeThrough = (tree) => tree.named.opacity && !(numberOf(tree.named.opacity) >= 1);
const covers = (box) => box && box.left <= NEAR && box.top <= NEAR && box.right >= SIDE - NEAR && box.bottom >= SIDE - NEAR;
const grounded = (box) => box && box.left <= NEAR && box.right >= SIDE - NEAR && box.bottom >= SIDE - NEAR && box.top >= SIDE * 0.4 && box.top < SIDE - NEAR;

/** A shape line with more named arguments, and its visible= test as the text of a named argument. */
const more = (tree, named) => show({ ...tree, named: { ...tree.named, ...named } });
const lit = (v) => ({ k: "lit", v });
const shown = (tree) => (tree.named.visible ? `, visible=${show(tree.named.visible)}` : "");
/** A line or an arc of a width of 3 at least: the width is the argument after the color (kinds.js last), 2 or 3 by default. */
function thick(tree) {
  const at = KINDS[tree.name].args.length + 1, width = tree.args[at];
  if (KINDS[tree.name].last !== "width" || (width && !(numberOf(width) < 3))) return tree;
  const args = [...tree.args];
  if (args.length === at - 1) args.push(lit("ink"));
  args[at] = lit(3);
  return { ...tree, args };
}

/**
 * A ground: a box gets a gentle hill that stays within 3 units of its line at the center, so the things on the ground still stand on it, and
 * a light edge along its top. A ground of water, and the lower one of two grounds, has no hill. The run-time shades it from its top (GROUND).
 */
function groundLines(tree, box, hill, color) {
  const { left: L, top: T, right: R, bottom: B } = box, box4 = tree.name === "rect";
  // Nine points of a long low wave: highest at x 40, on the plan line less 1 at the center, lowest at x 260 (the look target, mock.py).
  const top = Array.from({ length: 9 }, (_, index) => { const x = L + ((R - L) * index) / 8; return [x, T - 1 - 2.5 * Math.cos((2 * Math.PI * (x - 40)) / 440)]; }).flat().map(fixed);
  const edge = toneColor(color, "+2", 75), when = shown(tree);
  if (box4 && hill) {
    const rest = { ...tree.named };
    delete rest.visible;
    const named = Object.entries(rest).filter(([key]) => key === "gradient").map(([key, node]) => `, ${key}=${show(node)}`).join("");
    return [`path([${[...top, R, B, L, B].map(fixed).join(", ")}], ${show(tree.args[4] ?? lit("ink"))}, closed=true${named}, soft=${GROUND}${when})`,
      `path([${top.join(", ")}], ${JSON.stringify(edge)}, 2.5, soft=${EDGE}${when})`];
  }
  const out = [more(tree, { soft: lit(GROUND) })];
  if (box4) out.push(`line(${fixed(L)}, ${fixed(T + 1)}, ${fixed(R)}, ${fixed(T + 1)}, ${JSON.stringify(edge)}, 2.5, soft=${EDGE}${when})`);
  return out;
}

/**
 * One shape of the plan in its style (no ground, no sky): a thing of 8 units or more, a line of a thing, a small part, or a diagram line.
 * Others stay as they are.
 */
function shapeLines(tree) {
  // each(...) takes the style of its shape: a shadow costs no gradient stop, and a shading costs two for each copy (draw.js LIMITS).
  if (tree.k === "call" && tree.name === "each" && tree.args[1]?.k === "call") return [show({ ...tree, args: [tree.args[0], parseExpression(shapeLines(tree.args[1])[0])] })];
  const color = tree.k === "call" && Object.hasOwn(KINDS, tree.name) && KINDS[tree.name].prompt !== null ? colorOfTree(tree) : null;
  if (!color || tree.name === "text" || flag(tree, "glow") || seeThrough(tree)) return [show(tree)];
  const hex = HEX.test(color);
  if (hex ? !opaque(color) : faint(color)) return [show(tree)];
  if (lined(tree)) return [more(thick(tree), { soft: lit(hex ? THING_LINE : PART_LINE) })];
  if (!filled(tree)) return [show(tree)];
  // A solid arrow is a diagram part (rule 5): a shading made a pale spot in the shaft of the predict arrow (look sheets of 2026-11-30).
  const size = sizeOfTree(tree), thing = tree.name !== "arrow" && (hex || !/@\d+$/.test(color)) && !(size && Math.min(...size) < SMALL);
  // A box of a diagram gets round corners: the argument after its color is its radius.
  const round = !hex && tree.name === "rect" && size && !tree.args[5] && Math.min(...size) >= 4
    ? { ...tree, args: [...tree.args.slice(0, 4), tree.args[4] ?? lit("ink"), lit(fixed(Math.min(8, size[0] / 4, size[1] / 4)))] } : tree;
  if (!thing) return [more(round, { soft: lit(PART) })];
  // A role tone writes its shading as a gradient of its own steps, which the host mixes in the theme: the run-time knows ink only as the role
  // default, which has no tone steps in the kit. The dark theme makes ink, accent, and the status tones light, and a lighter step of a light
  // color is almost the same, so their shading ends one step darker (dark look sheets of 2026-11-30: flat white wheels).
  const at = KINDS[tree.name].args.length, raw = tree.args[at] ?? lit("ink"), [, name, step = 0] = (!hex && !tree.named.gradient && isText(raw) && TONE.exec(raw.v)) || [];
  if (!name) return [more(round, { soft: lit(THING) })];
  const tone = (n) => lit(`${name}${n > 0 ? "+" : ""}${n || ""}`), args = [...round.args];
  args[at] = tone(Math.min(3, Number(step) + 1));
  return [more({ ...round, args }, { gradient: tone(LIGHT_IN_DARK.test(name) ? Math.max(-3, Number(step) - 1) : Number(step)), radial: lit(1), soft: lit(SHADOWED) })];
}

/**
 * The shapes of a ready picture of the library (its group from library.js useShapes): on a ground, a soft contact shadow under it; in the air,
 * a lift shadow on its picture (AIR). A picture whose place or size is a formula is in the air.
 */
function pictureLines(tree, shapes, grounds) {
  const found = entryOf(tree.args[0]?.v)?.entry;
  if (!found?.file) return shapes;
  const [x, y, size] = [1, 2, 3].map((index) => numberOf(tree.args[index])), [w, h] = pictureBox(found), k = size / UNITS;
  const bottom = y + (h / 2) * k;
  if ([x, y, size].every(Number.isFinite) && grounds.some((box) => Math.abs(bottom - box.top) <= STANDS && x >= box.left && x <= box.right)) {
    const rx = fixed(Math.max(8, w * k * 0.27)), ry = fixed(Math.max(3, rx * 0.12));
    return [`path([${ellipse([fixed(x), fixed(bottom - 1), rx, ry]).join(", ")}], "#26221c0c", smooth=true, closed=true, soft=${CONTACT}${shown(tree)})`, ...shapes];
  }
  return shapes.map((text) => text.replace(/\bimage\(([^()]*)\)/g, `image($1, soft=${AIR})`));
}

/**
 * The shapes of a scene in the one style, from its shape lines (parts) and their shapes as the scene draws them (used, from shapesOf): a sky
 * first, unless the plan fills the box itself, then each ground, thing, line, diagram part, and picture in its style. A line of the library
 * that is an element or a drawn object keeps its own look (elements.js, library.js), and an each(...) line stays as it is, as each shading
 * costs gradient stops of the limits of one reply (draw.js LIMITS).
 */
export function softShapes(parts, used) {
  const facts = parts.map(({ tree }) => {
    const shape = tree.k === "call" && Object.hasOwn(KINDS, tree.name) && KINDS[tree.name].prompt !== null, color = shape ? colorOfTree(tree) : null, box = shape ? boxOfTree(tree) : null;
    return { tree, color, box, ground: shape && filled(tree) && HEX.test(color ?? "") && opaque(color) && !seeThrough(tree) && tree.name !== "circle" && grounded(box) };
  });
  const grounds = facts.filter((one) => one.ground), hill = grounds.filter((one) => !blue(one.color)).sort((a, b) => a.box.top - b.box.top)[0];
  // A scene with no shape yet (the first lines of a stream) draws nothing, and a plan that fills the box has its own sky.
  const sky = !parts.length || facts.some((one) => one.color && covers(one.box) && filled(one.tree));
  const out = sky ? [] : [SKY_LINE];
  facts.forEach((one, index) => {
    const { tree, color, box } = one;
    if (tree.k === "call" && tree.name === "use") out.push(...pictureLines(tree, used[index].shapes, grounds.map((ground) => ground.box)));
    else if (one.ground) out.push(...groundLines(tree, box, one === hill, color));
    // A sky of the plan keeps its own colors in both themes: a mix of a blue sky toward an amber card is an olive (look sheets, ramp).
    else if (color && covers(box) && filled(tree)) out.push(show(tree));
    else out.push(...shapeLines(tree));
  });
  return out;
}

/**
 * The shapes of a drawing that the kit writes for a styled form (collect, show, set, read), in the one style: each shape, also the shape of an
 * each(...), by the rules of a scene, and a picture with a lift shadow. A card of tiles is no scene, so it gets no sky and no ground.
 */
export function softDrawn(text) {
  return parseExpression(`[${text}]`).items.map((tree) => (tree.k === "call" && (tree.name === "image" || tree.name === "group")
    ? show(tree).replace(/\bimage\(([^()]*)\)/g, `image($1, soft=${AIR})`) : shapeLines(tree).join(", "))).join(", ");
}
