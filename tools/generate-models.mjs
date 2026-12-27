// Generates the bundled 3D models. No dependencies, no network:  node tools/generate-models.mjs
//
//   app/src/main/assets/models/car.glb      player car #07 (metres, +Z forward, +Y up)
//   app/src/main/assets/models/traffic.glb  four single-draw-call traffic vehicles
//
// Both files are original geometry released as CC0. The game looks nodes up by name, so any other
// car.glb works as long as the four wheels are named wheel_FL, wheel_FR, wheel_RL and wheel_RR.
import { deflateSync, crc32 as zlibCrc32 } from "node:zlib";
import { mkdirSync, writeFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const outDir = resolve(dirname(fileURLToPath(import.meta.url)), "../app/src/main/assets/models");

// ------------------------------------------------------------------------------------- vectors ---
const sub = (a, b) => [a[0] - b[0], a[1] - b[1], a[2] - b[2]];
const add = (a, b) => [a[0] + b[0], a[1] + b[1], a[2] + b[2]];
const mul = (a, s) => [a[0] * s, a[1] * s, a[2] * s];
const dot = (a, b) => a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
const cross = (a, b) => [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]];
const norm = (a) => {
  const l = Math.hypot(...a) || 1;
  return [a[0] / l, a[1] / l, a[2] / l];
};
const lerp = (a, b, t) => a + (b - a) * t;
const clamp = (x, a, b) => Math.min(b, Math.max(a, x));

/** Monotone cubic interpolation through [x, y] keys sorted by x. */
function curve(keys) {
  const k = [...keys].sort((a, b) => a[0] - b[0]);
  const n = k.length;
  const d = [];
  for (let i = 0; i < n - 1; i++) d.push((k[i + 1][1] - k[i][1]) / (k[i + 1][0] - k[i][0]));
  const m = [d[0]];
  for (let i = 1; i < n - 1; i++) m.push(d[i - 1] * d[i] <= 0 ? 0 : (2 * d[i - 1] * d[i]) / (d[i - 1] + d[i]));
  m.push(d[n - 2]);
  return (x) => {
    if (x <= k[0][0]) return k[0][1];
    if (x >= k[n - 1][0]) return k[n - 1][1];
    let i = 0;
    while (x > k[i + 1][0]) i++;
    const h = k[i + 1][0] - k[i][0];
    const t = (x - k[i][0]) / h;
    const t2 = t * t;
    const t3 = t2 * t;
    return (
      (2 * t3 - 3 * t2 + 1) * k[i][1] + (t3 - 2 * t2 + t) * h * m[i] + (-2 * t3 + 3 * t2) * k[i + 1][1] + (t3 - t2) * h * m[i + 1]
    );
  };
}

/** Catmull-Rom through 2D control points, `steps` segments per span. */
function spline(points, steps) {
  const out = [];
  const at = (i) => points[clamp(i, 0, points.length - 1)];
  for (let i = 0; i < points.length - 1; i++) {
    const [p0, p1, p2, p3] = [at(i - 1), at(i), at(i + 1), at(i + 2)];
    for (let s = 0; s < steps; s++) {
      const t = s / steps;
      out.push(
        [0, 1].map(
          (c) =>
            0.5 *
            (2 * p1[c] +
              (p2[c] - p0[c]) * t +
              (2 * p0[c] - 5 * p1[c] + 4 * p2[c] - p3[c]) * t * t +
              (3 * p1[c] - p0[c] - 3 * p2[c] + p3[c]) * t * t * t),
        ),
      );
    }
  }
  out.push(points[points.length - 1]);
  return out;
}

// ------------------------------------------------------------------------------- mesh builder ---
class Mesh {
  constructor() {
    this.parts = new Map();
  }

  part(material) {
    if (!this.parts.has(material)) this.parts.set(material, { p: [], n: [], t: [], uv: [], i: [] });
    return this.parts.get(material);
  }

  vertex(material, p, n, uv = [0, 0], tangent = null) {
    const m = this.part(material);
    const nn = norm(n);
    let t = tangent ?? (Math.abs(nn[0]) < 0.9 ? [1, 0, 0] : [0, 0, 1]);
    t = norm(sub(t, mul(nn, dot(nn, t))));
    m.p.push(...p);
    m.n.push(...nn);
    m.t.push(...t, 1);
    m.uv.push(...uv);
    return m.p.length / 3 - 1;
  }

  tri(material, a, b, c) {
    this.part(material).i.push(a, b, c);
  }

  /** Flat quad a-b-c-d, counter-clockwise seen from outside. */
  quad(material, a, b, c, d, uvs = [[0, 0], [1, 0], [1, 1], [0, 1]]) {
    const n = cross(sub(b, a), sub(d, a));
    const t = sub(b, a);
    const v = [a, b, c, d].map((p, i) => this.vertex(material, p, n, uvs[i], t));
    this.tri(material, v[0], v[1], v[2]);
    this.tri(material, v[0], v[2], v[3]);
  }

  /** Axis-aligned box with optional top taper, used for small trim. */
  box(material, [cx, cy, cz], [sx, sy, sz], { taperX = 1, taperZ = 1, shearZ = 0 } = {}) {
    const x = sx / 2;
    const y = sy / 2;
    const z = sz / 2;
    const b = [[-x, -y, -z], [x, -y, -z], [x, -y, z], [-x, -y, z]];
    const t = [[-x, y, -z], [x, y, -z], [x, y, z], [-x, y, z]].map((p) => [p[0] * taperX, p[1], p[2] * taperZ + shearZ]);
    const [b0, b1, b2, b3, t0, t1, t2, t3] = [...b, ...t].map((p) => add(p, [cx, cy, cz]));
    const uv = (w, h) => [[0, 0], [w, 0], [w, h], [0, h]];
    this.quad(material, t3, t2, t1, t0, uv(sx, sz));
    this.quad(material, b0, b1, b2, b3, uv(sx, sz));
    this.quad(material, b3, b2, t2, t3, uv(sx, sy));
    this.quad(material, b1, b0, t0, t1, uv(sx, sy));
    this.quad(material, b2, b1, t1, t2, uv(sz, sy));
    this.quad(material, b0, b3, t3, t0, uv(sz, sy));
  }

  /** Smooth surface over a grid of points; `materialOf(i, j)` may return null to skip a quad. */
  grid(points, materialOf, { closedNormals = null, flip = false } = {}) {
    const ni = points.length;
    const nj = points[0].length;
    const normals = points.map((row, i) =>
      row.map((_, j) => {
        const di = sub(points[Math.min(ni - 1, i + 1)][j], points[Math.max(0, i - 1)][j]);
        const dj = sub(points[i][Math.min(nj - 1, j + 1)], points[i][Math.max(0, j - 1)]);
        const n = cross(di, dj);
        return norm(flip ? mul(n, -1) : n);
      }),
    );
    if (closedNormals) closedNormals(normals);
    const uvs = points.map((row) => {
      let length = 0;
      const lengths = row.map((p, j) => (length += j ? Math.hypot(...sub(p, row[j - 1])) : 0));
      return row.map((p, j) => [lengths[j] - length / 2, p[2]]);
    });
    const index = new Map();
    const vertex = (material, i, j) => {
      const key = `${material}:${i}:${j}`;
      if (!index.has(key)) {
        const tangent = sub(points[i][Math.min(nj - 1, j + 1)], points[i][Math.max(0, j - 1)]);
        index.set(key, this.vertex(material, points[i][j], normals[i][j], uvs[i][j], tangent));
      }
      return index.get(key);
    };
    for (let i = 0; i < ni - 1; i++) {
      for (let j = 0; j < nj - 1; j++) {
        const material = materialOf(i, j);
        if (!material) continue;
        const [a, b, c, d] = [vertex(material, i, j), vertex(material, i + 1, j), vertex(material, i + 1, j + 1), vertex(material, i, j + 1)];
        if (flip) {
          this.tri(material, a, c, b);
          this.tri(material, a, d, c);
        } else {
          this.tri(material, a, b, c);
          this.tri(material, a, c, d);
        }
      }
    }
  }

  /** Lathe around an axis parallel to X. profile = [radius, x] pairs, outside on the left of travel. */
  latheX(material, profile, segments, centre = [0, 0, 0]) {
    const rows = [];
    for (let s = 0; s <= segments; s++) {
      const a = (s / segments) * Math.PI * 2;
      rows.push(profile.map(([r, x]) => add([x, Math.cos(a) * r, Math.sin(a) * r], centre)));
    }
    this.grid(rows, () => material, {
      flip: true,
      closedNormals: (n) => n[0].forEach((_, j) => (n[0][j] = n[segments][j] = norm(add(n[1][j], n[segments - 1][j])))),
    });
  }

  get triangles() {
    let count = 0;
    for (const p of this.parts.values()) count += p.i.length / 3;
    return count;
  }
}

// --------------------------------------------------------------------------------- PNG + glyphs ---
const crc = (buf) => {
  if (zlibCrc32) return zlibCrc32(buf) >>> 0;
  let c = ~0;
  for (const b of buf) {
    c ^= b;
    for (let k = 0; k < 8; k++) c = (c >>> 1) ^ (0xedb88320 & -(c & 1));
  }
  return ~c >>> 0;
};

function png(width, height, rgba) {
  const raw = Buffer.alloc((width * 4 + 1) * height);
  for (let y = 0; y < height; y++) Buffer.from(rgba.buffer, y * width * 4, width * 4).copy(raw, y * (width * 4 + 1) + 1);
  const chunk = (type, data) => {
    const body = Buffer.concat([Buffer.from(type), data]);
    const out = Buffer.alloc(body.length + 8);
    out.writeUInt32BE(data.length, 0);
    body.copy(out, 4);
    out.writeUInt32BE(crc(body), body.length + 4);
    return out;
  };
  const head = Buffer.alloc(13);
  head.writeUInt32BE(width, 0);
  head.writeUInt32BE(height, 4);
  head.set([8, 6, 0, 0, 0], 8);
  return Buffer.concat([
    Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
    chunk("IHDR", head),
    chunk("IDAT", deflateSync(raw, { level: 9 })),
    chunk("IEND", Buffer.alloc(0)),
  ]);
}

/** Slanted "07" in white with an anti-aliased alpha mask. */
function raceNumberPng(size) {
  const slant = (pts) => pts.map(([x, y]) => [x + (0.5 - y) * 0.16, y]);
  const zeroOuter = slant([[0.10, 0.10], [0.42, 0.10], [0.48, 0.17], [0.48, 0.83], [0.42, 0.90], [0.10, 0.90], [0.04, 0.83], [0.04, 0.17]]);
  const zeroInner = slant([[0.19, 0.25], [0.33, 0.25], [0.33, 0.75], [0.19, 0.75]]);
  const seven = slant([[0.54, 0.10], [0.97, 0.10], [0.97, 0.26], [0.78, 0.90], [0.61, 0.90], [0.80, 0.26], [0.54, 0.26]]);
  const inside = (poly, x, y) => {
    let hit = false;
    for (let i = 0, j = poly.length - 1; i < poly.length; j = i++) {
      const [xi, yi] = poly[i];
      const [xj, yj] = poly[j];
      if (yi > y !== yj > y && x < ((xj - xi) * (y - yi)) / (yj - yi) + xi) hit = !hit;
    }
    return hit;
  };
  const px = new Uint8Array(size * size * 4).fill(255);
  for (let y = 0; y < size; y++) {
    for (let x = 0; x < size; x++) {
      let cover = 0;
      for (let s = 0; s < 16; s++) {
        const u = (x + ((s % 4) + 0.5) / 4) / size;
        const v = (y + (Math.floor(s / 4) + 0.5) / 4) / size;
        if ((inside(zeroOuter, u, v) && !inside(zeroInner, u, v)) || inside(seven, u, v)) cover++;
      }
      px[(y * size + x) * 4 + 3] = Math.round((cover / 16) * 255);
    }
  }
  return png(size, size, px);
}

/** One row of solid colours. */
function palettePng(colours) {
  const cell = 4;
  const w = colours.length * cell;
  const px = new Uint8Array(w * cell * 4);
  for (let y = 0; y < cell; y++) for (let x = 0; x < w; x++) px.set([...colours[Math.floor(x / cell)], 255], (y * w + x) * 4);
  return png(w, cell, px);
}

// --------------------------------------------------------------------------------- GLB writer ---
class Glb {
  constructor(generator) {
    this.json = {
      asset: { version: "2.0", generator, copyright: "CC0 1.0 Universal" },
      extensionsUsed: ["KHR_materials_clearcoat", "KHR_materials_emissive_strength"],
      scene: 0,
      scenes: [{ nodes: [] }],
      nodes: [],
      meshes: [],
      materials: [],
      textures: [],
      images: [],
      samplers: [
        { magFilter: 9729, minFilter: 9987, wrapS: 33071, wrapT: 33071 },
        { magFilter: 9728, minFilter: 9728, wrapS: 33071, wrapT: 33071 },
      ],
      accessors: [],
      bufferViews: [],
    };
    this.chunks = [];
    this.size = 0;
    this.materialIndex = new Map();
  }

  view(data, target) {
    const buf = Buffer.from(data.buffer, data.byteOffset, data.byteLength);
    const pad = (4 - (buf.length % 4)) % 4;
    this.json.bufferViews.push({ buffer: 0, byteOffset: this.size, byteLength: buf.length, ...(target ? { target } : {}) });
    this.chunks.push(buf, Buffer.alloc(pad));
    this.size += buf.length + pad;
    return this.json.bufferViews.length - 1;
  }

  accessor(array, type, componentType, target, bounds = false) {
    const width = { SCALAR: 1, VEC2: 2, VEC3: 3, VEC4: 4 }[type];
    const a = { bufferView: this.view(array, target), componentType, count: array.length / width, type };
    if (bounds) {
      a.min = [Infinity, Infinity, Infinity];
      a.max = [-Infinity, -Infinity, -Infinity];
      array.forEach((v, i) => {
        a.min[i % 3] = Math.min(a.min[i % 3], v);
        a.max[i % 3] = Math.max(a.max[i % 3], v);
      });
    }
    this.json.accessors.push(a);
    return this.json.accessors.length - 1;
  }

  texture(pngData, sampler = 0) {
    this.json.images.push({ bufferView: this.view(pngData), mimeType: "image/png" });
    this.json.textures.push({ source: this.json.images.length - 1, sampler });
    return this.json.textures.length - 1;
  }

  material(name, def) {
    this.json.materials.push({ name, ...def });
    this.materialIndex.set(name, this.json.materials.length - 1);
  }

  mesh(name, mesh) {
    const primitives = [];
    for (const [material, m] of mesh.parts) {
      if (!m.i.length) continue;
      const vertices = m.p.length / 3;
      primitives.push({
        attributes: {
          POSITION: this.accessor(new Float32Array(m.p), "VEC3", 5126, 34962, true),
          NORMAL: this.accessor(new Float32Array(m.n), "VEC3", 5126, 34962),
          TANGENT: this.accessor(new Float32Array(m.t), "VEC4", 5126, 34962),
          TEXCOORD_0: this.accessor(new Float32Array(m.uv), "VEC2", 5126, 34962),
        },
        indices: this.accessor(vertices > 65535 ? new Uint32Array(m.i) : new Uint16Array(m.i), "SCALAR", vertices > 65535 ? 5125 : 5123, 34963),
        material: this.materialIndex.get(material),
      });
    }
    this.json.meshes.push({ name, primitives });
    return this.json.meshes.length - 1;
  }

  node(name, { mesh, translation, parent = null } = {}) {
    const n = { name };
    if (mesh !== undefined) n.mesh = mesh;
    if (translation) n.translation = translation;
    this.json.nodes.push(n);
    const id = this.json.nodes.length - 1;
    if (parent === null) this.json.scenes[0].nodes.push(id);
    else (this.json.nodes[parent].children ??= []).push(id);
    return id;
  }

  write(path) {
    this.json.buffers = [{ byteLength: this.size }];
    let json = JSON.stringify(this.json);
    json += " ".repeat((4 - (json.length % 4)) % 4);
    const head = Buffer.alloc(20);
    head.write("glTF", 0);
    head.writeUInt32LE(2, 4);
    head.writeUInt32LE(28 + json.length + this.size, 8);
    head.writeUInt32LE(json.length, 12);
    head.write("JSON", 16);
    const bin = Buffer.alloc(8);
    bin.writeUInt32LE(this.size, 0);
    bin.write("BIN\0", 4);
    writeFileSync(path, Buffer.concat([head, Buffer.from(json), bin, ...this.chunks]));
  }
}

// ---------------------------------------------------------------------------------- body lofts ---
/**
 * A car body described by curves along z. Returns samplers for the surface plus the full cross
 * section, left sill over the roof line to right sill.
 */
function bodyLoft({ width, shoulder, valley, centre, sill, axles, steps }) {
  const archY = (z) => {
    let y = -1;
    for (const a of axles) {
      const d = Math.abs(z - a.z);
      if (d <= a.arch) y = Math.max(y, a.y + Math.sqrt(a.arch * a.arch - d * d));
    }
    return y;
  };
  const half = (z) => {
    const w = width(z);
    const ys = shoulder(z);
    const y0 = sill(z);
    const pts = spline(
      [
        [w * 0.93, y0],
        [w * 0.965, y0 + 0.09],
        [w * 0.925, lerp(y0, ys, 0.42)],
        [w * 1.0, ys - 0.13],
        [w * 0.985, ys - 0.03],
        [w * 0.87, ys],
        [w * 0.62, valley(z)],
        [w * 0.3, lerp(valley(z), centre(z), 0.86)],
        [0, centre(z)],
      ],
      steps,
    );
    const arch = archY(z);
    const limit = steps * 5;
    return pts.map(([x, y], i) => [x, i < limit ? Math.max(y, arch) : y]);
  };
  const section = (z) => {
    const h = half(z);
    return [...h.map(([x, y]) => [-x, y, z]), ...h.slice(0, -1).reverse().map(([x, y]) => [x, y, z])];
  };
  const top = (x, z) => {
    const h = half(z).slice(steps * 5);
    const ax = Math.abs(x);
    for (let i = 0; i < h.length - 1; i++) {
      if (ax <= h[i][0] && ax >= h[i + 1][0]) return lerp(h[i][1], h[i + 1][1], (h[i][0] - ax) / (h[i][0] - h[i + 1][0] || 1));
    }
    return h[0][1];
  };
  const side = (y, z) => {
    const h = half(z).slice(0, steps * 5);
    for (let i = 0; i < h.length - 1; i++) {
      if (y >= h[i][1] && y <= h[i + 1][1]) return lerp(h[i][0], h[i + 1][0], (y - h[i][1]) / (h[i + 1][1] - h[i][1] || 1));
    }
    return h[h.length - 1][0];
  };
  return { half, section, top, side, archY };
}

function stationsFor(z0, z1, spacing, axles, archSteps) {
  const z = new Set();
  const n = Math.round((z1 - z0) / spacing);
  for (let i = 0; i <= n; i++) z.add(+(z0 + ((z1 - z0) * i) / n).toFixed(4));
  for (const a of axles) {
    z.add(+(a.z - a.arch - 0.003).toFixed(4));
    z.add(+(a.z + a.arch + 0.003).toFixed(4));
    for (let k = 0; k <= archSteps; k++) z.add(+(a.z + a.arch * Math.cos((k / archSteps) * Math.PI)).toFixed(4));
  }
  const sorted = [...z].filter((v) => v >= z0 && v <= z1).sort((a, b) => a - b);
  return sorted.filter((v, i) => i === 0 || v - sorted[i - 1] > 0.0025);
}

/** Dark liner so nobody can look through the wheel arch into the hollow body shell. */
function wheelWell(mesh, material, axle, xInner, xOuter) {
  const steps = 14;
  for (const s of [-1, 1]) {
    for (let k = 0; k < steps; k++) {
      const p = [k, k + 1].map((q) => {
        const a = lerp(-0.25, Math.PI + 0.25, q / steps);
        return [Math.sin(a) * axle.arch * 1.01 + axle.y, Math.cos(a) * axle.arch * 1.01 + axle.z];
      });
      const [a, b] = p;
      const q = [[s * xInner, a[0], a[1]], [s * xOuter, a[0], a[1]], [s * xOuter, b[0], b[1]], [s * xInner, b[0], b[1]]];
      mesh.quad(material, ...(s > 0 ? q : q.reverse()));
      const hub = [s * xInner, axle.y, axle.z];
      const w = [hub, [s * xInner, a[0], a[1]], [s * xInner, b[0], b[1]], hub];
      mesh.quad(material, ...(s > 0 ? w : w.reverse()));
    }
  }
}

function buildWheel(radius, width, side) {
  const m = new Mesh();
  const h = width / 2;
  const rim = radius * 0.72;
  const seg = 44;
  m.latheX("Rubber", [
    [rim, -h + 0.01], [radius - 0.045, -h - 0.004], [radius - 0.014, -h + 0.018], [radius, -h + 0.05],
    [radius, -h * 0.36], [radius - 0.012, -h * 0.33], [radius - 0.012, -h * 0.25], [radius, -h * 0.22],
    [radius, h * 0.22], [radius - 0.012, h * 0.25], [radius - 0.012, h * 0.33], [radius, h * 0.36],
    [radius, h - 0.05], [radius - 0.014, h - 0.018], [radius - 0.045, h + 0.004], [rim, h - 0.01],
  ], seg);
  // Barrel, seen from inside, plus a polished lip on both faces.
  m.latheX("Chrome", [[rim + 0.006, h - 0.004], [rim - 0.012, h - 0.004], [rim - 0.022, h - 0.03], [rim - 0.03, 0], [rim - 0.022, -h + 0.03], [rim - 0.012, -h + 0.004], [rim + 0.006, -h + 0.004]], seg);
  m.latheX("Steel", [[0.02, 0.014], [rim * 0.74, 0.014], [rim * 0.74, -0.014], [0.02, -0.014]].reverse(), 28);
  const face = side * (h - 0.035);
  const spokes = 10;
  for (let s = 0; s < spokes; s++) {
    const a = (s / spokes) * Math.PI * 2;
    const rot = (p) => [p[0], p[1] * Math.cos(a) - p[2] * Math.sin(a), p[1] * Math.sin(a) + p[2] * Math.cos(a)];
    const inner = 0.035;
    const outer = rim - 0.014;
    const wi = 0.021;
    const wo = 0.013;
    const front = [[face - side * 0.018, inner, -wi], [face - side * 0.018, inner, wi], [face, outer, wo], [face, outer, -wo]].map(rot);
    const back = [[face - side * 0.05, inner, -wi], [face - side * 0.05, inner, wi], [face - side * 0.03, outer, wo], [face - side * 0.03, outer, -wo]].map(rot);
    const order = side > 0 ? (q) => q.reverse() : (q) => q;
    m.quad("Chrome", ...order([...front]));
    m.quad("Rim", ...order([front[1], back[1], back[2], front[2]]));
    m.quad("Rim", ...order([back[0], front[0], front[3], back[3]]));
  }
  // Centre-lock nut.
  const nut = [[0.0, face + side * 0.006], [0.03, face + side * 0.006], [0.042, face - side * 0.02], [0.045, face - side * 0.05]];
  m.latheX("Accent", side > 0 ? nut.reverse() : nut, 20);
  return m;
}

// ----------------------------------------------------------------------------------- player car ---
function buildPlayerCar() {
  const glb = new Glb("rainline generate-models.mjs");
  const number = glb.texture(raceNumberPng(512));
  const coat = (factor, roughness) => ({ KHR_materials_clearcoat: { clearcoatFactor: factor, clearcoatRoughnessFactor: roughness } });
  const pbr = (rgb, metallicFactor, roughnessFactor, extra = {}) => ({
    pbrMetallicRoughness: { baseColorFactor: [...rgb, 1], metallicFactor, roughnessFactor },
    ...extra,
  });
  glb.material("Paint", pbr([1.0, 0.56, 0.02], 0.45, 0.34, { extensions: coat(1, 0.05) }));
  glb.material("PaintBlack", pbr([0.012, 0.013, 0.015], 0.4, 0.35, { extensions: coat(1, 0.05) }));
  glb.material("Carbon", pbr([0.03, 0.032, 0.036], 0.3, 0.42, { extensions: coat(1, 0.12) }));
  glb.material("Glass", pbr([0.008, 0.011, 0.014], 0.0, 0.04, { extensions: coat(1, 0.02) }));
  glb.material("Chrome", pbr([0.86, 0.87, 0.9], 1.0, 0.16));
  glb.material("Rim", pbr([0.16, 0.165, 0.18], 1.0, 0.34));
  glb.material("Steel", pbr([0.38, 0.37, 0.36], 1.0, 0.45));
  glb.material("Accent", pbr([1.0, 0.56, 0.02], 0.6, 0.35));
  glb.material("Rubber", pbr([0.016, 0.016, 0.018], 0.0, 0.78));
  glb.material("Trim", pbr([0.012, 0.012, 0.014], 0.0, 0.7));
  glb.material("TailLight", pbr([0.12, 0.004, 0.004], 0.0, 0.3, {
    emissiveFactor: [1.0, 0.035, 0.015],
    extensions: { KHR_materials_emissive_strength: { emissiveStrength: 5 } },
  }));
  glb.material("HeadLight", pbr([0.8, 0.85, 0.9], 0.0, 0.2, {
    emissiveFactor: [0.78, 0.9, 1.0],
    extensions: { KHR_materials_emissive_strength: { emissiveStrength: 8 } },
  }));
  const decal = (rgb) => ({
    pbrMetallicRoughness: { baseColorTexture: { index: number }, baseColorFactor: [...rgb, 1], metallicFactor: 0.1, roughnessFactor: 0.4 },
    alphaMode: "BLEND",
  });
  glb.material("NumberDark", decal([0.012, 0.013, 0.015]));
  glb.material("NumberLight", { ...decal([1.0, 0.56, 0.02]), emissiveTexture: { index: number }, emissiveFactor: [0.42, 0.21, 0.01] });

  const front = { z: 1.36, y: 0.335, r: 0.335, arch: 0.385, w: 0.27, x: 0.83 };
  const rear = { z: -1.3, y: 0.355, r: 0.355, arch: 0.405, w: 0.34, x: 0.82 };
  const axles = [front, rear];
  const zNose = 2.3;
  const zTail = -2.22;

  const loft = bodyLoft({
    steps: 5,
    axles,
    width: curve([[-2.22, 0.93], [-2.05, 0.975], [-1.75, 1.005], [-1.3, 1.02], [-0.85, 0.985], [-0.35, 0.925], [0.3, 0.905], [0.85, 0.94], [1.36, 0.985], [1.75, 0.955], [2.0, 0.87], [2.18, 0.76], [2.3, 0.6]]),
    shoulder: curve([[-2.22, 0.86], [-2.0, 0.905], [-1.7, 0.935], [-1.3, 0.94], [-0.9, 0.87], [-0.35, 0.735], [0.3, 0.7], [0.85, 0.755], [1.2, 0.83], [1.4, 0.835], [1.75, 0.765], [2.0, 0.66], [2.18, 0.55], [2.3, 0.44]]),
    valley: curve([[-2.22, 0.865], [-2.0, 0.855], [-1.6, 0.83], [-1.0, 0.8], [-0.3, 0.77], [0.3, 0.745], [0.85, 0.735], [1.36, 0.69], [1.75, 0.62], [2.0, 0.55], [2.18, 0.48], [2.3, 0.415]]),
    centre: curve([[-2.22, 0.895], [-2.0, 0.87], [-1.6, 0.86], [-1.0, 0.86], [-0.3, 0.86], [0.3, 0.85], [0.85, 0.815], [1.36, 0.74], [1.75, 0.66], [2.0, 0.585], [2.18, 0.51], [2.3, 0.435]]),
    sill: curve([[-2.22, 0.4], [-1.95, 0.3], [-1.7, 0.2], [-0.9, 0.145], [0.95, 0.14], [1.75, 0.15], [2.3, 0.2]]),
  });

  const body = new Mesh();
  const stations = stationsFor(zTail, zNose, 0.052, axles, 18);
  const rows = stations.map((z) => loft.section(z));
  const half = loft.half(0).length - 1;
  const bandStart = 5 * 7; // last control span before the centre line: the black racing band
  body.grid(rows, (i, j) => {
    const k = j < half ? j : 2 * half - 1 - j;
    const z = (stations[i] + stations[Math.min(i + 1, stations.length - 1)]) / 2;
    if (k < 5) return "Carbon";
    if (k >= bandStart) return "PaintBlack";
    // Black flank blade between the axles, rising towards the rear intake.
    if (z < 0.95 && z > -0.92 && k < 14) return "PaintBlack";
    return "Paint";
  });

  // Nose and tail caps.
  const cap = (row, material, facing) => {
    const cy = row.reduce((s, p) => s + p[1], 0) / row.length;
    const c = body.vertex(material, [0, cy, row[0][2]], [0, 0, facing], [0, 0], [1, 0, 0]);
    const v = row.map((p) => body.vertex(material, p, [0, 0, facing], [p[0], p[1]], [1, 0, 0]));
    for (let i = 0; i < v.length; i++) {
      const n = v[(i + 1) % v.length];
      if (facing > 0) body.tri(material, c, n, v[i]);
      else body.tri(material, c, v[i], n);
    }
  };
  cap(rows[rows.length - 1], "Trim", 1);
  cap(rows[0], "Trim", -1);
  for (const a of axles) wheelWell(body, "Trim", a, 0.5, 0.93);

  // Underbody.
  body.quad("Trim", [-0.88, 0.15, -1.9], [0.88, 0.15, -1.9], [0.88, 0.15, 2.0], [-0.88, 0.15, 2.0]);

  // ---- Canopy --------------------------------------------------------------------------------
  const zc0 = -1.62;
  const zc1 = 1.02;
  const roof = curve([[-1.62, 0.875], [-1.3, 0.955], [-0.95, 1.045], [-0.55, 1.12], [-0.12, 1.155], [0.25, 1.125], [0.6, 1.01], [0.85, 0.885], [1.02, 0.79]]);
  const roofHalf = curve([[-1.62, 0.3], [-1.3, 0.43], [-0.95, 0.55], [-0.5, 0.655], [-0.1, 0.7], [0.3, 0.69], [0.65, 0.6], [0.9, 0.46], [1.02, 0.3]]);
  const canopyStations = [];
  for (let i = 0; i <= 52; i++) canopyStations.push(lerp(zc0, zc1, i / 52));
  const N = 18;
  const canopyPoint = (z, s) => {
    const w = roofHalf(z);
    const a = (s * Math.PI) / 2;
    const base = loft.top(w, z) - 0.03;
    const x = w * Math.sign(s) * Math.pow(Math.abs(Math.sin(a)), 0.86);
    return [x, base + (roof(z) - base) * Math.pow(Math.max(Math.cos(a), 0), 0.62), z];
  };
  const canopy = canopyStations.map((z) => Array.from({ length: 2 * N + 1 }, (_, j) => canopyPoint(z, (j - N) / N)));
  body.grid(canopy, (i, j) => {
    const z = (canopyStations[i] + canopyStations[i + 1]) / 2;
    const s = Math.abs(j + 0.5 - N) / N;
    if (z < -0.92) return s < 0.5 ? "Carbon" : "PaintBlack";
    if (z < 0.2 && s < 0.36) return "PaintBlack";
    if (z >= 0.2 && z < 0.28 && s < 0.6) return "PaintBlack";
    if (s > 0.58 && s < 0.65 && z > -0.45) return "PaintBlack";
    if (z < -0.4 && z > -0.5) return "PaintBlack";
    if (s > 0.93) return "PaintBlack";
    return "Glass";
  });
  const canopyTop = (x, z) => {
    let best = -1;
    for (let j = 0; j < 2 * N; j++) {
      const a = canopyPoint(z, (j - N) / N);
      const b = canopyPoint(z, (j + 1 - N) / N);
      if (x >= a[0] && x <= b[0]) best = Math.max(best, lerp(a[1], b[1], (x - a[0]) / (b[0] - a[0] || 1)));
    }
    return best;
  };

  // Engine-cover louvres.
  for (let i = 0; i < 6; i++) {
    const z = -0.98 - i * 0.095;
    const w = roofHalf(z) * 0.95;
    body.box("PaintBlack", [0, canopyTop(0, z) + 0.012, z], [w, 0.012, 0.062], { shearZ: 0.0 });
  }

  // Shark fin.
  const finBase = (z) => Math.max(canopyTop(0, z), loft.top(0, z));
  const finProfile = [];
  for (let i = 0; i <= 16; i++) {
    const z = lerp(-0.85, -2.06, i / 16);
    const topY = curve([[-2.06, 1.12], [-1.4, 1.135], [-0.85, finBase(-0.85) + 0.004]])(z);
    finProfile.push([z, finBase(z) - 0.02, Math.max(topY, finBase(z))]);
  }
  for (let i = 0; i < 16; i++) {
    const [z0, b0, t0] = finProfile[i];
    const [z1, b1, t1] = finProfile[i + 1];
    const x = 0.007;
    body.quad("Paint", [x, b0, z0], [x, b1, z1], [x, t1, z1], [x, t0, z0]);
    body.quad("Paint", [-x, b1, z1], [-x, b0, z0], [-x, t0, z0], [-x, t1, z1]);
    body.quad("Paint", [-x, t0, z0], [x, t0, z0], [x, t1, z1], [-x, t1, z1]);
  }

  // ---- Rear wing -------------------------------------------------------------------------------
  const wingY = 1.115;
  const wingZ = -2.02;
  const chord = 0.36;
  const foil = [];
  for (let i = 0; i <= 10; i++) {
    const t = i / 10;
    foil.push([lerp(chord / 2, -chord / 2, t), 0.018 + 0.05 * t * t + 0.016 * Math.sin(Math.PI * t)]);
  }
  for (let i = 10; i >= 0; i--) {
    const t = i / 10;
    foil.push([lerp(chord / 2, -chord / 2, t), 0.05 * t * t - 0.012 * Math.sin(Math.PI * t) + (i === 10 ? 0.01 : 0)]);
  }
  const wingRows = [-0.9, -0.45, 0, 0.45, 0.9].map((x) => foil.map(([dz, dy]) => [x, wingY + dy - 0.02 * (x / 0.9) ** 2, wingZ + dz]));
  body.grid(wingRows, () => "Carbon", { flip: false });
  for (const s of [-1, 1]) {
    body.box("PaintBlack", [s * 0.91, wingY - 0.02, wingZ + 0.01], [0.016, 0.24, 0.46], { taperZ: 0.86 });
    body.box("Paint", [s * 0.921, wingY - 0.02, wingZ - 0.01], [0.006, 0.05, 0.4]);
    body.box("Carbon", [s * 0.42, (wingY + 0.86) / 2 + 0.005, wingZ + 0.05], [0.018, wingY - 0.86 + 0.02, 0.2], { taperZ: 0.7, shearZ: -0.05 });
  }

  // ---- Tail ------------------------------------------------------------------------------------
  const zt = zTail - 0.004;
  body.box("PaintBlack", [0, 0.8, zt - 0.012], [1.7, 0.1, 0.024]);
  body.box("TailLight", [0, 0.782, zt - 0.03], [1.62, 0.026, 0.02]);
  for (const s of [-1, 1]) {
    body.box("TailLight", [s * 0.797, 0.715, zt - 0.03], [0.026, 0.16, 0.02]);
    body.box("TailLight", [s * 0.7, 0.648, zt - 0.03], [0.22, 0.026, 0.02]);
    body.box("TailLight", [s * 0.72, 0.715, zt - 0.022], [0.1, 0.05, 0.02]);
    body.box("Paint", [s * 0.66, 0.44, zt - 0.02], [0.34, 0.1, 0.04], { taperX: 0.92 });
  }
  body.box("TailLight", [0, 0.435, zt - 0.05], [0.05, 0.07, 0.02]);
  // Diffuser: ramp plus vertical strakes.
  body.quad("Carbon", [-0.78, 0.36, zt - 0.05], [0.78, 0.36, zt - 0.05], [0.72, 0.15, -1.72], [-0.72, 0.15, -1.72]);
  body.quad("Carbon", [0.8, 0.39, zt - 0.055], [0.8, 0.39, zt + 0.04], [-0.8, 0.39, zt + 0.04], [-0.8, 0.39, zt - 0.055]);
  body.quad("Carbon", [0.8, 0.355, zt - 0.055], [0.8, 0.39, zt - 0.055], [-0.8, 0.39, zt - 0.055], [-0.8, 0.355, zt - 0.055]);
  for (const x of [-0.72, -0.46, -0.23, 0.23, 0.46, 0.72]) body.box("Carbon", [x, 0.245, zt + 0.1], [0.014, 0.21, 0.36], { shearZ: -0.04 });
  // Exhausts.
  for (const s of [-1, 1]) {
    const ring = [];
    for (let k = 0; k <= 24; k++) {
      const a = (k / 24) * Math.PI * 2;
      const c = [Math.cos(a), Math.sin(a)];
      ring.push([[0.066, -0.0], [0.075, -0.085], [0.064, -0.09], [0.052, 0.02]].map(([r, dz]) => [s * 0.2 + c[0] * r, 0.52 + c[1] * r, zt + dz]));
    }
    body.grid(ring, () => "Chrome", { flip: true });
    const disc = Array.from({ length: 24 }, (_, k) => [Math.cos((k / 24) * Math.PI * 2) * 0.053 + s * 0.2, Math.sin((k / 24) * Math.PI * 2) * 0.053 + 0.52, zt - 0.02]);
    for (let k = 0; k < 24; k++) body.quad("Trim", [s * 0.2, 0.52, zt - 0.02], disc[(k + 1) % 24], disc[k], [s * 0.2, 0.52, zt - 0.02]);
  }

  // ---- Front -----------------------------------------------------------------------------------
  const splitter = [];
  for (let i = 0; i <= 16; i++) {
    const x = lerp(-0.98, 0.98, i / 16);
    splitter.push([x, 2.4 - 0.42 * Math.pow(Math.abs(x) / 0.98, 3)]);
  }
  for (let i = 0; i < 16; i++) {
    const [x0, z0] = splitter[i];
    const [x1, z1] = splitter[i + 1];
    body.quad("Carbon", [x0, 0.135, z0], [x1, 0.135, z1], [x1, 0.135, 1.6], [x0, 0.135, 1.6], [[x0, z0], [x1, z1], [x1, 1.6], [x0, 1.6]]);
    body.quad("Carbon", [x0, 0.11, z0], [x1, 0.11, z1], [x1, 0.135, z1], [x0, 0.135, z0]);
    body.quad("Carbon", [x0, 0.11, 1.6], [x1, 0.11, 1.6], [x1, 0.11, z1], [x0, 0.11, z0]);
  }
  for (const s of [-1, 1]) {
    body.box("Carbon", [s * 0.93, 0.15, 0.02], [0.05, 0.1, 1.72]);
    // Side intake ahead of the rear wheel.
    body.box("Trim", [s * 0.945, 0.56, -0.8], [0.09, 0.16, 0.2], { taperZ: 0.5 });
    // Mirrors.
    body.box("PaintBlack", [s * 0.79, 0.86, 0.52], [0.2, 0.018, 0.04]);
    body.box("Paint", [s * 0.91, 0.895, 0.5], [0.13, 0.085, 0.1], { taperX: 0.8, taperZ: 0.6 });
  }

  // Slim headlights that follow the fender crest.
  const strip = (z0, z1, s0, s1, material, offset) => {
    const n = 14;
    for (const sign of [-1, 1]) {
      const pts = [];
      for (let i = 0; i <= n; i++) {
        const z = lerp(z0, z1, i / n);
        const h = loft.half(z);
        pts.push([s0, s1].map((s) => {
          const f = s * (h.length - 1);
          const k = Math.min(Math.floor(f), h.length - 2);
          return [sign * lerp(h[k][0], h[k + 1][0], f - k), lerp(h[k][1], h[k + 1][1], f - k) + offset, z + offset * 0.6];
        }));
      }
      body.grid(pts, () => material, { flip: sign > 0 });
    }
  };
  strip(1.86, 2.2, 0.535, 0.575, "HeadLight", 0.006);
  strip(1.98, 2.24, 0.66, 0.69, "HeadLight", 0.006);

  // ---- Race numbers ------------------------------------------------------------------------------
  const decalTop = (material, height, xc, zc, w, l, facing) => {
    const n = 18;
    const pts = [];
    for (let i = 0; i <= n; i++) {
      for (let j = 0; j <= n; j++) {
        const u = i / n;
        const v = j / n;
        const x = xc - facing * (u - 0.5) * w;
        const z = zc + facing * (v - 0.5) * l;
        pts.push(body.vertex(material, [x, height(x, z) + 0.011, z], [0, 1, 0], [u, 1 - v]));
      }
    }
    for (let i = 0; i < n; i++) {
      for (let j = 0; j < n; j++) {
        const a = pts[i * (n + 1) + j];
        const b = pts[(i + 1) * (n + 1) + j];
        body.tri(material, a, b + 1, a + 1);
        body.tri(material, a, b, b + 1);
      }
    }
  };
  decalTop("NumberLight", canopyTop, 0, -0.24, 0.42, 0.56, 1);
  decalTop("NumberDark", (x, z) => loft.top(x, z), 0.5, 1.72, 0.3, 0.3, -1);
  const decalSide = (s, zc, yc, w, h) => {
    const n = 20;
    const pts = [];
    for (let i = 0; i <= n; i++) {
      for (let j = 0; j <= n; j++) {
        const z = zc - s * (i / n - 0.5) * w;
        const y = yc + (j / n - 0.5) * h;
        pts.push(body.vertex("NumberLight", [s * (loft.side(y, z) + 0.012), y, z], [s, 0, 0], [i / n, 1 - j / n]));
      }
    }
    for (let i = 0; i < n; i++) {
      for (let j = 0; j < n; j++) {
        const a = pts[i * (n + 1) + j];
        const b = pts[(i + 1) * (n + 1) + j];
        body.tri("NumberLight", a, b, b + 1);
        body.tri("NumberLight", a, b + 1, a + 1);
      }
    }
  };
  decalSide(1, 0.12, 0.4, 0.36, 0.28);
  decalSide(-1, 0.12, 0.4, 0.36, 0.28);
  // Tail number, facing the chase camera.
  const zn = zt - 0.028;
  body.quad("PaintBlack", [0.36, 0.625, zt - 0.01], [-0.36, 0.625, zt - 0.01], [-0.36, 0.75, zt - 0.01], [0.36, 0.75, zt - 0.01]);
  body.quad("NumberLight", [0.13, 0.55, zn], [-0.13, 0.55, zn], [-0.13, 0.765, zn], [0.13, 0.765, zn], [[0, 1], [1, 1], [1, 0], [0, 0]]);

  glb.node("body", { mesh: glb.mesh("body", body) });
  const wheels = {
    FL: [front, 1], FR: [front, -1], RL: [rear, 1], RR: [rear, -1],
  };
  let triangles = body.triangles;
  for (const [name, [axle, side]] of Object.entries(wheels)) {
    const wheel = buildWheel(axle.r, axle.w, side);
    triangles += wheel.triangles;
    glb.node(`wheel_${name}`, { mesh: glb.mesh(`wheel_${name}`, wheel), translation: [side * axle.x, axle.y, axle.z] });
  }
  glb.node("nozzle_L", { translation: [0.2, 0.52, zt - 0.09] });
  glb.node("nozzle_R", { translation: [-0.2, 0.52, zt - 0.09] });
  glb.write(resolve(outDir, "car.glb"));
  return triangles;
}

// -------------------------------------------------------------------------------------- traffic ---
const PALETTE = [
  // name, base colour, [occlusion, roughness, metallic], emissive
  ["Body", [255, 255, 255], [255, 88, 70], [0, 0, 0]],
  ["Glass", [10, 13, 16], [255, 18, 0], [0, 0, 0]],
  ["Rubber", [16, 16, 18], [255, 205, 0], [0, 0, 0]],
  ["Metal", [120, 122, 126], [255, 80, 230], [0, 0, 0]],
  ["Tail", [70, 4, 4], [255, 80, 0], [255, 10, 6]],
  ["Head", [230, 235, 240], [255, 50, 0], [255, 244, 224]],
  ["Trim", [14, 14, 16], [255, 170, 0], [0, 0, 0]],
  ["Cabin", [30, 26, 20], [255, 60, 0], [150, 104, 58]],
  ["Roof", [240, 220, 150], [255, 90, 0], [255, 168, 50]],
  ["Amber", [120, 60, 10], [255, 90, 0], [255, 92, 8]],
];

function toPalette(mesh) {
  const merged = new Mesh();
  const out = merged.part("Traffic");
  for (const [name, m] of mesh.parts) {
    const cell = PALETTE.findIndex((p) => p[0] === name);
    if (cell < 0) throw new Error(`no palette cell for ${name}`);
    const base = out.p.length / 3;
    for (const v of m.p) out.p.push(v);
    for (const v of m.n) out.n.push(v);
    for (const v of m.t) out.t.push(v);
    for (let i = 0; i < m.p.length / 3; i++) out.uv.push((cell + 0.5) / PALETTE.length, 0.5);
    for (const i of m.i) out.i.push(i + base);
  }
  return merged;
}

function trafficWheels(m, axles) {
  for (const a of axles) {
    for (const s of [-1, 1]) {
      const h = a.w / 2;
      m.latheX("Rubber", [[a.r * 0.62, -h], [a.r - 0.02, -h], [a.r, -h + 0.03], [a.r, h - 0.03], [a.r - 0.02, h], [a.r * 0.62, h]], 16, [s * a.x, a.y, a.z]);
      const face = s * (h - 0.02);
      const cap = [[0.001, face], [a.r * 0.63, face]];
      m.latheX("Metal", s > 0 ? cap.reverse() : cap, 14, [s * a.x, a.y, a.z]);
    }
  }
}

function buildSaloon({ length, width, belt, roofY, bonnet, boot, roofFrom, roofTo, tall = 0, taxi = false }) {
  const m = new Mesh();
  const L = length / 2;
  const W = width / 2;
  const axles = [
    { z: L - 0.86, y: 0.33, r: 0.33, arch: 0.38, w: 0.22, x: W - 0.14 },
    { z: -L + 0.88, y: 0.33, r: 0.33, arch: 0.38, w: 0.22, x: W - 0.14 },
  ];
  const loft = bodyLoft({
    steps: 2,
    axles,
    width: curve([[-L, W * 0.88], [-L + 0.25, W * 0.97], [0, W], [L - 0.35, W * 0.96], [L, W * 0.78]]),
    shoulder: curve([[-L, boot - 0.06], [-L + 0.3, boot], [-0.4, belt], [0.9, belt - 0.03], [L - 0.35, bonnet - 0.08], [L, bonnet - 0.24]]),
    valley: curve([[-L, boot - 0.04], [-L + 0.3, boot + 0.01], [0, belt + 0.01], [L - 0.35, bonnet - 0.03], [L, bonnet - 0.22]]),
    centre: curve([[-L, boot - 0.03], [-L + 0.3, boot + 0.02], [0, belt + 0.03], [0.9, belt], [L - 0.35, bonnet - 0.01], [L, bonnet - 0.2]]),
    sill: curve([[-L, 0.34], [-L + 0.4, 0.24], [L - 0.4, 0.22], [L, 0.3]]),
  });
  const stations = stationsFor(-L, L, 0.3, axles, 7);
  const rows = stations.map((z) => loft.section(z));
  const half = loft.half(0).length - 1;
  m.grid(rows, (_, j) => ((j < half ? j : 2 * half - 1 - j) < 2 ? "Trim" : "Body"));
  for (const [row, facing] of [[rows[rows.length - 1], 1], [rows[0], -1]]) {
    const cy = row.reduce((s, p) => s + p[1], 0) / row.length;
    const c = m.vertex("Body", [0, cy, row[0][2]], [0, 0, facing]);
    const v = row.map((p) => m.vertex("Body", p, [0, 0, facing]));
    for (let i = 0; i < v.length; i++) {
      const n = v[(i + 1) % v.length];
      if (facing > 0) m.tri("Body", c, n, v[i]);
      else m.tri("Body", c, v[i], n);
    }
  }
  for (const a of axles) wheelWell(m, "Trim", a, W * 0.55, W * 0.93);

  const [r0, r1] = [roofFrom, roofTo];
  const baseFront = r1 + 0.75;
  const baseRear = Math.max(-L + 0.06, r0 - (tall ? 0.22 : 0.62));
  const roof = curve([[baseRear, belt - 0.02], [r0, roofY - 0.03], [(r0 + r1) / 2, roofY], [r1, roofY - 0.04], [baseFront, belt - 0.04]]);
  const n = 14;
  const N = 6;
  const cab = [];
  const zs = [];
  for (let i = 0; i <= n; i++) {
    const z = lerp(baseRear, baseFront, i / n);
    zs.push(z);
    const base = loft.top(W * 0.8, z) - 0.03;
    const top = Math.max(roof(z), base + 0.01);
    const w = W * lerp(0.9, 0.86, (top - base) / (roofY - belt + 0.05));
    cab.push(Array.from({ length: 2 * N + 1 }, (_, j) => {
      const s = (j - N) / N;
      const a = (s * Math.PI) / 2;
      const y = Math.pow(Math.max(Math.cos(a), 0), 0.42);
      return [w * Math.sign(s) * Math.pow(Math.abs(Math.sin(a)), 0.5) * lerp(1, 0.8, y), base + (top - base) * y, z];
    }));
  }
  m.grid(cab, (i, j) => {
    const z = (zs[i] + zs[i + 1]) / 2;
    const s = Math.abs(j + 0.5 - N) / N;
    const isRoof = z < r1 + 0.05 && z > r0 - 0.05 && s < 0.62;
    if (isRoof) return "Body";
    if (z < r1 && z > r0 && Math.abs(z - (r0 + r1) / 2) < 0.12) return "Trim";
    return "Glass";
  });

  // Lights and trim. The rear is what the player looks at.
  const yl = boot - 0.17;
  for (const s of [-1, 1]) {
    m.box("Tail", [s * (W * 0.66), yl, -L - 0.004], [W * 0.36, 0.1, 0.03]);
    m.box("Tail", [s * (W * 0.79), yl - 0.05, -L + 0.01], [0.07, 0.17, 0.05]);
    m.box("Head", [s * (W * 0.58), bonnet - 0.33, L - 0.01], [0.28, 0.08, 0.05]);
    m.box("Body", [s * (W + 0.04), belt + 0.05, 0.75], [0.16, 0.1, 0.09]);
  }
  m.box("Tail", [0, roofY - 0.1 - tall * 0.02, baseRear + 0.36], [0.3, 0.02, 0.03]);
  m.box("Metal", [0, yl - 0.02, -L - 0.004], [0.46, 0.1, 0.02]);
  m.box("Trim", [0, 0.36, -L + 0.02], [W * 1.62, 0.16, 0.08]);
  if (taxi) m.box("Roof", [0, roofY + 0.08, (r0 + r1) / 2], [0.62, 0.15, 0.2], { taperX: 0.9 });
  trafficWheels(m, axles);
  return m;
}

function roundedBox(m, material, [cx, cy, cz], [sx, sy, sz], radius, pick = null) {
  const seg = 3;
  const outline = [];
  const corners = [[1, 1, 0], [-1, 1, 1], [-1, -1, 2], [1, -1, 3]];
  for (const [qx, qy, q] of corners) {
    for (let k = 0; k <= seg; k++) {
      const a = ((q + k / seg) * Math.PI) / 2;
      outline.push([qx * (sx / 2 - radius) + Math.cos(a) * radius, qy * (sy / 2 - radius) + Math.sin(a) * radius]);
    }
  }
  outline.push(outline[0]);
  const zs = [-sz / 2, -sz / 2 + radius * 0.4, sz / 2 - radius * 0.4, sz / 2];
  const inset = [radius * 0.45, 0, 0, radius * 0.45];
  const rows = zs.map((z, i) => outline.map(([x, y]) => [cx + x * (1 - inset[i] / (sx / 2)), cy + y * (1 - inset[i] / (sy / 2)), cz + z]));
  m.grid(rows, (i, j) => (pick ? pick(i, j) : material), { flip: true });
  for (const [row, facing] of [[rows[0], -1], [rows[3], 1]]) {
    const c = m.vertex(material, [cx, cy, row[0][2]], [0, 0, facing]);
    const v = row.map((p) => m.vertex(material, p, [0, 0, facing]));
    for (let i = 0; i < v.length - 1; i++) {
      if (facing > 0) m.tri(material, c, v[i], v[i + 1]);
      else m.tri(material, c, v[i + 1], v[i]);
    }
  }
}

function buildVan() {
  const m = new Mesh();
  const L = 2.75;
  roundedBox(m, "Body", [0, 1.52, -0.55], [2.02, 2.24, 4.3], 0.16);
  roundedBox(m, "Body", [0, 0.92, 2.0], [1.94, 1.0, 1.4], 0.18);
  // Windscreen wedge.
  m.quad("Glass", [-0.9, 1.35, 2.35], [0.9, 1.35, 2.35], [0.86, 2.3, 1.6], [-0.86, 2.3, 1.6]);
  for (const s of [-1, 1]) {
    const q = [[s * 0.985, 1.35, 2.3], [s * 0.985, 1.35, 1.0], [s * 0.985, 2.15, 1.0], [s * 0.985, 2.15, 1.72]];
    m.quad("Glass", ...(s > 0 ? q : q.reverse()));
    m.box("Tail", [s * 0.92, 1.15, -L + 0.035], [0.12, 0.42, 0.05]);
    m.box("Amber", [s * 0.92, 0.87, -L + 0.035], [0.12, 0.1, 0.05]);
    m.box("Head", [s * 0.72, 0.86, 2.7], [0.3, 0.14, 0.05]);
    m.box("Glass", [s * 0.42, 1.95, -L + 0.04], [0.68, 0.6, 0.03]);
    m.box("Trim", [s * 1.12, 1.6, 1.85], [0.18, 0.3, 0.1]);
  }
  m.box("Trim", [0, 1.4, -L + 0.045], [0.03, 2.0, 0.03]);
  m.box("Trim", [0, 0.46, -L + 0.02], [1.94, 0.18, 0.14]);
  m.box("Metal", [0.42, 0.95, -L + 0.04], [0.42, 0.11, 0.03]);
  m.box("Tail", [0, 2.56, -L + 0.06], [0.36, 0.035, 0.04]);
  trafficWheels(m, [{ z: 1.75, y: 0.36, r: 0.36, w: 0.24, x: 0.88 }, { z: -1.75, y: 0.36, r: 0.36, w: 0.24, x: 0.88 }]);
  return m;
}

function buildBus() {
  const m = new Mesh();
  const L = 4.6;
  roundedBox(m, "Body", [0, 1.72, 0], [2.42, 2.72, L * 2], 0.2);
  for (const s of [-1, 1]) {
    for (let k = 0; k < 6; k++) m.box("Cabin", [s * 1.2, 2.05, -3.6 + k * 1.42], [0.04, 0.86, 1.26]);
    m.box("Tail", [s * 1.0, 1.02, -L - 0.005], [0.2, 0.34, 0.04]);
    m.box("Tail", [s * 1.0, 2.86, -L + 0.04], [0.2, 0.08, 0.05]);
    m.box("Amber", [s * 1.0, 1.32, -L - 0.005], [0.2, 0.14, 0.04]);
    m.box("Head", [s * 0.86, 0.82, L], [0.34, 0.18, 0.05]);
  }
  m.box("Cabin", [0, 2.12, -L - 0.002], [1.9, 0.72, 0.03]);
  m.box("Roof", [0, 2.72, -L + 0.01], [1.1, 0.24, 0.05]);
  m.box("Glass", [0, 1.95, L], [2.2, 1.3, 0.04]);
  m.box("Trim", [0, 0.44, 0], [2.3, 0.24, L * 2 - 0.3]);
  m.box("Trim", [0, 1.1, -L - 0.002], [1.4, 0.5, 0.03]);
  m.box("Metal", [0, 0.72, -L - 0.005], [0.5, 0.12, 0.03]);
  trafficWheels(m, [{ z: 2.9, y: 0.48, r: 0.48, w: 0.3, x: 1.04 }, { z: -2.7, y: 0.48, r: 0.48, w: 0.3, x: 1.04 }]);
  return m;
}

function buildTraffic() {
  const glb = new Glb("rainline generate-models.mjs");
  const base = glb.texture(palettePng(PALETTE.map((p) => p[1])), 1);
  const mr = glb.texture(palettePng(PALETTE.map((p) => p[2])), 1);
  const emissive = glb.texture(palettePng(PALETTE.map((p) => p[3])), 1);
  glb.material("Traffic", {
    pbrMetallicRoughness: { baseColorTexture: { index: base }, metallicRoughnessTexture: { index: mr }, metallicFactor: 1, roughnessFactor: 1 },
    emissiveTexture: { index: emissive },
    emissiveFactor: [1, 1, 1],
    extensions: { KHR_materials_emissive_strength: { emissiveStrength: 3.2 } },
  });
  const vehicles = {
    saloon: buildSaloon({ length: 4.6, width: 1.84, belt: 0.92, roofY: 1.42, bonnet: 0.92, boot: 0.98, roofFrom: -0.95, roofTo: 0.35 }),
    taxi: buildSaloon({ length: 4.7, width: 1.86, belt: 0.95, roofY: 1.5, bonnet: 0.95, boot: 1.0, roofFrom: -1.1, roofTo: 0.35, taxi: true }),
    van: buildVan(),
    bus: buildBus(),
  };
  const counts = {};
  for (const [name, mesh] of Object.entries(vehicles)) {
    glb.node(name, { mesh: glb.mesh(name, toPalette(mesh)) });
    counts[name] = mesh.triangles;
  }
  glb.write(resolve(outDir, "traffic.glb"));
  return counts;
}

mkdirSync(outDir, { recursive: true });
console.log("car.glb triangles:", buildPlayerCar());
console.log("traffic.glb triangles:", buildTraffic());
