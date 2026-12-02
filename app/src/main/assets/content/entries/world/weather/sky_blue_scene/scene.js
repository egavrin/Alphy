// Why the sky is blue (scene contract 1, runtime threejs-worker 1). The round Earth with a thin shell of air, seen from space, and the Sun
// to one side. A beam of white sunlight goes to a person on the ground. The beam is all the colors together. In the air, small particles
// send the blue light in all directions (it scatters), and the red and yellow light go straight on. At sunset the light goes a long way
// through the air: the blue is lost on the way, and red reaches the person. A simple model: the air shell is much too thick, and the Sun
// much too near and small. The map of the Earth: Solar System Scope, CC BY 4.0. Actions: "colors", "sky", and "sunset".

export async function createScene(context) {
  const RE = 3, RA = 3.6, C = 1.4, TILT = 0.5;
  const L = studio(context, { space: true, radius: 5, extent: [3.6, 3.95], target: [-0.15, 2.55 * Math.cos(TILT), 2.55 * Math.sin(TILT)], dir: [0, 0.1, 1], near: 0.1, seed: 21 });
  const { THREE, random, gauss } = L;
  // One light: the Sun. The soft lights of the look are low here, so that the night side of the Earth is dark.
  L.scene.traverse((thing) => { if (thing.isLight) thing.intensity *= 0.25; });
  L.scene.environmentIntensity = 0.12;
  // All of it lies in one plane through the Earth, turned toward the camera, so that the person at sunset stays on the near side.
  const world = new THREE.Group();
  world.rotation.x = TILT;
  L.scene.add(world); // not under root: the marks of the look would reset the colors that this scene animates
  world.updateMatrixWorld();
  const at = (v) => world.localToWorld(v.clone());
  const S = new THREE.Vector3(-2.0, 6.0, 0);
  const sunLight = new THREE.PointLight(0xfff2e0, 7, 0, 0);
  sunLight.position.copy(S);
  world.add(sunLight);

  // The Earth with its true day map (the texture of the entry). The axis leans back, and the day pin is over Sicily (about 38 N, 12 E),
  // so the sunset pin is over the north of India (about 28 N, 85 E). The map is dimmed so the beam and the blue scatter stand out.
  const earth = new THREE.Mesh(new THREE.SphereGeometry(RE, 128, 80), new THREE.MeshStandardMaterial({ color: 0xa8a8a8, roughness: 0.9, metalness: 0 }));
  earth.rotation.set(-0.87, -2.2, 0);
  world.add(earth);
  // A bare call: the store build finds the bound slots by the name bindTexture alone.
  const { bindTexture } = context;
  await bindTexture("day", earth);
  const air = new THREE.Mesh(new THREE.SphereGeometry(RA, 128, 80), skinMaterial(THREE, 0x5ea8ff, 0.02, 0.7));
  air.renderOrder = 3;
  world.add(air);

  // Points: a size in world units, additive, so that they shine.
  const points = (count, size, hex) => {
    const geometry = new THREE.BufferGeometry();
    geometry.setAttribute('position', new THREE.BufferAttribute(new Float32Array(count * 3), 3));
    geometry.setAttribute('alpha', new THREE.BufferAttribute(new Float32Array(count).fill(1), 1));
    const mesh = new THREE.Points(geometry, new THREE.ShaderMaterial({
      uniforms: { uColor: { value: new THREE.Color(hex) }, uBright: { value: 1 }, uSize: { value: size }, uHeight: { value: 1 } },
      vertexShader: `attribute float alpha; uniform float uSize, uHeight; varying float vAlpha;
        void main() { vec4 mv = modelViewMatrix * vec4(position, 1.0); gl_PointSize = max(1.5, uSize * projectionMatrix[1][1] * uHeight * 0.5 / -mv.z);
          vAlpha = alpha; gl_Position = projectionMatrix * mv; }`,
      fragmentShader: `uniform vec3 uColor; uniform float uBright; varying float vAlpha;
        void main() { float r = length(gl_PointCoord - 0.5) * 2.0; float a = exp(-r * r * 3.0) * vAlpha * uBright; if (a < 0.01) discard; gl_FragColor = vec4(uColor * a, 1.0); }`,
      transparent: true, depthWrite: false, blending: THREE.AdditiveBlending, toneMapped: false }));
    mesh.frustumCulled = false;
    world.add(mesh);
    return mesh;
  };

  // The particles of the air: many small points in the shell, near the plane of the beam, so that they show at the edge of the Earth.
  const AIR = 2400, airPoints = points(AIR, 0.028, 0x7fa4f0);
  {
    const p = airPoints.geometry.attributes.position;
    for (let i = 0; i < AIR; i++) {
      const a = random() * Math.PI * 2, z = gauss() * 0.12, r = RE + 0.04 + random() * (RA - RE - 0.08);
      const d = new THREE.Vector3(Math.cos(a), Math.sin(a), z).normalize().multiplyScalar(r);
      p.setXYZ(i, d.x, d.y, d.z);
    }
  }

  // The Sun: a white core with a soft glow.
  const glow = L.paint(64, (u, v) => { const d = Math.min(1, Math.hypot(u - 0.5, v - 0.5) * 2); return [1, 1, 1, (1 - d) ** 2.2]; });
  const sprite = (hex, size, opacity) => {
    const thing = new THREE.Sprite(new THREE.SpriteMaterial({ map: glow, color: hex, blending: THREE.AdditiveBlending, depthWrite: false, transparent: true, toneMapped: false, opacity }));
    thing.scale.setScalar(size);
    world.add(thing);
    return thing;
  };
  const sun = new THREE.Mesh(new THREE.SphereGeometry(0.42, 48, 32), new THREE.MeshBasicMaterial({ color: 0xfff6e4, toneMapped: false }));
  sun.position.copy(S);
  world.add(sun);
  sprite(0xffe7b8, 2.6, 0.9).position.copy(S);
  sprite(0xffd890, 5.2, 0.22).position.copy(S);

  // The beam: seven lanes of color from the Sun to the person. Together they add up to white. Each lane fades in the air by its own rate:
  // blue and violet fast, red slow (about 1 / wavelength^4).
  const LANES = [[680, [1, 0.08, 0.05]], [610, [1, 0.45, 0.05]], [580, [0.95, 0.85, 0.08]], [530, [0.15, 1, 0.2]], [490, [0.05, 0.8, 1]], [460, [0.12, 0.3, 1]], [420, [0.55, 0.15, 1]]];
  const rate = LANES.map(([nm]) => (550 / nm) ** 4);
  const laneGeometry = L.keep(new THREE.CylinderGeometry(1, 1, 1, 10, 60, true));
  const lanes = LANES.map(([, rgb]) => {
    const mesh = new THREE.Mesh(laneGeometry, new THREE.ShaderMaterial({
      uniforms: { uA: { value: new THREE.Vector3() }, uB: { value: new THREE.Vector3() }, uN: { value: new THREE.Vector3() }, uWidth: { value: 0.07 }, uColor: { value: new THREE.Color(...rgb) }, uAlpha: { value: 0.3 }, uEnter: { value: 0 }, uK: { value: 0 }, uTime: { value: 0 } },
      vertexShader: `uniform vec3 uA, uB, uN; uniform float uWidth; varying float vS; varying vec3 vNormal; varying vec3 vView;
        void main() {
          float s = position.y + 0.5; vec3 d = uB - uA; float len = length(d); vec3 side = vec3(0.0, 0.0, 1.0);
          vec3 p = uA + d * s + (uN * position.x + side * position.z) * uWidth;
          vS = s * len; vec4 mv = modelViewMatrix * vec4(p, 1.0);
          vNormal = normalize(mat3(modelViewMatrix) * (uN * position.x + side * position.z)); vView = normalize(-mv.xyz);
          gl_Position = projectionMatrix * mv;
        }`,
      fragmentShader: `uniform vec3 uColor; uniform float uAlpha, uEnter, uK, uTime; varying float vS; varying vec3 vNormal; varying vec3 vView;
        void main() {
          float core = pow(abs(dot(normalize(vNormal), normalize(vView))), 1.5);
          float a = core * uAlpha * exp(-uK * max(0.0, vS - uEnter)) * (0.8 + 0.2 * sin(vS * 9.0 - uTime * 5.0));
          gl_FragColor = vec4(uColor * a, 1.0);
        }`,
      transparent: true, depthWrite: false, blending: THREE.AdditiveBlending, toneMapped: false }));
    mesh.frustumCulled = false;
    mesh.renderOrder = 6;
    world.add(mesh);
    return mesh;
  });

  // The person: a small pin on the ground, and a glow of the light that comes to them.
  const pin = new THREE.Group();
  const pinMaterial = new THREE.MeshStandardMaterial({ color: 0xffffff, emissive: 0xffffff, emissiveIntensity: 0.6 });
  const stem = new THREE.Mesh(new THREE.CylinderGeometry(0.018, 0.018, 0.2, 12), pinMaterial);
  stem.position.y = 0.1;
  const knob = new THREE.Mesh(new THREE.SphereGeometry(0.065, 20, 14), pinMaterial);
  knob.position.y = 0.22;
  pin.add(stem, knob);
  world.add(pin);
  const halo = sprite(0x5a8cff, 1.5, 0);

  // Blue light that leaves the beam in all directions: short-lived points that fly out from the air on the path of the beam.
  const SPARKS = 420, sparks = points(SPARKS, 0.065, 0x3f74ff);
  const sparkState = Array.from({ length: SPARKS }, () => ({ p: new THREE.Vector3(), v: new THREE.Vector3(), age: 9, life: 1 }));
  sparks.geometry.attributes.alpha.array.fill(0);
  let nextSpark = 0, owed = 0;

  // The two places of the person: the Sun high over them (day), and the Sun on their horizon (sunset).
  const DAY = Math.atan2(S.y, S.x), DUSK = DAY - Math.acos(RE / S.length());
  const level = { spread: 0, scatter: 0, halo: 0, angle: DAY }, goal = { spread: 0, scatter: 0, halo: 0, angle: DAY };
  const haloColor = new THREE.Color(0x000000), haloGoal = new THREE.Color(0x5a8cff), skyBlue = new THREE.Color(0x4f86ff);
  const P = new THREE.Vector3(), dir = new THREE.Vector3(), N = new THREE.Vector3(), A = new THREE.Vector3(), arrive = new THREE.Color(), lane = new THREE.Color();
  // The first place where a line from a point along dir meets a sphere of radius r, or Infinity.
  const meet = (from, r) => { const b = from.dot(dir), c = from.lengthSq() - r * r, q = b * b - c; return q > 0 && -b - Math.sqrt(q) > 0 ? -b - Math.sqrt(q) : Infinity; };
  const geometryAt = (angle) => {
    P.set(Math.cos(angle) * RE, Math.sin(angle) * RE, 0);
    dir.copy(P).sub(S);
    const len = dir.length();
    dir.divideScalar(len);
    return { len, enter: meet(S, RA) };
  };
  const dusk = geometryAt(DUSK), duskP = P.clone(), duskDir = dir.clone();

  const update = (dt, clock) => {
    const k = 1 - Math.exp(-dt * 2.4);
    for (const key of Object.keys(goal)) level[key] += (goal[key] - level[key]) * k;
    const { len, enter } = geometryAt(level.angle);
    N.set(-dir.y, dir.x, 0);
    arrive.setRGB(0, 0, 0);
    // The lanes run side by side; each one ends where it meets the ground, or beside the person.
    lanes.forEach((mesh, i) => {
      const u = mesh.material.uniforms, fade = rate[i] * C * level.scatter;
      A.copy(S).addScaledVector(N, (i - 3) * 0.09 * level.spread).addScaledVector(dir, 0.44);
      const end = Math.min(meet(A, RE), len - 0.44);
      u.uA.value.copy(A);
      u.uB.value.copy(A).addScaledVector(dir, end);
      u.uN.value.copy(N);
      u.uWidth.value = 0.07 - 0.03 * level.spread;
      u.uAlpha.value = 0.3 + 0.7 * level.spread;
      u.uEnter.value = Math.min(meet(A, RA), end);
      u.uK.value = fade;
      u.uTime.value = clock;
      arrive.add(lane.setRGB(...LANES[i][1]).multiplyScalar(Math.exp(-rate[i] * C * (len - enter))));
    });
    pin.position.copy(P);
    pin.quaternion.setFromUnitVectors(new THREE.Vector3(0, 1, 0), P.clone().normalize());
    // The glow at the person: the blue of the sky by day, the color of the light that reaches them at sunset.
    const red = Math.max(0, Math.min(1, (DAY - level.angle) / (DAY - DUSK)));
    haloGoal.copy(skyBlue).lerp(arrive.multiplyScalar(1 / Math.max(arrive.r, arrive.g, arrive.b)), red);
    haloColor.lerp(haloGoal, k);
    halo.material.color.copy(haloColor);
    halo.material.opacity = level.halo;
    halo.scale.setScalar(1.5 + 0.7 * red);
    halo.position.copy(P).multiplyScalar((RE + 0.25) / RE);
    airPoints.material.uniforms.uBright.value = 0.45 + 0.35 * level.scatter;
    air.material.uniforms.uFace.value = 0.02 + 0.03 * level.scatter;

    owed += dt * 150 * level.scatter;
    for (; owed >= 1; owed--) {
      const spark = sparkState[nextSpark];
      nextSpark = (nextSpark + 1) % SPARKS;
      const s = enter + random() * (len - enter);
      spark.p.copy(S).addScaledVector(dir, s).addScaledVector(N, (random() - 0.5) * 0.5 * level.spread);
      spark.v.set(gauss(), gauss(), gauss()).normalize().multiplyScalar(0.45 + 0.5 * random());
      spark.age = 0;
      spark.life = 1.2 + random() * 0.8;
    }
    const position = sparks.geometry.attributes.position, alpha = sparks.geometry.attributes.alpha;
    sparkState.forEach((spark, i) => {
      spark.age += dt;
      const t = spark.age / spark.life;
      alpha.setX(i, t < 1 ? Math.sin(Math.PI * t) : 0);
      position.setXYZ(i, spark.p.x + spark.v.x * spark.age, spark.p.y + spark.v.y * spark.age, spark.p.z + spark.v.z * spark.age);
    });
    position.needsUpdate = true;
    alpha.needsUpdate = true;
    sparks.material.uniforms.uHeight.value = L.height;
    airPoints.material.uniforms.uHeight.value = L.height;
  };
  L.ticks.push(update);

  // One short label: the particles of the air are molecules of nitrogen and oxygen.
  const airLabel = L.label('N₂ O₂', 0x9db8e8);
  airLabel.position.set(Math.cos(DAY + 0.3) * (RE + 0.2), Math.sin(DAY + 0.3) * (RE + 0.2), 0);
  world.add(airLabel);

  const set = (spread, scatter, halo, angle) => Object.assign(goal, { spread, scatter, halo, angle });
  const dayP = new THREE.Vector3(Math.cos(DAY) * RE, Math.sin(DAY) * RE, 0);
  const action = (id) => {
    if (id === 'colors') {
      set(1, 0, 0, DAY);
      airLabel.userData.show = 0;
      L.fly({ target: at(S.clone().lerp(dayP, 0.45)), dir: new THREE.Vector3(0.2, 0.08, 1), distance: L.fitDistance(1.05) });
    } else if (id === 'sky') {
      set(1, 1, 1, DAY);
      airLabel.userData.show = 1;
      L.fly({ target: at(dayP.clone().multiplyScalar(1.16)), dir: new THREE.Vector3(0.22, 0.12, 1), distance: L.fitDistance(1.5) });
    } else if (id === 'sunset') {
      set(0.5, 1, 1, DUSK);
      airLabel.userData.show = 0;
      L.fly({ target: at(duskP.clone().addScaledVector(duskDir, -(dusk.len - dusk.enter) * 0.45)), dir: new THREE.Vector3(0.05, 0.12, 1), distance: L.fitDistance(1.6) });
    }
  };
  const restart = () => { set(0, 0, 0, DAY); airLabel.userData.show = 0; L.fly(L.homeView()); };

  update(0, 0);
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
