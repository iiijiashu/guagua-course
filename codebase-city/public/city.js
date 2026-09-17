'use strict';
/**
 * Codebase City - frontend.
 * Renders a real git-repository analysis (served by server.js) as a living
 * 3D city. Three.js r160 (vendored), no other dependencies.
 */
import * as THREE from './vendor/three.module.min.js';

const $ = (s) => document.querySelector(s);

const LANG_COLOR = {
  kotlin: '#a97bff', java: '#e76f00', javascript: '#f7df1e', typescript: '#3178c6',
  python: '#4b8bbe', go: '#00add8', rust: '#dea584', c: '#9aa0a6', cpp: '#f34b7d',
  csharp: '#3ac569', ruby: '#cc342d', php: '#8993be', swift: '#f05138',
  scala: '#dc322f', shell: '#89e051',
};
const LANG_LABEL = {
  kotlin: 'Kotlin', java: 'Java', javascript: 'JavaScript', typescript: 'TypeScript',
  python: 'Python', go: 'Go', rust: 'Rust', c: 'C', cpp: 'C++', csharp: 'C#',
  ruby: 'Ruby', php: 'PHP', swift: 'Swift', scala: 'Scala', shell: 'Shell',
};

const COLOR_BG = 0x0a0e1a;
const COLOR_ROAD = 0x2fa8d8;
const COLOR_TANGLE = 0xff3b5c;
const COLOR_CAR = 0xffd166;

function heightFor(loc) { return Math.min(30, 1.1 + 2.4 * Math.log2(1 + loc / 6)); }
function footprintFor(loc) { return 1.8 + Math.min(2.6, Math.sqrt(loc) / 9); }
function fmtInt(n) { return n == null ? '—' : n.toLocaleString('en-US'); }
function fmtLoc(n) { return n >= 10000 ? (n / 1000).toFixed(1) + 'k' : fmtInt(n); }
function fmtDate(iso) {
  if (!iso) return '—';
  const d = new Date(iso);
  if (isNaN(d)) return iso;
  return d.toISOString().slice(0, 10);
}
function daysBetween(isoA, isoB) { return (new Date(isoB) - new Date(isoA)) / 86400000; }
function hash01(str, salt = 0) {
  let h = 2166136261 ^ salt;
  for (let i = 0; i < str.length; i++) { h ^= str.charCodeAt(i); h = Math.imul(h, 16777619); }
  return ((h >>> 0) % 10000) / 10000;
}

/* ==========================================================================
   Orbit camera (lightweight, damped)
   ========================================================================== */
class OrbitLite {
  constructor(camera, dom) {
    this.camera = camera;
    this.dom = dom;
    this.target = new THREE.Vector3(0, 0, 0);
    this.spherical = new THREE.Spherical(90, 1.05, 0.65);
    this.velTheta = 0; this.velPhi = 0;
    this.targetRadius = 90;
    this.flyTarget = null; this.flyRadius = null;
    this.autoOrbit = true;
    this.lastInteraction = 0;
    this.enabled = true;

    let dragging = false;
    let panning = false;
    let px = 0, py = 0;
    dom.addEventListener('pointerdown', (e) => {
      if (!this.enabled) return;
      if (e.button === 2 || e.shiftKey) panning = true; else dragging = true;
      px = e.clientX; py = e.clientY;
      dom.classList.add('grabbing');
      this.lastInteraction = performance.now();
    });
    window.addEventListener('pointerup', () => { dragging = panning = false; dom.classList.remove('grabbing'); });
    window.addEventListener('pointermove', (e) => {
      if (dragging) {
        this.velTheta = -(e.clientX - px) * 0.005;
        this.velPhi = -(e.clientY - py) * 0.004;
        this.spherical.theta += this.velTheta;
        this.spherical.phi = OrbitLite.clampPhi(this.spherical.phi + this.velPhi);
        px = e.clientX; py = e.clientY;
        this.lastInteraction = performance.now();
      } else if (panning) {
        const scale = this.spherical.radius * 0.0016;
        const right = new THREE.Vector3().setFromSphericalCoords(1, Math.PI / 2, this.spherical.theta + Math.PI / 2);
        const fwd = new THREE.Vector3().setFromSphericalCoords(1, Math.PI / 2, this.spherical.theta).negate();
        const d = new THREE.Vector3()
          .addScaledVector(right, -(e.clientX - px) * scale)
          .addScaledVector(fwd, -(e.clientY - py) * scale);
        this.target.add(d);
        this.flyTarget = null;
        px = e.clientX; py = e.clientY;
        this.lastInteraction = performance.now();
      }
    });
    dom.addEventListener('wheel', (e) => {
      e.preventDefault();
      this.targetRadius = THREE.MathUtils.clamp(this.targetRadius * (1 + Math.sign(e.deltaY) * 0.12), 18, 420);
      this.lastInteraction = performance.now();
    }, { passive: false });
    dom.addEventListener('contextmenu', (e) => e.preventDefault());
  }
  static clampPhi(p) { return THREE.MathUtils.clamp(p, 0.12, Math.PI / 2 - 0.06); }
  flyTo(target, radius) {
    this.flyTarget = target.clone();
    this.flyRadius = radius;
    this.lastInteraction = performance.now();
  }
  reset(home) {
    this.target.copy(home.target);
    this.spherical.radius = home.radius;
    this.spherical.phi = home.phi;
    this.spherical.theta = home.theta;
    this.targetRadius = home.radius;
    this.flyTarget = null;
  }
  update(dt, t) {
    if (this.autoOrbit && performance.now() - this.lastInteraction > 6000) {
      this.spherical.theta += dt * 0.035;
    }
    if (this.flyTarget) {
      this.target.lerp(this.flyTarget, Math.min(1, dt * 4));
      if (this.target.distanceTo(this.flyTarget) < 0.05) this.flyTarget = null;
    }
    if (this.flyRadius != null) {
      this.spherical.radius += (this.flyRadius - this.spherical.radius) * Math.min(1, dt * 4);
      this.targetRadius = this.spherical.radius;
      if (Math.abs(this.flyRadius - this.spherical.radius) < 0.05) this.flyRadius = null;
    } else {
      this.spherical.radius += (this.targetRadius - this.spherical.radius) * Math.min(1, dt * 6);
    }
    const s = this.spherical;
    this.camera.position.setFromSphericalCoords(s.radius, s.phi, s.theta).add(this.target);
    this.camera.lookAt(this.target);
  }
}

/* ==========================================================================
   Layout: folders -> districts, files -> plots (stable across all frames)
   ========================================================================== */
function computeLayout(analysis) {
  const allPaths = new Set();
  for (const f of analysis.frames) for (const p of f.paths) allPaths.add(p);
  const paths = [...allPaths];
  if (!paths.length) throw new Error('No source files found in this repository (supported languages: kt, java, js, ts, py, go, rs, c/cpp, cs, rb, php, swift, scala, sh).');

  // longest common directory prefix
  const split = (p) => p.split('/');
  let prefix = split(paths[0]).slice(0, -1);
  for (const p of paths) {
    const segs = split(p).slice(0, -1);
    let i = 0;
    while (i < prefix.length && i < segs.length && prefix[i] === segs[i]) i++;
    prefix = prefix.slice(0, i);
  }
  const prefixLen = prefix.length;

  // group into districts, splitting deep groups. Keys use DIRECTORY segments
  // only (never the file name), and each file's own depth is respected so a
  // shallow top-level file joins its folder's district instead of becoming
  // its own district when a global depth is raised for a deep tree.
  const groupOf = (p, depth) => {
    const dirs = split(p).slice(0, -1);
    return dirs.slice(prefixLen, prefixLen + depth).join('/') || '(root)';
  };
  let depth = 1;
  let groups = null;
  for (;;) {
    groups = new Map();
    for (const p of paths) {
      const g = groupOf(p, depth);
      if (!groups.has(g)) groups.set(g, []);
      groups.get(g).push(p);
    }
    const biggest = Math.max(...[...groups.values()].map((v) => v.length));
    if (biggest <= 55 || depth >= 8) break;
    depth++;
  }

  // district ordering: biggest by total LOC first, spiral placement
  const districts = [...groups.entries()].map(([key, files]) => {
    const locMax = new Map(files.map((p) => {
      let m = 0;
      for (const f of analysis.frames) {
        const i = f.pathIdx ? f.pathIdx.get(p) : f.paths.indexOf(p);
        if (i >= 0) m = Math.max(m, f.files[i].loc);
      }
      return [p, m];
    }));
    const totalLoc = [...locMax.values()].reduce((a, b) => a + b, 0);
    return { key, files: files.sort(), totalLoc };
  }).sort((a, b) => b.totalLoc - a.totalLoc);

  const CELL = 30;
  const cells = [];
  const ring = (r) => {
    if (r === 0) return [[0, 0]];
    const out = [];
    for (let x = -r; x <= r; x++) { out.push([x, -r]); out.push([x, r]); }
    for (let z = -r + 1; z < r; z++) { out.push([-r, z]); out.push([r, z]); }
    return out;
  };
  let ri = 0;
  while (cells.length < districts.length) { for (const c of ring(ri)) cells.push(c); ri++; }

  const pathPos = new Map();
  districts.forEach((d, i) => {
    const [cx, cz] = cells[i];
    const centerX = cx * CELL;
    const centerZ = cz * CELL;
    const n = d.files.length;
    const cols = Math.max(1, Math.ceil(Math.sqrt(n * 1.35)));
    const spacing = 5.2;
    const w = (Math.min(cols, n) - 1) * spacing;
    const rows = Math.ceil(n / cols);
    const dep = (rows - 1) * spacing;
    d.center = new THREE.Vector3(centerX, 0, centerZ);
    d.width = w + 5; d.depth = dep + 5;
    d.label = d.key.split('/').slice(-2).join('/');
    d.files.forEach((p, j) => {
      const col = j % cols;
      const row = Math.floor(j / cols);
      const x = centerX - w / 2 + col * spacing;
      const z = centerZ - dep / 2 + row * spacing;
      pathPos.set(p, { x, z, district: d });
    });
  });
  // disambiguate district labels that collide across parallel trees
  // (e.g. app/src/main/... vs app/src/test/... packages)
  {
    const seen = new Map();
    for (const d of districts) {
      const parts = d.key === '(root)' ? ['(root)'] : d.key.split('/');
      let n = Math.min(2, parts.length);
      let label = parts.slice(-n).join('/');
      while (seen.has(label) && n < parts.length) {
        n++;
        const tail = parts.slice(-2).join('/');
        label = n < parts.length ? `${parts[parts.length - n]}…/${tail}` : parts.join('/');
      }
      seen.set(label, true);
      d.label = label;
    }
  }
  return { districts, pathPos, prefixLen, prefix: prefix.join('/') };
}

/* ==========================================================================
   Window textures (3 density levels for complexity)
   ========================================================================== */
function makeWindowTexture(cellsPerSide) {
  const size = 64;
  const cell = size / cellsPerSide;
  const canvas = document.createElement('canvas');
  canvas.width = canvas.height = size;
  const ctx = canvas.getContext('2d');
  ctx.fillStyle = '#000';
  ctx.fillRect(0, 0, size, size);
  for (let y = 0; y < cellsPerSide; y++) {
    for (let x = 0; x < cellsPerSide; x++) {
      const lit = hash01(`${x},${y},${cellsPerSide}`) < 0.55;
      ctx.fillStyle = lit ? '#ffffff' : '#151515';
      const pad = cell * 0.25;
      ctx.fillRect(x * cell + pad, y * cell + pad, cell - pad * 2, cell - pad * 2);
    }
  }
  const tex = new THREE.CanvasTexture(canvas);
  tex.wrapS = tex.wrapT = THREE.RepeatWrapping;
  tex.colorSpace = THREE.SRGBColorSpace;
  return tex;
}

function makeLabelSprite(text, color = '#9fd8ff', scale = 3.0) {
  const canvas = document.createElement('canvas');
  const ctx = canvas.getContext('2d');
  const font = '600 40px ui-monospace, Consolas, monospace';
  ctx.font = font;
  const w = Math.ceil(ctx.measureText(text).width) + 28;
  canvas.width = w; canvas.height = 60;
  ctx.font = font;
  ctx.fillStyle = 'rgba(9,13,26,0.66)';
  ctx.beginPath();
  const r = 12;
  ctx.roundRect(0, 0, w, 60, r);
  ctx.fill();
  ctx.strokeStyle = 'rgba(90,200,250,0.35)';
  ctx.stroke();
  ctx.fillStyle = color;
  ctx.shadowColor = color; ctx.shadowBlur = 8;
  ctx.fillText(text, 14, 42);
  const tex = new THREE.CanvasTexture(canvas);
  tex.colorSpace = THREE.SRGBColorSpace;
  const mat = new THREE.SpriteMaterial({ map: tex, transparent: true, depthTest: false });
  const sprite = new THREE.Sprite(mat);
  sprite.scale.set((w / 60) * scale, scale, 1);
  sprite.userData.baseW = (w / 60) * scale;
  sprite.userData.baseH = scale;
  sprite.renderOrder = 20;
  return sprite;
}

/* ==========================================================================
   City
   ========================================================================== */
class City {
  constructor(scene, analysis, layout) {
    this.scene = scene;
    this.analysis = analysis;
    this.layout = layout;
    this.frameIdx = -1;
    this.frame = null;
    this.time = 0;

    this.buildingGeo = new THREE.BoxGeometry(1, 1, 1);
    this.buildingGeo.translate(0, 0.5, 0);
    this.roofMat = new THREE.MeshStandardMaterial({ color: 0x11141d, roughness: 0.9 });

    this.texSparse = makeWindowTexture(4);
    this.texMedium = makeWindowTexture(6);
    this.texDense = makeWindowTexture(9);

    this.buildings = new Map(); // path -> record
    this.meshList = [];
    this.edges = new Map();     // "a|b" -> {line, curvePts, circular, key}
    this.edgeGroup = new THREE.Group();
    this.tangleGroup = new THREE.Group();
    scene.add(this.edgeGroup, this.tangleGroup);

    // pooled shared geometry for cars / trees / beacons
    this.carGeo = new THREE.BoxGeometry(0.34, 0.16, 0.7);
    this.carMat = new THREE.MeshStandardMaterial({ color: COLOR_CAR, emissive: COLOR_CAR, emissiveIntensity: 1.6 });
    this.treeGeo = new THREE.ConeGeometry(0.55, 1.7, 6);
    this.treeMat = new THREE.MeshStandardMaterial({ color: 0x2ecc71, roughness: 0.8, emissive: 0x0a3d1f, emissiveIntensity: 0.5 });
    this.bushGeo = new THREE.SphereGeometry(0.45, 6, 5);
    this.bushMat = new THREE.MeshStandardMaterial({ color: 0x52be80, roughness: 0.85 });

    this._initBuildings();
    this._initDistrictDecor();
    this._initVeg();
    this._initCars();
    this._initAccessories();

    this.selected = null;
    this.outline = new THREE.LineSegments(
      new THREE.EdgesGeometry(new THREE.BoxGeometry(1.04, 1.02, 1.04)),
      new THREE.LineBasicMaterial({ color: 0xffe066, transparent: true, opacity: 0.95 })
    );
    this.outline.visible = false;
    this.outline.renderOrder = 5;
    scene.add(this.outline);
  }

  _initBuildings() {
    const group = new THREE.Group();
    this.buildingGroup = group;
    this.scene.add(group);
    for (const [path, pos] of this.layout.pathPos) {
      const lang = this._langOf(path);
      const baseColor = new THREE.Color(LANG_COLOR[lang] || '#8888aa').multiplyScalar(0.62);
      const sideMat = new THREE.MeshStandardMaterial({
        color: baseColor,
        roughness: 0.55,
        metalness: 0.18,
        emissive: new THREE.Color(0xffe2ad),
        emissiveIntensity: 0.15,
        emissiveMap: this.texMedium.clone(),
      });
      sideMat.emissiveMap.needsUpdate = true;
      const mats = [sideMat, sideMat, this.roofMat, this.roofMat, sideMat, sideMat];
      const mesh = new THREE.Mesh(this.buildingGeo, mats);
      const fp = footprintFor(120); // provisional; refined on apply
      mesh.position.set(pos.x, 0, pos.z);
      mesh.scale.set(1, 0.001, 1);
      mesh.castShadow = true;
      mesh.receiveShadow = true;
      mesh.userData.path = path;
      group.add(mesh);
      const rec = {
        path, mesh, sideMat, pos,
        curH: 0.001, targetH: 0.001, exists: false,
        fp,
        antenna: null, beacon: null, crane: null, label: null,
        markers: 0, dead: false, skyscraper: false, circular: false,
      };
      this.buildings.set(path, rec);
      this.meshList.push(mesh);
    }
  }

  _langOf(path) {
    for (let f = this.analysis.frames.length - 1; f >= 0; f--) {
      const i = this.analysis.frames[f].paths.indexOf(path);
      if (i >= 0) return this.analysis.frames[f].files[i].lang;
    }
    return 'unknown';
  }

  _initDistrictDecor() {
    const plateMat = new THREE.MeshStandardMaterial({ color: 0x141927, roughness: 0.95 });
    const borderMat = new THREE.LineBasicMaterial({ color: 0x2a3b5e, transparent: true, opacity: 0.8 });
    const labelGroup = new THREE.Group();
    this.districtLabels = labelGroup;
    for (const d of this.layout.districts) {
      const plate = new THREE.Mesh(new THREE.BoxGeometry(d.width, 0.5, d.depth), plateMat);
      plate.position.set(d.center.x, -0.26, d.center.z);
      plate.receiveShadow = true;
      this.scene.add(plate);
      const border = new THREE.LineSegments(new THREE.EdgesGeometry(new THREE.BoxGeometry(d.width + 1.2, 0.2, d.depth + 1.2)), borderMat);
      border.position.set(d.center.x, 0.02, d.center.z);
      this.scene.add(border);
      // compute label height from tallest possible building in district
      let maxH = 4;
      for (const p of d.files) {
        let m = 0;
        for (const f of this.analysis.frames) {
          const i = f.paths.indexOf(p);
          if (i >= 0) m = Math.max(m, f.files[i].loc);
        }
        maxH = Math.max(maxH, heightFor(m));
      }
      const sprite = makeLabelSprite(d.label, '#7fd4ff', 3.4);
      sprite.position.set(d.center.x, maxH + 5.5, d.center.z);
      labelGroup.add(sprite);
    }
    this.scene.add(labelGroup);
  }

  _initVeg() {
    let treeCap = 0; let bushCap = 0;
    for (const [path] of this.layout.pathPos) {
      const tests = this._maxTests(path);
      treeCap += Math.min(2 + tests, 6);
      bushCap += 4;
    }
    treeCap = Math.min(treeCap, 2400); bushCap = Math.min(bushCap, 2400);
    this.trees = new THREE.InstancedMesh(this.treeGeo, this.treeMat, Math.max(treeCap, 1));
    this.bushes = new THREE.InstancedMesh(this.bushGeo, this.bushMat, Math.max(bushCap, 1));
    this.trees.instanceMatrix.setUsage(THREE.DynamicDrawUsage);
    this.bushes.instanceMatrix.setUsage(THREE.DynamicDrawUsage);
    this.trees.count = 0; this.bushes.count = 0;
    this.trees.castShadow = true;
    this.scene.add(this.trees, this.bushes);
  }

  _maxTests(path) {
    let m = 0;
    for (const f of this.analysis.frames) {
      const i = f.paths.indexOf(path);
      if (i >= 0) m = Math.max(m, f.files[i].tests.length);
    }
    return m;
  }

  _initCars() {
    this.carMesh = new THREE.InstancedMesh(this.carGeo, this.carMat, 600);
    this.carMesh.instanceMatrix.setUsage(THREE.DynamicDrawUsage);
    this.carMesh.count = 0;
    this.carMesh.frustumCulled = false;
    this.cars = [];
    this.scene.add(this.carMesh);
  }

  _initAccessories() {
    this.beaconGeo = new THREE.SphereGeometry(0.34, 8, 6);
    this.beaconMat = new THREE.MeshStandardMaterial({ color: 0xff9f43, emissive: 0xff9f43, emissiveIntensity: 2.2 });
    this.antGeo = new THREE.CylinderGeometry(0.07, 0.11, 4.2, 5);
    this.antMat = new THREE.MeshStandardMaterial({ color: 0x8892a6, roughness: 0.4, metalness: 0.7 });
    this.redGeo = new THREE.SphereGeometry(0.26, 8, 6);
    this.redMat = new THREE.MeshStandardMaterial({ color: 0xff4d4d, emissive: 0xff4d4d, emissiveIntensity: 2.5 });
    // crane parts
    this.craneMastGeo = new THREE.BoxGeometry(0.18, 5.2, 0.18);
    this.craneJibGeo = new THREE.BoxGeometry(3.6, 0.14, 0.14);
    this.craneMat = new THREE.MeshStandardMaterial({ color: 0xff9f43, roughness: 0.5, emissive: 0x341a05, emissiveIntensity: 0.8 });
    this.accessories = [];
    for (const rec of this.buildings.values()) {
      const beacon = new THREE.Mesh(this.beaconGeo, this.beaconMat.clone());
      beacon.visible = false;
      this.scene.add(beacon);
      const antenna = new THREE.Mesh(this.antGeo, this.antMat);
      antenna.visible = false;
      const red = new THREE.Mesh(this.redGeo, this.redMat.clone());
      red.visible = false;
      this.scene.add(antenna, red);
      const crane = new THREE.Group();
      const mast = new THREE.Mesh(this.craneMastGeo, this.craneMat);
      mast.position.y = 2.6;
      const jibPivot = new THREE.Group();
      jibPivot.position.y = 5.2;
      const jib = new THREE.Mesh(this.craneJibGeo, this.craneMat);
      jib.position.x = 1.4;
      const counter = new THREE.Mesh(new THREE.BoxGeometry(1.0, 0.16, 0.16), this.craneMat);
      counter.position.x = -0.7;
      jibPivot.add(jib, counter);
      crane.add(mast, jibPivot);
      crane.visible = false;
      crane.userData.pivot = jibPivot;
      this.scene.add(crane);
      rec.beacon = beacon; rec.antenna = antenna; rec.redBeacon = red; rec.crane = crane;
      this.accessories.push(rec);
    }
  }

  /* ---------- frame application ---------- */
  applyFrame(idx) {
    if (idx === this.frameIdx) return;
    this.frameIdx = idx;
    const frame = this.analysis.frames[idx];
    this.frame = frame;
    const frameDate = frame.date;
    const inFrame = new Map();
    frame.paths.forEach((p, i) => inFrame.set(p, i));

    for (const [path, rec] of this.buildings) {
      const i = inFrame.get(path);
      if (i === undefined) {
        rec.exists = false;
        rec.targetH = 0.001;
        rec.beacon.visible = false; rec.antenna.visible = false;
        rec.redBeacon.visible = false; rec.crane.visible = false;
        if (rec.label) rec.label.visible = false;
        continue;
      }
      const f = frame.files[i];
      rec.exists = true;
      rec.targetH = heightFor(f.loc);
      rec.fp = footprintFor(f.loc);
      rec.markers = f.mark.TODO + f.mark.FIXME + f.mark.HACK + f.mark.XXX + f.mark.BUG;
      rec.dead = f.dead; rec.skyscraper = f.skyscraper; rec.circular = f.circular;
      rec.testCount = f.tests.length;
      rec.coverage = f.coverage;

      // material: language color, density via texture, windows via recency
      const langColor = new THREE.Color(LANG_COLOR[f.lang] || '#8a93a8');
      let bodyColor = langColor.clone().multiplyScalar(0.6);
      if (rec.dead) bodyColor = new THREE.Color(0x3a3f4a);
      rec.sideMat.color.copy(bodyColor);
      const density = f.loc > 0 ? f.cx / Math.max(1, f.loc * 0.06) : 0; // branch density
      const tier = density > 0.35 ? 'dense' : density > 0.18 ? 'med' : 'sparse';
      if (rec._tier !== tier) {
        rec._tier = tier;
        rec.sideMat.emissiveMap = tier === 'dense' ? this.texDense : tier === 'med' ? this.texMedium : this.texSparse;
        rec.sideMat.needsUpdate = true;
      }
      const days = daysBetween(f.lastMod, frameDate);
      let glow = days <= 7 ? 1.35 : days <= 30 ? 0.8 : days <= 120 ? 0.45 : 0.16;
      if (rec.dead) glow = 0.04;
      rec.glow = glow;

      // window repeat follows size (updated while height animates)
      this._updateWindowRepeat(rec, Math.max(rec.curH, rec.targetH));

      // accessories
      const top = rec.targetH;
      rec.beacon.visible = rec.markers > 0;
      rec.beacon.position.set(rec.pos.x, top + 0.6, rec.pos.z);
      rec.crane.visible = rec.markers >= 3;
      rec.crane.position.set(rec.pos.x + 1.6, top, rec.pos.z + 1.6);
      rec.antenna.visible = rec.skyscraper;
      rec.antenna.position.set(rec.pos.x, top + 2.1, rec.pos.z);
      rec.redBeacon.visible = rec.skyscraper;
      rec.redBeacon.position.set(rec.pos.x, top + 4.3, rec.pos.z);
      rec.lean = rec.dead ? (hash01(path, 7) - 0.5) * 0.06 : 0;
    }

    this._rebuildEdges(frame);
    this._updateEdgeGeometry();
    this._rebuildVegetation(frame);
    this._rebuildCars(frame);
    if (this.selected && !inFrame.has(this.selected)) this.select(null);
  }

  _updateWindowRepeat(rec, h) {
    const tex = rec.sideMat.emissiveMap;
    if (!tex) return;
    tex.repeat.set(Math.max(1, Math.round(rec.fp / 1.5)), Math.max(1, Math.round(h / 1.7)));
  }

  _curveFor(a, b) {
    const ra = this.buildings.get(a); const rb = this.buildings.get(b);
    if (!ra || !rb) return null;
    const pa = new THREE.Vector3(ra.pos.x, Math.max(ra.curH, ra.targetH) + 0.5, ra.pos.z);
    const pb = new THREE.Vector3(rb.pos.x, Math.max(rb.curH, rb.targetH) + 0.5, rb.pos.z);
    const dist = pa.distanceTo(pb);
    const mid = pa.clone().add(pb).multiplyScalar(0.5);
    mid.y += Math.max(2.5, dist * 0.22);
    return new THREE.QuadraticBezierCurve3(pa, mid, pb);
  }

  _rebuildEdges(frame) {
    const wanted = new Set();
    const circularSet = new Set();
    frame.edges.forEach(([a, b, circ]) => {
      const pa = frame.paths[a]; const pb = frame.paths[b];
      const key = `${pa}|${pb}`;
      wanted.add(key);
      if (circ) circularSet.add(key);
    });
    // remove stale
    for (const [key, e] of this.edges) {
      if (!wanted.has(key)) {
        e.line.visible = false;
      }
    }
    for (const key of wanted) {
      let e = this.edges.get(key);
      const [pa, pb] = key.split('|');
      const circular = circularSet.has(key);
      if (!e) {
        const geo = new THREE.BufferGeometry();
        geo.setAttribute('position', new THREE.BufferAttribute(new Float32Array(25 * 3), 3));
        const mat = new THREE.LineBasicMaterial({ color: COLOR_ROAD, transparent: true, opacity: 0.28 });
        const line = new THREE.Line(geo, mat);
        line.frustumCulled = false;
        this.edgeGroup.add(line);
        e = { line, key, circular: false };
        this.edges.set(key, e);
      }
      e.circular = circular;
      e.line.material.color.setHex(circular ? COLOR_TANGLE : COLOR_ROAD);
      e.line.material.opacity = circular ? 0.85 : 0.22;
      e.line.visible = true;
    }
  }

  _updateEdgeGeometry() {
    const frame = this.frame;
    if (!frame) return;
    const wCommits = (i) => frame.files[i].commits;
    frame.edges.forEach(([a, b, circ]) => {
      const e = this.edges.get(`${frame.paths[a]}|${frame.paths[b]}`);
      if (!e || !e.line.visible) return;
      const curve = this._curveFor(frame.paths[a], frame.paths[b]);
      if (!curve) return;
      const pos = e.line.geometry.attributes.position;
      const pts = curve.getPoints(24);
      for (let i = 0; i < pts.length; i++) pos.setXYZ(i, pts[i].x, pts[i].y, pts[i].z);
      pos.needsUpdate = true;
      if (!e.circular) {
        const weight = Math.min(60, wCommits(a) + wCommits(b));
        e.line.material.opacity = 0.16 + (weight / 60) * 0.5;
      }
      e.curve = curve;
    });
    this.edgesDirty = false;
  }

  _rebuildVegetation(frame) {
    const dummy = new THREE.Object3D();
    let ti = 0; let bi = 0;
    frame.paths.forEach((p, i) => {
      const f = frame.files[i];
      if (f.isTest) return;
      const rec = this.buildings.get(p);
      if (!rec || !rec.exists) return;
      let trees = f.tests.length > 0 ? Math.min(1 + f.tests.length, 6) : 0;
      if (f.coverage !== undefined) trees = Math.max(f.coverage > 0 ? 1 : 0, Math.round((f.coverage / 100) * 6));
      if (trees <= 0) return;
      const r = rec.fp + 0.9;
      for (let k = 0; k < trees && ti < this.trees.instanceMatrix.count; k++) {
        const ang = hash01(p, k * 31 + 3) * Math.PI * 2;
        const rad = r + hash01(p, k * 77 + 11) * 1.1;
        const s = 0.7 + hash01(p, k * 13 + 5) * 0.7;
        dummy.position.set(rec.pos.x + Math.cos(ang) * rad, 0, rec.pos.z + Math.sin(ang) * rad);
        dummy.rotation.set(0, ang, 0);
        dummy.scale.set(s, s, s);
        dummy.updateMatrix();
        this.trees.setMatrixAt(ti++, dummy.matrix);
      }
      for (let k = 0; k < 2 && f.tests.length > 0 && bi < this.bushes.instanceMatrix.count; k++) {
        const ang = hash01(p, k * 53 + 9) * Math.PI * 2;
        const rad = rec.fp + 0.6;
        const s = 0.6 + hash01(p, k * 29 + 2) * 0.5;
        dummy.position.set(rec.pos.x + Math.cos(ang) * rad, 0.3 * s, rec.pos.z + Math.sin(ang) * rad);
        dummy.scale.set(s, s * 0.8, s);
        dummy.updateMatrix();
        this.bushes.setMatrixAt(bi++, dummy.matrix);
      }
    });
    this.trees.count = ti;
    this.bushes.count = bi;
    this.trees.instanceMatrix.needsUpdate = true;
    this.bushes.instanceMatrix.needsUpdate = true;
  }

  _rebuildCars(frame) {
    this.cars = [];
    if (!$('#chk-traffic').checked) { this.carMesh.count = 0; return; }
    const perEdge = [];
    frame.edges.forEach(([a, b, circ]) => {
      const w = Math.min(60, frame.files[a].commits + frame.files[b].commits);
      let n = circ ? 3 : w > 40 ? 5 : w > 20 ? 4 : w > 8 ? 3 : w > 2 ? 2 : w > 0 ? 1 : 0;
      perEdge.push([frame.paths[a], frame.paths[b], n]);
    });
    const dummy = new THREE.Object3D();
    let ci = 0;
    for (const [pa, pb, n] of perEdge) {
      const e = this.edges.get(`${pa}|${pb}`);
      if (!e || !e.curve) continue;
      for (let k = 0; k < n && ci < 600; k++) {
        this.cars.push({
          curve: e.curve,
          t: hash01(pa + pb, k * 17 + 1),
          speed: 0.09 + hash01(pa + pb, k * 23 + 6) * 0.07,
          dir: hash01(pa, k) > 0.5 ? 1 : -1,
        });
        ci++;
      }
    }
    this.carMesh.count = ci;
    // initial placement
    for (let i = 0; i < this.cars.length; i++) {
      const car = this.cars[i];
      car.curve.getPoint(((car.t % 1) + 1) % 1, dummy.position);
      dummy.updateMatrix();
      this.carMesh.setMatrixAt(i, dummy.matrix);
    }
    this.carMesh.instanceMatrix.needsUpdate = true;
  }

  _updateCars(dt) {
    if (!this.cars.length) return;
    const dummy = new THREE.Object3D();
    for (let i = 0; i < this.cars.length; i++) {
      const car = this.cars[i];
      car.t += car.speed * dt * car.dir;
      if (car.t > 1) car.t -= 1;
      if (car.t < 0) car.t += 1;
      const p = car.curve.getPoint(car.t, dummy.position);
      const tangent = car.curve.getTangent(car.t).multiplyScalar(car.dir);
      const look = p.clone().add(tangent);
      dummy.position.copy(p);
      dummy.lookAt(look);
      dummy.updateMatrix();
      this.carMesh.setMatrixAt(i, dummy.matrix);
    }
    this.carMesh.instanceMatrix.needsUpdate = true;
  }

  /* ---------- per-tick animation ---------- */
  tick(dt) {
    this.time += dt;
    let moving = false;
    for (const rec of this.buildings.values()) {
      const target = rec.exists ? rec.targetH : 0.001;
      if (Math.abs(rec.curH - target) > 0.004) {
        rec.curH += (target - rec.curH) * Math.min(1, dt * 3.4);
        moving = true;
      } else {
        rec.curH = target;
      }
      const h = rec.curH;
      rec.mesh.visible = rec.curH > 0.02 || rec.exists;
      rec.mesh.scale.set(rec.fp, Math.max(h, 0.001), rec.fp);
      rec.mesh.position.set(rec.pos.x, 0, rec.pos.z);
      rec.mesh.rotation.z = rec.lean || 0;
      rec.sideMat.emissiveIntensity = (rec.glow ?? 0.15) * (0.92 + 0.08 * Math.sin(this.time * 2.2 + hash01(rec.path) * 20));
      if (rec.mesh.visible) this._updateWindowRepeat(rec, h);
      // pulsing construction beacon
      if (rec.beacon.visible) {
        rec.beacon.material.emissiveIntensity = 1.6 + Math.sin(this.time * 5 + hash01(rec.path) * 9) * 1.2;
      }
      if (rec.redBeacon.visible) {
        const on = Math.sin(this.time * 3.4) > 0.1;
        rec.redBeacon.material.emissiveIntensity = on ? 2.8 : 0.3;
      }
      if (rec.crane.visible) {
        rec.crane.userData.pivot.rotation.y = this.time * 0.5 + hash01(rec.path) * 6;
      }
    }
    if (moving || this.edgesDirty) this._updateEdgeGeometry();
    if ($('#chk-traffic').checked && this.cars.length) this._updateCars(dt);
    // tangle pulse
    for (const e of this.edges.values()) {
      if (e.circular && e.line.visible) {
        e.line.material.opacity = 0.45 + 0.25 * Math.sin(this.time * 3 + 1);
      }
    }
    // district labels: shrink when the camera gets close so they never
    // dominate the view
    for (const sprite of this.districtLabels.children) {
      const dist = this.scene.userData.cameraPos
        ? sprite.position.distanceTo(this.scene.userData.cameraPos)
        : 80;
      const s = THREE.MathUtils.clamp(dist / 80, 0.35, 1.15);
      sprite.scale.set(sprite.userData.baseW * s, sprite.userData.baseH * s, 1);
    }
    // selection outline follows animated height
    if (this.selected) {
      const rec = this.buildings.get(this.selected);
      if (rec && rec.mesh.visible) {
        this.outline.position.set(rec.pos.x, 0, rec.pos.z);
        this.outline.scale.set(rec.fp, Math.max(rec.curH, 0.2), rec.fp);
      }
    }
  }

  /* ---------- selection ---------- */
  select(path, fly = false) {
    this.selected = path;
    if (!path) {
      this.outline.visible = false;
      return;
    }
    const rec = this.buildings.get(path);
    if (!rec) return;
    this.outline.visible = true;
    this.outline.position.set(rec.pos.x, 0, rec.pos.z);
    this.outline.scale.set(rec.fp, Math.max(rec.curH, 0.2), rec.fp);
    if (fly) {
      const t = new THREE.Vector3(rec.pos.x, rec.curH * 0.6, rec.pos.z);
      window.__orbit.flyTo(t, Math.max(16, rec.curH * 2.6));
    }
  }

  dispose() { /* not needed for app lifecycle */ }
}

/* ==========================================================================
   Inspector panel
   ========================================================================== */
function esc(s) { return String(s).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c])); }

function chipFor(path, city) {
  const rec = city.buildings.get(path);
  const exists = rec && rec.exists;
  return `<span class="chip clickable" data-path="${esc(path)}" title="${esc(path)}${exists ? '' : ' (not present in this frame)'}">${esc(shortPath(path))}</span>`;
}
function shortPath(p) {
  const parts = p.split('/');
  return parts.length > 3 ? '…/' + parts.slice(-3).join('/') : p;
}

function fillInspector(path, city) {
  const panel = $('#inspector');
  const body = $('#insp-body');
  if (!path) { panel.classList.add('hidden'); return; }
  panel.classList.remove('hidden');
  const analysis = city.analysis;
  const frame = city.frame;
  const i = frame.paths.indexOf(path);
  const f = i >= 0 ? frame.files[i] : null;
  const lang = f ? f.lang : 'unknown';
  const purpose = analysis.purposes[path];
  const fc = analysis.fileCommits[path];
  const markTotal = f ? f.mark.TODO + f.mark.FIXME + f.mark.HACK + f.mark.XXX + f.mark.BUG : 0;

  const outDeps = [];
  const inDeps = [];
  frame.edges.forEach(([a, b, circ]) => {
    if (frame.paths[a] === path) outDeps.push([frame.paths[b], circ]);
    if (frame.paths[b] === path) inDeps.push([frame.paths[a], circ]);
  });

  const chips = [];
  chips.push(`<span class="chip lang">${esc(LANG_LABEL[lang] || lang)}</span>`);
  if (f && f.circular) chips.push('<span class="chip badge-circular" title="file participates in an import cycle">⟳ circular dep</span>');
  if (f && f.dead) chips.push('<span class="chip badge-dead" title="no incoming references found by static scan">abandoned?</span>');
  if (f && f.skyscraper) chips.push('<span class="chip badge-god" title="very large file (god file)">▲ god file</span>');
  if (f && f.isTest) chips.push('<span class="chip">test file</span>');
  if (f && f.coverage !== undefined) chips.push(`<span class="chip good" title="from ${esc(analysis.coverageMode)} report in the working tree">coverage ${f.coverage}%</span>`);

  const testChips = f && f.tests.length
    ? f.tests.map((ti) => chipFor(frame.paths[ti], city)).join('')
    : '<span class="empty">none found by name convention</span>';

  body.innerHTML = `
    <div class="insp-file">${esc(path)}</div>
    <div class="insp-chips">${chips.join('')}</div>
    ${purpose ? `<div class="insp-purpose">${esc(purpose)}<span class="src">purpose inferred from header comments / docstring</span></div>` : ''}
    <div class="insp-section"><h4>Building metrics</h4>
      <div class="insp-grid">
        <div class="insp-stat"><div class="v">${f ? fmtInt(f.loc) : '—'}</div><div class="k">lines (height)</div></div>
        <div class="insp-stat ${f && f.cx > 60 ? 'bad' : ''}"><div class="v">${f ? fmtInt(f.cx) : '—'}</div><div class="k">complexity*</div></div>
        <div class="insp-stat warm"><div class="v">${f ? fmtInt(f.commits) : '—'}</div><div class="k">commits</div></div>
        <div class="insp-stat"><div class="v">${f ? fmtDate(f.lastMod) : '—'}</div><div class="k">last edit</div></div>
        <div class="insp-stat ${markTotal ? 'bad' : ''}"><div class="v">${markTotal}</div><div class="k">TODO/FIXME</div></div>
        <div class="insp-stat ${f && f.tests.length ? 'good' : ''}"><div class="v">${f ? f.tests.length : 0}</div><div class="k">related tests</div></div>
      </div>
      <div class="insp-note">* approximate cyclomatic complexity (branching constructs), density shown via window pattern</div>
    </div>
    <div class="insp-section"><h4>Depends on (${outDeps.length})</h4>
      <div class="insp-list">${outDeps.length ? outDeps.map(([p, c]) => chipFor(p, city) + (c ? ' <span class="chip badge-circular">⟳</span>' : '')).join('') : '<span class="empty">no outgoing imports resolved</span>'}</div>
    </div>
    <div class="insp-section"><h4>Imported by (${inDeps.length})</h4>
      <div class="insp-list">${inDeps.length ? inDeps.map(([p, c]) => chipFor(p, city) + (c ? ' <span class="chip badge-circular">⟳</span>' : '')).join('') : ('<span class="empty">nothing imports this file' + (f && f.dead ? ' — dead code candidate' : '') + '</span>')}</div>
    </div>
    <div class="insp-section"><h4>Related tests (${f ? f.tests.length : 0})</h4>
      <div class="insp-list">${testChips}</div>
      <div class="insp-note">matched by file-name conventions (FooTest.kt, foo.test.js, test_foo.py…). Vegetation in the scene = these test files; ${analysis.coverageMode === 'heuristic' ? 'no lcov/jacoco report found in the repo' : `line coverage from ${esc(analysis.coverageMode)} report scales the plants`}.</div>
    </div>
    <div class="insp-section"><h4>Commit history ${fc ? `(${fc.commits} commits)` : ''}</h4>
      ${fc ? fc.list.slice(0, 8).map((c) => `
        <div class="commit-row">
          <div class="cs">${esc(c.sha)} · ${esc(fmtDate(c.date))}</div>
          <div class="cm">${esc(c.subject)}</div>
          <div class="ca">${esc(c.author)}</div>
        </div>`).join('')
      : '<span class="empty">no commit history at this point in time</span>'}
      ${fc && frame.isWorktree === false && !frame.isHead ? '<div class="insp-note">history shown as of HEAD (current analysis)</div>' : ''}
    </div>
  `;
  body.querySelectorAll('.chip.clickable').forEach((el) => {
    el.addEventListener('click', () => {
      const target = el.getAttribute('data-path');
      if (city.buildings.has(target)) { selectFile(target, city, true); }
    });
  });
}

function selectFile(path, city, fly = false) {
  city.select(path, fly);
  fillInspector(path, city);
  updateHash(city);
}

/* ==========================================================================
   HUD / timeline / legend
   ========================================================================== */
function updateHud(city) {
  const a = city.analysis;
  const t = city.frame.totals;
  $('#hud-repo').textContent = `${a.repo.name} · ${a.repo.branch} · ${a.frames.length} timeline frames`;
  $('#hud-stats').innerHTML = `
    <div class="hud-stat"><div class="v">${fmtInt(t.files)}</div><div class="k">buildings</div></div>
    <div class="hud-stat"><div class="v">${fmtLoc(t.loc)}</div><div class="k">lines</div></div>
    <div class="hud-stat"><div class="v">${fmtInt(t.commits)}</div><div class="k">commits</div></div>
    <div class="hud-stat"><div class="v">${t.complexity}</div><div class="k">avg cx</div></div>
    <div class="hud-stat ${t.cycles ? 'bad' : ''}"><div class="v">${t.cycles}</div><div class="k">circular</div></div>
    <div class="hud-stat ${t.dead ? 'warn' : ''}"><div class="v">${t.dead}</div><div class="k">dead</div></div>
    <div class="hud-stat ${t.construction ? 'warn' : ''}"><div class="v">${t.construction}</div><div class="k">todo sites</div></div>
    <div class="hud-stat"><div class="v">${t.tests}</div><div class="k">test files</div></div>
  `;
}

function updateTimeline(city) {
  const a = city.analysis;
  const i = city.frameIdx;
  const f = a.frames[i];
  $('#tl-date').textContent = f.isWorktree ? 'NOW · working tree (uncommitted)' : fmtDate(f.date) + (f.isHead ? ' · HEAD' : '');
  $('#tl-msg').textContent = `${f.sha.slice(0, 8)} — ${f.subject} — ${f.author}`;
  $('#tl-count').textContent = `${i + 1}/${a.frames.length}`;
  $('#tl-slider').value = i;
  drawSparkline(city);
}

function drawSparkline(city) {
  const canvas = $('#sparkline');
  const ctx = canvas.getContext('2d');
  const w = canvas.clientWidth || canvas.parentElement.clientWidth;
  canvas.width = w * (window.devicePixelRatio || 1);
  canvas.height = 34 * (window.devicePixelRatio || 1);
  ctx.scale(window.devicePixelRatio || 1, window.devicePixelRatio || 1);
  ctx.clearRect(0, 0, w, 34);
  const commits = city.analysis.commits;
  if (commits.length < 2) {
    ctx.fillStyle = '#55617a';
    ctx.font = '10px monospace';
    ctx.fillText('single-commit history', 4, 20);
    return;
  }
  const buckets = Math.min(90, Math.max(20, city.analysis.frames.length));
  const counts = new Array(buckets).fill(0);
  const t0 = new Date(commits[0].date).getTime();
  const t1 = new Date(commits[commits.length - 1].date).getTime() + 1;
  for (const c of commits) {
    const b = Math.min(buckets - 1, Math.floor(((new Date(c.date).getTime() - t0) / (t1 - t0)) * buckets));
    counts[b]++;
  }
  const max = Math.max(...counts, 1);
  const bw = w / buckets;
  for (let i = 0; i < buckets; i++) {
    const h = (counts[i] / max) * 28;
    ctx.fillStyle = i <= frameToBucket(city) ? 'rgba(55,200,255,0.75)' : 'rgba(90,110,150,0.35)';
    ctx.fillRect(i * bw + 0.5, 32 - h, Math.max(1, bw - 1), h);
  }
}
function frameToBucket(city) {
  const a = city.analysis;
  if (a.commits.length < 2) return 0;
  const frameCommitIdx = Math.min(a.commits.length - 1, city.frameIdx);
  const buckets = Math.min(90, Math.max(20, a.frames.length));
  const t0 = new Date(a.commits[0].date).getTime();
  const t1 = new Date(a.commits[a.commits.length - 1].date).getTime() + 1;
  return Math.min(buckets - 1, Math.floor(((new Date(a.commits[frameCommitIdx].date).getTime() - t0) / (t1 - t0)) * buckets));
}

/* ==========================================================================
   Hash deep links (#p=path&t=frame)
   ========================================================================== */
function updateHash(city) {
  const params = new URLSearchParams();
  if (city.selected) params.set('p', city.selected);
  params.set('t', city.frameIdx);
  const hash = `#${params.toString()}`;
  if (location.hash !== hash) history.replaceState(null, '', hash);
}
function readHash() {
  if (!location.hash) return {};
  const params = new URLSearchParams(location.hash.slice(1));
  return { p: params.get('p') || null, t: params.get('t') !== null ? parseInt(params.get('t'), 10) : null };
}

/* ==========================================================================
   Main
   ========================================================================== */
async function main() {
  const loadingMsg = $('#loading-msg');
  const setProgress = (pct, msg) => {
    $('#loading-fill').style.width = `${pct}%`;
    if (msg) loadingMsg.textContent = msg;
  };
  setProgress(8, 'fetching real git analysis from server…');

  let analysis;
  try {
    // pass through ?repo=... so any repository can be demoed by URL
    const res = await fetch('/api/analysis' + window.location.search);
    if (!res.ok) {
      const err = await res.json().catch(() => ({}));
      throw new Error(err.error || `server responded ${res.status}`);
    }
    analysis = await res.json();
  } catch (e) {
    $('#loading-error').textContent = e.message + '\n\nStart the server with:  node server.js --repo <path-to-git-repo>';
    $('#loading-error').classList.remove('hidden');
    setProgress(100, 'failed');
    return;
  }
  setProgress(45, `analyzed ${analysis.repo.name} · building city…`);

  // renderer / scene
  const canvas = $('#scene');
  const renderer = new THREE.WebGLRenderer({ canvas, antialias: true });
  renderer.setPixelRatio(Math.min(window.devicePixelRatio, 2));
  renderer.setSize(window.innerWidth, window.innerHeight);
  renderer.shadowMap.enabled = true;
  renderer.shadowMap.type = THREE.PCFSoftShadowMap;
  renderer.toneMapping = THREE.ACESFilmicToneMapping;
  renderer.toneMappingExposure = 1.15;

  const scene = new THREE.Scene();
  scene.background = new THREE.Color(COLOR_BG);
  scene.fog = new THREE.FogExp2(COLOR_BG, 0.0038);

  const camera = new THREE.PerspectiveCamera(55, window.innerWidth / window.innerHeight, 0.5, 2000);
  const orbit = new OrbitLite(camera, canvas);
  window.__orbit = orbit;

  // lights
  scene.add(new THREE.AmbientLight(0x8899bb, 0.55));
  const hemi = new THREE.HemisphereLight(0x6688cc, 0x0c0f18, 0.7);
  scene.add(hemi);
  const moon = new THREE.DirectionalLight(0xbfd4ff, 2.0);
  moon.position.set(60, 120, 40);
  moon.castShadow = true;
  moon.shadow.mapSize.set(2048, 2048);
  moon.shadow.camera.left = -160; moon.shadow.camera.right = 160;
  moon.shadow.camera.top = 160; moon.shadow.camera.bottom = -160;
  moon.shadow.camera.far = 500;
  moon.shadow.bias = -0.0006;
  scene.add(moon);

  // ground + stars
  const ground = new THREE.Mesh(
    new THREE.CircleGeometry(700, 48),
    new THREE.MeshStandardMaterial({ color: 0x0d1119, roughness: 1 })
  );
  ground.rotation.x = -Math.PI / 2;
  ground.position.y = -0.55;
  ground.receiveShadow = true;
  scene.add(ground);
  const starGeo = new THREE.BufferGeometry();
  const starPos = new Float32Array(900 * 3);
  for (let i = 0; i < 900; i++) {
    const r = 620 + Math.random() * 160;
    const th = Math.random() * Math.PI * 2;
    const ph = Math.random() * Math.PI * 0.42;
    starPos[i * 3] = r * Math.sin(ph) * Math.cos(th);
    starPos[i * 3 + 1] = r * Math.cos(ph) + 30;
    starPos[i * 3 + 2] = r * Math.sin(ph) * Math.sin(th);
  }
  starGeo.setAttribute('position', new THREE.BufferAttribute(starPos, 3));
  scene.add(new THREE.Points(starGeo, new THREE.PointsMaterial({ color: 0x8fb7ff, size: 1.4, sizeAttenuation: false, transparent: true, opacity: 0.75 })));

  // city
  setProgress(70, 'raising buildings…');
  await new Promise((r) => setTimeout(r, 30)); // let the UI paint
  const layout = computeLayout(analysis);
  const city = new City(scene, analysis, layout);
  window.city = { analysis, layout, city, setFrame: (i) => setFrame(i, city), select: (p) => selectFile(p, city, true), play: () => togglePlay(city) };

  // camera home
  let maxR = 60;
  for (const d of layout.districts) maxR = Math.max(maxR, Math.abs(d.center.x) + d.width, Math.abs(d.center.z) + d.depth);
  const home = { target: new THREE.Vector3(0, 6, 0), radius: maxR * 1.65, phi: 1.02, theta: 0.62 };
  orbit.target.copy(home.target);
  orbit.spherical.set(home.radius, home.phi, home.theta);
  orbit.targetRadius = home.radius;
  // fog scaled to city size so large repositories don't drown in haze
  scene.fog.density = THREE.MathUtils.clamp(0.54 / maxR, 0.0015, 0.0038);

  // start at the newest frame (present day)
  const hash = readHash();
  const startIdx = hash.t != null ? THREE.MathUtils.clamp(hash.t, 0, analysis.frames.length - 1) : analysis.frames.length - 1;
  setFrame(startIdx, city, false);
  setProgress(100, 'welcome to the city');
  $('#loading').classList.add('done');
  setTimeout(() => $('#loading').classList.add('hidden'), 700); // fully remove after fade

  if (hash.p && city.buildings.has(hash.p)) selectFile(hash.p, city);

  // ---------- interactions ----------
  const raycaster = new THREE.Raycaster();
  const mouse = new THREE.Vector2();
  let downPos = null;
  canvas.addEventListener('pointerdown', (e) => { downPos = [e.clientX, e.clientY]; });
  canvas.addEventListener('pointerup', (e) => {
    if (!downPos) return;
    const dx = e.clientX - downPos[0]; const dy = e.clientY - downPos[1];
    downPos = null;
    if (dx * dx + dy * dy > 25) return; // was a drag
    const hit = pick(e);
    selectFile(hit ? hit.userData.path : null, city);
  });
  canvas.addEventListener('dblclick', (e) => {
    const hit = pick(e);
    if (hit) selectFile(hit.userData.path, city, true);
  });
  function pick(e) {
    const rect = canvas.getBoundingClientRect();
    mouse.x = ((e.clientX - rect.left) / rect.width) * 2 - 1;
    mouse.y = -((e.clientY - rect.top) / rect.height) * 2 + 1;
    raycaster.setFromCamera(mouse, camera);
    const hits = raycaster.intersectObjects(city.meshList, false);
    for (const h of hits) {
      const rec = city.buildings.get(h.object.userData.path);
      if (rec && rec.exists) return h.object;
    }
    return null;
  }
  // hover tooltip (throttled)
  let lastHover = 0;
  canvas.addEventListener('pointermove', (e) => {
    const now = performance.now();
    if (now - lastHover < 70) return;
    lastHover = now;
    const hit = pick(e);
    const tip = $('#tooltip');
    if (hit) {
      const path = hit.userData.path;
      const i = city.frame.paths.indexOf(path);
      if (i >= 0) {
        const f = city.frame.files[i];
        tip.innerHTML = `<div class="tp-file">${esc(shortPath(path))}</div>
          <div class="tp-meta">${fmtInt(f.loc)} lines · cx ${f.cx} · ${f.commits} commits · ${f.tests.length} tests</div>`;
        tip.style.left = `${Math.min(e.clientX + 14, window.innerWidth - 360)}px`;
        tip.style.top = `${e.clientY + 14}px`;
        tip.classList.remove('hidden');
        canvas.style.cursor = 'pointer';
        return;
      }
    }
    tip.classList.add('hidden');
    canvas.style.cursor = '';
  });

  // timeline
  let playing = false;
  let playTimer = null;
  function setFrame(i, c = city, animate = true) {
    i = THREE.MathUtils.clamp(i, 0, c.analysis.frames.length - 1);
    c.applyFrame(i);
    updateHud(c);
    updateTimeline(c);
    if (c.selected) fillInspector(c.selected, c);
    updateHash(c);
    void animate;
  }
  function togglePlay(c = city) {
    if (playing) { stopPlay(); return; }
    if (c.frameIdx >= c.analysis.frames.length - 1) setFrame(0, c);
    playing = true;
    $('#btn-play').textContent = '⏸';
    playTimer = setInterval(() => {
      if (c.frameIdx >= c.analysis.frames.length - 1) { stopPlay(); return; }
      setFrame(c.frameIdx + 1, c);
    }, parseInt($('#tl-speed').value, 10));
  }
  function stopPlay() {
    playing = false;
    clearInterval(playTimer);
    $('#btn-play').textContent = '▶';
  }
  $('#btn-play').addEventListener('click', () => togglePlay());
  $('#tl-slider').addEventListener('input', (e) => { stopPlay(); setFrame(parseInt(e.target.value, 10)); });
  $('#tl-speed').addEventListener('change', () => { if (playing) { stopPlay(); togglePlay(); } });

  // controls
  $('#chk-traffic').addEventListener('change', () => city._rebuildCars(city.frame));
  $('#chk-veg').addEventListener('change', (e) => { city.trees.visible = e.target.checked; city.bushes.visible = e.target.checked; });
  $('#chk-labels').addEventListener('change', (e) => { city.districtLabels.visible = e.target.checked; });
  $('#chk-orbit').addEventListener('change', (e) => { orbit.autoOrbit = e.target.checked; });
  $('#btn-reset').addEventListener('click', () => orbit.reset(home));
  $('#insp-close').addEventListener('click', () => selectFile(null, city));
  $('#legend-toggle').addEventListener('click', () => $('#legend').classList.toggle('collapsed'));

  window.addEventListener('resize', () => {
    camera.aspect = window.innerWidth / window.innerHeight;
    camera.updateProjectionMatrix();
    renderer.setSize(window.innerWidth, window.innerHeight);
    drawSparkline(city);
  });

  // ---------- render loop ----------
  const clock = new THREE.Clock();
  function loop() {
    requestAnimationFrame(loop);
    const dt = Math.min(clock.getDelta(), 0.05);
    orbit.update(dt);
    scene.userData.cameraPos = camera.position;
    city.tick(dt);
    renderer.render(scene, camera);
  }
  loop();
}

main().catch((e) => {
  console.error(e);
  $('#loading-error').textContent = 'Unexpected error: ' + e.message;
  $('#loading-error').classList.remove('hidden');
});
