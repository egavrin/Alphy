// The Moon: one lit sphere that turns to its near side (to the Earth) or its far side.
export async function createScene({ THREE, addons, canvas, input, bindTexture, state, viewport }) {
  const renderer = new THREE.WebGLRenderer({ canvas, antialias: true });
  const scene = new THREE.Scene();
  scene.background = new THREE.Color(0x03050b);
  const camera = new THREE.PerspectiveCamera(40, viewport.width / viewport.height, 0.1, 100);
  scene.add(camera, new THREE.AmbientLight(0xffffff, 0.18));
  const sun = new THREE.DirectionalLight(0xffffff, 2.6);
  sun.position.set(1.5, 1, 3);
  camera.add(sun);
  const controls = new addons.OrbitControls(camera, input);
  controls.enablePan = false;
  controls.enableDamping = true;
  controls.minDistance = 1.5;
  controls.maxDistance = 8;
  controls.autoRotateSpeed = 0.6;

  const moon = new THREE.Mesh(new THREE.SphereGeometry(1, 72, 48), new THREE.MeshStandardMaterial({ roughness: 1, metalness: 0 }));
  scene.add(moon);
  await bindTexture("surface", moon);

  // The direction of a latitude and a longitude in degrees: the near side has longitude 0, the middle of the map.
  const point = (lat, lon, length) => {
    const a = (lat * Math.PI) / 180, b = (lon * Math.PI) / 180;
    return new THREE.Vector3(Math.cos(a) * Math.cos(b), Math.sin(a), -Math.cos(a) * Math.sin(b)).multiplyScalar(length);
  };
  let goal = null, hold = 0;
  const view = new THREE.Spherical();
  const fly = (lon) => {
    goal = new THREE.Spherical().setFromVector3(point(8, lon, camera.position.length()));
    hold = 10000;
  };
  const size = (width, height) => {
    camera.aspect = width / height;
    camera.position.setLength(width < height ? 4.4 : 3.4);
    camera.updateProjectionMatrix();
    renderer.setSize(width, height, false);
  };
  const draw = (dtMs) => {
    if (goal) {
      view.setFromVector3(camera.position);
      const turn = ((goal.theta - view.theta + 3 * Math.PI) % (2 * Math.PI)) - Math.PI, k = Math.min(1, dtMs / 300);
      view.theta += turn * k;
      view.phi += (goal.phi - view.phi) * k;
      camera.position.setFromSpherical(view);
      if (Math.abs(turn) < 0.002 && Math.abs(goal.phi - view.phi) < 0.002) goal = null;
    }
    hold = Math.max(0, hold - dtMs);
    controls.autoRotate = !goal && hold === 0;
    controls.update(dtMs / 1000);
    renderer.render(scene, camera);
  };

  camera.position.copy(point(8, 0, 4));
  size(viewport.width, viewport.height);
  draw(0);
  return {
    event(event) {
      if (event.type === "viewport") size(event.width, event.height);
      if (event.type === "pointerdown") { goal = null; hold = 0; }
      if (event.type === "action" && event.actionId === "near") fly(0);
      if (event.type === "action" && event.actionId === "far") fly(180);
      draw(0);
    },
    frame({ dtMs }) { draw(dtMs); },
    snapshot() { return { state }; },
    dispose() { controls.dispose(); renderer.dispose(); }
  };
}
