// The one style of a template scene (docs/superpowers/specs/2026-11-30-one-style-design.md, section 5): the drawing of a scene(...) plan takes
// the style of the ready pictures of the content base, soft 3D with the light from the upper left, round forms, and no outline. The kit writes
// the style into the shape lines of the expansion when it compiles the plan, so the lines that the model wrote (kept) and the prompt do not
// change, and the run-time of each app only reads soft=N of a shape (draw.js SOFT). The run-time is in the source of each app, and the source
// has a cap (emit.js MAX_SOURCE_BYTES), so the rules are here and not in the run-time.
//
// The pass reads each shape by its kind and its color: a world tone (water, land, sun, sand, wood, a color name, or a hex) is a thing of the
// world, and a role tone (ink, muted, accent, a status, surface) a part of a diagram. A rule that needs the place or the size of a shape reads
// only plain numbers: a shape whose box is a formula takes its style by its kind and its color only.

import { show } from "./dsl.js";
import { HEX, isColor } from "./core.js";
import { KINDS, fixed } from "./kinds.js";
import { colorOf } from "./draw.js";
import { namedColor, numberOf, toneColor, isText } from "./form-base.js";
import { UNITS, ellipse, entryOf, pictureBox } from "./library.js";

/** The side of the box of a scene (form-base.js WIDTH and HEIGHT), and how near an edge of it a ground or a sky reaches. */
const SIDE = 300, NEAR = 5;
/** How far the bottom of a picture may be from the top of a ground for its contact shadow, in scene units (section 5, rule 4). */
const STANDS = 14;
/** The switch of the pass: the tests of the shape kinds and of the library read the plain drawing with it off (soft.test.js tests the style). */
export const STYLE = { on: true };
/** The codes of soft=N (draw.js SOFT). */
const THING = 1, THING_LINE = 2, PART = 3, PART_LINE = 4, AIR = 5, GROUND = 6, SKY = 7, EDGE = 8, CONTACT = 10;
/**
 * The sky: the card is lighter at its top, and the whitening fades out toward the ground. It reaches far past the box, because a tall stage
 * of a phone shows the scene past its box (a sky from y -40 showed its edge there), and in the dark theme the host mixes it toward the card
 * (SKY in draw.js SOFT).
 */
const SKY_LINE = `rect(-150, -300, 600, 660, "#b3ffffff", 0, gradient="#00ffffff", soft=${SKY})`;

/** The color text of a shape (a plain text of the line, or the first text of a formula such as a ? "water" : "land"), as Alphy's color. */
function colorOfTree(tree) {
  const at = KINDS[tree.name]?.args.length, node = at === undefined ? undefined : tree.args[at];
  const texts = [];
  const visit = (one) => { if (isText(one)) texts.push(one.v); else if (one && typeof one === "object") Object.values(one).forEach(visit); };
  visit(node);
  const text = node === undefined ? "ink" : texts[0];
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

/** One shape of the plan in its style (no ground, no sky): a thing, a line of a thing, a diagram part, or a diagram line. Others stay as they are. */
function shapeLines(tree) {
  const color = tree.k === "call" && Object.hasOwn(KINDS, tree.name) && KINDS[tree.name].prompt !== null ? colorOfTree(tree) : null;
  if (!color || tree.name === "text" || flag(tree, "glow") || seeThrough(tree)) return [show(tree)];
  if (HEX.test(color)) {
    if (!opaque(color)) return [show(tree)];
    if (lined(tree)) return [more(thick(tree), { soft: lit(THING_LINE) })];
    return filled(tree) ? [more(tree, { soft: lit(THING) })] : [show(tree)];
  }
  if (faint(color)) return [show(tree)];
  if (lined(tree)) return [more(thick(tree), { soft: lit(PART_LINE) })];
  if (!filled(tree)) return [show(tree)];
  // A box of a diagram gets round corners: the argument after its color is its radius.
  const box = boxOfTree(tree), round = tree.name === "rect" && box && !tree.args[5] && box.right - box.left >= 4 && box.bottom - box.top >= 4
    ? { ...tree, args: [...tree.args.slice(0, 4), tree.args[4] ?? lit("ink"), lit(fixed(Math.min(8, (box.right - box.left) / 4, (box.bottom - box.top) / 4)))] } : tree;
  return [more(round, { soft: lit(PART) })];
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
