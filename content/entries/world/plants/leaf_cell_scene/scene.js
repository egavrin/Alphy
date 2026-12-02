// A leaf cell: its wall, its big water sac (the vacuole), its core (the nucleus), and its green grains (the chloroplasts), as a simple
// model (scene contract 1, runtime threejs-worker 1). Actions: "grains" (the green grains) and "grain" (into one grain: the stacks of green
// discs inside it). Sizes inside the cell are simple, not to scale.

export async function createScene(context) {
  const SX = 2.0, SY = 1.25, SZ = 1.25;
  const L = studio(context, { radius: 2.5, extent: [2.45, 1.45], dir: [0.55, 0.45, 1], floor: -SY - 0.55, shadow: 1, near: 0.12, seed: 5 });
  const { THREE, random } = L;

  // A rounded box: a sphere pushed out to the faces of a box.
  const roundBox = (sx, sy, sz, power, detail = 64) => {
    const geometry = new THREE.SphereGeometry(1, detail, Math.round(detail * 0.75));
    const p = geometry.attributes.position;
    for (let i = 0; i < p.count; i++) {
      const f = (v) => Math.sign(v) * Math.abs(v) ** power;
      p.setXYZ(i, f(p.getX(i)) * sx, f(p.getY(i)) * sy, f(p.getZ(i)) * sz);
    }
    geometry.computeVertexNormals();
    return geometry;
  };
  const glass = (hex, face, edge, order) => { const m = skinMaterial(THREE, hex, face, edge); return { material: m, order }; };
  const shell = (geometry, { material, order }) => { const mesh = new THREE.Mesh(geometry, material); mesh.renderOrder = order; return mesh; };

  // The wall: two see-through skins, so the wall shows its thickness at the edges.
  const cell = new THREE.Group();
  L.root.add(cell);
  const wallOut = shell(roundBox(SX, SY, SZ, 0.3), glass(0x9fe070, 0.05, 0.8, 4));
  const wallIn = shell(roundBox(SX - 0.09, SY - 0.09, SZ - 0.09, 0.3), glass(0xd4f5a8, 0.025, 0.4, 3));
  cell.add(wallOut, wallIn);
  L.part('wall', wallOut, wallIn);

  // The water sac: a big sac of cell sap that takes most of the cell.
  const sacCenter = new THREE.Vector3(0.32, 0.04, 0);
  const sac = shell(roundBox(1.3, 0.83, 0.85, 0.45), glass(0x86c8ff, 0.09, 0.6, 2));
  sac.position.copy(sacCenter);
  cell.add(sac);
  L.part('sac', sac);

  // The core, pushed to the side by the sac, with a darker small body inside that shows through.
  const core = new THREE.Mesh(new THREE.SphereGeometry(0.4, 48, 32), new THREE.MeshPhysicalMaterial({ color: 0x9a7ae6, roughness: 0.42, clearcoat: 0.4, transparent: true, opacity: 0.92 }));
  core.position.set(-1.45, -0.42, 0.42);
  const inner = new THREE.Mesh(new THREE.SphereGeometry(0.14, 32, 20), new THREE.MeshPhysicalMaterial({ color: 0x4b2f9a, roughness: 0.5, transparent: true }));
  inner.position.set(0.08, 0.05, 0.12);
  core.add(inner);
  cell.add(core);
  L.part('core', core);

  // The green grains: flat lenses along the wall, in the thin layer between the sac and the wall.
  const places = [];
  const surface = (u, v) => {
    // A point and its normal on a smaller rounded box, from angles u and v.
    const s = (a) => Math.sign(a) * Math.abs(a) ** 0.3;
    const d = new THREE.Vector3(Math.cos(u) * Math.sin(v), Math.cos(v), Math.sin(u) * Math.sin(v));
    const point = new THREE.Vector3(s(d.x) * (SX - 0.3), s(d.y) * (SY - 0.3), s(d.z) * (SZ - 0.3));
    const normal = new THREE.Vector3(point.x / (SX - 0.3) ** 2, point.y / (SY - 0.3) ** 2, point.z / (SZ - 0.3) ** 2);
    normal.set(Math.sign(point.x) * Math.abs(normal.x) ** 3, Math.sign(point.y) * Math.abs(normal.y) ** 3, Math.sign(point.z) * Math.abs(normal.z) ** 3).normalize();
    return { point, normal };
  };
  for (let tries = 0; places.length < 34 && tries < 4000; tries++) {
    const { point, normal } = surface(random() * Math.PI * 2, Math.acos(1 - 2 * random()));
    if (point.distanceTo(core.position) < 0.72) continue;
    if (places.some((other) => other.point.distanceTo(point) < 0.52)) continue;
    places.push({ point, normal, spin: random() * Math.PI });
  }
  // The grain that the camera goes into: one on the front, upper side.
  const chosen = places.reduce((best, one) => (one.point.z + 0.4 * one.point.y > best.point.z + 0.4 * best.point.y ? one : best));
  const GRAIN = new THREE.Vector3(0.3, 0.13, 0.2);
  const grainMaterial = () => new THREE.MeshPhysicalMaterial({ color: 0x3fae4a, roughness: 0.42, clearcoat: 0.35, sheen: 0.6, sheenColor: new THREE.Color(0xb8ffb0), transparent: true });
  const orient = (object, one) => {
    object.position.copy(one.point);
    object.quaternion.setFromUnitVectors(new THREE.Vector3(0, 1, 0), one.normal);
    object.rotateY(one.spin);
  };
  const lens = L.keep(new THREE.SphereGeometry(1, 40, 24));
  const grains = new THREE.InstancedMesh(lens, grainMaterial(), places.length - 1);
  const holder = new THREE.Object3D();
  places.filter((one) => one !== chosen).forEach((one, n) => {
    orient(holder, one);
    holder.scale.copy(GRAIN).multiplyScalar(0.9 + random() * 0.25);
    holder.updateMatrix();
    grains.setMatrixAt(n, holder.matrix);
  });
  grains.instanceMatrix.needsUpdate = true;
  grains.computeBoundingSphere();
  const single = new THREE.Mesh(lens, grainMaterial());
  orient(single, chosen);
  single.scale.copy(GRAIN);
  cell.add(grains, single);
  L.part('grains', grains, single);

  // One grain from inside: a see-through double skin, and stacks of green discs joined by thin sheets.
  const detail = new THREE.Group();
  orient(detail, chosen);
  detail.scale.setScalar(GRAIN.x);
  detail.visible = false;
  const envelope = new THREE.SphereGeometry(1, 64, 40);
  envelope.scale(1, GRAIN.y / GRAIN.x, GRAIN.z / GRAIN.x);
  const skinA = shell(envelope, glass(0x8fe07a, 0.05, 0.85, 6));
  const skinB = shell(envelope.clone().scale(0.95, 0.9, 0.94), glass(0xc8f7b0, 0.06, 0.35, 5));
  detail.add(skinA, skinB);
  const disc = L.keep(new THREE.CylinderGeometry(0.15, 0.15, 0.032, 40));
  const stacks = [[-0.62, 0.02], [-0.3, -0.24], [-0.22, 0.28], [0.12, 0.02], [0.4, -0.26], [0.48, 0.27], [0.74, 0.0]];
  const count = stacks.length * 7;
  const discs = new THREE.InstancedMesh(disc, new THREE.MeshPhysicalMaterial({ color: 0x2f9e3e, roughness: 0.35, clearcoat: 0.5, transparent: true }), count);
  let n = 0;
  for (const [x, z] of stacks) {
    const height = 5 + Math.floor(random() * 3);
    for (let k = 0; k < 7; k++) {
      holder.position.set(x, (k - (height - 1) / 2) * 0.05, z);
      holder.quaternion.identity();
      holder.scale.setScalar(k < height ? 1 : 0.0001);
      holder.updateMatrix();
      discs.setMatrixAt(n++, holder.matrix);
    }
  }
  discs.instanceMatrix.needsUpdate = true;
  discs.computeBoundingSphere();
  const sheetMaterial = new THREE.MeshPhysicalMaterial({ color: 0x6fd06a, roughness: 0.5, transparent: true, opacity: 0.9 });
  for (let a = 0; a < stacks.length; a++) for (let b = a + 1; b < stacks.length; b++) {
    const pa = new THREE.Vector3(stacks[a][0], 0, stacks[a][1]), pb = new THREE.Vector3(stacks[b][0], 0, stacks[b][1]), length = pa.distanceTo(pb);
    if (length > 0.45) continue;
    const sheet = new THREE.Mesh(L.keep(new THREE.BoxGeometry(length, 0.012, 0.06)), sheetMaterial);
    sheet.position.copy(pa).add(pb).multiplyScalar(0.5);
    sheet.rotation.y = -Math.atan2(pb.z - pa.z, pb.x - pa.x);
    detail.add(sheet);
  }
  detail.add(discs);
  cell.add(detail);
  L.part('grain', detail);


  const action = (id) => {
    const world = chosen.point.clone().applyMatrix4(cell.matrixWorld);
    if (id === 'grains') {
      detail.visible = false;
      single.visible = true;
      L.mark(['grains']);
      L.fly({ target: new THREE.Vector3(0, 0.1, 0), dir: new THREE.Vector3(0.5, 0.55, 1), distance: L.fitDistance(2.25) });
    } else if (id === 'grain') {
      detail.visible = true;
      single.visible = false;
      L.mark(['grain']);
      // From the side of the grain, a little above it, so the stacks show as stacks: the short axis of the grain on the camera side.
      const side = new THREE.Vector3(0, 0, 1).applyQuaternion(detail.quaternion);
      if (side.dot(L.camera.position.clone().sub(world)) < 0) side.negate();
      const dir = side.add(chosen.normal.clone().multiplyScalar(0.55)).normalize();
      L.fly({ target: world, dir, distance: L.fitDistance(GRAIN.x * 1.15) }, 2.4);
    }
  };
  const restart = () => { detail.visible = false; single.visible = true; L.mark(null); L.fly(L.homeView()); };

  L.mark(null);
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
