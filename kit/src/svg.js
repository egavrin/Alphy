// The reader of a picture (docs/superpowers/specs/2026-11-30-svg-pictures-design.md, section 4): a strict subset of SVG, one element on each
// line, as Alphy's drawing commands (GraphicsContract.frame). The app draws them with its one renderer, so no SVG reaches the screen: the
// reader keeps each element and attribute that it knows, and drops and counts each other one, an unknown element with all that it holds.
// Only the compile step reads this module. The run-time draws the commands that it gives (templates/picture.js).

import { widthOf } from "./neat.js";

/** The side of the box of a picture in units (form-base.js WIDTH and HEIGHT). */
const VIEW = 300;
/**
 * The ink, muted, and accent colors of the style sheet (AlphaTheme.kt AlphaStyle.light) as roles of the theme: a text or a line in one of them
 * reads on the stage of both themes. A fill keeps its own color in both themes, as a ready picture of the base does. Each other color stays.
 */
const ROLES = { "#1e2b28": "default", "#5f6a65": "muted", "#0e6b5b": "accent" };
/** The surface colors of the style sheet (canvas, card, stage, and bubble): a rect of one of them over the whole drawing is the stage itself. */
const SURFACES = new Set(["#fbf5ec", "#fffdf8", "#f3ebdc", "#f1e8d9"]);
/** The edges of the drawing area of the prompt (x and y from 12 to 288), and the room between a label and the edge of its box. */
const AREA = [12, 288], PAD = 4;
/** The basic color names. */
const NAMES = { black: "#000000", white: "#ffffff", red: "#ff0000", green: "#008000", blue: "#0000ff", yellow: "#ffff00", gray: "#808080", grey: "#808080",
  silver: "#c0c0c0", maroon: "#800000", purple: "#800080", fuchsia: "#ff00ff", magenta: "#ff00ff", lime: "#00ff00", olive: "#808000", navy: "#000080",
  teal: "#008080", aqua: "#00ffff", cyan: "#00ffff", orange: "#ffa500", pink: "#ffc0cb", brown: "#a52a2a", gold: "#ffd700" };
const SHAPES = new Set(["rect", "circle", "ellipse", "line", "polyline", "polygon", "path"]);
/** The attributes that each element keeps (PAINT on each element that draws or holds elements). Each other attribute is dropped and counted. */
const PAINT = ["fill", "stroke", "stroke-width", "stroke-linecap", "stroke-linejoin", "stroke-dasharray", "opacity", "fill-opacity", "stroke-opacity", "transform",
  "font-size", "font-weight", "font-family", "text-anchor", "dominant-baseline", "id", "data-step", "data-from"];
const OWN = { svg: ["viewBox", "xmlns", "xmlns:xlink", "version", "width", "height", "preserveAspectRatio"], g: [], rect: ["x", "y", "width", "height", "rx", "ry"],
  circle: ["cx", "cy", "r"], ellipse: ["cx", "cy", "rx", "ry"], line: ["x1", "y1", "x2", "y2"], polyline: ["points"], polygon: ["points"], path: ["d"],
  text: ["x", "y", "dx", "dy"], tspan: ["x", "y", "dx", "dy"] };
const GRADIENT = ["id", "x1", "y1", "x2", "y2", "cx", "cy", "r", "fx", "fy", "gradientUnits"];
const KEEP = { ...Object.fromEntries(Object.entries(OWN).map(([name, list]) => [name, new Set([...PAINT, ...list])])), defs: new Set(["id"]),
  linearGradient: new Set(GRADIENT), radialGradient: new Set(GRADIENT), stop: new Set(["offset", "stop-color", "stop-opacity"]), desc: new Set(), title: new Set() };
/** The tokens of the text: a comment, a doctype, a CDATA part, a processing instruction, an end tag, a start tag, a broken tag, or text. */
const TOKEN = /<!--[\s\S]*?(?:-->|$)|<!DOCTYPE[^[>]*(?:\[[\s\S]*?\])?\s*>?|<!\[CDATA\[[\s\S]*?(?:\]\]>|$)|<\?[\s\S]*?(?:\?>|$)|<\/([A-Za-z][\w:.-]*)\s*>|<([A-Za-z][\w:.-]*)((?:\s+[^\s"'<>/=]+\s*=\s*(?:"[^"<]*"|'[^'<]*'))*)\s*(\/?)>|<[^<]*|[^<]+/gi;
const ATTRIBUTE = /([^\s"'<>/=]+)\s*=\s*(?:"([^"<]*)"|'([^'<]*)')/g;
const IDENTITY = [1, 0, 0, 1, 0, 0];
/** The tangent factor of a cubic curve for a quarter of a circle. */
const KAPPA = 0.5523;

/** A number with 2 decimals, as the kit's numbers have, and no -0. */
const num = (value) => Math.round(value * 100) / 100 + 0;
const clamp = (value, low, high) => Math.min(high, Math.max(low, value));
/** A length of SVG: a number, with px or no unit, or a percent of the box. NaN for each other text. */
const length = (text, whole = VIEW) => (text === undefined ? NaN : /%\s*$/.test(text) ? (parseFloat(text) / 100) * whole : parseFloat(text));
const numbersIn = (text) => (String(text ?? "").match(/[+-]?(?:\d+\.?\d*|\.\d+)(?:e[+-]?\d+)?/gi) ?? []).map(Number);
const ENTITIES = { amp: "&", lt: "<", gt: ">", quot: '"', apos: "'" };

/**
 * The picture of an SVG text as {chunks, drawn, dropped, closed}: chunks are the commands of the elements in their order, split where the
 * condition of a step changes (when: [{step: K}] for a group with data-step="K", [{from: K}] for data-from="K", [] for an element outside
 * such groups). drawn counts the elements that gave commands, dropped counts each item that the reader left out by its name ("<script>",
 * "@onclick", "&boom;", "broken tag"), and closed is true after </svg>. A line that is not complete and a text with no end tag wait: they
 * give nothing until they are complete, so the lines so far of a stream draw only what the whole reply draws too. A group with no end tag
 * still draws what it holds. The reader never throws.
 */
export function readSvg(text) {
  const dropped = {}, drop = (name) => { dropped[name] = (dropped[name] ?? 0) + 1; }, gradients = new Map(), pending = [];
  const root = { name: "#root", state: { opacity: 1, matrix: IDENTITY, when: [] } };
  const stack = [root];
  let closed = false, seen = false;
  for (const [token, end, start, rawAttributes, self] of String(text).matchAll(TOKEN)) {
    const top = stack.at(-1);
    if (end !== undefined) {
      const at = stack.findLastIndex((frame) => frame.name === end);
      if (at > 0) {
        for (const frame of stack.splice(at)) frame.close?.();
        if (end === "svg" && at === 1) closed = true;
      }
      continue;
    }
    if (start === undefined) {
      if (token.startsWith("<!--") || token.startsWith("<?")) continue;
      if (/^<!DOCTYPE/i.test(token)) drop("<!DOCTYPE>");
      else if (token.startsWith("<![CDATA[")) drop("<![CDATA[>");
      else if (token.startsWith("<")) drop("broken tag");
      else if (top.text) top.text(token, drop);
      else if (token.trim() && !top.quiet && !top.skip) drop("stray text");
      continue;
    }
    const frame = { name: start };
    if (!self) stack.push(frame);
    if (top.skip) { frame.skip = true; continue; }
    const known = KEEP[start] && !(start === "svg" && seen) && !(start === "stop" && !top.gradient) && !(start === "tspan" && !top.text)
      && !((SHAPES.has(start) || start === "text" || start === "g") && top.gradient);
    if (!known) { drop(`<${start}>`); frame.skip = true; continue; }
    const attributes = {};
    for (const [, name, double, single] of rawAttributes.matchAll(ATTRIBUTE)) {
      if (!KEEP[start].has(name)) drop(`@${name}`);
      else attributes[name] = decode(double ?? single ?? "", drop);
    }
    if (start === "desc" || start === "title") { frame.skip = frame.quiet = true; continue; }
    if (start === "defs") { frame.defs = true; frame.state = top.state; continue; }
    if (start === "linearGradient" || start === "radialGradient") {
      const done = { type: start === "linearGradient" ? "linear" : "radial", attributes, stops: [] }, register = () => { if (attributes.id) gradients.set(attributes.id, done); };
      if (self) register(); else { frame.gradient = done; frame.close = register; frame.quiet = true; }
      continue;
    }
    if (start === "stop") {
      const color = colorOf(attributes["stop-color"] ?? "black");
      const alpha = clamp(Number(attributes["stop-opacity"] ?? 1), 0, 1) * (color?.alpha ?? 1);
      top.gradient.stops.push({ offset: clamp(attributes.offset?.trim().endsWith("%") ? parseFloat(attributes.offset) / 100 : Number(attributes.offset ?? 0) || 0, 0, 1),
        hex: color?.hex ?? "#000000", alpha: Number.isFinite(alpha) ? alpha : 1 });
      if (!self) frame.skip = frame.quiet = true;
      continue;
    }
    const state = stateOf(top.state, attributes, drop);
    if (start === "svg") {
      seen = true;
      const box = numbersIn(attributes.viewBox);
      if (box.length === 4 && box[2] > 0 && box[3] > 0) {
        const scale = Math.min(VIEW / box[2], VIEW / box[3]);
        state.matrix = times(state.matrix, [scale, 0, 0, scale, (VIEW - box[2] * scale) / 2 - box[0] * scale, (VIEW - box[3] * scale) / 2 - box[1] * scale]);
      }
    }
    frame.state = state;
    if (top.defs || top.inDefs) frame.inDefs = true;
    if (start === "g" || start === "svg") continue;
    if (frame.inDefs) { drop(`<${start}> in <defs>`); frame.skip = true; continue; }
    if (SHAPES.has(start)) {
      pending.push({ when: state.when, matrix: state.matrix, make: (areas) => shapeCommands(start, attributes, state, gradients, areas) });
      if (!self) frame.skip = frame.quiet = true;
      continue;
    }
    if (start === "tspan") {
      const run = top.textRun(attributes, state);
      frame.text = run.add;
      continue;
    }
    // A text: its runs (a tspan with x or y starts a run of its own) draw at its end tag only.
    const runs = [], begin = (own, at, inherited) => {
      const x = numbersIn(own.x)[0] ?? at.x, y = numbersIn(own.y)[0] ?? at.y;
      const run = { x: x + (numbersIn(own.dx)[0] ?? 0), y: y + (numbersIn(own.dy)[0] ?? 0), state: inherited, parts: [] };
      runs.push(run);
      return run;
    };
    let current = begin(attributes, { x: 0, y: 0 }, state);
    frame.text = (piece, dropping) => current.parts.push(decode(piece, dropping));
    frame.textRun = (own, inner) => {
      if (own.x === undefined && own.y === undefined) return { add: frame.text };
      current = begin(own, current, inner);
      return { add: frame.text };
    };
    if (self) continue;
    frame.close = () => {
      const made = runs.map((run) => ({ run, text: run.parts.join("").replace(/\s+/g, " ").replace(/[\u0000-\u001f\u007f]/g, "").trim() })).filter((one) => one.text);
      pending.push({ when: state.when, matrix: state.matrix, make: (areas) => made.flatMap(({ run, text }) => textCommand(run, text, gradients, areas)) });
    };
  }
  return { ...chunked(pending, drop), dropped, closed };
}

/** The elements as chunks of one condition each. The elements of one chunk with one transform share one group. */
function chunked(pending, drop) {
  const chunks = [], areas = [];
  let drawn = 0;
  for (const item of pending) {
    const mark = areas.length, made = valid(item.matrix) ? item.make(areas) : [];
    if (!made.length) continue;
    // The app refuses the whole frame for one such number (GraphicsContract.frame), so the element is left out alone.
    if (!made.every((command) => fits(command, item.matrix))) { areas.length = mark; drop("out of range"); continue; }
    drawn++;
    let chunk = chunks.at(-1);
    if (!chunk || JSON.stringify(chunk.when) !== JSON.stringify(item.when)) chunks.push(chunk = { when: item.when, commands: [], matrix: null });
    if (item.matrix.every((value, index) => value === IDENTITY[index])) { chunk.commands.push(...made); chunk.matrix = null; continue; }
    const transform = [...item.matrix.slice(0, 4).map((value) => Math.round(value * 10000) / 10000 + 0), ...item.matrix.slice(4).map(num)], last = chunk.commands.at(-1);
    if (last?.type === "group" && chunk.matrix === item.matrix) last.children.push(...made);
    else chunk.commands.push({ type: "group", transform, children: made });
    chunk.matrix = item.matrix;
  }
  return { chunks: chunks.map(({ when, commands }) => ({ when, commands })), drawn };
}
/** A transform that the app takes (GraphicsContract.transform): finite, a to d within 1024, and not singular. */
const valid = (m) => m.every(Number.isFinite) && m.slice(0, 4).every((value) => Math.abs(value) <= 1024) && Math.abs(m[0] * m[3] - m[1] * m[2]) >= 1e-8
  && m.slice(4).every((value) => Math.abs(value) <= 8192);
const within = (value, low = -8192, high = 8192) => Number.isFinite(value) && value >= low && value <= high;
const PAIRS = [["x", "y"], ["cx", "cy"], ["cx1", "cy1"], ["cx2", "cy2"]];
/** A command that the app takes (GraphicsContract.frame): each number finite and within its limit, and each point within 8192 also after the transform m. */
function fits(command, m) {
  if (command.children) return command.children.every((child) => fits(child, m));
  const at = (x, y) => within(x) && within(y) && within(m[0] * x + m[2] * y + m[4]) && within(m[1] * x + m[3] * y + m[5]);
  const box = (x, y, w, h) => within(w, 0) && within(h, 0) && at(x, y) && at(x + w, y) && at(x, y + h) && at(x + w, y + h);
  const round = (x, y, r, most) => within(r, 0, most) && box(x - r, y - r, r * 2, r * 2);
  const { type, x, y, radius = 0, gradient: g } = command;
  const shape = type === "circle" ? round(x, y, radius, 2048) : "width" in command ? within(radius, 0, 1024) && box(x, y, command.width, command.height)
    : type === "line" ? at(x, y) && at(command.x2, command.y2) : type === "text" ? at(x, y) && within(command.size, 1, 128)
      : (command.points ?? command.segments.flatMap((segment) => PAIRS.filter(([key]) => key in segment).map(([a, b]) => [segment[a], segment[b]]))).every(([a, b]) => at(a, b));
  return shape && (!("stroke" in command) || within(command.stroke, 0.1, 128))
    && (!g || (at(g.x, g.y) && (g.type === "linear" ? at(g.x2, g.y2) : g.radius >= 0.1 && round(g.x, g.y, g.radius, 2048))));
}

/** The text of XML with its entities read: each other entity is dropped and counted. */
function decode(text, drop) {
  return text.replace(/&(#x[0-9a-f]+|#\d+|\w+);/gi, (all, name) => {
    if (name[0] === "#") {
      const code = name[1] === "x" || name[1] === "X" ? parseInt(name.slice(2), 16) : Number(name.slice(1));
      return code > 0 && code <= 0x10ffff ? String.fromCodePoint(code) : "";
    }
    if (Object.hasOwn(ENTITIES, name)) return ENTITIES[name];
    drop(all);
    return "";
  });
}

/** The state of an element: the state of its group with the attributes that it inherits, the opacity product, the transform, and the condition of its step. */
function stateOf(parent, attributes, drop) {
  const state = { ...parent, opacity: parent.opacity * clamp(Number(attributes.opacity ?? 1), 0, 1) };
  if (!Number.isFinite(state.opacity)) state.opacity = parent.opacity;
  for (const [name, key] of [["fill", "fill"], ["stroke", "stroke"]]) {
    const value = attributes[name];
    if (value === undefined) continue;
    const paint = paintValue(value);
    if (paint) state[key] = paint; else drop(`color ${value.slice(0, 24)}`);
  }
  const number = (name, key, low = 0) => { const value = parseFloat(attributes[name]); if (Number.isFinite(value) && value >= low) state[key] = value; };
  number("stroke-width", "strokeWidth");
  number("fill-opacity", "fillOpacity");
  number("stroke-opacity", "strokeOpacity");
  number("font-size", "fontSize");
  if (attributes["stroke-linecap"]) state.cap = attributes["stroke-linecap"].trim();
  if (attributes["text-anchor"]) state.anchor = attributes["text-anchor"].trim();
  if (attributes["dominant-baseline"]) state.baseline = attributes["dominant-baseline"].trim();
  if (attributes.transform !== undefined) {
    const own = transformOf(attributes.transform);
    if (own) state.matrix = times(parent.matrix, own); else drop("@transform");
  }
  for (const [name, key] of [["data-step", "step"], ["data-from", "from"]]) {
    if (attributes[name] === undefined) continue;
    const value = Number(attributes[name]);
    if (Number.isInteger(value) && value >= 1) state.when = [...state.when, { [key]: value }]; else drop(`@${name}`);
  }
  return state;
}

/** A paint value: "none", a gradient as {url}, or a color as {hex, alpha}. Null for a text that is no paint. */
function paintValue(text) {
  const value = text.trim(), url = /^url\(\s*['"]?#([^'")\s]+)['"]?\s*\)(?:\s+(.+))?$/.exec(value);
  if (url) return { url: url[1], fallback: url[2] ? colorOf(url[2]) : null };
  if (/^(none|transparent)$/i.test(value)) return "none";
  return colorOf(value);
}
/** A color of SVG as {hex: "#rrggbb", alpha}: hex of 3, 4, 6, or 8 digits, rgb() or rgba() of numbers or percents, a basic name, or currentColor as the ink. */
function colorOf(text) {
  const value = String(text).trim().toLowerCase();
  if (value === "currentcolor") return { hex: "#1e2b28", alpha: 1 };
  if (Object.hasOwn(NAMES, value)) return { hex: NAMES[value], alpha: 1 };
  const short = /^#([0-9a-f])([0-9a-f])([0-9a-f])([0-9a-f])?$/.exec(value);
  if (short) return { hex: `#${short[1]}${short[1]}${short[2]}${short[2]}${short[3]}${short[3]}`, alpha: short[4] ? parseInt(short[4] + short[4], 16) / 255 : 1 };
  const long = /^#([0-9a-f]{6})([0-9a-f]{2})?$/.exec(value);
  if (long) return { hex: `#${long[1]}`, alpha: long[2] ? parseInt(long[2], 16) / 255 : 1 };
  const rgb = /^rgba?\(\s*([^,\s]+)\s*,?\s*([^,\s]+)\s*,?\s*([^,\s)/]+)\s*(?:[,/]\s*([^\s)]+)\s*)?\)$/.exec(value);
  if (!rgb) return null;
  const channel = (part) => (part.endsWith("%") ? (parseFloat(part) / 100) * 255 : parseFloat(part));
  const channels = rgb.slice(1, 4).map(channel), alpha = rgb[4] === undefined ? 1 : rgb[4].endsWith("%") ? parseFloat(rgb[4]) / 100 : parseFloat(rgb[4]);
  if (![...channels, alpha].every(Number.isFinite)) return null;
  return { hex: "#" + channels.map((one) => Math.round(clamp(one, 0, 255)).toString(16).padStart(2, "0")).join(""), alpha: clamp(alpha, 0, 1) };
}
const hex2 = (alpha) => Math.round(clamp(alpha, 0, 1) * 255).toString(16).padStart(2, "0");
/**
 * A color of the app: for a text (role true) or a line (role "line"), the role of a color of ROLES with its alpha in percent, else "#rrggbb" or "#aarrggbb".
 * Null for a color that the alpha hides.
 */
function appColor({ hex, alpha }, role = false) {
  // The app draws a shape in the muted role faint (SurfaceDrawing.kt MUTED_SHAPE_ALPHA), so a muted line keeps its own color.
  const name = role && !(role === "line" && ROLES[hex] === "muted") && ROLES[hex];
  if (name) {
    const share = Math.round(100 * alpha);
    return share <= 0 ? null : share >= 100 ? name : `${name}@${share}`;
  }
  if (Math.round(alpha * 255) <= 0) return null;
  return alpha >= 1 ? hex : `#${hex2(alpha)}${hex.slice(1)}`;
}

/** The matrix of a transform list of SVG, or null for a text that is no such list. */
function transformOf(text) {
  let matrix = IDENTITY, rest = text;
  for (const [all, name, values] of text.matchAll(/(matrix|translate|scale|rotate|skewX|skewY)\s*\(([^)]*)\)/g)) {
    const v = numbersIn(values), [a = 0, b, c] = v, turn = (a * Math.PI) / 180;
    const own = name === "matrix" ? (v.length === 6 ? v : null) : name === "translate" ? [1, 0, 0, 1, a, b ?? 0] : name === "scale" ? [a, 0, 0, b ?? a, 0, 0]
      : name === "skewX" ? [1, 0, Math.tan(turn), 1, 0, 0] : name === "skewY" ? [1, Math.tan(turn), 0, 1, 0, 0]
        : times(times([1, 0, 0, 1, b ?? 0, c ?? 0], [Math.cos(turn), Math.sin(turn), -Math.sin(turn), Math.cos(turn), 0, 0]), [1, 0, 0, 1, -(b ?? 0), -(c ?? 0)]);
    if (!own || !v.length) return null;
    matrix = times(matrix, own);
    rest = rest.replace(all, "");
  }
  return /^[\s,]*$/.test(rest) ? matrix : null;
}
/** The product of two matrices [a, b, c, d, e, f] of SVG: first n, then m. */
const times = (m, n) => [m[0] * n[0] + m[2] * n[1], m[1] * n[0] + m[3] * n[1], m[0] * n[2] + m[2] * n[3], m[1] * n[2] + m[3] * n[3], m[0] * n[4] + m[2] * n[5] + m[4], m[1] * n[4] + m[3] * n[5] + m[5]];

// ---- The commands of an element.

const at = (x, y) => ({ x: num(x), y: num(y) });
const pairsOf = (text) => { const v = numbersIn(text), out = []; for (let index = 0; index + 1 < v.length; index += 2) out.push([num(v[index]), num(v[index + 1])]); return out; };
/** The four cubic curves of an ellipse from its right point, clockwise on the screen. */
function ellipseSegments(cx, cy, rx, ry) {
  const [kx, ky] = [KAPPA * rx, KAPPA * ry];
  return [{ type: "move", ...at(cx + rx, cy) },
    { type: "cubic", cx1: num(cx + rx), cy1: num(cy + ky), cx2: num(cx + kx), cy2: num(cy + ry), ...at(cx, cy + ry) },
    { type: "cubic", cx1: num(cx - kx), cy1: num(cy + ry), cx2: num(cx - rx), cy2: num(cy + ky), ...at(cx - rx, cy) },
    { type: "cubic", cx1: num(cx - rx), cy1: num(cy - ky), cx2: num(cx - kx), cy2: num(cy - ry), ...at(cx, cy - ry) },
    { type: "cubic", cx1: num(cx + kx), cy1: num(cy - ry), cx2: num(cx + rx), cy2: num(cy - ky), ...at(cx + rx, cy) }, { type: "close" }];
}
/** The outline of a box, with corners of radius r as cubic curves. */
function boxSegments(x, y, w, h, r) {
  if (!r) return [{ type: "move", ...at(x, y) }, { type: "line", ...at(x + w, y) }, { type: "line", ...at(x + w, y + h) }, { type: "line", ...at(x, y + h) }, { type: "close" }];
  const k = (1 - KAPPA) * r, corner = (cx1, cy1, cx2, cy2, ex, ey) => ({ type: "cubic", cx1: num(cx1), cy1: num(cy1), cx2: num(cx2), cy2: num(cy2), ...at(ex, ey) });
  return [{ type: "move", ...at(x + r, y) }, { type: "line", ...at(x + w - r, y) }, corner(x + w - k, y, x + w, y + k, x + w, y + r),
    { type: "line", ...at(x + w, y + h - r) }, corner(x + w, y + h - k, x + w - k, y + h, x + w - r, y + h),
    { type: "line", ...at(x + r, y + h) }, corner(x + k, y + h, x, y + h - k, x, y + h - r),
    { type: "line", ...at(x, y + r) }, corner(x, y + k, x + k, y, x + r, y), { type: "close" }];
}

/** The geometry of a shape: its fill command and its stroke command with no paint, and its box. Null for a shape that draws nothing. */
function geometryOf(name, a) {
  const n = (key, fallback = 0) => { const value = length(a[key]); return Number.isFinite(value) ? value : fallback; };
  if (name === "rect") {
    const [x, y, w, h] = [n("x"), n("y"), n("width"), n("height")];
    if (!(w > 0 && h > 0)) return null;
    const given = a.rx !== undefined ? n("rx") : a.ry !== undefined ? n("ry") : 0, r = num(clamp(given, 0, Math.min(w, h) / 2));
    const box = { x: num(x), y: num(y), width: num(w), height: num(h) };
    return { fill: r ? { type: "roundRect", ...box, radius: r } : { type: "rect", ...box }, stroke: { type: "path", segments: boxSegments(x, y, w, h, r) }, box: { x, y, w, h } };
  }
  if (name === "circle" || name === "ellipse") {
    const [cx, cy] = [n("cx"), n("cy")], rx = name === "circle" ? n("r") : n("rx", n("ry")), ry = name === "circle" ? rx : n("ry", rx);
    if (!(rx > 0 && ry > 0)) return null;
    const fill = rx === ry ? { type: "circle", x: num(cx), y: num(cy), radius: num(rx) } : { type: "path", segments: ellipseSegments(cx, cy, rx, ry) };
    return { fill, stroke: { type: "arc", x: num(cx - rx), y: num(cy - ry), width: num(2 * rx), height: num(2 * ry), start: 0, sweep: 360 }, box: { x: cx - rx, y: cy - ry, w: 2 * rx, h: 2 * ry } };
  }
  if (name === "line") {
    const [x1, y1, x2, y2] = [n("x1"), n("y1"), n("x2"), n("y2")];
    return { fill: null, stroke: { type: "line", x: num(x1), y: num(y1), x2: num(x2), y2: num(y2) }, box: boxOf([[x1, y1], [x2, y2]]) };
  }
  if (name === "polyline" || name === "polygon") {
    const points = pairsOf(a.points);
    if (points.length < 2) return null;
    const closed = [{ type: "move", ...at(...points[0]) }, ...points.slice(1).map(([x, y]) => ({ type: "line", ...at(x, y) })), { type: "close" }];
    return { fill: points.length >= 3 ? { type: "polygon", points } : null, stroke: name === "polyline" ? { type: "polyline", points } : { type: "path", segments: closed }, box: boxOf(points) };
  }
  const segments = pathSegments(a.d ?? "");
  if (segments.length < 2) return null;
  // A path with no area, such as a straight line, fills nothing.
  const box = boxOf(segmentPoints(segments));
  return { fill: box.w > 0 && box.h > 0 ? { type: "path", segments } : null, stroke: { type: "path", segments }, box };
}
const boxOf = (points) => {
  const xs = points.map(([x]) => x), ys = points.map(([, y]) => y), x = Math.min(...xs), y = Math.min(...ys);
  return { x, y, w: Math.max(...xs) - x, h: Math.max(...ys) - y };
};
/** Points on the segments of a path, for its box: each end point, and three points of each curve. */
function segmentPoints(segments) {
  const points = [];
  let [px, py] = [0, 0];
  for (const one of segments) {
    if (one.type === "close") continue;
    for (const t of one.type === "cubic" || one.type === "quad" ? [0.25, 0.5, 0.75] : []) {
      const u = 1 - t;
      points.push(one.type === "quad" ? [u * u * px + 2 * u * t * one.cx + t * t * one.x, u * u * py + 2 * u * t * one.cy + t * t * one.y]
        : [u ** 3 * px + 3 * u * u * t * one.cx1 + 3 * u * t * t * one.cx2 + t ** 3 * one.x, u ** 3 * py + 3 * u * u * t * one.cy1 + 3 * u * t * t * one.cy2 + t ** 3 * one.y]);
    }
    points.push([one.x, one.y]);
    [px, py] = [one.x, one.y];
  }
  return points;
}

/** The commands of a shape: its fill, then its stroke, each with its paint. A filled shape is an area for each later text on it (roomOf). */
function shapeCommands(name, attributes, state, gradients, areas) {
  const geometry = geometryOf(name, attributes);
  if (!geometry) return [];
  const { box } = geometry, out = [];
  // The stage of the host is the background in both themes, so a light card over the whole picture would be a light area in the dark theme.
  if (name === "rect" && SURFACES.has(state.fill?.hex) && covers(state.matrix, box)) return [];
  const fill = geometry.fill && paintOf(state.fill ?? { hex: "#000000", alpha: 1 }, state.opacity * clamp(state.fillOpacity ?? 1, 0, 1), box, gradients);
  if (fill) {
    out.push({ ...geometry.fill, ...fill });
    areas.push({ inverse: inverseOf(state.matrix), inside: insideOf(name, geometry), box: name === "rect" ? box : null, matrix: state.matrix });
  }
  const width = state.strokeWidth ?? 1, stroke = state.stroke && width > 0 && paintOf(state.stroke, state.opacity * clamp(state.strokeOpacity ?? 1, 0, 1), box, gradients, "line");
  if (stroke) out.push({ ...geometry.stroke, stroke: num(clamp(width, 0.1, 128)), ...(state.cap === "round" && { cap: "round" }), ...stroke });
  // A light form with no outline hardly shows on the light stage (the cream dryer and the tooth of the device sheets of 2026-11-30). It gets
  // a thin outline in the muted role, which the app draws faint in both themes. A background over the whole picture gets none.
  else if (fill && pale(fill) && box.w >= RIM.least && box.h >= RIM.least && !covers(state.matrix, box)) out.push({ ...geometry.stroke, stroke: RIM.width, color: "muted" });
  return out;
}
/** The outline of a pale form: its width, the least side of a form that gets it, and the least luminance of a pale color (cream is 0.98, the stage 0.84). */
const RIM = { width: 1.2, least: 16, pale: 0.7 };
/** True when each color of a paint is an opaque hex color about as light as the light stage. */
function pale(paint) {
  const colors = paint.gradient ? paint.gradient.stops.map((stop) => stop.color) : [paint.color];
  return colors.every((color) => /^#[0-9a-f]{6}$/i.test(color) && [1, 3, 5].reduce((sum, at, index) => {
    const channel = parseInt(color.slice(at, at + 2), 16) / 255;
    return sum + [0.2126, 0.7152, 0.0722][index] * (channel <= 0.03928 ? channel / 12.92 : ((channel + 0.055) / 1.055) ** 2.4);
  }, 0) >= RIM.pale);
}

/** The test whether a point of the space of a filled shape is on it: its box, its disk, or its outline by the non-zero rule. */
function insideOf(name, { fill, box }) {
  if (fill.type === "rect" || fill.type === "roundRect") return ([x, y]) => x >= box.x && x <= box.x + box.w && y >= box.y && y <= box.y + box.h;
  if (name === "circle" || name === "ellipse") return ([x, y]) => ((x - box.x - box.w / 2) / (box.w / 2)) ** 2 + ((y - box.y - box.h / 2) / (box.h / 2)) ** 2 <= 1;
  const points = fill.points ?? segmentPoints(fill.segments);
  return ([X, Y]) => points.reduce((turns, [x, y], index) => {
    const [a, b] = points.at(index - 1), side = (x - a) * (Y - b) - (X - a) * (y - b);
    return turns + (b <= Y ? +(y > Y && side > 0) : -(y <= Y && side < 0));
  }, 0) !== 0;
}
/** The inverse of a matrix of SVG, which valid() keeps from being singular. */
const inverseOf = ([a, b, c, d, e, f]) => { const det = a * d - b * c; return [d / det, -b / det, -c / det, a / det, (c * f - d * e) / det, (b * e - a * f) / det]; };
const apply = (m, [x, y]) => [m[0] * x + m[2] * y + m[4], m[1] * x + m[3] * y + m[5]];
/** Whether a box under a matrix covers the whole drawing area. */
function covers(matrix, { x, y, w, h }) {
  const corners = [[x, y], [x + w, y], [x, y + h], [x + w, y + h]].map((point) => apply(matrix, point)), [xs, ys] = [0, 1].map((k) => corners.map((one) => one[k]));
  return Math.min(...xs) <= AREA[0] && Math.max(...xs) >= AREA[1] && Math.min(...ys) <= AREA[0] && Math.max(...ys) >= AREA[1];
}
/**
 * The width that a text at the point of its anchor has in the box of a rect under it, or null: the last filled shape under the point is no
 * rect, or a rect of another matrix.
 * shortcut: a text and its box in two groups with two matrices keep the size of the text; compare in one space when a reply needs it.
 */
function roomOf(areas, matrix, [x, y], anchor) {
  const at = apply(matrix, [x, y]), index = areas.findLastIndex((area) => area.inside(apply(area.inverse, at))), area = areas[index];
  if (!area?.box || !area.matrix.every((value, k) => value === matrix[k])) return null;
  const [left, right] = [x - area.box.x, area.box.x + area.box.w - x];
  return (anchor === "middle" ? 2 * Math.min(left, right) : anchor === "end" ? left : right) - 2 * PAD;
}

/** The paint of a command: {color} or {gradient}, or null for none. role is true for a line, which may take a role (appColor). */
function paintOf(paint, alpha, box, gradients, role = false) {
  if (!paint || paint === "none") return null;
  if (paint.url) {
    const gradient = gradients.get(paint.url);
    if (!gradient) return paint.fallback ? paintOf(paint.fallback, alpha, box, gradients, role) : null;
    return gradientPaint(gradient, alpha, box, role);
  }
  const color = appColor({ hex: paint.hex, alpha: paint.alpha * alpha }, role);
  return color && { color };
}
/** The stops of a gradient as the app takes them: 2 to 32, from 0 to 1, each offset above the one before (GraphicsContract.paint). */
function stopsOf(stops, alpha) {
  const list = [];
  for (const stop of stops) list.push({ offset: Math.max(stop.offset, list.at(-1)?.offset ?? 0), color: { hex: stop.hex, alpha: stop.alpha * alpha } });
  if (list.length > 32) list.splice(31, list.length - 32);
  if (list[0].offset > 0) list.unshift({ offset: 0, color: list[0].color });
  if (list.at(-1).offset < 1) list.push({ offset: 1, color: list.at(-1).color });
  list.forEach((stop, index) => { stop.offset = Math.round(stop.offset * 1000) / 1000; if (index && stop.offset <= list[index - 1].offset) stop.offset = Math.round((list[index - 1].offset + 0.001) * 1000) / 1000; });
  list[list.length - 1].offset = 1;
  for (let index = list.length - 2; index >= 0 && list[index].offset >= list[index + 1].offset; index--) list[index].offset = Math.round((list[index + 1].offset - 0.001) * 1000) / 1000;
  list[0].offset = 0;
  return list.map((stop) => ({ offset: stop.offset, color: stop.color.alpha >= 1 ? stop.color.hex : `#${hex2(stop.color.alpha)}${stop.color.hex.slice(1)}` }));
}
/** The paint of a gradient over the box of its shape, or a plain color for a gradient of one stop, or null. */
function gradientPaint({ type, attributes: a, stops }, alpha, box, role) {
  if (!stops.length) return null;
  if (stops.length === 1) { const color = appColor({ hex: stops[0].hex, alpha: stops[0].alpha * alpha }, role); return color && { color }; }
  const user = a.gradientUnits === "userSpaceOnUse", value = (key, fallback) => {
    const text = a[key];
    if (text === undefined) return fallback;
    const out = user ? length(text) : text.trim().endsWith("%") ? parseFloat(text) / 100 : parseFloat(text);
    return Number.isFinite(out) ? out : fallback;
  };
  // A gradient of the box of a shape with no width or no height is not drawn, as in SVG.
  if (!user && !(box.w > 0 && box.h > 0)) return null;
  const point = (x, y) => (user ? [x, y] : [box.x + x * box.w, box.y + y * box.h]), list = stopsOf(stops, alpha);
  if (type === "linear") {
    const [x1, y1, x2, y2] = [value("x1", 0), value("y1", 0), value("x2", user ? VIEW : 1), value("y2", 0)], [dx, dy] = [x2 - x1, y2 - y1];
    if (!dx && !dy) return { color: list.at(-1).color };
    // The isolines of a gradient of the box stay parallel in the box: the vector of the app is the normal of that direction (B^-T d).
    const [nx, ny] = user ? [dx, dy] : [dx / box.w, dy / box.h], k = user ? 1 : (dx * dx + dy * dy) / (nx * nx + ny * ny);
    const [sx, sy] = point(x1, y1), [ex, ey] = [sx + nx * k, sy + ny * k];
    if (num(sx) === num(ex) && num(sy) === num(ey)) return { color: list.at(-1).color };
    return { gradient: { type: "linear", x: num(sx), y: num(sy), x2: num(ex), y2: num(ey), stops: list } };
  }
  const [cx, cy, r] = [value("cx", user ? VIEW / 2 : 0.5), value("cy", user ? VIEW / 2 : 0.5), value("r", user ? VIEW / 2 : 0.5)];
  const [fx, fy] = [value("fx", cx), value("fy", cy)], [px, py] = point(cx, cy), [qx, qy] = point(fx, fy);
  // shortcut: an ellipse of a gradient of the box is a circle of the mean radius, centered at the focus; the app has one center and a round gradient.
  const radius = (user ? r : r * (box.w + box.h) / 2) + Math.hypot(qx - px, qy - py);
  if (!(radius >= 0.1)) return { color: list.at(-1).color };
  return { gradient: { type: "radial", x: num(qx), y: num(qy), radius: num(clamp(radius, 0.1, 2048)), stops: list } };
}

/**
 * The command of one run of a text, or none. A text with no fill takes the ink, and its gradient the color of its first stop. A text in a
 * box that is wider than its box gets smaller until it fits, down to size 10, with the width of neat.js (on the wide side).
 */
function textCommand(run, text, gradients, areas) {
  const { state } = run, paint = state.fill ?? { hex: "#1e2b28", alpha: 1 }, alpha = state.opacity * clamp(state.fillOpacity ?? 1, 0, 1);
  // shortcut: the app has no width of a text in the kit, so a text with a gradient takes the color of the first stop of its gradient.
  const color = paint === "none" ? null : paint.url ? gradients.get(paint.url)?.stops[0] : paint;
  const shown = color && appColor({ hex: color.hex, alpha: color.alpha * alpha }, true);
  if (!shown) return [];
  let size = clamp(state.fontSize ?? 16, 1, 128);
  const room = roomOf(areas, state.matrix, [run.x, run.y + ({ middle: 0, central: 0, hanging: 0.5, "text-before-edge": 0.5 }[state.baseline] ?? -0.35) * size], state.anchor);
  const wide = widthOf(text) * size;
  if (room !== null && wide > room && size > 10) size = Math.max(10, Math.floor((size * Math.max(room, 0)) / wide * 10) / 10);
  const anchor = { middle: "center", end: "end" }[state.anchor], baseline = { middle: "middle", central: "middle", hanging: "top", "text-before-edge": "top" }[state.baseline];
  return [{ type: "text", x: num(run.x), y: num(run.y), size: num(size), text, color: shown, ...(anchor && { align: anchor }), ...(baseline && { baseline }) }];
}

// ---- The data of a path.

const NUMBER = /^[\s,]*([+-]?(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?)/;
/**
 * The segments of the path data d of SVG as the app's segments: move, line, quad, cubic, and close, each with its end point and its control
 * points from the start of the box. H, V, S, T, A, and each relative command become one of these, an arc as cubic curves of at most 90
 * degrees. A part of d that is no path data ends it: the segments before it stay, as in SVG.
 */
export function pathSegments(d) {
  const out = [], text = String(d);
  let at = 0, command = null, x = 0, y = 0, sx = 0, sy = 0, control = null, kind = null;
  const number = () => { const match = NUMBER.exec(text.slice(at)); if (!match) return null; at += match[0].length; return Number(match[1]); };
  const flag = () => { const match = /^[\s,]*([01])/.exec(text.slice(at)); if (!match) return null; at += match[0].length; return match[1] === "1"; };
  const numbers = (count) => { const values = []; for (let index = 0; index < count; index++) { const value = number(); if (value === null) return null; values.push(value); } return values; };
  const point = (px, py) => ({ x: num(px), y: num(py) });
  while (true) {
    const next = /^[\s,]*([MmLlHhVvCcSsQqTtAaZz])/.exec(text.slice(at));
    if (next) { command = next[1]; at += next[0].length; }
    else if (!command || /^[\s,]*$/.test(text.slice(at)) || !NUMBER.test(text.slice(at))) break;
    else if (command === "M") command = "L"; else if (command === "m") command = "l";
    const relative = command === command.toLowerCase(), base = relative ? [x, y] : [0, 0], upper = command.toUpperCase();
    if (upper === "Z") { if (out.length && out.at(-1).type !== "close") out.push({ type: "close" }); [x, y] = [sx, sy]; control = kind = null; if (!next) break; continue; }
    if (!out.length && upper !== "M") break;
    // The app takes a segment after a close only after a move: a command after z starts at the start of the closed subpath, as in SVG.
    if (upper !== "M" && out.at(-1).type === "close") out.push({ type: "move", ...point(x, y) });
    let values;
    if (upper === "A") {
      const [rx, ry, turn] = numbers(3) ?? [], large = rx === undefined ? null : flag(), sweep = large === null ? null : flag(), end = sweep === null ? null : numbers(2);
      if (!end) break;
      const [ex, ey] = [base[0] + end[0], base[1] + end[1]];
      out.push(...arcSegments(x, y, rx, ry, (turn * Math.PI) / 180, large, sweep, ex, ey));
      [x, y] = [ex, ey]; control = kind = null;
      continue;
    }
    values = numbers({ M: 2, L: 2, H: 1, V: 1, C: 6, S: 4, Q: 4, T: 2 }[upper]);
    if (!values) break;
    if (upper === "M") { [x, y] = [base[0] + values[0], base[1] + values[1]]; [sx, sy] = [x, y]; out.push({ type: "move", ...point(x, y) }); control = kind = null; continue; }
    if (upper === "L" || upper === "H" || upper === "V") {
      if (upper === "L") [x, y] = [base[0] + values[0], base[1] + values[1]]; else if (upper === "H") x = base[0] + values[0]; else y = base[1] + values[0];
      out.push({ type: "line", ...point(x, y) }); control = kind = null;
      continue;
    }
    const reflected = () => (control ? [2 * x - control[0], 2 * y - control[1]] : [x, y]);
    if (upper === "C" || upper === "S") {
      const [c1x, c1y] = upper === "C" ? [base[0] + values[0], base[1] + values[1]] : kind === "cubic" ? reflected() : [x, y];
      const rest = upper === "C" ? values.slice(2) : values, [c2x, c2y, ex, ey] = [base[0] + rest[0], base[1] + rest[1], base[0] + rest[2], base[1] + rest[3]];
      out.push({ type: "cubic", cx1: num(c1x), cy1: num(c1y), cx2: num(c2x), cy2: num(c2y), ...point(ex, ey) });
      [x, y, control, kind] = [ex, ey, [c2x, c2y], "cubic"];
      continue;
    }
    const [qx, qy] = upper === "Q" ? [base[0] + values[0], base[1] + values[1]] : kind === "quad" ? reflected() : [x, y];
    const [ex, ey] = upper === "Q" ? [base[0] + values[2], base[1] + values[3]] : [base[0] + values[0], base[1] + values[1]];
    out.push({ type: "quad", cx: num(qx), cy: num(qy), ...point(ex, ey) });
    [x, y, control, kind] = [ex, ey, [qx, qy], "quad"];
  }
  return out;
}

/** An arc of SVG (endpoint form) as cubic curves of at most 90 degrees each (SVG 1.1, appendix F.6), or a line for a radius of 0. */
function arcSegments(x1, y1, rx, ry, phi, large, sweep, x2, y2) {
  if (x1 === x2 && y1 === y2) return [];
  [rx, ry] = [Math.abs(rx), Math.abs(ry)];
  if (!rx || !ry) return [{ type: "line", x: num(x2), y: num(y2) }];
  const [cos, sin] = [Math.cos(phi), Math.sin(phi)], [dx, dy] = [(x1 - x2) / 2, (y1 - y2) / 2];
  const [xp, yp] = [cos * dx + sin * dy, -sin * dx + cos * dy], grow = (xp * xp) / (rx * rx) + (yp * yp) / (ry * ry);
  if (grow > 1) [rx, ry] = [rx * Math.sqrt(grow), ry * Math.sqrt(grow)];
  const top = rx * rx * ry * ry - rx * rx * yp * yp - ry * ry * xp * xp, bottom = rx * rx * yp * yp + ry * ry * xp * xp;
  const coef = (large === sweep ? -1 : 1) * Math.sqrt(Math.max(0, top / bottom)), [cxp, cyp] = [(coef * rx * yp) / ry, (-coef * ry * xp) / rx];
  const [cx, cy] = [cos * cxp - sin * cyp + (x1 + x2) / 2, sin * cxp + cos * cyp + (y1 + y2) / 2];
  const angle = (ux, uy, vx, vy) => Math.atan2(ux * vy - uy * vx, ux * vx + uy * vy);
  const [ux, uy, vx, vy] = [(xp - cxp) / rx, (yp - cyp) / ry, (-xp - cxp) / rx, (-yp - cyp) / ry], start = angle(1, 0, ux, uy);
  let delta = angle(ux, uy, vx, vy);
  if (!sweep && delta > 0) delta -= 2 * Math.PI; else if (sweep && delta < 0) delta += 2 * Math.PI;
  const parts = Math.max(1, Math.ceil(Math.abs(delta) / (Math.PI / 2) - 1e-9)), step = delta / parts, k = (4 / 3) * Math.tan(step / 4);
  const pointAt = (t) => [cx + rx * Math.cos(t) * cos - ry * Math.sin(t) * sin, cy + rx * Math.cos(t) * sin + ry * Math.sin(t) * cos];
  const slope = (t) => [-rx * Math.sin(t) * cos - ry * Math.cos(t) * sin, -rx * Math.sin(t) * sin + ry * Math.cos(t) * cos];
  const out = [];
  for (let index = 0; index < parts; index++) {
    const [t1, t2] = [start + index * step, start + (index + 1) * step], p1 = index ? pointAt(t1) : [x1, y1], p2 = index === parts - 1 ? [x2, y2] : pointAt(t2);
    const [d1, d2] = [slope(t1), slope(t2)];
    out.push({ type: "cubic", cx1: num(p1[0] + k * d1[0]), cy1: num(p1[1] + k * d1[1]), cx2: num(p2[0] - k * d2[0]), cy2: num(p2[1] - k * d2[1]), x: num(p2[0]), y: num(p2[1]) });
  }
  return out;
}
