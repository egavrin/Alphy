// Why gas moves: two glass rooms with a gate between them (scene contract 1, runtime threejs-worker 1). The particles of a gas fly all the
// time in random directions and bounce off the walls. At the start most of them are in the left room. When the gate opens, more particles
// go from the full room to the empty one than come back, until each room has about the same number. A simple model: the particles do not
// hit each other. The numbers over the rooms count the particles in each room. Actions: "open" (open the gate) and "start" (from the start).

export async function createScene(context) {
  const W = 1.55, H = 1.45, D = 1.45, GATE = [0.8, 0.9], N = 80, LEFT = 70, R = 0.065;
  const L = studio(context, { radius: 2.1, extent: [2.05, 1.1], target: [0, 0.66, 0], dir: [0.25, 0.55, 1], floor: -0.14, shadow: 1.15, near: 0.3, seed: 17 });
  const { THREE, random, gauss } = L;

  // The base, the glass walls, and the frame.
  const box = new THREE.Group();
  L.root.add(box);
  const base = new THREE.Mesh(new THREE.BoxGeometry(2 * W + 0.3, 0.12, D + 0.3), new THREE.MeshPhysicalMaterial({ color: 0x2c3650, roughness: 0.5, clearcoat: 0.4, transparent: true }));
  base.position.y = -0.06;
  base.userData.keep = true;
  box.add(base);
  const pane = (w, h, d, x, y, z) => {
    const mesh = new THREE.Mesh(new THREE.BoxGeometry(w, h, d), skinMaterial(THREE, 0xbfe3ff, 0.07, 0.5));
    mesh.position.set(x, y, z);
    mesh.renderOrder = 4;
    box.add(mesh);
    return mesh;
  };
  const glassParts = [pane(2 * W, H, 0.02, 0, H / 2, -D / 2), pane(2 * W, H, 0.02, 0, H / 2, D / 2), pane(0.02, H, D, -W, H / 2, 0), pane(0.02, H, D, W, H / 2, 0),
    pane(2 * W, 0.02, D, 0, H, 0)];
  // The middle wall with its opening, which the gate closes.
  const [gw, gh] = GATE, gy = H / 2;
  glassParts.push(pane(0.03, gy - gh / 2, D, 0, (gy - gh / 2) / 2, 0), pane(0.03, H - gy - gh / 2, D, 0, H - (H - gy - gh / 2) / 2, 0),
    pane(0.03, gh, (D - gw) / 2, 0, gy, -(gw + D) / 4), pane(0.03, gh, (D - gw) / 2, 0, gy, (gw + D) / 4));
  L.part('glass', ...glassParts);
  const steel = new THREE.MeshPhysicalMaterial({ color: 0xc9d3e0, roughness: 0.3, metalness: 0.7, transparent: true });
  const bar = (a, b) => {
    const pa = new THREE.Vector3(...a), pb = new THREE.Vector3(...b), mesh = new THREE.Mesh(L.keep(new THREE.CylinderGeometry(0.022, 0.022, 1, 10)), steel);
    mesh.position.copy(pa).add(pb).multiplyScalar(0.5);
    mesh.quaternion.setFromUnitVectors(new THREE.Vector3(0, 1, 0), pb.clone().sub(pa).normalize());
    mesh.scale.y = pa.distanceTo(pb);
    box.add(mesh);
  };
  for (const x of [-W, 0, W]) for (const [y1, z1, y2, z2] of [[0, -D / 2, H, -D / 2], [0, D / 2, H, D / 2], [0, -D / 2, 0, D / 2], [H, -D / 2, H, D / 2]]) bar([x, y1, z1], [x, y2, z2]);
  for (const y of [0, H]) for (const z of [-D / 2, D / 2]) bar([-W, y, z], [W, y, z]);
  // The frame of the opening and the gate, a warm panel that slides up.
  for (const [a, b] of [[[0, gy - gh / 2, -gw / 2], [0, gy - gh / 2, gw / 2]], [[0, gy + gh / 2, -gw / 2], [0, gy + gh / 2, gw / 2]],
    [[0, gy - gh / 2, -gw / 2], [0, gy + gh / 2, -gw / 2]], [[0, gy - gh / 2, gw / 2], [0, gy + gh / 2, gw / 2]]]) bar(a, b);
  const gate = new THREE.Mesh(new THREE.BoxGeometry(0.05, gh, gw), new THREE.MeshPhysicalMaterial({ color: 0xffb547, roughness: 0.35, clearcoat: 0.6, transparent: true }));
  gate.position.set(0, gy, 0);
  box.add(gate);
  L.part('gate', gate);

  // The particles. Each one keeps a place and a speed; the start is the same at each start.
  const ball = L.keep(new THREE.SphereGeometry(1, 20, 14));
  const particles = new THREE.InstancedMesh(ball, new THREE.MeshPhysicalMaterial({ color: 0x6fe0ff, roughness: 0.22, clearcoat: 0.8, emissive: 0x2a8fb0, emissiveIntensity: 0.6, transparent: true }), N);
  box.add(particles);
  L.part('gas', particles);
  const start = [];
  for (let i = 0; i < N; i++) {
    const left = i < LEFT, x = left ? -W + R + random() * (W - 2 * R) : R + random() * (W - 2 * R);
    const v = new THREE.Vector3(gauss(), gauss(), gauss()).normalize().multiplyScalar(2.0 + 0.6 * Math.abs(gauss()));
    start.push({ p: new THREE.Vector3(x, R + random() * (H - 2 * R), -D / 2 + R + random() * (D - 2 * R)), v });
  }
  let gas = start.map(({ p, v }) => ({ p: p.clone(), v: v.clone() }));
  let open = 0, opening = 0;
  const holder = new THREE.Object3D();
  const inGate = (p) => open > 0.9 && Math.abs(p.y - gy) < gh / 2 - R && Math.abs(p.z) < gw / 2 - R;
  const move = (dt) => {
    for (const one of gas) {
      const { p, v } = one, before = p.x;
      p.addScaledVector(v, dt);
      if (p.x < -W + R) { p.x = -W + R; v.x = Math.abs(v.x); }
      if (p.x > W - R) { p.x = W - R; v.x = -Math.abs(v.x); }
      if (p.y < R) { p.y = R; v.y = Math.abs(v.y); }
      if (p.y > H - R) { p.y = H - R; v.y = -Math.abs(v.y); }
      if (Math.abs(p.z) > D / 2 - R) { p.z = Math.sign(p.z) * (D / 2 - R); v.z = -v.z; }
      // The middle wall: a particle passes only through the open gate.
      if (Math.sign(before) !== Math.sign(p.x) || Math.abs(p.x) < R) {
        if (!inGate(p)) {
          p.x = before < 0 ? -R : R;
          v.x = before < 0 ? -Math.abs(v.x) : Math.abs(v.x);
        }
      }
    }
  };
  const show = () => {
    gas.forEach(({ p }, i) => {
      holder.position.copy(p);
      holder.scale.setScalar(R);
      holder.updateMatrix();
      particles.setMatrixAt(i, holder.matrix);
    });
    particles.instanceMatrix.needsUpdate = true;
  };

  // The counts of the two rooms.
  const counts = [L.label(String(LEFT), 0x6fe0ff), L.label(String(N - LEFT), 0x6fe0ff)];
  counts[0].position.set(-W / 2, H + 0.12, 0);
  counts[1].position.set(W / 2, H + 0.12, 0);
  counts.forEach((sprite) => { sprite.userData.show = 1; L.scene.add(sprite); });
  let shown = [LEFT, N - LEFT];
  const count = () => {
    const left = gas.filter(({ p }) => p.x < 0).length, now = [left, N - left];
    now.forEach((value, k) => { if (value !== shown[k]) counts[k].userData.set(String(value)); });
    shown = now;
  };

  let markFor = 0;
  L.ticks.push((dt) => {
    open = Math.max(0, Math.min(1, open + dt * opening * 1.4));
    gate.position.y = gy + open * (gh + 0.02);
    gate.scale.y = 1;
    for (let k = 0; k < 4; k++) move(dt / 4);
    show();
    count();
    if (markFor > 0) { markFor -= dt; if (markFor <= 0) L.mark(null); }
  });

  const action = (id) => {
    if (id === 'open') {
      opening = 1;
      // A turn toward the gate, with both rooms and their counts still in view.
      L.fly({ target: new THREE.Vector3(0, 0.7, 0), dir: new THREE.Vector3(0.6, 0.38, 1), distance: L.fitDistance(1.95) });
      L.mark(['gate']);
      markFor = 1.8;
    } else if (id === 'start') {
      opening = -1;
      open = 0;
      gas = start.map(({ p, v }) => ({ p: p.clone(), v: v.clone() }));
      markFor = 0;
      L.mark(null);
      L.fly(L.homeView());
    }
  };
  const restart = () => action('start');

  show();
  L.mark(null);
  counts.forEach((sprite) => { sprite.material.opacity = 1; });
  L.warm();
  L.step(0);
  L.draw();
  return L.handlers({ action, restart });
}

// ---- The one look of the scenes of the demo paths (the same block in each scene file, since a scene cannot load other code).
// A deep backdrop, a soft pool of light under the thing, one key light, one cool rim light, soft reflections, a slow swing with no touch,
// the finger turns and zooms, and one way to mark a part: the rest dims, the part glows, and the camera moves to it.

function studio(context, o) {
  const { THREE, addons, canvas, input } = context;
  let width = Math.max(1, context.viewport.width), height = Math.max(1, context.viewport.height);
  const renderer = new THREE.WebGLRenderer({ canvas, antialias: true });
  renderer.setPixelRatio(1);
  renderer.setSize(width, height, false);
  renderer.outputColorSpace = THREE.SRGBColorSpace;
  renderer.toneMapping = THREE.ACESFilmicToneMapping;
  renderer.toneMappingExposure = 1.05;
  renderer.localClippingEnabled = true;
  const scene = new THREE.Scene();
  const root = new THREE.Group();
  scene.add(root);
  const owned = [];
  const keep = (thing) => { owned.push(thing); return thing; };

  // A random source with a seed, so that each run draws the same picture.
  let seed = o.seed ?? 7;
  const random = () => {
    seed = (seed + 0x6d2b79f5) | 0;
    let t = Math.imul(seed ^ (seed >>> 15), 1 | seed);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
  const gauss = () => Math.sqrt(-2 * Math.log(1 - random())) * Math.cos(2 * Math.PI * random());

  // A texture of size x size from a function of u, v (0 to 1) that gives [r, g, b, a] from 0 to 1, with a small dither against bands.
  const paint = (size, fn, srgb = true) => {
    const data = new Uint8Array(size * size * 4);
    for (let y = 0; y < size; y++) for (let x = 0; x < size; x++) {
      const c = fn((x + 0.5) / size, (y + 0.5) / size), i = (y * size + x) * 4, d = (random() - 0.5) / 255;
      for (let k = 0; k < 4; k++) data[i + k] = Math.max(0, Math.min(255, Math.round((c[k] + (k < 3 ? d : 0)) * 255)));
    }
    const texture = keep(new THREE.DataTexture(data, size, size, THREE.RGBAFormat));
    if (srgb) texture.colorSpace = THREE.SRGBColorSpace;
    texture.magFilter = THREE.LinearFilter;
    texture.minFilter = THREE.LinearFilter;
    texture.needsUpdate = true;
    return texture;
  };
  const rgb = (hex) => [(hex >> 16 & 255) / 255, (hex >> 8 & 255) / 255, (hex & 255) / 255];
  const mix = (a, b, t) => a.map((v, i) => v + (b[i] - v) * t);
  const smooth = (t) => t * t * (3 - 2 * t);

  // The backdrop: a deep blue with a lighter glow behind the thing, or the night of space.
  const [glowColor, edgeColor] = o.space ? [rgb(0x0d1226), rgb(0x020309)] : [rgb(0x2a3a5e), rgb(0x0a0f1d)];
  scene.background = paint(256, (u, v) => {
    const d = Math.min(1, Math.hypot((u - 0.5) * 1.2, (v - 0.56) * 1.0) / 0.78);
    return [...mix(glowColor, edgeColor, smooth(d)), 1];
  });

  // Soft reflections from a small room of light panels.
  {
    const room = new THREE.Scene();
    room.add(new THREE.Mesh(new THREE.SphereGeometry(10, 24, 12), new THREE.MeshBasicMaterial({ color: 0x141b2c, side: THREE.BackSide })));
    const panel = (hex, power, at, w, h) => {
      const mesh = new THREE.Mesh(new THREE.PlaneGeometry(w, h), new THREE.MeshBasicMaterial({ color: new THREE.Color(hex).multiplyScalar(power), side: THREE.DoubleSide }));
      mesh.position.set(...at);
      mesh.lookAt(0, 0, 0);
      room.add(mesh);
    };
    panel(0xfff0de, 7, [-4, 5, 4], 4, 3);
    panel(0xa8c8ff, 3.5, [5, 2, -4], 3, 4);
    panel(0xffffff, 1.2, [0, -6, 0], 8, 8);
    const pmrem = new THREE.PMREMGenerator(renderer);
    scene.environment = keep(pmrem.fromScene(room, 0.04).texture);
    scene.environmentIntensity = 0.55;
    pmrem.dispose();
    room.traverse((thing) => { thing.geometry?.dispose(); thing.material?.dispose(); });
  }

  // The lights: a warm key from the upper left front, a cool rim from behind, and a soft sky.
  scene.add(new THREE.HemisphereLight(0xcfe0ff, 0x2a2233, o.space ? 0.35 : 0.9));
  const key = new THREE.DirectionalLight(0xfff2e2, o.space ? 1.2 : 2.4);
  key.position.set(-4, 6, 5);
  const rim = new THREE.DirectionalLight(0x8fb4ff, o.space ? 0.6 : 1.4);
  rim.position.set(5, 3, -6);
  scene.add(key, rim);

  // The ground: a pool of soft light and a contact shadow under the thing.
  const radius = o.radius;
  if (o.floor !== undefined) {
    const pool = new THREE.Mesh(new THREE.CircleGeometry(radius * 2.6, 64), new THREE.MeshBasicMaterial({
      map: paint(128, (u, v) => { const d = Math.min(1, Math.hypot(u - 0.5, v - 0.5) * 2); return [0.36, 0.47, 0.68, 0.42 * (1 - smooth(d))]; }),
      transparent: true, depthWrite: false, toneMapped: false }));
    pool.rotation.x = -Math.PI / 2;
    pool.position.y = o.floor;
    const shade = new THREE.Mesh(new THREE.CircleGeometry(radius * (o.shadow ?? 0.9), 48), new THREE.MeshBasicMaterial({
      map: paint(64, (u, v) => { const d = Math.min(1, Math.hypot(u - 0.5, v - 0.5) * 2); return [0.01, 0.02, 0.05, 0.55 * (1 - smooth(d)) ** 1.5]; }),
      transparent: true, depthWrite: false, toneMapped: false }));
    shade.rotation.x = -Math.PI / 2;
    shade.position.y = o.floor + radius * 0.002;
    scene.add(pool, shade);
  }

  // The camera sees the whole thing at each shape of the screen.
  const camera = new THREE.PerspectiveCamera(36, width / height, radius / 200, radius * 200);
  const fitDistance = (r, extent) => {
    const v = THREE.MathUtils.degToRad(camera.fov) / 2, h = Math.atan(Math.tan(v) * camera.aspect);
    // extent: the half width around the vertical axis and the half height, for a thing that is not round.
    if (extent) return Math.max(extent[1] / Math.tan(v), extent[0] / Math.tan(h)) * 1.1 + extent[0] * 0.4;
    return (r * 1.08) / Math.sin(Math.min(v, h));
  };
  const controls = new addons.OrbitControls(camera, input);
  controls.enableDamping = true;
  controls.dampingFactor = 0.08;
  controls.enablePan = false;
  controls.rotateSpeed = 0.7;
  controls.zoomSpeed = 0.8;
  controls.minDistance = radius * (o.near ?? 0.35);
  controls.maxDistance = radius * 6;
  const home = { target: new THREE.Vector3(...(o.target ?? [0, 0, 0])), dir: new THREE.Vector3(...o.dir).normalize(), scale: o.scale ?? 1 };
  const place = (view) => {
    controls.target.copy(view.target);
    camera.position.copy(view.target).addScaledVector(view.dir, fitDistance(radius, o.extent) * view.scale);
    camera.lookAt(view.target);
    controls.update();
  };
  place(home);

  // The slow swing with no touch: the camera turns back and forth around the thing. A touch stops it, and it starts again softly.
  const SWING = 0.5, PERIOD = 26;
  let clock = 0, swingTime = 0, ease = 1, touching = false, idle = 0, flight = null, paused = false;
  const turn = (angle) => {
    const offset = camera.position.clone().sub(controls.target);
    offset.applyAxisAngle(new THREE.Vector3(0, 1, 0), angle);
    camera.position.copy(controls.target).add(offset);
  };
  input.addEventListener('pointerdown', () => { touching = true; flight = null; ease = 0; });
  const release = () => { touching = false; idle = 0; };
  input.addEventListener('pointerup', release);
  input.addEventListener('pointercancel', release);

  // A flight of the camera to a view: {target, dir, distance}, eased over seconds.
  const spherical = (v) => new THREE.Spherical().setFromVector3(v);
  const fly = (view, seconds = 1.8) => {
    const from = { target: controls.target.clone(), s: spherical(camera.position.clone().sub(controls.target)) };
    const dir = view.dir ? view.dir.clone().normalize() : camera.position.clone().sub(controls.target).normalize();
    const to = { target: view.target.clone(), s: spherical(dir.multiplyScalar(view.distance ?? camera.position.distanceTo(controls.target))) };
    let dt = to.s.theta - from.s.theta;
    dt = Math.atan2(Math.sin(dt), Math.cos(dt));
    to.s.theta = from.s.theta + dt;
    flight = { from, to, t: 0, seconds };
    ease = 0;
  };
  const fitView = (center, r, dir) => ({ target: center, dir, distance: fitDistance(r) });
  const homeView = () => ({ target: home.target.clone(), dir: home.dir.clone(), distance: fitDistance(radius, o.extent) * home.scale });
  const stepCamera = (dt) => {
    if (flight) {
      flight.t = Math.min(1, flight.t + dt / flight.seconds);
      const k = flight.t < 0.5 ? 4 * flight.t ** 3 : 1 - (-2 * flight.t + 2) ** 3 / 2;
      const s = new THREE.Spherical(
        THREE.MathUtils.lerp(flight.from.s.radius, flight.to.s.radius, k),
        THREE.MathUtils.lerp(flight.from.s.phi, flight.to.s.phi, k),
        THREE.MathUtils.lerp(flight.from.s.theta, flight.to.s.theta, k));
      controls.target.lerpVectors(flight.from.target, flight.to.target, k);
      camera.position.copy(controls.target).add(new THREE.Vector3().setFromSpherical(s));
      if (flight.t >= 1) flight = null;
    } else if (!touching) {
      idle += dt;
      if (idle > 1.2) ease = Math.min(1, ease + dt / 2.5);
      const before = Math.sin((2 * Math.PI * swingTime) / PERIOD);
      swingTime += dt * ease;
      turn(SWING * (Math.sin((2 * Math.PI * swingTime) / PERIOD) - before));
    }
    controls.update(dt);
  };

  // Parts and marks. A mark makes the marked parts glow and dims each other thing of root. A thing with userData.only shows only while
  // its part is marked. A material keeps its first values in userData.base, and userData.glow can give the color of its glow.
  const parts = new Map(), levels = [];
  let marked = new Set();
  const part = (name, ...things) => { parts.set(name, [...(parts.get(name) ?? []), ...things]); };
  const partsOf = (thing) => {
    const out = new Set();
    for (let at = thing; at; at = at.parent) for (const [name, list] of parts) if (list.includes(at)) out.add(name);
    return out;
  };
  const mark = (names) => {
    marked = new Set(names ?? []);
    levels.length = 0;
    root.traverse((thing) => {
      const materials = thing.material && !labels.includes(thing) ? [].concat(thing.material) : [];
      if (!materials.length) return;
      const own = partsOf(thing), lit = [...own].some((name) => marked.has(name));
      for (const material of materials) {
        material.userData.base ??= { color: material.color?.clone(), emissive: material.emissive?.clone(), opacity: material.opacity };
        material.userData.level ??= { dim: 0, glow: 0, show: thing.userData.only ? 0 : 1 };
        levels.push({ material, dim: marked.size && !lit && !thing.userData.keep ? 1 : 0, glow: lit ? 1 : 0, show: thing.userData.only ? (lit ? 1 : 0) : 1 });
      }
    });
  };
  const gray = new THREE.Color();
  const stepMarks = (dt) => {
    const k = 1 - Math.exp(-dt * 4.5), pulse = 0.5 + 0.5 * Math.sin(clock * 3.2);
    for (const goal of levels) {
      const { material } = goal, level = material.userData.level, base = material.userData.base;
      for (const key of ['dim', 'glow', 'show']) level[key] += (goal[key] - level[key]) * k;
      if (material.uniforms) {
        if (material.uniforms.uDim) material.uniforms.uDim.value = level.dim;
        if (material.uniforms.uGlow) material.uniforms.uGlow.value = level.glow * (0.55 + 0.45 * pulse);
        if (material.uniforms.uShow) material.uniforms.uShow.value = level.show;
        continue;
      }
      if (base.color) {
        const l = base.color.r * 0.3 + base.color.g * 0.55 + base.color.b * 0.15;
        gray.setRGB(l * 0.22 + 0.006, l * 0.24 + 0.008, l * 0.3 + 0.014);
        material.color.copy(base.color).lerp(gray, level.dim * 0.85);
      }
      if (material.emissive) material.emissive.copy(base.emissive).multiplyScalar(1 - level.dim)
        .add((material.userData.glow ?? base.color).clone().multiplyScalar(level.glow * (0.12 + 0.22 * pulse)));
      material.opacity = base.opacity * level.show * (material.transparent ? 1 - 0.55 * level.dim : 1);
    }
  };

  // A label: a short text in a dark pill, the same size on each screen, drawn over the scene.
  const labels = [];
  const label = (text, hex = 0xffffff) => {
    const sprite = new THREE.Sprite(new THREE.SpriteMaterial({ sizeAttenuation: false, depthTest: false, transparent: true, toneMapped: false, opacity: 0 }));
    // set(text) draws the pill again, for a label whose text changes, such as a count.
    sprite.userData.set = (words) => {
      const font = 'bold 64px sans-serif', pad = 26, probe = new OffscreenCanvas(8, 8).getContext('2d');
      probe.font = font;
      const w = Math.ceil(probe.measureText(words).width) + pad * 2, h = 96;
      const page = new OffscreenCanvas(w, h), g = page.getContext('2d');
      g.fillStyle = 'rgba(8, 13, 28, 0.78)';
      g.beginPath();
      g.roundRect(2, 2, w - 4, h - 4, (h - 4) / 2);
      g.fill();
      g.lineWidth = 4;
      g.strokeStyle = '#' + new THREE.Color(hex).getHexString();
      g.stroke();
      g.font = font;
      g.textAlign = 'center';
      g.textBaseline = 'middle';
      g.fillStyle = '#ffffff';
      g.fillText(words, w / 2, h / 2 + 3);
      sprite.material.map?.dispose();
      sprite.material.map = new THREE.CanvasTexture(page);
      sprite.material.map.colorSpace = THREE.SRGBColorSpace;
      sprite.userData.aspect = w / h;
      sizeLabel(sprite);
    };
    sprite.userData.set(text);
    sprite.center.set(0.5, -0.35);
    sprite.renderOrder = 20;
    sprite.userData.show = 0;
    labels.push(sprite);
    return sprite;
  };
  function sizeLabel(sprite) {
    const pixels = Math.max(34, Math.min(width, height) * 0.052);
    const y = (2 * pixels) / (height * camera.projectionMatrix.elements[5]);
    sprite.scale.set(y * sprite.userData.aspect, y, 1);
  }
  const stepLabels = (dt) => {
    const k = 1 - Math.exp(-dt * 5);
    for (const sprite of labels) sprite.material.opacity += (sprite.userData.show - sprite.material.opacity) * k;
  };

  const resize = (w, h) => {
    width = Math.max(1, w);
    height = Math.max(1, h);
    renderer.setSize(width, height, false);
    camera.aspect = width / height;
    camera.updateProjectionMatrix();
    labels.forEach(sizeLabel);
  };
  resize(width, height);
  place(home);

  const draw = () => renderer.render(scene, camera);
  // Compiles each material once at the start, also of the things that show later, so that no later frame waits for a compile.
  const warm = () => {
    const hidden = [];
    scene.traverse((thing) => { if (!thing.visible) { hidden.push(thing); thing.visible = true; } });
    renderer.compile(scene, camera);
    hidden.forEach((thing) => { thing.visible = false; });
  };
  const ticks = [];
  const step = (dt) => {
    if (paused) dt = 0;
    clock += dt;
    for (const tick of ticks) tick(dt, clock);
    stepCamera(dt);
    stepMarks(dt);
    stepLabels(dt);
  };

  // The handlers of the contract. The scene keeps no state of its own: snapshot gives back the state of the host unchanged.
  const handlers = ({ action = () => {}, restart = () => {} } = {}) => ({
    event(e) {
      if (e.type === 'viewport') resize(e.width, e.height);
      else if (e.type === 'action') action(String(e.actionId ?? ''), e.value);
      else if (e.type === 'pause') paused = true;
      else if (e.type === 'resume' || e.type === 'start') paused = false;
      else if (e.type === 'restart') { paused = false; restart(); }
      step(0);
      draw();
    },
    frame({ dtMs }) {
      step(Math.min(0.05, Math.max(0, (Number(dtMs) || 0) / 1000)));
      draw();
    },
    snapshot() { return { state: context.state }; },
    dispose() {
      controls.dispose();
      scene.traverse((thing) => {
        thing.geometry?.dispose();
        for (const material of thing.material ? [].concat(thing.material) : []) material.dispose();
      });
      labels.forEach((sprite) => sprite.material.map?.dispose());
      owned.forEach((thing) => thing.dispose());
      renderer.dispose();
    },
  });

  return { THREE, scene, root, camera, controls, renderer, random, gauss, paint, keep, radius, fly, fitView, homeView, fitDistance,
    part, mark, label, ticks, step, draw, warm, handlers, get marked() { return marked; }, get width() { return width; }, get height() { return height; } };
}

// A see-through skin: the edge of a body shows more than its face, as a cell or a glass wall does.
function skinMaterial(THREE, hex, face, edge) {
  return new THREE.ShaderMaterial({
    uniforms: { uColor: { value: new THREE.Color(hex) }, uFace: { value: face }, uEdge: { value: edge }, uDim: { value: 0 }, uGlow: { value: 0 }, uShow: { value: 1 } },
    vertexShader: `varying vec3 vN; varying vec3 vV;
      void main() { vec4 mv = modelViewMatrix * vec4(position, 1.0); vN = normalize(normalMatrix * normal); vV = normalize(-mv.xyz); gl_Position = projectionMatrix * mv; }`,
    fragmentShader: `uniform vec3 uColor; uniform float uFace, uEdge, uDim, uGlow, uShow; varying vec3 vN; varying vec3 vV;
      void main() {
        float f = 1.0 - abs(dot(normalize(vN), normalize(vV)));
        float a = (uFace + uEdge * pow(f, 2.2)) * (1.0 - 0.7 * uDim) * uShow;
        vec3 c = mix(uColor, uColor * 0.25, uDim * 0.8) * (1.0 + 0.9 * uGlow) + uGlow * 0.08;
        gl_FragColor = vec4(c, a);
        #include <colorspace_fragment>
      }`,
    transparent: true, depthWrite: false, side: THREE.DoubleSide });
}
