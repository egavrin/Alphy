export async function createScene({ THREE, addons, canvas, input, bindTexture, state, viewport }) {
  const renderer = new THREE.WebGLRenderer({ canvas, antialias: true });
  const scene = new THREE.Scene();
  scene.background = new THREE.Color(0x0b1220);
  const camera = new THREE.PerspectiveCamera(40, viewport.width / viewport.height, 0.1, 50);
  camera.position.set(0, 0, 3.4);
  const controls = new addons.OrbitControls(camera, input);
  controls.enablePan = false;
  controls.minDistance = 1.6;
  controls.maxDistance = 8;
  controls.autoRotate = true;
  controls.autoRotateSpeed = 0.8;
  const globe = new THREE.Mesh(new THREE.SphereGeometry(1, 48, 32), new THREE.MeshBasicMaterial());
  scene.add(globe);
  await bindTexture("surface", globe);
  const size = (width, height) => {
    camera.aspect = width / height;
    camera.updateProjectionMatrix();
    renderer.setSize(width, height, false);
  };
  const draw = (seconds = null) => {
    controls.update(seconds);
    renderer.render(scene, camera);
  };
  size(viewport.width, viewport.height);
  draw();
  return {
    event(event) {
      if (event.type === "viewport") size(event.width, event.height);
      if (event.type === "action" && event.actionId === "tilt") globe.rotation.x = globe.rotation.x ? 0 : 0.7;
      draw();
    },
    frame({ dtMs }) { draw(dtMs / 1000); },
    snapshot() { return { state }; },
    dispose() { controls.dispose(); renderer.dispose(); }
  };
}
