// 3D Universe WebAR — shared scene engine (used by the editor and the viewer)
//
// A scene is plain JSON:
// {
//   v: 1, name, mode: 'image' | 'surface' | 'face',
//   target: { image: dataURI, mind: dataURI },          // image mode only
//   brand:  { name, color, logo },
//   objects: [{ id, type: 'model'|'shape'|'image'|'video'|'text'|'button',
//               name, src, shape, text, color, bg, url,
//               p:[x,y,z], r:[x,y,z], s:[x,y,z],
//               hover, spin, autoplay }]
// }
// Units: image mode → target image width = 1, image lies in the X-Y plane, +Z points out of the picture.
//        surface mode → metres, floor is the X-Z plane.
//        face mode → face width = 1, origin at the bridge of the nose, X-Y plane facing the camera.

import * as THREE from 'three';
import { GLTFLoader } from 'three/addons/loaders/GLTFLoader.js';

export const uid = () => Math.random().toString(36).slice(2, 9);

const gltfLoader = new GLTFLoader();
const texLoader = new THREE.TextureLoader();

export const gold = () => new THREE.MeshStandardMaterial({ color: 0xf1c65e, metalness: 1, roughness: 0.15 });
export const gem = (c = 0xdff4ff) => new THREE.MeshPhysicalMaterial({ color: c, metalness: 0, roughness: 0, transmission: 1, thickness: 0.5, ior: 2.4, envMapIntensity: 3 });

// ---------- built-in shapes (no file needed) ----------
export const SHAPES = {
  ring() {
    const g = new THREE.Group();
    g.add(new THREE.Mesh(new THREE.TorusGeometry(0.4, 0.06, 32, 96), gold()));
    const s = new THREE.Mesh(new THREE.OctahedronGeometry(0.13), gem()); s.position.y = 0.5; s.scale.y = 1.25; g.add(s);
    return g;
  },
  gem(color) { const m = new THREE.Mesh(new THREE.OctahedronGeometry(0.5), gem(color)); m.scale.y = 1.3; return m; },
  crown(color) {
    const g = new THREE.Group(), mat = gold();
    g.add(new THREE.Mesh(new THREE.CylinderGeometry(0.5, 0.5, 0.25, 48, 1, true), mat));
    for (let i = 0; i < 8; i++) {
      const a = (i / 8) * Math.PI * 2;
      const spike = new THREE.Mesh(new THREE.ConeGeometry(0.09, 0.3, 12), mat);
      spike.position.set(Math.cos(a) * 0.5, 0.27, Math.sin(a) * 0.5); g.add(spike);
      const j = new THREE.Mesh(new THREE.SphereGeometry(0.05, 16, 12), gem(color || 0xff3366));
      j.position.set(Math.cos(a) * 0.5, 0.44, Math.sin(a) * 0.5); g.add(j);
    }
    return g;
  },
  cube(color) { return new THREE.Mesh(new THREE.BoxGeometry(0.8, 0.8, 0.8), new THREE.MeshStandardMaterial({ color: color || 0x6c5ce7, roughness: 0.4 })); },
  sphere(color) { return new THREE.Mesh(new THREE.SphereGeometry(0.5, 48, 32), new THREE.MeshStandardMaterial({ color: color || 0x00b894, roughness: 0.3, metalness: 0.2 })); },
  heart(color) {
    const s = new THREE.Shape(); s.moveTo(0, -0.5);
    s.bezierCurveTo(-0.6, -0.1, -0.5, 0.45, 0, 0.2); s.bezierCurveTo(0.5, 0.45, 0.6, -0.1, 0, -0.5);
    const geo = new THREE.ExtrudeGeometry(s, { depth: 0.15, bevelEnabled: true, bevelSize: 0.04, bevelThickness: 0.04, bevelSegments: 4 });
    geo.center();
    return new THREE.Mesh(geo, new THREE.MeshStandardMaterial({ color: color || 0xe84393, roughness: 0.25, metalness: 0.3 }));
  },
};

// ---------- text / button as a texture ----------
function textCanvas(text, color = '#ffffff', bg = '') {
  const c = document.createElement('canvas'), g = c.getContext('2d');
  const font = 'bold 72px system-ui, -apple-system, Segoe UI, Roboto, sans-serif';
  g.font = font;
  const lines = String(text || ' ').split('\n');
  const w = Math.max(...lines.map((l) => g.measureText(l).width)) + (bg ? 96 : 24);
  const h = lines.length * 88 + (bg ? 56 : 16);
  c.width = Math.ceil(w); c.height = Math.ceil(h);
  g.font = font; g.textAlign = 'center'; g.textBaseline = 'middle';
  if (bg) { g.fillStyle = bg; const r = Math.min(h / 2, 60); g.beginPath(); g.roundRect(0, 0, c.width, c.height, r); g.fill(); }
  g.fillStyle = color;
  lines.forEach((l, i) => g.fillText(l, c.width / 2, (bg ? 28 : 8) + 44 + i * 88));
  return c;
}

function plane(tex, w, h) {
  tex.colorSpace = THREE.SRGBColorSpace;
  const m = new THREE.Mesh(new THREE.PlaneGeometry(w, h), new THREE.MeshBasicMaterial({ map: tex, transparent: true, side: THREE.DoubleSide }));
  return m;
}

// normalise any model so its biggest side = 1 and it is centred
function fit(o) {
  const box = new THREE.Box3().setFromObject(o);
  const size = box.getSize(new THREE.Vector3()), k = 1 / (Math.max(size.x, size.y, size.z) || 1);
  o.position.sub(box.getCenter(new THREE.Vector3()).multiplyScalar(k)); o.scale.setScalar(k);
  const w = new THREE.Group(); w.add(o); return w;
}

// ---------- build one object ----------
// returns { root, inner, data, mixer, actions, video, clickable }
export async function buildObject(o) {
  let content, mixer = null, actions = [], video = null;
  try {
    switch (o.type) {
      case 'model': {
        const gltf = await gltfLoader.loadAsync(o.src);
        content = fit(gltf.scene);
        if (gltf.animations.length) { mixer = new THREE.AnimationMixer(gltf.scene); actions = gltf.animations.map((c) => mixer.clipAction(c)); }
        break;
      }
      case 'shape': content = (SHAPES[o.shape] || SHAPES.cube)(o.color); break;
      case 'image': {
        const t = await texLoader.loadAsync(o.src);
        const a = t.image.height / t.image.width; content = plane(t, 1, a); break;
      }
      case 'video': {
        video = document.createElement('video');
        Object.assign(video, { src: o.src, loop: true, muted: true, playsInline: true, crossOrigin: 'anonymous' });
        video.setAttribute('playsinline', '');
        await new Promise((res) => { video.onloadedmetadata = res; video.onerror = res; setTimeout(res, 4000); });
        const a = (video.videoHeight || 9) / (video.videoWidth || 16);
        content = plane(new THREE.VideoTexture(video), 1, a); break;
      }
      case 'text':
      case 'button': {
        const c = textCanvas(o.text, o.color || '#ffffff', o.type === 'button' ? (o.bg || '#6c5ce7') : '');
        content = plane(new THREE.CanvasTexture(c), 1, c.height / c.width); break;
      }
      default: content = SHAPES.cube();
    }
  } catch (e) {
    console.warn('Could not build', o, e);
    content = SHAPES.cube('#ff5555');
  }
  const inner = new THREE.Group(); inner.add(content);
  const root = new THREE.Group(); root.add(inner);
  root.name = o.id;
  applyTransform(root, o);
  root.userData = { id: o.id };
  return { root, inner, data: o, mixer, actions, video, clickable: !!o.url };
}

export function applyTransform(root, o) {
  root.position.fromArray(o.p || [0, 0, 0]);
  root.rotation.fromArray([...(o.r || [0, 0, 0]), 'XYZ']);
  root.scale.fromArray(o.s || [1, 1, 1]);
}
export function readTransform(root, o) {
  o.p = root.position.toArray().map((v) => +v.toFixed(4));
  o.r = [root.rotation.x, root.rotation.y, root.rotation.z].map((v) => +v.toFixed(4));
  o.s = root.scale.toArray().map((v) => +v.toFixed(4));
}

// ---------- build a whole scene ----------
export async function buildScene(scene, parent) {
  const items = [];
  for (const o of scene.objects || []) { const it = await buildObject(o); parent.add(it.root); items.push(it); }
  return items;
}

// play = start videos + model animations (called when the target is found)
export function play(items) {
  for (const it of items) {
    it.t0 = performance.now();
    if (it.data.autoplay !== false) { it.actions.forEach((a) => { a.reset(); a.play(); }); it.video?.play().catch(() => {}); }
  }
}
export function stop(items) { for (const it of items) { it.actions.forEach((a) => a.stop()); it.video?.pause(); } }

// call every frame
export function animate(items, dt) {
  const now = performance.now();
  for (const it of items) {
    const t = (now - (it.t0 || 0)) / 1000;
    it.inner.position.y = it.data.hover ? Math.sin(t * 2.2) * 0.06 : 0;
    if (it.data.spin) it.inner.rotation.y += dt * 0.9;
    // pop-in during the first 0.5 s after play()
    const k = it.t0 ? Math.min(1, t / 0.5) : 1;
    it.inner.scale.setScalar(it.data.pop === false ? 1 : 1 - Math.pow(1 - k, 3) + Math.sin(k * Math.PI) * 0.12);
    it.mixer?.update(dt);
  }
}

// tap handling: returns the url of the tapped object (if any)
const ray = new THREE.Raycaster();
export function tapped(items, camera, ndcX, ndcY) {
  ray.setFromCamera(new THREE.Vector2(ndcX, ndcY), camera);
  const hits = ray.intersectObjects(items.filter((i) => i.data.url).map((i) => i.root), true);
  if (!hits.length) return null;
  let o = hits[0].object; while (o && !o.userData.id) o = o.parent;
  return items.find((i) => i.data.id === o?.userData.id)?.data.url || null;
}

export async function loadSceneFile(url) {
  const r = await fetch(url); if (!r.ok) throw new Error('Scene file not found: ' + url);
  return r.json();
}

// read a File as a data: URI (so everything lives inside one scene file)
export const fileToDataURI = (f) => new Promise((res, rej) => { const r = new FileReader(); r.onload = () => res(r.result); r.onerror = rej; r.readAsDataURL(f); });
