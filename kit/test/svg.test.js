// svg.js: the reader of a picture (docs/superpowers/specs/2026-11-30-svg-pictures-design.md, sections 4 and 5, S1, S2, and S5): a strict
// subset of SVG as Alphy's drawing commands, one element on each line.

import { expect, test } from "bun:test";
import { readSvg } from "../src/svg.js";
import { widthOf } from "../src/neat.js";

/** The commands of an SVG text of one picture, in their order. */
const drawn = (body, open = '<svg viewBox="0 0 300 300">') => readSvg(`${open}\n${body}\n</svg>`).chunks.flatMap((chunk) => chunk.commands);
const one = (body) => drawn(body);

// ---- S1: each element, path command, transform, gradient, opacity, and text anchor.

test("svg S1: a rect is a rect, a rect with rx a roundRect, and its stroke an outline after the fill", () => {
  expect(one('<rect x="10" y="20" width="30" height="40" fill="#ff0000"/>')).toEqual([{ type: "rect", x: 10, y: 20, width: 30, height: 40, color: "#ff0000" }]);
  expect(one('<rect x="10" y="20" width="30" height="40" rx="8" fill="#ff0000"/>')).toEqual([{ type: "roundRect", x: 10, y: 20, width: 30, height: 40, radius: 8, color: "#ff0000" }]);
  expect(one('<rect x="10" y="20" width="30" height="40" fill="none" stroke="#00ff00" stroke-width="2"/>')).toEqual([{ type: "path", stroke: 2, color: "#00ff00",
    segments: [{ type: "move", x: 10, y: 20 }, { type: "line", x: 40, y: 20 }, { type: "line", x: 40, y: 60 }, { type: "line", x: 10, y: 60 }, { type: "close" }] }]);
  const both = one('<rect x="0" y="0" width="20" height="20" rx="4" fill="#ffffff" stroke="#000000"/>');
  expect(both.map((command) => command.type)).toEqual(["roundRect", "path"]);
  expect(both[1].stroke).toBe(1);
  expect(both[1].segments.filter((segment) => segment.type === "cubic")).toHaveLength(4);
  // A rect with no size draws nothing, as in SVG.
  expect(one('<rect x="0" y="0" width="0" height="20" fill="#ffffff"/>')).toEqual([]);
});

test("svg S1: a circle is a circle, and its stroke an arc of 360 degrees", () => {
  expect(one('<circle cx="50" cy="60" r="10" fill="#0000ff" stroke="#ff0000" stroke-width="3"/>')).toEqual([
    { type: "circle", x: 50, y: 60, radius: 10, color: "#0000ff" },
    { type: "arc", x: 40, y: 50, width: 20, height: 20, start: 0, sweep: 360, stroke: 3, color: "#ff0000" }]);
});

test("svg S1: an ellipse is a closed path of four curves, its stroke an oval arc, and a round one a circle", () => {
  const [fill, stroke] = one('<ellipse cx="100" cy="50" rx="40" ry="10" fill="#0000ff" stroke="#000000"/>');
  expect(fill.type).toBe("path");
  expect(fill.segments[0]).toEqual({ type: "move", x: 140, y: 50 });
  expect(fill.segments.map((segment) => segment.type)).toEqual(["move", "cubic", "cubic", "cubic", "cubic", "close"]);
  expect(fill.segments.slice(1, 5).map((segment) => [segment.x, segment.y])).toEqual([[100, 60], [60, 50], [100, 40], [140, 50]]);
  expect(stroke).toEqual({ type: "arc", x: 60, y: 40, width: 80, height: 20, start: 0, sweep: 360, stroke: 1, color: "#000000" });
  expect(one('<ellipse cx="10" cy="20" rx="5" ry="5" fill="#0000ff"/>')).toEqual([{ type: "circle", x: 10, y: 20, radius: 5, color: "#0000ff" }]);
});

test("svg S1: a line is a stroked line with round ends from stroke-linecap, and a line with no stroke draws nothing", () => {
  expect(one('<line x1="1" y1="2" x2="3" y2="4" stroke="#112233" stroke-width="2.5" stroke-linecap="round"/>'))
    .toEqual([{ type: "line", x: 1, y: 2, x2: 3, y2: 4, stroke: 2.5, cap: "round", color: "#112233" }]);
  expect(one('<line x1="1" y1="2" x2="3" y2="4"/>')).toEqual([]);
});

test("svg S1: a polyline is its stroke, with a polygon under it for a fill, and a polygon its fill and a closed outline", () => {
  expect(one('<polyline points="0,0 10,10 20,0" fill="none" stroke="#000000"/>')).toEqual([{ type: "polyline", points: [[0, 0], [10, 10], [20, 0]], stroke: 1, color: "#000000" }]);
  expect(one('<polyline points="0 0 10 10 20 0" fill="#ff0000"/>')).toEqual([{ type: "polygon", points: [[0, 0], [10, 10], [20, 0]], color: "#ff0000" }]);
  expect(one('<polygon points="0,0 10,10 20,0" fill="#ff0000" stroke="#000000"/>')).toEqual([
    { type: "polygon", points: [[0, 0], [10, 10], [20, 0]], color: "#ff0000" },
    { type: "path", segments: [{ type: "move", x: 0, y: 0 }, { type: "line", x: 10, y: 10 }, { type: "line", x: 20, y: 0 }, { type: "close" }], stroke: 1, color: "#000000" }]);
});

test("svg S1: each absolute path command is a segment of the app, with S and T reflected", () => {
  const [path] = one('<path d="M10 20 L30 40 H50 V60 C1 2 3 4 5 6 S7 8 9 10 Q11 12 13 14 T15 16 Z" fill="#000000"/>');
  expect(path).toEqual({ type: "path", color: "#000000", segments: [
    { type: "move", x: 10, y: 20 }, { type: "line", x: 30, y: 40 }, { type: "line", x: 50, y: 40 }, { type: "line", x: 50, y: 60 },
    { type: "cubic", cx1: 1, cy1: 2, cx2: 3, cy2: 4, x: 5, y: 6 }, { type: "cubic", cx1: 7, cy1: 8, cx2: 7, cy2: 8, x: 9, y: 10 },
    { type: "quad", cx: 11, cy: 12, x: 13, y: 14 }, { type: "quad", cx: 15, cy: 16, x: 15, y: 16 }, { type: "close" }] });
});

test("svg S1: each relative path command is a segment from the current point, and z goes back to the start of its subpath", () => {
  const [path] = one('<path d="m10 20 l5 5 h10 v-5 c1 1 2 2 3 3 s1 1 2 2 q1 1 2 2 t2 2 z m5 5 l1 1" fill="none" stroke="#000000"/>');
  expect(path.segments).toEqual([
    { type: "move", x: 10, y: 20 }, { type: "line", x: 15, y: 25 }, { type: "line", x: 25, y: 25 }, { type: "line", x: 25, y: 20 },
    { type: "cubic", cx1: 26, cy1: 21, cx2: 27, cy2: 22, x: 28, y: 23 }, { type: "cubic", cx1: 29, cy1: 24, cx2: 29, cy2: 24, x: 30, y: 25 },
    { type: "quad", cx: 31, cy: 26, x: 32, y: 27 }, { type: "quad", cx: 33, cy: 28, x: 34, y: 29 }, { type: "close" },
    { type: "move", x: 15, y: 25 }, { type: "line", x: 16, y: 26 }]);
  // A command after z with no m starts at the start of the closed subpath: the app takes a segment after a close only after a move.
  expect(one('<path d="M5 5 L10 5 L10 10 Z L20 20" fill="none" stroke="#000000"/>')[0].segments).toEqual([{ type: "move", x: 5, y: 5 }, { type: "line", x: 10, y: 5 },
    { type: "line", x: 10, y: 10 }, { type: "close" }, { type: "move", x: 5, y: 5 }, { type: "line", x: 20, y: 20 }]);
  // A path with no area, such as a straight line, fills nothing: only its stroke draws.
  expect(one('<path d="M0 10 L40 10" stroke="#000000"/>').map((command) => command.stroke ?? "fill")).toEqual([1]);
  // Implicit repeats: more pairs after M are lines, and numbers need no space between them.
  expect(one('<path d="M0,0 10,10-5.5.5" fill="none" stroke="#000000"/>')[0].segments).toEqual([{ type: "move", x: 0, y: 0 }, { type: "line", x: 10, y: 10 }, { type: "line", x: -5.5, y: 0.5 }]);
});

test("svg S1: an arc is cubic curves of at most 90 degrees, with the flags packed or apart, and an arc of radius 0 a line", () => {
  const [arc] = one('<path d="M0 0 A10 10 0 0 1 20 0" fill="none" stroke="#000000"/>');
  expect(arc.segments).toEqual([{ type: "move", x: 0, y: 0 }, { type: "cubic", cx1: 0, cy1: -5.52, cx2: 4.48, cy2: -10, x: 10, y: -10 },
    { type: "cubic", cx1: 15.52, cy1: -10, cx2: 20, cy2: -5.52, x: 20, y: 0 }]);
  expect(one('<path d="M0 0 A10 10 0 0120 0" fill="none" stroke="#000000"/>')[0].segments).toEqual(arc.segments);
  // The other sweep goes below the chord.
  expect(one('<path d="M0 0 a10 10 0 0 0 20 0" fill="none" stroke="#000000"/>')[0].segments[1].y).toBe(10);
  expect(one('<path d="M0 0 A0 10 0 0 1 20 0" fill="none" stroke="#000000"/>')[0].segments).toEqual([{ type: "move", x: 0, y: 0 }, { type: "line", x: 20, y: 0 }]);
  // A radius too small for the chord grows to it, as in SVG.
  expect(one('<path d="M0 0 A1 1 0 0 1 20 0" fill="none" stroke="#000000"/>')[0].segments.at(-1)).toEqual({ type: "cubic", cx1: 15.52, cy1: -10, cx2: 20, cy2: -5.52, x: 20, y: 0 });
});

test("svg S1: a transform is a group with its matrix: translate, scale, rotate, rotate around a point, matrix, and a list of them", () => {
  const group = (transform) => one(`<rect x="0" y="0" width="1" height="1" fill="#000000" transform="${transform}"/>`)[0];
  expect(group("translate(10 20)")).toEqual({ type: "group", transform: [1, 0, 0, 1, 10, 20], children: [{ type: "rect", x: 0, y: 0, width: 1, height: 1, color: "#000000" }] });
  expect(group("translate(10)").transform).toEqual([1, 0, 0, 1, 10, 0]);
  expect(group("scale(2)").transform).toEqual([2, 0, 0, 2, 0, 0]);
  expect(group("scale(2, 3)").transform).toEqual([2, 0, 0, 3, 0, 0]);
  // SVG turns clockwise on the screen: rotate(90) takes the x axis to the y axis.
  expect(group("rotate(90)").transform).toEqual([0, 1, -1, 0, 0, 0]);
  expect(group("rotate(90 10 20)").transform).toEqual([0, 1, -1, 0, 30, 10]);
  expect(group("matrix(1 2 3 4 5 6)").transform).toEqual([1, 2, 3, 4, 5, 6]);
  expect(group("translate(10,0) scale(2)").transform).toEqual([2, 0, 0, 2, 10, 0]);
  // The transform of a group and of its element give one group with the product, so no group nests in another.
  expect(drawn('<g transform="translate(10 0)">\n<rect x="0" y="0" width="1" height="1" fill="#000000" transform="scale(2)"/>\n</g>'))
    .toEqual([{ type: "group", transform: [2, 0, 0, 2, 10, 0], children: [{ type: "rect", x: 0, y: 0, width: 1, height: 1, color: "#000000" }] }]);
  // The elements of one group with a transform share one group command.
  expect(drawn('<g transform="translate(5 5)">\n<rect x="0" y="0" width="1" height="1" fill="#000000"/>\n<circle cx="0" cy="0" r="1" fill="#000000"/>\n</g>'))
    .toEqual([{ type: "group", transform: [1, 0, 0, 1, 5, 5], children: [{ type: "rect", x: 0, y: 0, width: 1, height: 1, color: "#000000" }, { type: "circle", x: 0, y: 0, radius: 1, color: "#000000" }] }]);
  // A scale of 0 makes nothing that the app can draw.
  expect(group("scale(0)")).toBeUndefined();
});

test("svg S1: a viewBox other than 0 0 300 300 fills the box of 300 in its middle", () => {
  expect(drawn('<rect x="0" y="0" width="1" height="1" fill="#000000"/>', '<svg viewBox="0 0 150 100">')[0].transform).toEqual([2, 0, 0, 2, 0, 50]);
});

test("svg S1: a linear gradient of the box of its shape is a gradient of the app over that box", () => {
  const svg = '<defs>\n<linearGradient id="g" x1="0" y1="0" x2="1" y2="1">\n<stop offset="0" stop-color="#ffffff"/>\n<stop offset="1" stop-color="#000000"/>\n</linearGradient>\n</defs>\n';
  expect(drawn(svg + '<rect x="0" y="0" width="100" height="50" fill="url(#g)"/>')).toEqual([{ type: "rect", x: 0, y: 0, width: 100, height: 50,
    gradient: { type: "linear", x: 0, y: 0, x2: 40, y2: 80, stops: [{ offset: 0, color: "#ffffff" }, { offset: 1, color: "#000000" }] } }]);
  // With no x1 to y2 it goes from the left edge to the right edge, and two shapes each get it over their own box.
  const plain = '<linearGradient id="h">\n<stop offset="0%" stop-color="#ff0000"/>\n<stop offset="100%" stop-color="#0000ff"/>\n</linearGradient>\n';
  const [a, b] = drawn(plain + '<rect x="10" y="10" width="100" height="10" fill="url(#h)"/>\n<circle cx="50" cy="50" r="5" fill="url(#h)"/>');
  expect([a.gradient.x, a.gradient.y, a.gradient.x2, a.gradient.y2]).toEqual([10, 10, 110, 10]);
  expect([b.gradient.x, b.gradient.y, b.gradient.x2, b.gradient.y2]).toEqual([45, 45, 55, 45]);
  // userSpaceOnUse keeps its points.
  const user = '<linearGradient id="u" gradientUnits="userSpaceOnUse" x1="10" y1="0" x2="10" y2="100">\n<stop offset="0" stop-color="#ff0000"/>\n<stop offset="1" stop-color="#0000ff"/>\n</linearGradient>\n';
  expect(drawn(user + '<rect x="0" y="0" width="300" height="300" fill="url(#u)"/>')[0].gradient).toEqual({ type: "linear", x: 10, y: 0, x2: 10, y2: 100,
    stops: [{ offset: 0, color: "#ff0000" }, { offset: 1, color: "#0000ff" }] });
});

test("svg S1: a radial gradient has its center at the focus and a radius that still reaches the edge", () => {
  const svg = '<radialGradient id="r" cx="0.5" cy="0.5" r="0.5" fx="0.3" fy="0.3">\n<stop offset="0" stop-color="#ffffff"/>\n<stop offset="1" stop-color="#ff0000"/>\n</radialGradient>\n';
  expect(drawn(svg + '<circle cx="100" cy="100" r="50" fill="url(#r)"/>')[0].gradient).toEqual({ type: "radial", x: 80, y: 80, radius: 78.28,
    stops: [{ offset: 0, color: "#ffffff" }, { offset: 1, color: "#ff0000" }] });
  const plain = '<radialGradient id="p">\n<stop offset="0" stop-color="#ffffff"/>\n<stop offset="1" stop-color="#ff0000"/>\n</radialGradient>\n';
  expect(drawn(plain + '<rect x="0" y="0" width="100" height="50" fill="url(#p)"/>')[0].gradient).toMatchObject({ type: "radial", x: 50, y: 25, radius: 37.5 });
});

test("svg S1: the stops of a gradient start at 0, end at 1, grow, take stop-opacity, and one stop is a plain color", () => {
  const stops = (list) => drawn(`<linearGradient id="g">\n${list}\n</linearGradient>\n<rect x="0" y="0" width="10" height="10" fill="url(#g)"/>`)[0];
  expect(stops('<stop offset="0.2" stop-color="#ff0000"/>\n<stop offset="0.6" stop-color="#00ff00" stop-opacity="0.5"/>').gradient.stops).toEqual([
    { offset: 0, color: "#ff0000" }, { offset: 0.2, color: "#ff0000" }, { offset: 0.6, color: "#8000ff00" }, { offset: 1, color: "#8000ff00" }]);
  expect(stops('<stop offset="0" stop-color="#ff0000"/>\n<stop offset="0.5" stop-color="#00ff00"/>\n<stop offset="0.4" stop-color="#0000ff"/>\n<stop offset="1" stop-color="#ffffff"/>').gradient.stops.map((stop) => stop.offset))
    .toEqual([0, 0.5, 0.501, 1]);
  expect(stops('<stop offset="0" stop-color="#ff0000"/>')).toEqual({ type: "rect", x: 0, y: 0, width: 10, height: 10, color: "#ff0000" });
  // A gradient that no stop has, and a reference that no gradient has, paint nothing.
  expect(stops("")).toBeUndefined();
  expect(one('<rect x="0" y="0" width="10" height="10" fill="url(#none)"/>')).toEqual([]);
});

test("svg S1: opacity, fill-opacity, and stroke-opacity are the alpha of the color, and the opacity of a group multiplies", () => {
  expect(one('<rect x="0" y="0" width="1" height="1" fill="#ff0000" opacity="0.5"/>')[0].color).toBe("#80ff0000");
  const [fill, stroke] = one('<circle cx="5" cy="5" r="2" fill="#ff0000" fill-opacity="0.25" stroke="#0000ff" stroke-opacity="0.5"/>');
  expect([fill.color, stroke.color]).toEqual(["#40ff0000", "#800000ff"]);
  expect(drawn('<g opacity="0.5">\n<rect x="0" y="0" width="1" height="1" fill="#ff0000" opacity="0.5"/>\n</g>')[0].color).toBe("#40ff0000");
  // A role keeps its alpha in percent, and a gradient takes the alpha in each stop.
  expect(one('<line x1="0" y1="0" x2="1" y2="1" stroke="#0E6B5B" opacity="0.4"/>')[0].color).toBe("accent@40");
  const fade = drawn('<linearGradient id="g">\n<stop offset="0" stop-color="#ff0000"/>\n<stop offset="1" stop-color="#0000ff"/>\n</linearGradient>\n<rect x="0" y="0" width="10" height="10" fill="url(#g)" opacity="0.5"/>')[0];
  expect(fade.gradient.stops.map((stop) => stop.color)).toEqual(["#80ff0000", "#800000ff"]);
  // An element that is fully see-through draws nothing.
  expect(one('<rect x="0" y="0" width="1" height="1" fill="#ff0000" opacity="0"/>')).toEqual([]);
});

test("svg S1: a text is a text of the app at its anchor, with its size, start by default, and the middle or the end from text-anchor", () => {
  expect(one('<text x="10" y="20" font-size="14" fill="#112233">Нагрев</text>')).toEqual([{ type: "text", x: 10, y: 20, size: 14, text: "Нагрев", color: "#112233" }]);
  expect(one('<text x="10" y="20" text-anchor="middle" fill="#112233">A</text>')[0]).toMatchObject({ align: "center", size: 16 });
  expect(one('<text x="10" y="20" text-anchor="end" fill="#112233">A</text>')[0].align).toBe("end");
  expect(one('<text x="10" y="20" dominant-baseline="middle" fill="#112233">A</text>')[0].baseline).toBe("middle");
  // The text of the element with its tspans, with each run of space as one space, and the entities of XML read.
  expect(one('<text x="1" y="2" fill="#112233">  A &amp; <tspan>B</tspan>  &#1046;&#x416; </text>')[0].text).toBe("A & B ЖЖ");
  // A tspan with its own place is a text of its own.
  expect(one('<text x="1" y="2" fill="#112233">A<tspan x="5" y="30">B</tspan></text>').map((command) => [command.text, command.x, command.y])).toEqual([["A", 1, 2], ["B", 5, 30]]);
  // font-weight and font-family are read: the app has one font.
  expect(readSvg('<svg viewBox="0 0 300 300">\n<text x="1" y="2" font-weight="700" font-family="Nunito, sans-serif" fill="#112233">A</text>\n</svg>').dropped).toEqual({});
  // An empty text draws nothing, and a control character of a text goes.
  expect(one('<text x="1" y="2" fill="#112233">  </text>')).toEqual([]);
  expect(one('<text x="1" y="2" fill="#112233">A&#1;B</text>')[0].text).toBe("AB");
  // A text with a gradient takes the color of the first stop of the gradient: the kit has no width of a text for the box of a gradient.
  expect(drawn('<linearGradient id="g">\n<stop offset="0" stop-color="#ff0000"/>\n<stop offset="1" stop-color="#0000ff"/>\n</linearGradient>\n<text x="1" y="2" fill="url(#g)">A</text>')[0].color).toBe("#ff0000");
});

test("svg S1: a group passes its paint, stroke, font, and anchor to its elements, and an element keeps its own", () => {
  const [a, b, c] = drawn('<g fill="#ff0000" stroke="#0000ff" stroke-width="3" font-size="12" text-anchor="middle">\n<rect x="0" y="0" width="1" height="1" stroke="none"/>\n'
    + '<rect x="0" y="0" width="1" height="1" fill="#00ff00" stroke="none"/>\n<text x="1" y="1" stroke="none">T</text>\n</g>');
  expect([a.color, b.color]).toEqual(["#ff0000", "#00ff00"]);
  expect(c).toMatchObject({ size: 12, align: "center", color: "#ff0000" });
  const [, outline] = drawn('<g stroke="#0000ff" stroke-width="3" stroke-linecap="round">\n<rect x="0" y="0" width="1" height="1" fill="#ffffff"/>\n</g>');
  expect(outline).toMatchObject({ stroke: 3, cap: "round", color: "#0000ff" });
  // The default fill is black.
  expect(one('<circle cx="1" cy="1" r="1"/>')[0].color).toBe("#000000");
});

test("svg S1: desc and title are read and draw nothing, and each element that gave commands counts as drawn", () => {
  const read = readSvg('<svg viewBox="0 0 300 300">\n<desc>Фен: воздух, нагрев, поток.</desc>\n<title>Фен</title>\n<rect x="0" y="0" width="1" height="1" fill="#000000"/>\n<line x1="0" y1="0" x2="1" y2="1"/>\n</svg>');
  expect(read).toMatchObject({ drawn: 1, dropped: {}, closed: true });
  expect(read.chunks.flatMap((chunk) => chunk.commands)).toHaveLength(1);
});

// ---- S2: nothing unknown reaches the screen.

test("svg S2: script, style, image, use, filter, a link, foreignObject, and an animation are dropped with what they hold, and counted", () => {
  const read = readSvg(['<svg viewBox="0 0 300 300">', "<script>alert(1)</script>", "<style>rect { fill: red }</style>", '<image href="https://example.com/x.png" x="0" y="0" width="10" height="10"/>',
    '<use href="#a" x="0" y="0"/>', '<filter id="f">', '<feGaussianBlur stdDeviation="2"/>', "</filter>", '<a href="https://example.com">', '<rect x="0" y="0" width="5" height="5" fill="#ff0000"/>', "</a>",
    '<foreignObject x="0" y="0" width="10" height="10"><div>hi</div></foreignObject>', '<animate attributeName="x" from="0" to="10"/>',
    '<rect x="1" y="1" width="2" height="2" fill="#00ff00"/>', "</svg>"].join("\n"));
  expect(read.chunks.flatMap((chunk) => chunk.commands)).toEqual([{ type: "rect", x: 1, y: 1, width: 2, height: 2, color: "#00ff00" }]);
  expect(read.dropped).toEqual({ "<script>": 1, "<style>": 1, "<image>": 1, "<use>": 1, "<filter>": 1, "<a>": 1, "<foreignObject>": 1, "<animate>": 1 });
  expect(read.drawn).toBe(1);
});

test("svg S2: an event attribute, style=, class=, filter=, a link, and each other unknown attribute are dropped and counted, and the element draws", () => {
  const read = readSvg('<svg viewBox="0 0 300 300">\n<rect x="1" y="1" width="2" height="2" fill="#00ff00" onclick="alert(1)" style="fill:red" class="a" filter="url(#f)" href="https://x" xlink:href="#y" clip-path="url(#c)"/>\n</svg>');
  expect(read.chunks[0].commands).toEqual([{ type: "rect", x: 1, y: 1, width: 2, height: 2, color: "#00ff00" }]);
  expect(read.dropped).toEqual({ "@onclick": 1, "@style": 1, "@class": 1, "@filter": 1, "@href": 1, "@xlink:href": 1, "@clip-path": 1 });
});

test("svg S2: a doctype with an entity is dropped, and an entity that XML does not define stays out of a text", () => {
  const read = readSvg('<!DOCTYPE svg [<!ENTITY boom "BOOM">]>\n<svg viewBox="0 0 300 300">\n<text x="1" y="2" fill="#000000">A&boom;B</text>\n</svg>');
  expect(read.chunks[0].commands[0].text).toBe("AB");
  expect(read.dropped).toEqual({ "<!DOCTYPE>": 1, "&boom;": 1 });
});

test("svg S2: a broken tag draws nothing and is counted, a later element still draws, and no input throws", () => {
  const read = readSvg('<svg viewBox="0 0 300 300">\n<rect x="1" y="2" width="3" height="4" fill="#ff0000"\n<rect x="1 y=2 />\n<circle cx="1" cy="1" r="1" fill="#000000"/>\n</svg>');
  expect(read.chunks.flatMap((chunk) => chunk.commands)).toEqual([{ type: "circle", x: 1, y: 1, radius: 1, color: "#000000" }]);
  expect(read.dropped["broken tag"]).toBe(2);
  for (const text of ["", "<", "</g></g></svg>", "<svg", "<svg><g><g>", '<svg viewBox="a b c d"><path d="M"/><path d="Z Z L"/><rect width="-5"/>', "\u0000￿<<>>", '<svg><text x="1" y="2">']) {
    expect(() => readSvg(text)).not.toThrow();
  }
  // A path with a broken part keeps its segments before it.
  expect(one('<path d="M0 0 L10 10 L20 x30" fill="none" stroke="#000000"/>')[0].segments).toEqual([{ type: "move", x: 0, y: 0 }, { type: "line", x: 10, y: 10 }]);
});

test("svg S2: an element with a number that the app refuses draws nothing and is counted: a point past 8192, also after a transform, a radius past 2048, and no finite number", () => {
  const read = readSvg(['<svg viewBox="0 0 300 300">', '<rect x="1e9" y="0" width="10" height="10" fill="#000000"/>', '<circle cx="10" cy="10" r="5000" fill="#000000"/>',
    '<rect x="100" y="0" width="1" height="1" fill="#000000" transform="scale(900)"/>', '<path d="M1e999 0 L1 1 L5 0" stroke="#000000"/>', '<text x="9000" y="1">Far</text>',
    '<rect x="1" y="1" width="2" height="2" fill="#00ff00"/>', "</svg>"].join("\n"));
  expect(read.chunks.flatMap((chunk) => chunk.commands)).toEqual([{ type: "rect", x: 1, y: 1, width: 2, height: 2, color: "#00ff00" }]);
  expect([read.dropped["out of range"], read.drawn]).toEqual([5, 1]);
});

test("svg S2: a line that is not complete, a text with no end, and an element that is not closed wait, and a group with no end still draws", () => {
  const open = readSvg('<svg viewBox="0 0 300 300">\n<g data-step="2">\n<rect x="1" y="2" width="3" height="4" fill="#ff0000"/>\n<text x="1" y="2" fill="#000000">Hal');
  expect(open.chunks.flatMap((chunk) => chunk.commands)).toEqual([{ type: "rect", x: 1, y: 2, width: 3, height: 4, color: "#ff0000" }]);
  expect(open.closed).toBe(false);
});

// ---- S5: a thing keeps its colors in both themes. Only a text and a line in the ink, muted, or accent color take the role of the theme.

test("svg S5: a fill keeps its hex in both themes, a text in the ink, muted, or accent color takes its role, and a line only in the ink or the accent", () => {
  const fill = (paint) => one(`<rect x="0" y="0" width="1" height="1" fill="${paint}"/>`)[0].color;
  expect(["#1E2B28", "#5F6A65", "#0e6b5b", "#DCEEE7", "#FFFDF8", "#EBDFCC", "#F0A14A", "#FFFFFF", "#abc", "red", "rgb(255, 0, 0)", "rgb(100%, 50%, 0%)", "rgba(0, 0, 255, 0.5)"].map(fill))
    .toEqual(["#1e2b28", "#5f6a65", "#0e6b5b", "#dceee7", "#fffdf8", "#ebdfcc", "#f0a14a", "#ffffff", "#aabbcc", "#ff0000", "#ff0000", "#ff8000", "#800000ff"]);
  const text = (paint) => one(`<text x="1" y="2" fill="${paint}">A</text>`)[0].color, stroke = (paint) => one(`<line x1="0" y1="0" x2="1" y2="1" stroke="${paint}"/>`)[0].color;
  expect(["#1E2B28", "#5F6A65", "#0E6B5B", "#FFFFFF", "#FFFDF8", "#EBDFCC", "#E4572E"].map(text)).toEqual(["default", "muted", "accent", "#ffffff", "#fffdf8", "#ebdfcc", "#e4572e"]);
  expect(["#1E2B28", "#5F6A65", "#0E6B5B", "#FFFDF8", "#EBDFCC", "#4C8DF6"].map(stroke)).toEqual(["default", "#5f6a65", "accent", "#fffdf8", "#ebdfcc", "#4c8df6"]);
  expect(one('<text x="1" y="2">A</text>')[0].color).toBe("default");
  // An outline takes its role on a filled shape too, and the fill keeps its hex.
  expect(one('<circle cx="150" cy="150" r="20" fill="#1e2b28" stroke="#0e6b5b"/>').map((command) => command.color)).toEqual(["#1e2b28", "accent"]);
  // A stop of a gradient keeps its color, so a gradient looks the same in both themes.
  const stops = drawn('<linearGradient id="g">\n<stop offset="0" stop-color="#FFFDF8"/>\n<stop offset="1" stop-color="#0E6B5B"/>\n</linearGradient>\n<rect x="0" y="0" width="10" height="10" fill="url(#g)"/>')[0].gradient.stops;
  expect(stops.map((stop) => stop.color)).toEqual(["#fffdf8", "#0e6b5b"]);
  // An unknown color is no color: the element takes the color of its group.
  expect(drawn('<g fill="#ff0000">\n<rect x="0" y="0" width="1" height="1" fill="hsl(0, 100%, 50%)"/>\n</g>')[0].color).toBe("#ff0000");
  expect(one('<rect x="0" y="0" width="1" height="1" fill="none"/>')).toEqual([]);
  expect(one('<rect x="0" y="0" width="1" height="1" fill="transparent"/>')).toEqual([]);
});

test("svg: a pale form with no outline gets a faint rim in the muted role, so it shows on the light stage", () => {
  // The cream dryer and the tooth of the device sheets of 2026-11-30 hardly showed on the light stage.
  const rim = (svg) => one(svg).filter((command) => command.stroke !== undefined).map((command) => [command.color, command.stroke]);
  expect(rim('<rect x="40" y="40" width="120" height="80" rx="10" fill="#FFFDF8"/>')).toEqual([["muted", 1.2]]);
  expect(rim('<circle cx="100" cy="100" r="40" fill="#FFFFFF"/>')).toEqual([["muted", 1.2]]);
  // A form with a color, a pale form with its own outline, and a small pale mark keep what they have.
  expect(rim('<rect x="40" y="40" width="120" height="80" fill="#4C8DF6"/>')).toEqual([]);
  expect(rim('<rect x="40" y="40" width="120" height="80" fill="#FFFDF8" stroke="#1E2B28" stroke-width="2"/>')).toEqual([["default", 2]]);
  expect(rim('<circle cx="100" cy="100" r="5" fill="#FFFFFF"/>')).toEqual([]);
});

test("svg S5: a rect over the whole box in a surface color of the style sheet is the stage: it draws nothing, also with its outline", () => {
  for (const paint of ["#FBF5EC", "#FFFDF8", "#F3EBDC", "#F1E8D9"]) expect(one(`<rect x="0" y="0" width="300" height="300" fill="${paint}"/>`)).toEqual([]);
  expect(one('<rect x="-10" y="5" width="320" height="290" rx="20" fill="#FFFDF8" stroke="#EBDFCC" opacity="0.8"/>')).toEqual([]);
  expect(drawn('<g transform="scale(2)">\n<rect x="0" y="0" width="150" height="150" fill="#F3EBDC"/>\n</g>')).toEqual([]);
  // A smaller box, another color, or a gradient is part of the picture.
  expect(one('<rect x="20" y="20" width="200" height="200" fill="#FFFDF8"/>').map((command) => command.type)).toEqual(["rect", "path"]);
  expect(one('<rect x="0" y="0" width="300" height="300" fill="#DCEEE7"/>').length).toBe(1);
  const read = readSvg('<svg viewBox="0 0 300 300">\n<rect x="0" y="0" width="300" height="300" fill="#FBF5EC"/>\n<circle cx="150" cy="150" r="40" fill="#F0A14A"/>\n</svg>');
  expect([read.drawn, read.chunks.flatMap((chunk) => chunk.commands).map((command) => command.type)]).toEqual([1, ["circle"]]);
});

// ---- Labels: a text in a box fits its box.

test("svg labels: a text wider than its box gets smaller until it fits, down to size 10, and a text that fits keeps its size", () => {
  // The box and the label of the language model of sheet 1 (round 1, voice settings).
  const box = '<rect x="88" y="147" width="124" height="45" rx="8" fill="#FFFDF8" stroke="#EBDFCC"/>';
  const [, , label] = drawn(`${box}\n<text x="150" y="175" text-anchor="middle" font-size="14" font-weight="700" fill="#1E2B28">Следующий токен</text>`);
  expect([label.text, label.size < 14, label.size >= 10, widthOf(label.text) * label.size <= 124 - 8]).toEqual(["Следующий токен", true, true, true]);
  expect(drawn(`${box}\n<text x="150" y="175" text-anchor="middle" font-size="14" fill="#1E2B28">Текст и токены</text>`)[2].size).toBe(14);
  // A start text has the room from its anchor to the right edge, and a long one stops at 10.
  const start = drawn(`${box}\n<text x="96" y="175" font-size="16" fill="#1E2B28">Очень длинная подпись блока</text>`)[2];
  expect(start.size).toBe(10);
  // A text outside each box keeps its size.
  expect(drawn(`${box}\n<text x="20" y="20" font-size="16">Очень длинная подпись вне блока</text>`)[2].size).toBe(16);
});

// ---- S4 (the reader part): the groups of the steps.

test("svg S4: a group with data-step or data-from gives its elements their condition, and an element outside such a group has none", () => {
  const read = readSvg(['<svg viewBox="0 0 300 300">', '<g data-step="2">', '<circle cx="1" cy="1" r="1" fill="#000000"/>', "</g>", '<rect x="0" y="0" width="1" height="1" fill="#000000"/>',
    '<g data-from="2">', '<g data-step="3">', '<line x1="0" y1="0" x2="1" y2="1" stroke="#000000"/>', "</g>", "</g>", "</svg>"].join("\n"));
  expect(read.chunks.map((chunk) => [chunk.when, chunk.commands.map((command) => command.type)])).toEqual([
    [[{ step: 2 }], ["circle"]], [[], ["rect"]], [[{ from: 2 }, { step: 3 }], ["line"]]]);
});
