// The Earth: day map with sunlight, city lights on the night side, a cloud shell, and our time zone.
export async function createScene({ THREE, addons, canvas, input, bindTexture, state, viewport }) {
  const renderer = new THREE.WebGLRenderer({ canvas, antialias: true });
  const scene = new THREE.Scene();
  scene.background = new THREE.Color(0x02040a);
  const camera = new THREE.PerspectiveCamera(40, viewport.width / viewport.height, 0.1, 100);
  scene.add(camera, new THREE.AmbientLight(0xffffff, 0.12));
  // The sun light moves with the camera: in front for the day side, behind the Earth for the night side.
  const sun = new THREE.DirectionalLight(0xffffff, 2.8);
  camera.add(sun);
  const controls = new addons.OrbitControls(camera, input);
  controls.enablePan = false;
  controls.enableDamping = true;
  controls.minDistance = 1.5;
  controls.maxDistance = 8;
  controls.autoRotateSpeed = 0.7;

  const earth = new THREE.Mesh(new THREE.SphereGeometry(1, 72, 48), new THREE.MeshStandardMaterial({ roughness: 0.9, metalness: 0 }));
  const lights = new THREE.Mesh(new THREE.SphereGeometry(1.003, 72, 48),
    new THREE.MeshBasicMaterial({ transparent: true, blending: THREE.AdditiveBlending, depthWrite: false }));
  const clouds = new THREE.Mesh(new THREE.SphereGeometry(1.015, 72, 48),
    new THREE.MeshLambertMaterial({ transparent: true, blending: THREE.AdditiveBlending, depthWrite: false }));
  scene.add(earth, lights, clouds);
  await bindTexture("day", earth);
  await bindTexture("night", lights);
  await bindTexture("clouds", clouds);

  // The point of a latitude and a longitude in degrees on a sphere of three.js, whose map has longitude 0 at its middle.
  const point = (lat, lon, length) => {
    const a = (lat * Math.PI) / 180, b = (lon * Math.PI) / 180;
    return new THREE.Vector3(Math.cos(a) * Math.cos(b), Math.sin(a), -Math.cos(a) * Math.sin(b)).multiplyScalar(length);
  };
  // Our time zone: its middle longitude from the clock of the device, as a line from pole to pole.
  const home = -new Date().getTimezoneOffset() / 4;
  const meridian = [];
  for (let lat = -78; lat <= 78; lat += 6) meridian.push(point(lat, home, 1.02));
  const zone = new THREE.Mesh(new THREE.TubeGeometry(new THREE.CatmullRomCurve3(meridian), 64, 0.012, 8, false),
    new THREE.MeshBasicMaterial({ color: 0xffc93c }));
  zone.visible = false;
  scene.add(zone);

  let night = false, goal = null, hold = 0;
  const view = new THREE.Spherical();
  const light = () => {
    if (night) sun.position.set(-0.8, 0.3, -6);
    else sun.position.set(2, 1.2, 3);
  };
  const fly = (lat, lon) => {
    goal = new THREE.Spherical().setFromVector3(point(lat, lon, camera.position.length()));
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
    clouds.rotation.y += dtMs * 0.00001;
    renderer.render(scene, camera);
  };

  camera.position.copy(point(20, 15, 4));
  light();
  lights.visible = false;
  size(viewport.width, viewport.height);
  draw(0);
  return {
    event(event) {
      if (event.type === "viewport") size(event.width, event.height);
      if (event.type === "pointerdown") { goal = null; hold = 0; }
      if (event.type === "action") {
        hold = 10000;
        if (event.actionId === "night") {
          night = !night;
          lights.visible = night;
          light();
        }
        if (event.actionId === "clouds") clouds.visible = !clouds.visible;
        if (event.actionId === "home") {
          zone.visible = true;
          fly(30, home);
        }
      }
      draw(0);
    },
    frame({ dtMs }) { draw(dtMs); },
    snapshot() { return { state }; },
    dispose() { controls.dispose(); renderer.dispose(); }
  };
}
