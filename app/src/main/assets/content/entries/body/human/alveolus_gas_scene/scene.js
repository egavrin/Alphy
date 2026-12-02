// Oxygen goes into the blood: one air sac of the lung, cut through, on a small blood vessel (scene contract 1, runtime threejs-worker 1).
// Air with oxygen fills the sac, its thin wall is at the bottom, and under the wall red blood cells flow from left to right in the vessel.
// Oxygen (O2, blue) crosses the wall and goes into the cells, and a cell that takes oxygen turns bright red. The waste gas (CO2, amber)
// goes the other way: from the blood through the wall into the air. A simple model, not to scale. Actions: "oxygen" and "waste".

export async function createScene(context) {
  const W = 2.25, T = 0.14, D = 0.9, SIDE = 1.15, TOP = 1.25;   // half width, wall thickness, depth, side height, height of the round top
  const TUBE = 0.6, VZ = -D / 2, VY = -T / 2 - TUBE - 0.01, RUN = 3.1; // the vessel: radius, axis place, half length
  const L = studio(context, { radius: 4.6, extent: [3.45, 2.3], target: [0, 0.62, VZ], dir: [0.26, 0.2, 1], floor: VY - TUBE - 0.62, shadow: 0.72, near: 0.13, seed: 3 });
  const { THREE, random } = L;
  const tissue = (hex, extra = {}) => new THREE.MeshPhysicalMaterial({ color: hex, roughness: 0.6, sheen: 0.7, sheenColor: new THREE.Color(0xffd6e0), ...extra });

  // The sac: a ring of thin wall with a round top, cut at the front (z = 0), so the cut face shows the wall. The bottom of the ring is the
  // thin wall between the air and the blood.
  const outline = (inset) => {
    const w = W - inset, y0 = -T / 2 + inset, shape = new THREE.Shape();
    shape.moveTo(-w, y0);
    shape.lineTo(w, y0);
    shape.lineTo(w, SIDE);
    shape.absellipse(0, SIDE, w, TOP - inset, 0, Math.PI, false);
    shape.lineTo(-w, y0);
    return shape;
  };
  const ring = outline(0);
  ring.holes.push(outline(T));
  const sacGeometry = new THREE.ExtrudeGeometry(ring, { depth: D, bevelEnabled: false, curveSegments: 64 });
  sacGeometry.translate(0, 0, -D);
  const sac = new THREE.Mesh(sacGeometry, [tissue(0xd45d78), tissue(0xf2a9b9)]);
  const back = new THREE.Mesh(new THREE.ShapeGeometry(outline(T), 64), tissue(0xf4c6d0, { side: THREE.DoubleSide }));
  back.position.z = -D + 0.002;
  L.root.add(sac, back);
  L.part('wall', sac, back);

  // The vessel under the wall: a see-through tube, longer than the sac, so the cells come in at the left and go out at the right.
  const vessel = new THREE.Mesh(new THREE.CylinderGeometry(TUBE, TUBE, RUN * 2, 64, 1, true), skinMaterial(THREE, 0xff5c70, 0.13, 0.95));
  vessel.rotation.z = Math.PI / 2;
  vessel.position.set(0, VY, VZ);
  vessel.renderOrder = 5;
  const plasma = new THREE.Mesh(new THREE.CylinderGeometry(TUBE * 0.97, TUBE * 0.97, RUN * 2, 48, 1, true),
    new THREE.MeshBasicMaterial({ color: 0x5a0d18, transparent: true, opacity: 0.35, side: THREE.BackSide, depthWrite: false }));
  plasma.rotation.z = Math.PI / 2;
  plasma.position.copy(vessel.position);
  // An arrow under the vessel shows the way of the blood.
  const arrowMaterial = new THREE.MeshPhysicalMaterial({ color: 0xe0506a, roughness: 0.45, clearcoat: 0.6 });
  const shaft = new THREE.Mesh(new THREE.CylinderGeometry(0.06, 0.06, 1.7, 24), arrowMaterial);
  shaft.rotation.z = Math.PI / 2;
  shaft.position.set(-0.25, VY - TUBE - 0.3, VZ + 0.2);
  const head = new THREE.Mesh(new THREE.ConeGeometry(0.17, 0.42, 32), arrowMaterial);
  head.rotation.z = -Math.PI / 2;
  head.position.set(0.81, VY - TUBE - 0.3, VZ + 0.2);
  L.root.add(plasma, vessel, shaft, head);
  L.part('blood', vessel, plasma, shaft, head);

  // The red blood cells: large discs with a dip in the middle, in one line. Dark red where they come in, bright red when they have oxygen.
  const profile = [];
  for (let i = 0; i <= 24; i++) {
    const x = Math.sin((i / 24) * Math.PI / 2), h = 0.5 * Math.sqrt(Math.max(0, 1 - x * x)) * (0.207 + 2.003 * x * x - 1.123 * x ** 4);
    profile.push(new THREE.Vector2(x, h));
  }
  const lower = profile.slice(0, -1).reverse().map((p) => new THREE.Vector2(p.x, -p.y));
  const cellShape = L.keep(new THREE.LatheGeometry([...profile, ...lower], 48));
  cellShape.computeVertexNormals();
  const CELLS = 6, GAP = (RUN * 2) / CELLS, SIZE = TUBE * 0.82, SPEED = 0.3;
  const cells = new THREE.InstancedMesh(cellShape, new THREE.MeshPhysicalMaterial({ color: 0xffffff, roughness: 0.36, clearcoat: 0.5, sheen: 0.5 }), CELLS);
  cells.material.userData.glow = new THREE.Color(0x9a0c1c);
  L.root.add(cells);
  L.part('blood', cells);
  const DARK = new THREE.Color(0x6e1422), BRIGHT = new THREE.Color(0xff2a3a), tint = new THREE.Color();
  const oxygenOf = new Array(CELLS).fill(0);
  let flow = 0;
  const cellX = (i) => -RUN + ((i * GAP + flow) % (RUN * 2));
  const cellAt = (i, out = new THREE.Vector3()) => out.set(cellX(i), VY, VZ);
  const holder = new THREE.Object3D(), up = new THREE.Vector3(0, 1, 0), face = new THREE.Vector3();

  // The gases: O2 as two blue balls, CO2 as three amber balls in a line.
  const ball = L.keep(new THREE.SphereGeometry(1, 20, 14));
  const gas = (hex, count, atoms) => {
    const mesh = new THREE.InstancedMesh(ball, new THREE.MeshPhysicalMaterial({ color: hex, roughness: 0.25, clearcoat: 0.8, emissive: hex, emissiveIntensity: 0.3 }), count * atoms);
    L.root.add(mesh);
    return mesh;
  };
  const O2 = 22, CO2 = 7;
  const oxygen = gas(0x5fd2ff, O2, 2), waste = gas(0xffa630, CO2, 3);
  L.part('o2', oxygen);
  L.part('co2', waste);
  const spin = new THREE.Quaternion(), axis = new THREE.Vector3(0.3, 1, 0.2).normalize(), offset = new THREE.Vector3();
  const place = (mesh, index, atoms, center, scale, turn) => {
    spin.setFromAxisAngle(axis, turn);
    for (let k = 0; k < atoms; k++) {
      holder.position.copy(center).add(offset.set((k - (atoms - 1) / 2) * 0.15, 0, 0).applyQuaternion(spin));
      holder.quaternion.identity();
      holder.scale.setScalar(scale * (atoms === 3 && k === 1 ? 0.095 : 0.085));
      holder.updateMatrix();
      mesh.setMatrixAt(index * atoms + k, holder.matrix);
    }
  };

  // A point in the air of the sac, and the two faces of the bottom wall at a place x.
  const inAir = () => new THREE.Vector3((random() * 2 - 1) * (W - 0.45), T / 2 + 0.35 + random() * (SIDE + TOP * 0.55), -0.12 - random() * (D - 0.3));
  const ease = (t) => { const k = Math.min(1, Math.max(0, t)); return k * k * (3 - 2 * k); };
  const lerp3 = (a, b, t) => a.clone().lerp(b, ease(t));
  const nearest = (x) => {
    let best = 0;
    for (let i = 1; i < CELLS; i++) if (Math.abs(cellX(i) - x) < Math.abs(cellX(best) - x)) best = i;
    return best;
  };

  // Each O2 floats in the air, goes down to the wall, crosses it, and goes into the cell under it; then a new trip starts.
  const tripO2 = () => {
    const x = -1.7 + random() * 2.9, z = -0.18 - random() * (D - 0.36);
    return { start: inAir(), top: new THREE.Vector3(x, T / 2 + 0.06, z), bottom: new THREE.Vector3(x, -T / 2 - 0.06, z), t: -random() * 5, wait: 0.6 + random() * 2.4, cell: -1 };
  };
  // Each CO2 leaves a cell under the wall, crosses the wall, and goes up into the air of the sac, where it fades out with the breath out.
  const tripCO2 = () => {
    const x = -1.3 + random() * 2.6, z = -0.2 - random() * (D - 0.4);
    return { x, bottom: new THREE.Vector3(x, -T / 2 - 0.06, z), top: new THREE.Vector3(x, T / 2 + 0.06, z), end: inAir().setY(SIDE + TOP * 0.5 + random() * 0.4),
      t: -random() * 4, cell: -1, from: new THREE.Vector3() };
  };
  const tripsO2 = Array.from({ length: O2 }, tripO2), tripsCO2 = Array.from({ length: CO2 }, tripCO2);
  const live = new THREE.Vector3();

  const update = (dt, clock) => {
    flow += dt * SPEED;
    for (let i = 0; i < CELLS; i++) {
      const x = cellX(i);
      if (x < -RUN + dt * SPEED * 1.5) oxygenOf[i] = 0;
      // A cell that leaves the wall has its oxygen: the floor keeps the picture true when few molecules reached it.
      const level = Math.max(oxygenOf[i], ease((x - 1.0) / 1.2));
      holder.position.copy(cellAt(i, live));
      face.set(Math.sin(clock * 0.7 + i) * 0.35, 0.25, 1).normalize();
      holder.quaternion.setFromUnitVectors(up, face);
      holder.scale.setScalar(SIZE * Math.min(1, (x + RUN) * 6, (RUN - x) * 6));
      holder.updateMatrix();
      cells.setMatrixAt(i, holder.matrix);
      cells.setColorAt(i, tint.copy(DARK).lerp(BRIGHT, level));
    }
    cells.instanceMatrix.needsUpdate = true;
    cells.instanceColor.needsUpdate = true;

    tripsO2.forEach((trip, i) => {
      trip.t += dt;
      const { t, wait } = trip;
      let p, s = 1;
      if (t < 0) { p = trip.start; s = 0; }
      else if (t < wait) { p = trip.start.clone().add(offset.set(Math.sin(clock * 1.7 + i), Math.cos(clock * 1.3 + i * 2), 0).multiplyScalar(0.07)); s = Math.min(1, t * 2); }
      else if (t < wait + 1.6) p = lerp3(trip.start, trip.top, (t - wait) / 1.6);
      else if (t < wait + 2.2) p = lerp3(trip.top, trip.bottom, (t - wait - 1.6) / 0.6);
      else if (t < wait + 2.9) {
        if (trip.cell < 0) trip.cell = nearest(trip.bottom.x + 0.2);
        p = lerp3(trip.bottom, cellAt(trip.cell, live), (t - wait - 2.2) / 0.7);
        s = 1 - ease((t - wait - 2.6) / 0.3);
      } else {
        if (trip.cell >= 0) oxygenOf[trip.cell] = Math.min(1, oxygenOf[trip.cell] + 0.14);
        tripsO2[i] = Object.assign(tripO2(), { t: 0 });
        p = tripsO2[i].start; s = 0;
      }
      place(oxygen, i, 2, p, s, clock * 0.8 + i);
    });
    tripsCO2.forEach((trip, i) => {
      trip.t += dt;
      const { t } = trip;
      let p, s = 1;
      if (t < 0) { p = trip.bottom; s = 0; }
      else if (t < 0.8) {
        if (trip.cell < 0) { trip.cell = nearest(trip.x - 0.1); trip.from.copy(cellAt(trip.cell, live)); }
        p = lerp3(trip.from, trip.bottom, t / 0.8); s = ease(t / 0.3);
      }
      else if (t < 1.4) p = lerp3(trip.bottom, trip.top, (t - 0.8) / 0.6);
      else if (t < 3.6) { p = lerp3(trip.top, trip.end, (t - 1.4) / 2.6); s = 1 - ease((t - 2.9) / 0.7); }
      else { tripsCO2[i] = Object.assign(tripCO2(), { t: -random() * 2 }); p = tripsCO2[i].bottom; s = 0; }
      place(waste, i, 3, p, s, clock * 0.6 + i * 1.3);
    });
    oxygen.instanceMatrix.needsUpdate = true;
    waste.instanceMatrix.needsUpdate = true;
  };
  L.ticks.push(update);

  // Short labels: O2 over the wall in the air, CO2 at the place where it comes up.
  const o2Label = L.label('O₂', 0x5fd2ff), co2Label = L.label('CO₂', 0xffa630);
  o2Label.position.set(-1.15, T / 2 + 1.05, 0);
  co2Label.position.set(1.05, T / 2 + 1.05, 0);
  L.scene.add(o2Label, co2Label);

  const action = (id) => {
    if (id === 'oxygen') {
      L.mark(['o2', 'blood']);
      o2Label.userData.show = 1;
      co2Label.userData.show = 0;
      L.fly({ target: new THREE.Vector3(-0.1, 0.15, VZ), dir: new THREE.Vector3(0.2, 0.22, 1), distance: L.fitDistance(1.95) });
    } else if (id === 'waste') {
      L.mark(['co2']);
      o2Label.userData.show = 0;
      co2Label.userData.show = 1;
      L.fly({ target: new THREE.Vector3(0.3, 0.55, VZ), dir: new THREE.Vector3(-0.2, 0.28, 1), distance: L.fitDistance(2.1) });
    }
  };
  const restart = () => { L.mark(null); o2Label.userData.show = 0; co2Label.userData.show = 0; L.fly(L.homeView()); };

  // Run the flow for some seconds before the first picture, so that it starts in its steady state.
  for (let k = 0; k < 160; k++) update(0.05, k * 0.05);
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
