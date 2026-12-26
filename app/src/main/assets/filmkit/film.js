// The film look for a slide: an ink drawing on the blue ground, or a paper print on the blue cloth. It has no theme: things are built from numbers.
// The host puts this text before the source of a slide that calls Film( . It gives only the drawing commands of GraphicsContract, for a surface of 800 by 600 with style "flat".
// The host draws the images look.film.* from this folder (LibraryImages).
const Film = (() => {
  const W = 800, H = 600, PI2 = Math.PI * 2;
  const PAL = { ground: "#073B49", ivory: "#F2E3C5", amber: "#D98A24", red: "#C94C32", graphite: "#292D2C", green: "#35675A", line: "#0A2028" };
  // [light, own colour, shade]. The colours of film/kit/look.js; water, leaf, and the skins are made for lessons in the same way.
  const INK = {
    amber: ["#F3BD6A", "#D98A24", "#8F4A12"], wax: ["#F8D090", "#E2A04A", "#A8621F"], ivory: ["#F6EFDC", "#D9D3C0", "#8F9490"], steel: ["#DFE6DF", "#9FB0B3", "#56707A"],
    graphite: ["#7D898A", "#4A5558", "#262D31"], brass: ["#ECD08D", "#C79A4C", "#7D5A26"], green: ["#8DBFA8", "#4F8A77", "#285547"], red: ["#E98A6D", "#C94C32", "#852B1B"],
    wood: ["#CF9D66", "#A5703E", "#5F3B20"], paper: ["#FBF4E2", "#EFE4CB", "#C9BB9C"], water: ["#CFE9EA", "#7DB7C4", "#3B7B8D"], leaf: ["#B3C489", "#728F5A", "#42603A"],
    dark: ["#1B4250", "#0F2F3A", "#0A2028"], fair: ["#F6DEC4", "#E6BC9A", "#B07C5C"], tan: ["#DDB083", "#C08B5C", "#855633"], brown: ["#B07E58", "#8C5B3A", "#583521"],
  };
  const clamp = (v, a = 0, b = 1) => Math.max(a, Math.min(b, v)), mix = (a, b, k) => a + (b - a) * k, r1 = v => Math.round(v * 10) / 10;
  const ease = k => { k = clamp(k); return k * k * (3 - 2 * k); };
  const rand = n => { const s = Math.sin(n * 127.1 + 3.7) * 43758.5453; return s - Math.floor(s); };
  const oval = (x, y, w, h, turn = 0, n = 0) => {
    n = n || (Math.max(w, h) > 60 ? 26 : 14);
    const c = Math.cos(turn), s = Math.sin(turn);
    return Array.from({ length: n }, (_, i) => { const a = i / n * PI2, u = Math.cos(a) * w / 2, v = Math.sin(a) * h / 2; return [x + u * c - v * s, y + u * s + v * c]; });
  };
  // A curve through the points, 5 steps for each part.
  const smooth = (p, closed = true, steps = 5) => {
    const n = p.length, at = i => p[closed ? (i + n) % n : clamp(i, 0, n - 1)], out = [];
    for (let i = 0; i < (closed ? n : n - 1); i++) {
      const [a, b, c, d] = [at(i - 1), at(i), at(i + 1), at(i + 2)];
      for (let j = 0; j < steps; j++) {
        const t = j / steps, f = q => .5 * (2 * b[q] + (c[q] - a[q]) * t + (2 * a[q] - 5 * b[q] + 4 * c[q] - d[q]) * t * t + (3 * b[q] - a[q] - 3 * c[q] + d[q]) * t * t * t);
        out.push([f(0), f(1)]);
      }
    }
    if (!closed) out.push(p[n - 1]);
    return out;
  };
  // Keeps the part of a shape inside a convex border.
  const cut = (p, border) => {
    for (let i = 0; i < border.length && p.length; i++) {
      const a = border[i], b = border[(i + 1) % border.length], side = q => (b[0] - a[0]) * (q[1] - a[1]) - (b[1] - a[1]) * (q[0] - a[0]), out = [];
      p.forEach((q, j) => {
        const o = p[(j + p.length - 1) % p.length], s = side(q), t = side(o);
        if (s * t < 0) { const k = t / (t - s); out.push([mix(o[0], q[0], k), mix(o[1], q[1], k)]); }
        if (s >= 0) out.push(q);
      });
      p = out;
    }
    return p;
  };

  return (input, sheet = {}) => {
    const out = [], state = input.state, t = Number(state.t) || 0;
    // The time of the clock, so that a slow phone draws fewer steps and not a slower film. A pause of the player adds at most a second.
    if (input.event.type === "timer") { const at = Date.now(); state.t = r1((t + clamp((at - (globalThis.filmAt || at)) / 1000, .04, 1)) * 100) / 100; globalThis.filmAt = at; }
    if (input.event.type === "restart") state.t = 0;
    const now = Number(state.t) || 0;
    let call = "ground", stops = 0, zoom = 1, cx = W / 2, cy = H / 2, border = null, cloth = false, fade = 1;
    // Leaves out the points that a line does not need: a third of a unit is not visible.
    const thin = (p, most = .32) => {
      if (p.length < 4) return p;
      const keep = [p[0]]; let a = 0;
      for (let i = 2; i < p.length; i++) {
        const [x, y] = p[a], u = p[i][0] - x, v = p[i][1] - y, d = Math.hypot(u, v) || .01; let far = d < .5 ? 9 : 0, q;
        for (let j = a + 1; j < i; j++) { q = ((p[j][0] - x) * u + (p[j][1] - y) * v) / d; far = Math.max(far, q < -.3 || q > d + .3 ? 9 : Math.abs((p[j][0] - x) * v - (p[j][1] - y) * u) / d); }
        if (far > most) { a = i - 1; keep.push(p[a]); }
      }
      keep.push(p[p.length - 1]); return keep;
    };
    const X = p => [(p[0] - cx) * zoom + W / 2, (p[1] - cy) * zoom + H / 2];
    const tone = (c, k = 1) => { k *= fade; return k >= .995 ? c : "#" + Math.round(clamp(k) * 255).toString(16).padStart(2, "0") + c.slice(-6); };
    const ink = v => Array.isArray(v) ? v : INK[v] || INK.ivory;
    const deep = c => { const a = parseInt(c[2].slice(-6), 16), b = parseInt(PAL.line.slice(1), 16); return "#" + [16, 8, 0].map(s => Math.round(mix(a >> s & 255, b >> s & 255, .72)).toString(16).padStart(2, "0")).join(""); };
    const box = p => { let a = 1e9, b = 1e9, c = -1e9, d = -1e9; for (const [x, y] of p) { a = Math.min(a, x); b = Math.min(b, y); c = Math.max(c, x); d = Math.max(d, y); } return [a, b, c - a, d - b]; };
    const seen = ([x, y, w, h], m = 8) => x < W + m && y < H + m && x + w > -m && y + h > -m;
    const extra = new Set(), push = (c, spare) => { if (!(c.points ? c.points.every(q => isFinite(q[0]) && isFinite(q[1])) : [c.x, c.y, c.x2, c.y2, c.radius, c.width, c.height].every(v => v === undefined || isFinite(v)))) throw new Error(`Film: f.${call} got a wrong or missing number.`); out.push(c); if (spare) extra.add(c); };
    const xy = (p, whole) => p.map(whole ? q => [Math.round(q[0]), Math.round(q[1])] : q => [r1(q[0]), r1(q[1])]);
    // The three primitives of the ink: an area, a line, and dots. p is on the surface already.
    const area = (p, paint) => { if (border) p = cut(p, border); p = thin(p); if (p.length > 2) push({ type: "polygon", points: xy(p), ...paint }); };
    const line = (p, stroke, color, closed, spare) => {
      if (closed) p = [...p, p[0]];
      const runs = [[]];
      if (!border) runs[0] = p;
      else for (let i = 0; i + 1 < p.length; i++) {
        let from = 0, to = 1; const a = p[i], b = p[i + 1];
        border.forEach((o, j) => { const e = border[(j + 1) % border.length], side = q => (e[0] - o[0]) * (q[1] - o[1]) - (e[1] - o[1]) * (q[0] - o[0]), u = side(a), v = side(b); if (u < 0 && v < 0) to = -1; else if (u < 0) from = Math.max(from, u / (u - v)); else if (v < 0) to = Math.min(to, u / (u - v)); });
        const last = runs[runs.length - 1], at = k => [mix(a[0], b[0], k), mix(a[1], b[1], k)];
        if (from >= to) { if (last.length) runs.push([]); continue; }
        if (!last.length) last.push(at(from)); last.push(at(to)); if (to < 1) runs.push([]);
      }
      for (let run of runs) if (run.length > 1 && (run = thin(run))) push({ type: "polyline", points: xy(run, stroke > 5), stroke: r1(stroke), color, cap: "round" }, spare);
    };
    // A wide line inside a border is an area, because its round sides must also stop at the border.
    const band = (p, w, color) => {
      const n = p.map((q, i) => { const a = p[Math.max(0, i - 1)], b = p[Math.min(p.length - 1, i + 1)], d = Math.hypot(b[0] - a[0], b[1] - a[1]) || 1; return [(a[1] - b[1]) / d * w / 2, (b[0] - a[0]) / d * w / 2]; });
      area([...p.map((q, i) => [q[0] + n[i][0], q[1] + n[i][1]]), ...p.map((q, i) => [q[0] - n[i][0], q[1] - n[i][1]]).reverse()], { color });
    };
    const dot = (x, y, r, color) => { if (r > .2 && (!border || cut([[x, y], [x, y], [x, y]], border).length)) push({ type: "circle", x: r1(x), y: r1(y), radius: r1(r), color }); };
    // Light, own colour, and shade across the box b.
    const bands = (b, c, k = 1) => {
      const [x, y, w, h] = b, size = Math.max(w, h);
      if (size < 26 || stops > 104 || c[0] === c[2]) return { color: tone(c[1], k) };
      const at = [[0, 0], [.30, 1], [.62, 1], [1, 2]];
      stops += at.length;
      return { gradient: { type: "linear", x: r1(x + w * .28), y: r1(y + h * .02), x2: r1(x + w * .28 + Math.min(w, h) * .55), y2: r1(y + h * .98), stops: at.map(([offset, i]) => ({ offset, color: tone(c[i], k) })) } };
    };
    const stipple = (b, kind) => { if (!border && fade > .9 && Math.min(b[2], b[3]) > 34) push({ type: "image", id: "look.film." + kind, x: r1(b[0]), y: r1(b[1]), width: r1(b[2]), height: r1(b[3]) }, true); };

    /**
     * One thing from parts, back to front. A part: {shape:"oval",x,y,w,h,turn} {shape:"box",x,y,w,h,round} {shape:"poly",points,smooth} {shape:"tube",points,width,smooth} {shape:"line",points,smooth,width}.
     * ink is a name of INK. A thing gets one ivory edge around all its parts, and each part a dark ink line. union joins the parts to one body.
     * at, scale, turn, flip place the thing: its parts are around 0,0. alpha 0..1. lines are ink lines inside the thing.
     */
    const thing = (parts, { at = [0, 0], scale = 1, turn = 0, flip = false, alpha = 1, union = false, edge = 1 } = {}) => {
      if (alpha <= .01 || scale <= .01) return;
      const keep = fade; fade *= alpha;
      const c = Math.cos(turn), s = Math.sin(turn), z = scale * zoom, G = q => { const u = q[0] * scale * (flip ? -1 : 1), v = q[1] * scale; return X([at[0] + u * c - v * s, at[1] + u * s + v * c]); };
      const made = [];
      for (const p of parts) {
        const k = p.shape;
        if (k !== "oval" && k !== "box" && !Array.isArray(p.points)) throw new Error(`Film: f.${call} has no shape ${k}${p.points ? "" : " without points"}. The shapes are oval, box, poly, tube, and line.`);
        let P = k === "oval" ? oval(p.x, p.y, p.w, p.h, p.turn) : k === "box" ? (() => {
          const { x, y, w, h } = p, r = Math.min(p.round || 0, w / 2, h / 2);
          if (!r) return [[x, y], [x + w, y], [x + w, y + h], [x, y + h]];
          return [[x + w - r, y + r, -.25], [x + w - r, y + h - r, 0], [x + r, y + h - r, .25], [x + r, y + r, .5]].flatMap(([a, b, q]) => [0, 1, 2, 3].map(i => { const g = (q + i / 12) * PI2; return [a + r * Math.cos(g), b + r * Math.sin(g)]; }));
        })() : p.smooth ? smooth(p.points, k === "poly", p.steps || 5) : p.points;
        P = P.map(G);
        if (!P.every(q => isFinite(q[0]) && isFinite(q[1]))) throw new Error(`Film: f.${call}: a ${k} has a wrong or missing number. An oval and a box have x, y, w, h, and the others have points of two numbers.`);
        const b = box(P), w = (p.width || (k === "tube" ? 6 : 0)) * z;
        if (!seen([b[0] - w, b[1] - w, b[2] + 2 * w, b[3] + 2 * w])) continue;
        made.push({ k, P, b, w, c: ink(p.ink), dots: p.dots, plain: p.plain, bare: p.bare, r: k === "oval" && Math.abs(p.w - p.h) < p.w * .05 && !border ? b[2] / 2 : 0 });
      }
      const all = union && made.length ? box(made.flatMap(m => [[m.b[0], m.b[1]], [m.b[0] + m.b[2], m.b[1] + m.b[3]]])) : null;
      const rim = (m, w, color) => m.r ? dot(m.b[0] + m.b[2] / 2, m.b[1] + m.b[3] / 2, m.r + w / 2, color) : m.k === "tube" ? (border ? band : line)(m.P, m.w + w, color) : line(m.P, w, color, true);
      if (edge) for (const m of made) if (m.k !== "line" && !m.bare) rim(m, 4.6 * edge, tone(PAL.ivory));
      if (union) for (const m of made) if (m.k !== "line") rim(m, 1.8, tone(deep(m.c)));
      for (const m of made) {
        if (m.k === "line") { line(m.P, Math.max(1.1, (m.w || 1.8) * .85), tone(m.c === INK.ivory ? PAL.line : m.c[1])); continue; }
        if (m.k === "tube") {
          const draw = border ? band : line;
          if (!union) draw(m.P, m.w + 2, tone(deep(m.c)));
          draw(m.P, m.w, tone(m.c[1]));
          const side = (p, w, c) => border ? band(p, w, c) : line(p, w, c, false, true);
          if (m.w > 7) side(m.P.map(q => [q[0] - m.w * .20, q[1] - m.w * .16]), m.w * .24, tone(m.c[0]));
          if (m.w > 14) side(m.P.map(q => [q[0] + m.w * .27, q[1] + m.w * .22]), m.w * .30, tone(m.c[2], .75));
          continue;
        }
        const paint = m.plain ? { color: tone(m.c[1]) } : bands(all || m.b, m.c);
        if (m.r) { if (!union && !m.bare) rim(m, 1.5, tone(deep(m.c))); push({ type: "circle", x: r1(m.b[0] + m.b[2] / 2), y: r1(m.b[1] + m.b[3] / 2), radius: r1(m.r - (union ? 0 : .8)), ...paint }); }
        else { area(m.P, paint); if (!union && !m.bare) line(m.P, 1.4, tone(deep(m.c)), true); }
        if (m.k === "oval" && m.dots !== 0 && !union) stipple(m.b, "round");
        if (m.k === "box" && m.dots !== 0 && !union && !turn) stipple(m.b, "box");
      }
      if (union) for (const m of made) if (m.k === "oval") stipple(m.b, "round");
      fade = keep;
    };
    // The cut face of a thing: lines at 45 degrees inside its outline.
    const hatch = (P, gap = 13, color = "#0A2028", k = .45, stroke = 2) => {
      const p = P.map(X), [x, y, w, h] = box(p), segments = [];
      for (let o = x - h; o < x + w && segments.length < 110; o += gap) {
        const hits = [];
        p.forEach((a, i) => { const b = p[(i + 1) % p.length], f = q => q[0] + q[1] - (o + y + h), s = f(a), e = f(b); if ((s > 0) !== (e > 0)) hits.push(mix(a[1], b[1], s / (s - e))); });
        hits.sort((a, b) => a - b);
        for (let i = 0; i + 1 < hits.length; i += 2) if (hits[i + 1] - hits[i] > 5) for (const [q, type] of [[hits[i] + 2, "move"], [hits[i + 1] - 2, "line"]]) segments.push({ type, x: r1(o + y + h - q), y: r1(q) });
      }
      if (segments.length > 1 && !border) push({ type: "path", segments, stroke, color: tone(color, k), cap: "round" });
    };
    // The shade of a thing on what it stands on.
    const shadow = (x, y, w, k = .42) => area(oval(x + w * .42, y - w * .035, w * 1.75, w * .15, -.05).map(X), { color: tone(PAL.line, k) });

    const cover = (color, y2) => push(y2 ? { type: "rect", x: 0, y: 0, width: W, height: H, gradient: { type: "linear", x: 0, y: 0, x2: 0, y2: H, stops: [{ offset: 0, color }, { offset: .55, color }, { offset: 1, color: y2 }] } } : { type: "rect", x: 0, y: 0, width: W, height: H, color });
    const start = sheet.table === true;
    /** The ground of the picture: the plain blue of a drawing, or with table the cloth of real prints. It is always first. */
    const ground = ({ table = start } = {}) => { out.length = 0; cloth = table; cover(PAL.ground, table ? "" : "#052E3A"); if (table) push({ type: "image", id: "look.film.linen", x: 0, y: 0, width: W, height: H }); };
    /** From here on, the point x,y of the scene stands in the middle, zoom times larger. The same place from near and from far. */
    let placed = null;
    const camera = (x = W / 2, y = H / 2, z = 1) => {
      cx = x; cy = y; zoom = z;
      // A place that was drawn before the camera went near is drawn again from here. Else it stands far behind its own near one.
      if (placed && placed.to === out.length) { for (const c of out.splice(placed.from)) extra.delete(c); stops = placed.stops; kit.place(); }
    };

    /**
     * The land, cut open: its top is a floor from y - deck (far) to y (near), and its front is hatched. It reaches all edges of the picture.
     * Things stand on the floor at any height between. dip {x,w,h} is a hollow in the cut. With from and to inside the picture, the land is a block, depth high.
     */
    const hollow = (y, d) => [[-.5, 0], [-.42, .46], [-.24, .90], [0, 1], [.24, .90], [.42, .46], [.5, 0]].map(([u, v]) => [d.x + u * d.w, y + v * d.h]);
    const land = (y, { ink: name = "wood", floor = "", dip = null, deck = 90, depth = 190, from = -30, to = 830, hatched = true } = {}) => {
      const lean = from < 0 ? 0 : .55;
      const c = ink(name), f = ink(floor || name), front = [[from, y], ...(dip ? hollow(y, dip) : []), [to, y], [to, y + depth], [from, y + depth]], top = [[from + deck * lean, y - deck], [to - deck * lean, y - deck], [to, y], [from, y]];
      line([[from, y], top[0], top[1], [to, y], [to, y + depth], [from, y + depth]].map(X), 4.4, tone(PAL.ivory), true);
      area(top.map(X), { color: tone(f[1]) });
      if (deck > 20) { const h = deck * .34; area([top[0], top[1], [to - deck * lean + h * lean, y - deck + h], [from + deck * lean - h * lean, y - deck + h]].map(X), { color: tone(f[2], .30) }); }
      area(front.map(X), { color: tone(c[2]) });
      if (hatched) hatch(front.map(q => q[1] > y ? q : [q[0], q[1] + 4]), 25 * Math.max(1, zoom * .8), c[1], .8, 2.6);
      line([[from, y], ...(dip ? hollow(y, dip) : []), [to, y]].map(q => X([q[0], q[1] + 4])), 9, tone(f[0]));
      line([[from, y], ...(dip ? hollow(y, dip) : []), [to, y]].map(X), 1.4, tone(PAL.line)); line(front.slice(-2).concat([[from, y], top[0], top[1], [to, y], [to, y + depth]]).map(X), 1.4, tone(PAL.line));
      for (let i = 0; i < 9; i++) { const v = .22 + .7 * rand(i + 3), a = from + 60 + (to - from - 150) * ((i * .618) % 1), n = y - deck * (1 - v); if (deck > 30 && !(dip && Math.abs(a - dip.x) < dip.w * .62)) line([X([a, n]), X([a + 10 + 22 * rand(i), n + 1])], 2, tone(f[i % 2 ? 2 : 0], .75), false, true); }
    };
    const still = (b, c) => ({ gradient: { type: "linear", x: r1(b[0]), y: r1(b[1]), x2: r1(b[0]), y2: r1(b[1] + b[3] + .2), stops: [{ offset: 0, color: tone(c[0]) }, { offset: .34, color: tone(c[1]) }, { offset: .62, color: tone(c[1]) }, { offset: 1, color: tone(c[2]) }] } });
    /** Water that lies on the floor: its middle at x,y. size 0..1 shrinks it and keeps its middle. */
    const puddle = (x, y, w, { h = w * .26, size = 1, ink: name = "water", seed = 1 } = {}) => {
      const k = Math.sqrt(clamp(size)); if (k < .03) return;
      const p = smooth(oval(0, 0, w, h, 0, 9).map((q, i) => [q[0] * (1 + .16 * (rand(seed + i) - .5)), q[1] * (1 + .22 * (rand(seed + i + 20) - .5))]), true, 4), c = ink(name), g = p.map(q => X([x + q[0] * k, y + q[1] * k])), b = box(g);
      line(g, 4.6, tone(PAL.ivory), true); stops += 4; area(g, still(b, c)); line(g, 1.4, tone(PAL.line), true);
      for (const [a, v, l] of [[-.18, -.20, .30], [.12, .10, .26], [-.04, .27, .16], [.22, -.12, .10]]) line([[a - l / 2, v], [a, v - .02], [a + l / 2, v]].map(q => X([x + q[0] * w * k, y + q[1] * h * k])), 3, tone("#F4FBF6", .8));
    };
    /** Water in the hollow of the land, cut in the middle: its far half on the floor and its depth in the cut. y and dip are the ones of land, level 0..1. */
    const pool = (y, dip, { ink: name = "water", level = .8, wall = "graphite" } = {}) => {
      const top = y + dip.h * (1 - clamp(level)), c = ink(name), half = (a, w, h) => Array.from({ length: 15 }, (_, i) => { const g = Math.PI + i / 14 * Math.PI; return [dip.x + Math.cos(g) * w / 2, a + Math.sin(g) * h]; });
      const back = half(y, dip.w, dip.w * .11).map(X), e = [...back, ...hollow(y, dip).reverse().map(X)]; area(e, { color: tone(ink(wall)[2]) }); line(back, 5, tone(PAL.ivory)); line(back, 1.4, tone(PAL.line));
      const p = cut(hollow(y, dip), [[-999, top], [1999, top], [1999, 1999], [-999, 1999]]); if (level < .03 || p.length < 3) return;
      const s = p.filter(v => Math.abs(v[1] - top) < .5).map(v => v[0]), w = Math.max(...s) - Math.min(...s), q = p.map(X), f = half(top, w, w * .10).map(X);
      area(f, { color: tone(c[0]) }); line(f, 1.4, tone(PAL.line)); stops += 4; area(q, still(box(q), c)); line(q, 1.4, tone(PAL.line), true); line([X([Math.min(...s), top]), X([Math.max(...s), top])], 3.4, tone("#F4FBF6"));
    };
    /** The sun. power 0..1 makes its light wider. */
    const sun = (x, y, r = 46, { power = .6 } = {}) => {
      if (!border) y = Math.max(y, cy + (84 + r * 1.5 * zoom - H / 2) / zoom);
      const [a, b] = X([x, y]), z = r * zoom, R = z * (2.4 + 1.8 * power);
      if (!border) { stops += 3; push({ type: "circle", x: r1(a), y: r1(b), radius: r1(R), gradient: { type: "radial", x: r1(a), y: r1(b), radius: r1(R), stops: [{ offset: 0, color: tone(PAL.amber, .5) }, { offset: .4, color: tone(PAL.amber, .22) }, { offset: 1, color: tone(PAL.amber, .004) }] } }); }
      for (let i = 0; i < 16; i++) { const g = i / 16 * PI2 + now * .05, l = i % 2 ? 1.42 : 1.66 + .10 * Math.sin(now * 1.6 + i); line([[a + z * 1.24 * Math.cos(g), b + z * 1.24 * Math.sin(g)], [a + z * l * Math.cos(g), b + z * l * Math.sin(g)]], i % 2 ? 2.6 : 4, tone(INK.wax[0], .95)); }
      thing([{ shape: "oval", x: 0, y: 0, w: r * 2, h: r * 2, ink: "wax" }], { at: [x, y] });
    };
    /** A cloud. heavy 0..1 makes it dark and full. */
    const cloud = (x, y, w = 220, { heavy = 0, alpha = 1 } = {}) => {
      const c = [0, 1, 2].map(i => { const a = parseInt(INK.ivory[i].slice(1), 16), b = parseInt(["#AEBBBC", "#73868C", "#3B4E57"][i].slice(1), 16); return "#" + [16, 8, 0].map(s => Math.round(mix(a >> s & 255, b >> s & 255, clamp(heavy))).toString(16).padStart(2, "0")).join(""); });
      const at = [[-.33, .06, .30], [-.13, -.08, .42], [.13, -.03, .36], [.34, .07, .26]].map(([u, v, d]) => ({ shape: "oval", x: u * w, y: v * w, w: d * w, h: d * w, ink: c }));
      thing([...at, { shape: "box", x: -.46 * w, y: .02 * w, w: .92 * w, h: .17 * w, round: .085 * w, ink: c }], { at: [x, y], union: true, alpha });
      for (const [u, v, d, a] of [[-.13, -.08, .15, 3.5], [.13, -.03, .125, 3.9], [-.33, .06, .10, 3.3]]) line(Array.from({ length: 7 }, (_, i) => X([x + (u + d * Math.cos(a + i * .22)) * w, y + (v + d * Math.sin(a + i * .22)) * w])), 2, tone(c[2], .55 * alpha));
    };
    /** A drop with its point up. */
    const drop = (x, y, h = 40, { ink: name = "water", alpha = 1, face = false } = {}) => {
      thing([{ shape: "poly", smooth: true, steps: h > 60 ? 4 : 2, points: [[0, -.5], [.10, -.26], [.28, .02], [.31, .24], [.18, .44], [0, .5], [-.18, .44], [-.31, .24], [-.28, .02], [-.10, -.26]].map(q => [q[0] * h, q[1] * h]), ink: name }], { at: [x, y], alpha, edge: h > 24 ? 1 : .7 });
      if (h * zoom > 24) line([[-.17, .12], [-.17, .24], [-.10, .33]].map(q => X([x + q[0] * h, y + q[1] * h])), Math.max(2, h * zoom * .05), tone("#F4FBF6", .95 * alpha));
      if (face) { for (const u of [-.10, .12]) dot(...X([x + u * h, y + .10 * h]), h * zoom * .034, tone(PAL.line, alpha)); line([[-.06, .21], [.01, .26], [.08, .21]].map(q => X([x + q[0] * h, y + q[1] * h])), Math.max(1.6, h * zoom * .025), tone(PAL.line, alpha)); }
    };
    /** A clear vessel that stands on y, with water to level 0..1. wide is its mouth against its foot. */
    const vessel = (x, y, w = 130, h = 190, { level = .6, wide = 1.18, ink: name = "water", cold = 0 } = {}) => {
      const a = w / 2, b = a * wide, side = v => mix(a, b, v), wall = [[-b, -h], [-a, 0], [a, 0], [b, -h]], P = q => X([x + q[0], y + q[1]]), v = clamp(level) * .94, g = side(v) - 6, c = ink(name);
      shadow(x, y + 3, w * 1.1);
      line(wall.map(P), 9.4, tone(PAL.ivory)); area(wall.map(P), { color: tone("#0F4656") });
      if (v > .02) { const p = [[-g, -h * v], [-a + 6, -7], [a - 6, -7], [g, -h * v]].map(P); area(p, bands(box(p), c)); area(oval(0, -h * v, g * 2, w * .13, 0, 18).map(P), { color: tone(c[0]) }); line(oval(0, -h * v, g * 2, w * .13, 0, 18).map(P), 1.6, tone(PAL.line), true); }
      line(wall.map(P), 6.5, tone("#A9C7CB")); line(wall.map(q => P([q[0] * .955, q[1] * .985 - 2])), 1.4, tone(PAL.line, .8)); line(wall.map(P), 1.6, tone("#F4FBF6"));
      line(oval(0, -h, b * 2, w * .15, 0, 20).map(P), 5.5, tone(PAL.ivory), true); line(oval(0, -h, b * 2 - 7, w * .15 - 4, 0, 20).map(P), 1.4, tone(PAL.line, .7), true);
      line([[-side(.86) * .74, -h * .86], [-side(.36) * .74, -h * .36]].map(P), 6, tone("#F4FBF6", .75)); line([[-side(.28) * .74, -h * .28], [-side(.2) * .74, -h * .2]].map(P), 6, tone("#F4FBF6", .75));
      // cold: drops come on the outside, one after another
      for (let i = 0; i < 8; i++) { const k = ease(cold * 9 - i), u = rand(i + 40), q = .1 + .74 * ((i * .382) % 1), n = (h / 190) * (15 + 13 * rand(i + 80)) * k, dx = x + (u < .5 ? -1 : 1) * side(q) * (i % 3 ? 1.03 : .3 + .3 * rand(i + 60)); if (k > 0) { if (i % 3 === 0) line([[dx, y - h * q - n * 2.6], [dx, y - h * q - n]].map(X), 3, tone("#F4FBF6", .7)); drop(dx, y - h * q, n); } }
    };
    /** A leaf with its stalk at x,y. turn in radians, 0 is up. */
    const leaf = (x, y, h = 60, { turn = 0, ink: name = "amber", alpha = 1, wide = .5 } = {}) => {
      const half = [[.10, -.16], [.40, -.34], [.5, -.56], [.30, -.82]].map(([u, v]) => [u * wide * 2 * h * .5, v * h]);
      thing([{ shape: "line", points: [[0, .14 * h], [0, -.1 * h]], width: Math.max(2.4, h * .045), ink: "wax" }, { shape: "poly", smooth: true, steps: h * zoom > 50 ? 3 : 2, ink: name, points: [[0, -.06 * h], ...half, [0, -h], ...half.map(([u, v]) => [-u, v]).reverse()] },
        ...(h * zoom > 30 ? [{ shape: "line", width: 1.5, points: [[0, 0], ...[.3, .5, .68].flatMap(v => { const m = [0, -v * h + .06 * h], e = s => [s * wide * h * .32 * (1 - Math.abs(v - .5)), -v * h - .07 * h]; return [m, e(-1), m, e(1), m]; }), [0, -.86 * h]] }] : [])], { at: [x, y], turn, alpha });
    };
    /** The height of a thing that stands on y, kept under the icons of the player when the scene is seen whole. A lens has its own zero. */
    const safe = (y, h) => zoom > 1 || y < 300 ? h : Math.min(h, y - 96);
    /** A tree that stands on y. leaves 0..1 takes its crown away and shows the branches. turned 0..1 is the share of the crown in the ink to: first single leaves, then all. */
    const tree = (x, y, h = 260, { leaves = 1, ink: name = "leaf", to = "amber", turned = 0, trunk = "wood" } = {}) => {
      h = safe(y, h * 1.08) / 1.08; // the upper leaves stand 8% over h
      const limbs = [[[0, 0], [-.012, -.3], [.01, -.6], [0, -.80]], [[0, -.36], [-.13, -.52], [-.21, -.68]], [[0, -.42], [.14, -.56], [.23, -.70]], [[0, -.56], [-.09, -.72], [-.10, -.86]], [[.005, -.60], [.09, -.74], [.12, -.88]]];
      shadow(x, y + 2, h * .30);
      thing(limbs.map((points, i) => ({ shape: "tube", smooth: true, steps: 3, points: points.map(q => [q[0] * h, q[1] * h]), width: h * [.062, .026, .026, .020, .020][i], ink: trunk })), { at: [x, y], union: true });
      const second = i => Array.isArray(to) ? to[i % to.length] : to;
      const puffs = [[-.24, -.66, .27], [.25, -.67, .28], [-.13, -.86, .28], [.14, -.86, .28], [0, -.68, .31], [0, -.98, .19]].filter((_, i) => leaves > .15 + i / 9).map(([u, v, d], i) => ({ shape: "oval", x: u * h, y: v * h, w: d * h * mix(.45, 1, clamp(leaves * 1.4)), h: d * h * mix(.45, 1, clamp(leaves * 1.4)), ink: turned > (i * .618 + .35) % 1 * .8 + .2 ? second(i) : name }));
      if (puffs.length) { thing(puffs, { at: [x, y], union: true }); for (let i = 0; i < 6; i++) { const p = puffs[i % puffs.length], u = p.x + (rand(i) - .5) * p.w * .6, v = p.y + (rand(i + 9) - .5) * p.h * .6, s = h * .022; line([[u - s, v], [u, v + s * .8], [u + s, v]].map(q => X([x + q[0], y + q[1]])), 1.9, tone(ink(name)[i % 3 ? 2 : 0], .8), false, true); }
        // The first leaves of the new color, and the last of the old one.
        if (turned > .02 && turned < .98) for (let i = 0; i < 9; i++) if (rand(i + 70) < .25 + turned * 1.5) { const p = puffs[(i * 2 + 1) % puffs.length], q = p.ink !== name; if (q && i % 3) continue; leaf(x + p.x + (rand(i + 30) - .5) * p.w * .8, y + p.y + (rand(i + 50) - .3) * p.h * .7, h * .07, { turn: rand(i) * 6, ink: q ? name : second(i) }); }
      }
    };
    /** A plant on y that grows with grow 0..1. */
    const plant = (x, y, h = 150, { grow = 1, ink: name = "leaf", flower = "" } = {}) => {
      const g = Math.max(.12, clamp(grow)), top = [x + h * .05 * g, y - h * g];
      thing([{ shape: "tube", smooth: true, steps: 3, points: [[x, y], [x - h * .04 * g, y - h * g * .5], top], width: Math.max(4, h * .035), ink: name }]);
      for (const [v, s] of [[.3, -1], [.45, 1], [.65, -1], [.8, 1]]) if (g > v * .7) leaf(x - h * .03 * g, y - h * g * v, h * .34 * clamp((g - v * .7) * 3), { turn: s * 1.05, ink: name });
      if (flower && g > .8) { const k = ease((g - .8) * 5); for (let i = 0; i < 7; i++) thing([{ shape: "oval", x: 0, y: -h * .11 * k, w: h * .10 * k, h: h * .17 * k, ink: flower }], { at: top, turn: i / 7 * PI2 }); thing([{ shape: "oval", x: 0, y: 0, w: h * .12 * k, h: h * .12 * k, ink: "brass" }], { at: top }); }
    };
    /** A small house on y. light 0..1 is the lamp in its window. */
    const house = (x, y, w = 170, { ink: name = "ivory", roof = "red", light = .8 } = {}) => {
      const h = w * .62; shadow(x, y + 2, w * .9);
      thing([{ shape: "box", x: w * .20, y: -h - w * .40, w: w * .11, h: w * .34, ink: "red" }, { shape: "box", x: -w * .42, y: -h, w: w * .84, h, ink: name }, { shape: "poly", points: [[-w * .54, -h + 3], [-w * .30, -h - w * .36], [w * .30, -h - w * .36], [w * .54, -h + 3]], ink: roof },
        ...[1, 2, 3].map(i => ({ shape: "line", points: [[-w * (.54 - .06 * i), -h - w * .09 * i + 2], [w * (.54 - .06 * i), -h - w * .09 * i + 2]], width: 1.6 })),
        { shape: "box", x: w * .10, y: -h * .62, w: w * .19, h: h * .62, ink: "wood", dots: 0 }, { shape: "box", x: -w * .28, y: -h * .68, w: w * .25, h: h * .40, ink: light > .5 ? "wax" : "dark", dots: 0 },
        { shape: "line", points: [[-w * .155, -h * .68], [-w * .155, -h * .28]], width: 2.4 }, { shape: "line", points: [[-w * .28, -h * .48], [-w * .03, -h * .48]], width: 2.4 }], { at: [x, y] });
    };
    /**
     * The child of the lesson, as the people of the store: a round head, dot eyes, a sweater, trousers, and round mittens. It stands on y and is h high.
     * hair short, buns, or long. skin fair, tan, or brown. reach [x,y] is where one arm points. look -1..1, or a point [x,y], turns the eyes. mood smile or wonder.
     */
    const person = (x, y, h, grown, opts) => {
      h = safe(y, h);
      const { hair = "short", skin = "tan", top = "red", legs = "graphite", hairInk = "wood", reach = null, look = 0, mood = "smile" } = opts;
      // A grown person has the same head on longer legs, a longer body, and wider shoulders. up moves a height of the child to it.
      const leg = grown ? 34 : 0, body = grown ? 16 : 0, wide = grown ? 1.16 : 1, up = v => v > -15 ? v : v > -30 ? v - leg : v - leg - body;
      const u = h / (100 + leg + body), P = (a, b) => X([x + a * u, y + up(b) * u]), face = ink(skin), long = grown ? 43 : 27, thick = grown ? 9.6 : 8.5;
      shadow(x, y + 1, 34 * u);
      const arm = (s, to) => { const a = [s * 13 * wide, up(-47)]; let b = to || [s * 20 * wide, a[1] + long]; const l = Math.hypot(b[0] - a[0], b[1] - a[1]), k = Math.min(1, long / l); b = [mix(a[0], b[0], k), mix(a[1], b[1], k)]; return [a, [mix(a[0], b[0], .5) + s * 3, mix(a[1], b[1], .5) + 3], b]; };
      const s = reach && reach[0] < x ? -1 : 1, arms = [arm(-s), arm(s, reach && [(reach[0] - x) / u, (reach[1] - y) / u])], hand = a => ({ shape: "oval", x: a[2][0], y: a[2][1], w: thick, h: thick, ink: skin, dots: 0 });
      const crown = hair !== "buns" ? [] : grown ? [[0, -100, 17]] : [[-15, -95, 14], [15, -95, 14]];
      thing([...crown.map(([a, b, d]) => ({ shape: "oval", x: a, y: up(b), w: d, h: d, ink: hairInk, dots: 0 })), ...(hair === "long" ? [{ shape: "box", x: -21, y: up(-92), w: 42, h: 44, round: 18, ink: hairInk }] : []),
        ...[-1, 1].flatMap(q => [{ shape: "tube", points: [[q * 6.5, up(-22)], [q * 7, -5]], width: grown ? 11 : 9.5, ink: legs }, { shape: "oval", x: q * 8.2, y: -2.6, w: 14, h: 7.5, ink: "wood", dots: 0 }]),
        { shape: "tube", points: arms[0], smooth: true, steps: 3, width: thick, ink: top }, hand(arms[0]),
        { shape: "poly", smooth: true, steps: 3, points: [[-10, -56], [10, -56], [16, -45], [16.5, -24], [10, -17], [-10, -17], [-16.5, -24], [-16, -45]].map(([a, b]) => [a * wide, up(b)]), ink: top },
        ...[-1, 1].map(q => ({ shape: "oval", x: q * 19.5, y: up(-74), w: 7.5, h: 9, ink: skin, dots: 0 })),
        { shape: "oval", x: 0, y: up(-76), w: 38.6, h: 38.6, ink: skin },
        { shape: "poly", smooth: true, steps: 3, points: [[-20, -76], [-19.5, -89], [-9, -97.5], [7, -98], [18.5, -90], [20, -76], [14, -84], [3, -88], [-9, -86]].map(([a, b]) => [a, up(b)]), ink: hairInk },
        { shape: "tube", points: arms[1], smooth: true, steps: 3, width: thick, ink: top }, hand(arms[1])],
      { at: [x, y], scale: u });
      const z = u * zoom, e = 2.2 * (Array.isArray(look) ? clamp((look[0] - x) / 60, -1, 1) : look === "left" ? -1 : look === "right" ? 1 : clamp(Number(look) || 0, -1, 1));
      for (const q of [-1, 1]) { dot(...P(q * 7.2 + e, -76), 2.1 * z, tone(PAL.line)); dot(...P(q * 7.2 + e - .7, -76.8), .7 * z, tone("#FFFFFF")); dot(...P(q * 12 + e * .5, -69.5), 2.9 * z, tone("#D8604A", grown ? .2 : .38)); line([P(q * 5 + e, -81.5), P(q * 7.5 + e, -82.6), P(q * 10 + e, -81.5)], (grown ? 1.3 : .9) * z, tone(PAL.line, .75)); }
      dot(...P(e * 1.3, -71.8), (grown ? 2 : 1.5) * z, tone(face[2], .7));
      if (mood === "wonder") dot(...P(e, -65.6), 2.1 * z, tone("#7A2A22")); else line([[-5.2, -67.4], [-2.8, -65.2], [0, -64.5], [2.8, -65.2], [5.2, -67.4]].map(q => P(q[0] + e, q[1])), 1.35 * z, tone(PAL.line));
    };
    /** A bird that looks to the right: it sits with its feet on x,y, or it flies around x,y and beats its wings. open 0..1 opens its beak. */
    const bird = (x, y, h = 60, { pose = "sit", ink: name = "steel", belly = "ivory", tail = "short", open = 0, flip = false, turn = 0 } = {}) => {
      const fly = pose === "fly", u = h / 100, o = clamp(open) * 9, [a, b] = fly ? [48, -8] : [27, -70], beat = fly ? .35 + .65 * Math.cos(now * 7) : 0;
      // A bird that fits stays under the icons of the player, also in a near view. A lens has its own edge.
      if (!border && 160 * u * zoom < 340) y += Math.max(0, 96 - X([x, y - (fly ? 78 : 90) * u])[1]) / zoom;
      const wing = (dx, k) => ({ shape: "poly", smooth: true, steps: 3, ink: name, points: [[20 + dx, -6], [4 + dx, -34 * k], [-26 + dx, -78 * k], [-24 + dx, -30 * k], [-22 + dx, -2]] });
      const beak = [{ shape: "poly", points: [[a + 13, b - 5], [a + 32, b - o], [a + 13, b + 1]], ink: "brass" }, { shape: "poly", points: [[a + 13, b + 1], [a + 29, b + 1 + o], [a + 12, b + 6]], ink: "brass" }];
      const rear = fly ? [[-34, -6], [-84, -18], ...(tail === "fork" ? [[-62, 0]] : []), [-84, 14], [-34, 8]] : [[-20, -38], [-66, -20], ...(tail === "fork" ? [[-52, -18]] : []), [-60, -6], [-14, -24]];
      thing([...(fly ? [wing(12, beat)] : [-5, 7].map(q => ({ shape: "tube", points: [[q, -16], [q, 0], [q + 7, 0]], width: 3.4, ink: "brass" }))), { shape: "poly", points: rear, ink: name }, ...beak,
        { shape: "oval", x: a, y: b, w: 36, h: 34, ink: name }, fly ? { shape: "oval", x: 0, y: 0, w: 92, h: 38, ink: name } : { shape: "oval", x: 0, y: -40, w: 72, h: 48, turn: -.45, ink: name },
        fly ? { shape: "oval", x: 8, y: 8, w: 62, h: 19, ink: belly, bare: true, dots: 0 } : { shape: "oval", x: 12, y: -34, w: 34, h: 32, turn: -.45, ink: belly, bare: true, dots: 0 },
        fly ? wing(-6, beat * .92) : { shape: "poly", smooth: true, steps: 3, points: [[8, -52], [-22, -46], [-50, -22], [-18, -24], [6, -34]], ink: name }], { at: [x, y], scale: u, flip, turn });
      const c = Math.cos(turn), n = Math.sin(turn), p = (g, v) => { const q = g * u * (flip ? -1 : 1), w = v * u; return X([x + q * c - w * n, y + q * n + w * c]); };
      dot(...p(a + 6, b - 4), 4.2 * u * zoom, tone(PAL.ivory)); dot(...p(a + 6.6, b - 4), 2.7 * u * zoom, tone(PAL.line));
    };
    /** A cat or a dog that stands on y and looks to the right. Its kind and its color come from the animal of the sheet. */
    const animal = (x, y, h = 90, opts = {}) => {
      const { kind = "cat", ink: name = "amber", pose = "sit", flip = false } = { ...sheet.animal, ...opts }, u = h / 100, walk = pose === "walk", dog = kind === "dog", [a, b] = walk ? [48, -78] : [8, -78], wag = 6 * Math.sin(now * (dog ? 6 : 1.6)), step = i => walk ? 9 * Math.sin(now * 5 + i * 2.2) : 0;
      shadow(x, y + 1, (walk ? 90 : 52) * u);
      const ear = q => dog ? { shape: "oval", x: a + q * 21, y: b + 2, w: 13, h: 29, turn: q * -.25, ink: name, dots: 0 } : { shape: "poly", points: [[a + q * 20, b - 8], [a + q * 18, b - 34], [a + q * 3, b - 19]], ink: name };
      thing([{ shape: "tube", smooth: true, steps: 3, width: 8, ink: name, points: walk ? [[-42, -50], [-62, -60], [-66 + wag, -86]] : [[-18, -8], [-44, -10], [-50, -32 + wag]] },
        ...(walk ? [-32, 26].flatMap((q, i) => [{ shape: "tube", width: 11, ink: name, points: [[q + 10, -34], [q + 10 - step(i), -4]] }]) : []),
        walk ? { shape: "box", x: -46, y: -62, w: 92, h: 38, round: 18, ink: name } : { shape: "poly", smooth: true, steps: 3, ink: name, points: [[-26, 0], [24, 0], [22, -32], [16, -62], [-2, -62], [-20, -34]] },
        ...(walk ? [-32, 26].map((q, i) => ({ shape: "tube", width: 12, ink: name, points: [[q, -34], [q + step(i), -4]] })) : [2, 16].map(q => ({ shape: "tube", width: 10, ink: name, points: [[q, -34], [q, -4]] }))),
        ear(-1), ear(1), { shape: "oval", x: a, y: b, w: 48, h: 42, ink: name }, { shape: "oval", x: a + 5, y: b + 9, w: 25, h: 18, ink: "ivory", bare: true, dots: 0 }], { at: [x, y], scale: u, flip });
      const p = (g, v) => X([x + g * u * (flip ? -1 : 1), y + v * u]), z = u * zoom;
      for (const q of [-7, 13]) { dot(...p(a + q, b - 5), 3.3 * z, tone(PAL.line)); dot(...p(a + q + .8, b - 6), 1.1 * z, tone("#FFFFFF")); }
      dot(...p(a + 5, b + 4), 3 * z, tone(PAL.line)); line([p(a, b + 11), p(a + 5, b + 13), p(a + 10, b + 11)], 1.5 * z, tone(PAL.line));
    };
    const child = (x, y, h = 210, opts = {}) => person(x, y, h, false, { ...sheet.child, ...opts });
    /** A grown person beside the child, in the same style. The clothes come from the adult of the sheet. */
    const adult = (x, y, h = 310, opts = {}) => person(x, y, h, true, { top: "steel", ...sheet.adult, ...opts });

    /** Small things that go on by themselves: n of them on a way, each with its own time. draw(k, i) gets the part of the way 0..1. */
    const flow = (n, seconds, draw) => { for (let i = 0; i < n; i++) draw((now / seconds + i / n + rand(i) * .5 / n) % 1, i); };
    /** Water that goes up as air: small light drops that rise from the width w at x,y by h, get smaller, and go out. */
    const vapour = (x, y, w = 160, h = 230, { n = 12, power = 1 } = {}) => {
      for (let j = 0; j < 3; j++) { const a = x + (j - 1) * w * .32, top = h * [.78, 1, .70][j], p = Array.from({ length: 15 }, (_, i) => X([a + Math.sin(i * .8 + j * 2 - now * 1.2) * (3 + i * .8), y - 10 - top * i / 14])); line(p.slice(0, 11), 4, tone(PAL.ivory, .62 * power)); line(p.slice(10), 2.6, tone(PAL.ivory, .30 * power)); }
      flow(n, 5, (k, i) => { const u = (rand(i + 5) - .5) * w, a = power * Math.min(1, k * 7) * (1 - k); if (a > .05) dot(...X([x + u + Math.sin(k * 8 + i) * 8, y - 8 - k * h]), mix(5.5, 2, k) * zoom, tone("#CFE9EA", a)); });
    };
    /** Rain from the width w at x,y down to the height y2. */
    const rain = (x, y, w, y2, { n = 16, size = 20, power = 1 } = {}) => flow(Math.round(n * power), 1.5, (k, i) => {
      const a = x + (((i * .618) % 1) - .5) * w - k * 14, b = mix(y, y2, k); if (k < .94) { line([X([a, b - size]), X([a - 2, b])], 7.4, tone(PAL.ivory, .9)); line([X([a, b - size]), X([a - 2, b])], 4.2, tone("#6FAFBF")); }
      else line(oval(a, y2, 30 * (k - .88) * 9, 8 * (k - .88) * 9, 0, 12).map(X), 2, tone(PAL.ivory, (1 - k) * 14), true);
    });
    /** One mark of a red pencil around a thing. k 0..1 draws it. */
    const ring = (x, y, w, h = w, k = 1) => { if (k <= .01) return; const n = Math.ceil(34 * clamp(k)), p = Array.from({ length: n + 1 }, (_, i) => { const a = -2.1 + i / 34 * PI2 * 1.06, g = 1 + .035 * Math.sin(i * .35); return X([x + Math.cos(a) * w / 2 * g, y + Math.sin(a) * h / 2 * g]); }); line(p, 5, tone(PAL.red)); line(p.map(q => [q[0] - .8, q[1] - 1]), 1.5, tone("#EE8A6C", .8)); };
    /** The way of the subject: an amber line through points. k 0..1 draws it, and a light runs on it. */
    const path = (pts, k = 1) => { const p = smooth(pts, false, 8).map(X), n = Math.max(2, Math.ceil(p.length * clamp(k))); if (k <= .01) return; line(p.slice(0, n), 5, tone(PAL.amber)); const q = p[Math.floor((now * .35 % 1) * (n - 1))]; dot(q[0], q[1], 8, tone(INK.wax[0], .35)); dot(q[0], q[1], 4.6, tone(INK.wax[0])); };
    const inside = (p, draw) => { const keep = [border, zoom, cx, cy]; border = p; draw(); [border, zoom, cx, cy] = keep; };
    /** A round enlarged view at x,y of the small place from. draw() draws inside it with 0,0 in its middle. k 0..1 opens it. */
    const lens = (x, y, r, from, draw, k = 1) => {
      k = ease(k); if (k < .03) return;
      const [fx, fy] = from ? X(from) : [x, y], a = mix(fx, x, k), b = mix(fy, y, k), R = r * k, d = Math.hypot(a - fx, b - fy);
      if (from && d > R + 4) { const g = Math.atan2(b - fy, a - fx), q = Math.acos(R / d); for (const s of [-1, 1]) line([[fx, fy], [a - R * Math.cos(g + s * q), b - R * Math.sin(g + s * q)]], 2.2, tone(PAL.ivory)); dot(fx, fy, 5, tone(PAL.ivory)); }
      area(oval(a, b, R * 2, R * 2, 0, 44), { color: tone("#0A4655") });
      inside(oval(a, b, R * 2 - 2, R * 2 - 2, 0, 40), () => { zoom = k; cx = (W / 2 - a) / k; cy = (H / 2 - b) / k; draw(); });
      push({ type: "arc", x: r1(a - R), y: r1(b - R), width: r1(R * 2), height: r1(R * 2), start: 0, sweep: 360, stroke: 3.6, color: tone(PAL.ivory) });
    };
    /** A paper print on the cloth, its middle at x,y. id is a picture of the library, or draw() draws on the paper with 0,0 in its middle. turn in degrees. */
    const print = (x, y, w, h, { id = "", draw = null, turn = -2, seed = 1, paper = "#D8CBAE" } = {}) => {
      const g = turn * Math.PI / 180, c = Math.cos(g), s = Math.sin(g), m = 15, T = q => X([x + q[0] * c - q[1] * s, y + q[0] * s + q[1] * c]);
      const torn = (d, amp) => { const p = [], a = w / 2 + d, b = h / 2 + d, side = (n, f) => { for (let i = 0; i < n; i++) p.push(f(i / n, (rand(seed * 90 + p.length) - .5) * amp)); }; side(23, (v, e) => [-a + 2 * a * v, -b + e]); side(13, (v, e) => [a + e, -b + 2 * b * v]); side(23, (v, e) => [a - 2 * a * v, b + e]); side(13, (v, e) => [-a + e, b - 2 * b * v]); return p; };
      const sheetOf = torn(m, 3.4).map(T);
      push({ type: "polygon", points: xy(sheetOf.map(q => [q[0] + 9, q[1] + 10])), color: tone("#031319", .62), shadow: { y: 5, blur: 14, color: "#CC020C10" } });
      area(sheetOf.map(q => [q[0] + 1, q[1] + 1.8]), { color: "#A99A7C" }); area(sheetOf, { color: "#EDE1C8" });
      const face = [[-w / 2, -h / 2], [w / 2, -h / 2], [w / 2, h / 2], [-w / 2, h / 2]].map(T);
      area(face, { color: paper });
      if (id) { const [a, b] = X([x, y]); push({ type: "group", transform: [c * zoom, s * zoom, -s * zoom, c * zoom, a, b], children: [{ type: "image", id, x: -w / 2, y: -h / 2, width: w, height: h }] }); area(face, { color: "#3DC2965A" }); }
      if (draw) { const [a, b] = X([x, y]); inside(face, () => { cx = (W / 2 - a) / zoom; cy = (H / 2 - b) / zoom; draw(); }); }
      line(face, 1.4, "#66292D2C", true);
    };
    /** The change from a print to a drawing: the blue ground opens as printed dots around x,y. k 0..1. Draw the thing of the drawing after it, on the same place and in the same size. */
    const open = (x, y, k) => {
      if (k <= 0) return; if (k >= 1) { ground({ table: false }); return; }
      const R = ease(k) * 560, soft = 74; dot(x, y, R, PAL.ground);
      const step = 23; let n = 0;
      for (let j = 0; j < 3; j++) { const q = R + 6 + j * soft / 3, m = Math.min(44, Math.floor(PI2 * q / step)); for (let i = 0; i < m; i++) { const a = (i + (j % 2) / 2) / m * PI2, u = x + q * Math.cos(a), v = y + q * Math.sin(a); if (u > -9 && v > -9 && u < W + 9 && v < H + 9 && n++ < 110) dot(u, v, [10.5, 7.2, 3.8][j], PAL.ground); } }
    };

    /** The air over the whole picture, called last: dark 0..1 is the evening, and cold 0..1 lets a fine frost fall. */
    const air = ({ dark = 0, cold = 0 } = {}) => {
      const d = clamp(dark), c = clamp(cold);
      if (d > .02) push({ type: "rect", x: 0, y: 0, width: W, height: H, color: "#" + Math.round(d * 165).toString(16).padStart(2, "0") + "04121C" });
      if (c > .02) { push({ type: "rect", x: 0, y: 0, width: W, height: H, color: "#" + Math.round(c * 46).toString(16).padStart(2, "0") + "BFE3F2" }); for (let i = 0; i < 34 * c; i++) dot((rand(i + 5) * W + 14 * Math.sin(now * .8 + i)) % W, (rand(i + 60) * H + now * (16 + 12 * rand(i))) % H, 1.6 + 1.8 * rand(i + 9), "#D8EEF6"); }
    };
    const kit = { t: now, air, PAL, INK, ground, camera, thing, hatch, shadow, land, puddle, pool, sun, cloud, drop, vessel, leaf, tree, plant, house, child, adult, bird, animal, flow, vapour, rain, ring, path, lens, print, open, ease, mix, rand, oval, smooth,
      /** 0..1: the part of a change that begins at second a and takes d seconds. */
      over: (a, d) => ease((now - a) / d),
      /** Time in a story of n seconds that starts again. */
      loop: n => now % n,
      /** Draws the place of the lesson from the sheet: place is a list of calls, such as ["house",620,420,150]. */
      place: () => { const from = out.length, before = stops; for (const [name, ...args] of sheet.place || []) kit[name](...args); placed = { from, to: out.length, stops: before }; },
      /** What the source returns: the drawing of the surface "picture", and the clock of the film. */
      done: (more = {}) => {
        if (!cloth) push({ type: "image", id: "look.film.grain", x: 0, y: 0, width: W, height: H });
        // The host takes 2048 points and 512 commands. A full picture gets coarser lines and loses its small marks, and never a thing without a word.
        const points = () => out.reduce((n, c) => n + (c.points ? c.points.length + 2 : 0), 0), lose = full => { for (const c of extra) { if (!full()) break; out.splice(out.indexOf(c), 1); extra.delete(c); } };
        for (const most of [.6, 1, 1.5, 2.2]) if (points() > 2000) for (const c of out) if (c.points) { const q = thin(c.points, most); if (q.length > 2 || c.type === "polyline") c.points = q; }
        lose(() => out.length > 500); if (points() > 2000) lose(() => points() > 2000);
        if (points() > 2000 || out.length > 500) throw new Error("Film: the picture has " + points() + " points in " + out.length + " marks, and the limits are 2000 and 500. Draw fewer things.");
        // A full picture first loses the tenths of a unit, then its small marks.
        let size = JSON.stringify(out).length;
        if (size > 46000) { for (const c of out) if (c.points) c.points = c.points.map(q => q.map(Math.round)); size = JSON.stringify(out).length; }
        for (const c of extra) { if (size <= 46000) break; if (c.type !== "image") { size -= JSON.stringify(c).length + 1; out.splice(out.indexOf(c), 1); } }
        if (size > 72000) throw new Error("Film: the picture has " + size + " bytes and the limit is 72000. Draw fewer things.");
        // A live input also gives no clock: the host refuses it there, and the running one stays.
        const kept = ["preview", "render", "liveInput"].includes(input.event.type);
        return { state, surfaces: { picture: { commands: out } }, ...(kept ? {} : { timers: [{ id: "film", intervalMs: 40 }] }), ...more };
      } };
    ground();
    // An error names the call of the picture that has the fault.
    for (const name of Object.keys(kit)) if (typeof kit[name] === "function") { const run = kit[name]; kit[name] = (...args) => { call = name; return run(...args); }; }
    return kit;
  };
})();
