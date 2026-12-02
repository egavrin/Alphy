// The Solar System: the Sun, eight planets on their orbits (sizes and distances not to scale), Saturn with its ring.
export async function createScene({ THREE, addons, canvas, input, bindTexture, state, viewport }) {
  const renderer = new THREE.WebGLRenderer({ canvas, antialias: true });
  const scene = new THREE.Scene();
  scene.background = new THREE.Color(0x02030a);
  const camera = new THREE.PerspectiveCamera(45, viewport.width / viewport.height, 0.1, 400);
  scene.add(camera, new THREE.AmbientLight(0xffffff, 0.2), new THREE.PointLight(0xffffff, 3, 0, 0));
  const controls = new addons.OrbitControls(camera, input);
  controls.enablePan = false;
  controls.enableDamping = true;
  controls.minDistance = 0.8;
  controls.maxDistance = 90;
  controls.autoRotateSpeed = 0.5;

  const sun = new THREE.Mesh(new THREE.SphereGeometry(1.3, 64, 40), new THREE.MeshBasicMaterial());
  scene.add(sun);
  const orbits = new THREE.Group();
  scene.add(orbits);
  const planets = [];
  // One planet: its radius, the radius of its orbit, and its year in Earth days. It starts at a fixed angle of its orbit.
  const planet = (radius, orbit, days, angle) => {
    const mesh = new THREE.Mesh(new THREE.SphereGeometry(radius, 48, 32), new THREE.MeshStandardMaterial({ roughness: 1, metalness: 0 }));
    const ring = new THREE.Mesh(new THREE.RingGeometry(orbit - 0.025, orbit + 0.025, 128),
      new THREE.MeshBasicMaterial({ color: 0x4a6a9a, side: THREE.DoubleSide, transparent: true, opacity: 0.75 }));
    ring.rotation.x = -Math.PI / 2;
    orbits.add(ring);
    scene.add(mesh);
    planets.push({ mesh, radius, orbit, days, angle });
    return mesh;
  };
  const mercury = planet(0.14, 2.6, 88, 0.4);
  const venus = planet(0.24, 3.5, 225, 2.1);
  const earth = planet(0.26, 4.5, 365, 4.0);
  const mars = planet(0.18, 5.5, 687, 5.2);
  const jupiter = planet(0.7, 7.4, 4333, 1.0);
  const saturn = planet(0.6, 9.6, 10759, 2.9);
  const uranus = planet(0.42, 11.6, 30687, 4.6);
  const neptune = planet(0.41, 13.4, 60190, 0.2);
  // Saturn's ring: the map runs from the inner edge to the outer edge, so u is the distance from the middle.
  const band = new THREE.RingGeometry(0.8, 1.45, 96, 1), uv = band.getAttribute("uv"), at = band.getAttribute("position");
  for (let i = 0; i < uv.count; i++) uv.setXY(i, (Math.hypot(at.getX(i), at.getY(i)) - 0.8) / 0.65, 0.5);
  const ring = new THREE.Mesh(band, new THREE.MeshBasicMaterial({ side: THREE.DoubleSide, transparent: true, depthWrite: false }));
  ring.rotation.x = -Math.PI / 2 + 0.47;
  saturn.add(ring);
  await bindTexture("sun", sun);
  await bindTexture("mercury", mercury);
  await bindTexture("venus", venus);
  await bindTexture("earth", earth);
  await bindTexture("mars", mars);
  await bindTexture("jupiter", jupiter);
  await bindTexture("saturn", saturn);
  await bindTexture("ring", ring);
  await bindTexture("uranus", uranus);
  await bindTexture("neptune", neptune);

  let moving = true, focus = -1, flying = false, hold = 0, moved = false;
  const overview = new THREE.Vector3(), goal = new THREE.Vector3(), place = new THREE.Vector3();
  const place_ = (one) => one.mesh.getWorldPosition(place);
  const size = (width, height) => {
    camera.aspect = width / height;
    camera.updateProjectionMatrix();
    renderer.setSize(width, height, false);
    // The nearest place on the view line where each point of the orbit of Neptune, with the size of Neptune, stays in the view on both
    // axes: a wide view comes closer than a tall one, and the whole system stays in the box.
    const back = new THREE.Vector3(0, 0.55, 1).normalize(), up = new THREE.Vector3(0, back.z, -back.y);
    const tall = Math.tan((camera.fov * Math.PI) / 360) * 0.97, wide = tall * camera.aspect, edge = new THREE.Vector3();
    let far = 0;
    for (let i = 0; i < 96; i++) {
      edge.set(Math.cos((i / 96) * 2 * Math.PI), 0, Math.sin((i / 96) * 2 * Math.PI)).multiplyScalar(13.4 + 0.45);
      far = Math.max(far, Math.abs(edge.x) / wide + edge.dot(back), Math.abs(edge.dot(up)) / tall + edge.dot(back));
    }
    overview.copy(back).multiplyScalar(far);
  };
  const move = (dtMs) => {
    for (const one of planets) {
      if (moving) one.angle += (dtMs * 2 * Math.PI) / (one.days * 110);
      one.mesh.position.set(Math.cos(one.angle) * one.orbit, 0, -Math.sin(one.angle) * one.orbit);
      if (moving) one.mesh.rotation.y += dtMs * 0.0006;
    }
    sun.rotation.y += moving ? dtMs * 0.00005 : 0;
  };
  const draw = (dtMs) => {
    const before = focus >= 0 ? place_(planets[focus]).clone() : null;
    move(dtMs);
    const k = Math.min(1, dtMs / 350);
    if (focus >= 0) {
      const now = place_(planets[focus]);
      // Follow the planet: the target and the camera move with it, so the finger still turns around it.
      camera.position.add(now.clone().sub(before));
      controls.target.add(now.clone().sub(controls.target).multiplyScalar(flying ? k : 1));
      if (flying) {
        goal.copy(now).add(new THREE.Vector3(0, 0.35, 1).setLength(planets[focus].radius * 6));
        camera.position.lerp(goal, k);
        if (camera.position.distanceTo(goal) < 0.02) flying = false;
      }
    } else if (flying) {
      controls.target.lerp(new THREE.Vector3(), k);
      camera.position.lerp(overview, k);
      if (camera.position.distanceTo(overview) < 0.05) flying = false;
    }
    hold = Math.max(0, hold - dtMs);
    controls.autoRotate = moving && !flying && hold === 0;
    controls.update(dtMs / 1000);
    renderer.render(scene, camera);
  };

  size(viewport.width, viewport.height);
  camera.position.copy(overview);
  draw(0);
  return {
    event(event) {
      if (event.type === "viewport") {
        size(event.width, event.height);
        // Until the finger or an action moves the view, the start view follows the size of the box.
        if (!moved) camera.position.copy(overview);
      }
      if (event.type === "pointerdown") { flying = false; hold = 0; moved = true; }
      if (event.type === "action") {
        hold = 10000;
        moved = true;
        if (event.actionId === "orbits") orbits.visible = !orbits.visible;
        if (event.actionId === "pause") moving = !moving;
        if (event.actionId === "next") { focus = (focus + 1) % planets.length; flying = true; }
        if (event.actionId === "all") { focus = -1; flying = true; }
      }
      draw(0);
    },
    frame({ dtMs }) { draw(dtMs); },
    snapshot() { return { state }; },
    dispose() { controls.dispose(); renderer.dispose(); }
  };
}
