// Which light a leaf takes (scene contract 1, runtime threejs-worker 1). A band of the colors of light from 400 to 700 nm stands over a
// leaf. Three beams fall from the band on the leaf: blue (430 nm), green (550 nm), and red (660 nm). The leaf takes the blue and the red
// light, and they stop in it. The green light comes back to an eye, so the leaf looks green. A simple curve over the band shows the light
// that chlorophyll a takes: most near 430 and 660 nm, little green. A simple model. Actions: "takes" and "green".

export async function createScene(context) {
  const BAND_Y = 1.5, BAND_Z = -0.35, HALF = 1.9, LEAF_Y = -1.0;
  const L = studio(context, { radius: 4, extent: [2.95, 2.15], target: [0, 0.62, 0], dir: [0.1, 0.36, 1], floor: LEAF_Y - 0.55, shadow: 0.87, near: 0.145, seed: 5 });
  const { THREE } = L;
  const nmX = (nm) => -HALF + (2 * HALF * (nm - 400)) / 300;

  // The color of light of one wavelength, as red, green, and blue from 0 to 1.
  const spectral = (nm) => {
    let r = 0, g = 0, b = 0;
    if (nm < 440) { r = (440 - nm) / 60; b = 1; }
    else if (nm < 490) { g = (nm - 440) / 50; b = 1; }
    else if (nm < 510) { g = 1; b = (510 - nm) / 20; }
    else if (nm < 580) { r = (nm - 510) / 70; g = 1; }
    else if (nm < 645) { r = 1; g = (645 - nm) / 65; }
    else r = 1;
    const f = nm < 420 ? 0.45 + 0.55 * (nm - 400) / 20 : nm > 680 ? 1 - 0.45 * (nm - 680) / 20 : 1;
    return [r * f, g * f, b * f];
  };

  // The band of colors, which stays bright when a part is marked.
  const band = new THREE.Mesh(new THREE.PlaneGeometry(2 * HALF, 0.34), new THREE.MeshBasicMaterial({ map: L.paint(256, (u) => [...spectral(400 + 300 * u), 1]), toneMapped: false }));
  band.position.set(0, BAND_Y, BAND_Z);
  band.userData.keep = true;
  const frame = new THREE.Mesh(new THREE.PlaneGeometry(2 * HALF + 0.08, 0.42), new THREE.MeshBasicMaterial({ color: 0x0b1222 }));
  frame.position.set(0, BAND_Y, BAND_Z - 0.01);
  frame.userData.keep = true;
  L.root.add(frame, band);

  // The light that chlorophyll a takes, as a share of its largest value: a simple curve with peaks near 430 and 662 nm and a dip in the green.
  const CURVE = [[400, 0.5], [410, 0.72], [420, 0.92], [430, 1.0], [440, 0.84], [450, 0.48], [460, 0.22], [470, 0.11], [485, 0.07], [500, 0.05], [530, 0.04],
    [560, 0.06], [580, 0.1], [600, 0.13], [615, 0.18], [630, 0.24], [645, 0.42], [655, 0.66], [662, 0.76], [670, 0.6], [680, 0.28], [690, 0.1], [700, 0.04]];
  const curveY = (a) => BAND_Y + 0.24 + a * 0.95;
  const path = new THREE.CatmullRomCurve3(CURVE.map(([nm, a]) => new THREE.Vector3(nmX(nm), curveY(a), BAND_Z)));
  const SEGMENTS = 160, RADIAL = 8;
  const curveGeometry = new THREE.TubeGeometry(path, SEGMENTS, 0.032, RADIAL, false);
  const colors = [];
  for (let i = 0; i < curveGeometry.attributes.position.count; i++) {
    const c = spectral(400 + (300 * Math.min(SEGMENTS, Math.floor(i / (RADIAL + 1)))) / SEGMENTS);
    colors.push(0.35 + 0.65 * c[0], 0.35 + 0.65 * c[1], 0.35 + 0.65 * c[2]);
  }
  curveGeometry.setAttribute('color', new THREE.Float32BufferAttribute(colors, 3));
  const curve = new THREE.Mesh(curveGeometry, new THREE.MeshBasicMaterial({ vertexColors: true, toneMapped: false, transparent: true }));
  curve.userData.only = true;
  L.root.add(curve);
  L.part('curve', curve);

  // The leaf: a curved blade with veins, lying under the band.
  const shapeOf = (u) => 0.47 * Math.sin(Math.PI * Math.pow(Math.min(1, Math.max(0, u)), 0.85)) ** 0.9;
  const leafTexture = L.paint(256, (u, v) => {
    const y = v - 0.5, w = shapeOf(u), inside = Math.abs(y) < w;
    if (!inside) return [0, 0, 0, 0];
    const edge = Math.min(1, (w - Math.abs(y)) / 0.04), rib = Math.abs(y) < 0.012 ? 1 : 0;
    const vein = (u + Math.abs(y) * 1.1) * 8 % 1 < 0.05 && Math.abs(y) < w * 0.85 ? 0.6 : 0;
    const shade = 0.85 + 0.15 * Math.cos(u * 9 + y * 4);
    const base = [0.16 * shade, (0.42 + 0.08 * edge) * shade, 0.12 * shade];
    const light = Math.max(rib, vein);
    return [base[0] + light * 0.32, base[1] + light * 0.28, base[2] + light * 0.12, 1];
  });
  const LEN = 3.9, WID = 1.75;
  const lift = (x, y) => 0.17 * (y / (WID / 2)) ** 2 - 0.07 * (x / (LEN / 2)) ** 2;
  const leafGeometry = new THREE.PlaneGeometry(LEN, WID, 96, 32);
  const position = leafGeometry.attributes.position;
  for (let i = 0; i < position.count; i++) position.setZ(i, lift(position.getX(i), position.getY(i)));
  leafGeometry.computeVertexNormals();
  const leaf = new THREE.Mesh(leafGeometry, new THREE.MeshPhysicalMaterial({ map: leafTexture, alphaTest: 0.5, roughness: 0.5, sheen: 0.5, sheenColor: new THREE.Color(0xc8ffb0), clearcoat: 0.25, side: THREE.DoubleSide }));
  leaf.rotation.x = -Math.PI / 2;
  leaf.position.y = LEAF_Y;
  const stalk = new THREE.Mesh(new THREE.CylinderGeometry(0.045, 0.06, 0.7, 16), new THREE.MeshPhysicalMaterial({ color: 0x4f8a2c, roughness: 0.5 }));
  stalk.rotation.z = Math.PI / 2 - 0.15;
  stalk.position.set(-LEN / 2 - 0.3, LEAF_Y - 0.05 - lift(LEN / 2, 0), 0);
  L.root.add(leaf, stalk);
  L.part('leaf', leaf, stalk);
  const hitOf = (nm) => new THREE.Vector3(nmX(nm), LEAF_Y + lift(nmX(nm), 0) + 0.012, 0);

  // A beam of light: a bright core with soft edges and waves that run along it, from its start to its end.
  const beamMaterial = (rgb) => new THREE.ShaderMaterial({
    uniforms: { uColor: { value: new THREE.Color(...rgb) }, uDim: { value: 0 }, uGlow: { value: 0 }, uShow: { value: 1 }, uTime: { value: 0 } },
    vertexShader: `varying vec2 vUv; varying vec3 vN; varying vec3 vV;
      void main() { vUv = uv; vec4 mv = modelViewMatrix * vec4(position, 1.0); vN = normalize(normalMatrix * normal); vV = normalize(-mv.xyz); gl_Position = projectionMatrix * mv; }`,
    fragmentShader: `uniform vec3 uColor; uniform float uDim, uGlow, uShow, uTime; varying vec2 vUv; varying vec3 vN; varying vec3 vV;
      void main() {
        float core = pow(abs(dot(normalize(vN), normalize(vV))), 1.6);
        float run = 0.7 + 0.3 * sin(vUv.y * 40.0 - uTime * 6.0);
        float a = core * run * uShow * (1.0 - 0.78 * uDim) * (1.0 + 0.5 * uGlow);
        gl_FragColor = vec4(uColor * a * 1.25, 1.0);
      }`,
    transparent: true, depthWrite: false, blending: THREE.AdditiveBlending, toneMapped: false });
  const beams = [];
  const beam = (from, to, rgb, width = 0.075) => {
    const mesh = new THREE.Mesh(new THREE.CylinderGeometry(width, width, 1, 20, 1, true), beamMaterial(rgb));
    const along = to.clone().sub(from);
    mesh.scale.y = along.length();
    mesh.position.copy(from).addScaledVector(along, 0.5);
    mesh.quaternion.setFromUnitVectors(new THREE.Vector3(0, 1, 0), along.normalize());
    beams.push(mesh);
    L.root.add(mesh);
    return mesh;
  };
  const LIGHTS = { blue: 430, green: 550, red: 660 };
  const rgbOf = { blue: [0.25, 0.45, 1], green: [0.2, 1, 0.3], red: [1, 0.12, 0.1] };
  const falls = {};
  for (const [name, nm] of Object.entries(LIGHTS)) falls[name] = beam(new THREE.Vector3(nmX(nm), BAND_Y - 0.17, BAND_Z), hitOf(nm), rgbOf[name]);
  L.part('take', falls.blue, falls.red);
  L.part('green', falls.green);

  // Where the blue and the red light stop: a glow on the leaf that grows and fades, again and again.
  const glow = L.paint(64, (u, v) => { const d = Math.min(1, Math.hypot(u - 0.5, v - 0.5) * 2); return [1, 1, 1, (1 - d) ** 2]; });
  const spots = ['blue', 'red'].map((name) => {
    const sprite = new THREE.Sprite(new THREE.SpriteMaterial({ map: glow, color: new THREE.Color(...rgbOf[name]), blending: THREE.AdditiveBlending, depthWrite: false, transparent: true, toneMapped: false }));
    sprite.position.copy(hitOf(LIGHTS[name]));
    sprite.userData.only = true;
    L.root.add(sprite);
    return sprite;
  });
  L.part('spot', ...spots);

  // The eye at the side, which looks at the leaf; the green light comes back from the leaf into it.
  const EYE = new THREE.Vector3(2.3, 0.05, 1.55), greenHit = hitOf(LIGHTS.green);
  const eye = new THREE.Group();
  const white = new THREE.Mesh(new THREE.SphereGeometry(0.32, 48, 32), new THREE.MeshPhysicalMaterial({ color: 0xf4f1ec, roughness: 0.25, clearcoat: 1 }));
  white.material.userData.glow = new THREE.Color(0x40ff70);
  const iris = new THREE.Mesh(new THREE.CircleGeometry(0.16, 40), new THREE.MeshPhysicalMaterial({ color: 0x3f6f9a, roughness: 0.4, clearcoat: 1 }));
  iris.position.z = 0.305;
  const pupil = new THREE.Mesh(new THREE.CircleGeometry(0.075, 32), new THREE.MeshBasicMaterial({ color: 0x05070a }));
  pupil.position.z = 0.308;
  // Lids above and below, so that the ball reads as an eye.
  const lidMaterial = new THREE.MeshPhysicalMaterial({ color: 0xd99a80, roughness: 0.6, sheen: 0.6, side: THREE.DoubleSide });
  const upper = new THREE.Mesh(new THREE.SphereGeometry(0.34, 40, 16, 0, Math.PI * 2, 0, Math.PI * 0.36), lidMaterial);
  const lower = new THREE.Mesh(new THREE.SphereGeometry(0.34, 40, 10, 0, Math.PI * 2, Math.PI * 0.76, Math.PI * 0.24), lidMaterial);
  eye.add(white, iris, pupil, upper, lower);
  eye.position.copy(EYE);
  // The eye turns mostly to the viewer and a little to the leaf, so that its pupil shows; the green light goes into the pupil.
  const toLeaf = greenHit.clone().sub(EYE).normalize();
  eye.lookAt(EYE.clone().add(toLeaf).add(new THREE.Vector3(0.1, 0.36, 1).normalize().multiplyScalar(2)));
  L.root.add(eye);
  eye.updateMatrixWorld();
  const toEye = EYE.clone().sub(greenHit).normalize();
  const bounce = beam(greenHit, eye.localToWorld(new THREE.Vector3(0, 0, 0.3)), rgbOf.green);
  bounce.userData.only = true;
  L.part('bounce', bounce);
  L.part('green', eye);

  // Short labels: the ends of the band, and the two peaks of the curve.
  const tag = (text, hex, at, show = 0) => { const sprite = L.label(text, hex); sprite.position.copy(at); sprite.userData.show = show; L.scene.add(sprite); return sprite; };
  const ends = [tag('400 nm', 0x8f6bff, new THREE.Vector3(-HALF + 0.35, BAND_Y - 0.62, BAND_Z), 1), tag('700 nm', 0xff4a3a, new THREE.Vector3(HALF - 0.35, BAND_Y - 0.62, BAND_Z), 1)];
  const peaks = [tag('430 nm', 0x5a7dff, new THREE.Vector3(nmX(430), curveY(1) + 0.08, BAND_Z)), tag('660 nm', 0xff4a3a, new THREE.Vector3(nmX(662), curveY(0.76) + 0.08, BAND_Z))];

  L.ticks.push((dt, clock) => {
    for (const mesh of beams) mesh.material.uniforms.uTime.value = clock;
    spots.forEach((sprite, i) => sprite.scale.setScalar(0.5 + 0.55 * ((clock * 0.7 + i * 0.5) % 1)));
  });

  const action = (id) => {
    if (id === 'takes') {
      L.mark(['take', 'spot', 'curve']);
      peaks.forEach((sprite) => { sprite.userData.show = 1; });
      ends.forEach((sprite) => { sprite.userData.show = 0; });
      L.fly({ target: new THREE.Vector3(0, 0.55, 0), dir: new THREE.Vector3(-0.05, 0.4, 1), distance: L.fitDistance(2.3, [2.5, 2.05]) });
    } else if (id === 'green') {
      L.mark(['green', 'bounce', 'spot']);
      peaks.forEach((sprite) => { sprite.userData.show = 0; });
      ends.forEach((sprite) => { sprite.userData.show = 0; });
      L.fly({ target: new THREE.Vector3(0.55, 0.15, 0.35), dir: new THREE.Vector3(0.4, 0.35, 1), distance: L.fitDistance(2.25) });
    }
  };
  const restart = () => {
    L.mark(null);
    peaks.forEach((sprite) => { sprite.userData.show = 0; });
    ends.forEach((sprite) => { sprite.userData.show = 1; });
    L.fly(L.homeView());
  };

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
