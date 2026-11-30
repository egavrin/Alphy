// The rules of a drawing frame of the app (GraphicsContract.frame) as a test helper: the faults of a list of commands, one text for each command
// that the host refuses. A test of the picture reader (svg.js) checks its commands with it, so a fault shows in the kit before the device.

const TONE = /^(default|muted|accent|success|warning|error|surface)(?:[+-][123])?(?:@(\d{1,3}))?$/;
const HEX = /^#[0-9a-fA-F]{6}(?:[0-9a-fA-F]{2})?$/;
const SEGMENT = { move: ["x", "y"], line: ["x", "y"], quad: ["cx", "cy", "x", "y"], cubic: ["cx1", "cy1", "cx2", "cy2", "x", "y"], close: [] };
const FIELDS = { rect: ["x", "y", "width", "height"], roundRect: ["x", "y", "width", "height", "radius"], arc: ["x", "y", "width", "height", "start", "sweep", "stroke"],
  circle: ["x", "y", "radius"], line: ["x", "y", "x2", "y2", "stroke"], polyline: ["points", "stroke"], polygon: ["points"], path: ["segments"], text: ["x", "y", "size", "text"] };

const isColor = (value) => typeof value === "string" && (HEX.test(value) || (TONE.test(value) && Number(TONE.exec(value)[2] ?? 100) <= 100));
const inRange = (value, low = -8192, high = 8192) => typeof value === "number" && Number.isFinite(value) && value >= low && value <= high;
const sameSet = (actual, expected) => actual.length === expected.length && expected.every((key) => actual.includes(key));
const corners = (x, y, w, h) => [[x, y], [x + w, y], [x, y + h], [x + w, y + h]];
/** The points of a leaf that the app transforms and checks (GraphicsContract.frame point and bounds), its gradient included. */
const pointsOf = (c) => {
  const g = c.gradient, r = c.radius ?? 0;
  const own = "width" in c ? corners(c.x, c.y, c.width, c.height) : c.type === "circle" ? corners(c.x - r, c.y - r, 2 * r, 2 * r)
    : c.points ?? c.segments?.flatMap((s) => [["x", "y"], ["cx", "cy"], ["cx1", "cy1"], ["cx2", "cy2"]].filter(([key]) => key in s).map(([a, b]) => [s[a], s[b]]))
      ?? [[c.x, c.y], ...("x2" in c ? [[c.x2, c.y2]] : [])];
  return [...own, ...(!g ? [] : g.type === "linear" ? [[g.x, g.y], [g.x2, g.y2]] : corners(g.x - g.radius, g.y - g.radius, 2 * g.radius, 2 * g.radius))];
};
const times = (p, m) => [p[0] * m[0] + p[2] * m[1], p[1] * m[0] + p[3] * m[1], p[0] * m[2] + p[2] * m[3], p[1] * m[2] + p[3] * m[3], p[0] * m[4] + p[2] * m[5] + p[4], p[1] * m[4] + p[3] * m[5] + p[5]];

/** The faults of the commands of one surface by the rules of GraphicsContract.frame, as texts "PATH: what". An empty list for a frame that the host takes. */
export function frameFaults(commands) {
  const faults = [], fault = (path, text) => faults.push(`${path}: ${text}`);
  const paint = (command, path) => {
    if (("color" in command) === ("gradient" in command)) { fault(path, "exactly one color or gradient"); return []; }
    if ("color" in command) { if (!isColor(command.color)) fault(path, `color ${command.color}`); return ["color"]; }
    const g = command.gradient, own = g.type === "linear" ? ["x2", "y2"] : g.type === "radial" ? ["radius"] : null;
    if (!own) { fault(path, `gradient type ${g.type}`); return ["gradient"]; }
    if (!sameSet(Object.keys(g), ["type", "x", "y", "stops", ...own])) fault(path, "gradient fields");
    if (![g.x, g.y].every((value) => inRange(value))) fault(path, "gradient point");
    if (g.type === "linear" && Math.fround(g.x) === Math.fround(g.x2) && Math.fround(g.y) === Math.fround(g.y2)) fault(path, "linear gradient of one point");
    if (g.type === "radial" && !inRange(g.radius, 0.1, 2048)) fault(path, "radial radius");
    const stops = g.stops ?? [];
    if (stops.length < 2 || stops.length > 32) fault(path, `${stops.length} stops`);
    let previous = -1;
    stops.forEach((stop, index) => {
      if (!sameSet(Object.keys(stop), ["offset", "color"]) || !inRange(stop.offset, 0, 1) || !(stop.offset > previous) || !isColor(stop.color)) fault(`${path}.stops[${index}]`, JSON.stringify(stop));
      previous = stop.offset;
    });
    if (stops[0]?.offset !== 0 || previous !== 1) fault(path, "stops from 0 to 1");
    return ["gradient"];
  };
  const visit = (list, depth, matrix, path) => {
    if (depth > 6) fault(path, "depth above 6");
    list.forEach((command, index) => {
      const at = `${path}[${index}]`, { type } = command;
      if (type === "group") {
        if (!sameSet(Object.keys(command), ["type", "children", ...("transform" in command ? ["transform"] : [])])) fault(at, "group fields");
        let next = matrix;
        if ("transform" in command) {
          const m = command.transform;
          if (m.length !== 6 || !m.every((value, place) => inRange(value, place < 4 ? -1024 : -8192, place < 4 ? 1024 : 8192)) || Math.abs(m[0] * m[3] - m[1] * m[2]) < 1e-8) fault(at, `transform ${m}`);
          next = times(matrix, m);
          if (!next.slice(0, 4).every((value) => inRange(value, -1024, 1024))) fault(at, "composed transform");
        }
        visit(command.children, depth + 1, next, `${at}.children`);
        return;
      }
      const own = FIELDS[type];
      if (!own) { fault(at, `type ${type}`); return; }
      const style = [...("cap" in command ? ["cap"] : [])];
      if ("cap" in command && !(command.cap === "round" && "stroke" in command)) fault(at, "cap only round with a stroke");
      const fields = [...own, ...(type === "path" && "stroke" in command ? ["stroke"] : []), ...(type === "text" ? ["align", "baseline"].filter((key) => key in command) : [])];
      if (!sameSet(Object.keys(command), ["type", ...fields, ...paint(command, at), ...style])) fault(at, `fields ${Object.keys(command).join(",")}`);
      for (const key of ["x", "y", "x2", "y2"]) if (key in command && !inRange(command[key])) fault(at, key);
      if (!pointsOf(command).every(([x, y]) => inRange(matrix[0] * x + matrix[2] * y + matrix[4]) && inRange(matrix[1] * x + matrix[3] * y + matrix[5]))) fault(at, "a point past 8192 after the transform");
      for (const key of ["width", "height"]) if (key in command && !inRange(command[key], 0)) fault(at, key);
      if ("stroke" in command && !inRange(command.stroke, 0.1, 128)) fault(at, "stroke");
      if (type === "roundRect" && !inRange(command.radius, 0, 1024)) fault(at, "radius");
      if (type === "circle" && !inRange(command.radius, 0, 2048)) fault(at, "radius");
      if (type === "arc" && !(inRange(command.start, -360, 360) && inRange(command.sweep, -360, 360))) fault(at, "arc angles");
      if (type === "text" && (!inRange(command.size, 1, 128) || typeof command.text !== "string" || ("align" in command && !["start", "center", "end"].includes(command.align))
        || ("baseline" in command && !["alphabetic", "middle", "top"].includes(command.baseline)))) fault(at, "text");
      if (type === "polyline" || type === "polygon") {
        const least = type === "polygon" ? 3 : 2;
        if (command.points.length < least || command.points.length > 2048 || !command.points.every((point) => point.length === 2 && point.every((value) => inRange(value)))) fault(at, "points");
      }
      if (type === "path") {
        const segments = command.segments;
        if (segments.length < 2 || segments.length > 512) fault(at, `${segments.length} segments`);
        let open = false;
        segments.forEach((segment, place) => {
          const keys = SEGMENT[segment.type];
          if (!keys || (place === 0 && segment.type !== "move") || (segment.type !== "move" && !open) || !sameSet(Object.keys(segment), ["type", ...keys])
            || !keys.every((key) => inRange(segment[key]))) fault(`${at}.segments[${place}]`, JSON.stringify(segment));
          open = segment.type === "move" ? true : segment.type === "close" ? false : open;
        });
      }
    });
  };
  visit(commands, 1, [1, 0, 0, 1, 0, 0], "commands");
  return faults;
}
