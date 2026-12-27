/** Port of `engine/Mesh.kt`: position, packed tangent frame, uv0 and uv1 in one interleaved buffer. */
type V3 = [number, number, number];
type V2 = [number, number];

const cross = (a: V3, b: V3): V3 => [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]];
const norm = (a: V3): V3 => {
  const l = Math.hypot(a[0], a[1], a[2]) || 1;
  return [a[0] / l, a[1] / l, a[2] / l];
};
const sub = (a: V3, b: V3): V3 => [a[0] - b[0], a[1] - b[1], a[2] - b[2]];

export const STRIDE = 36;

/** Quaternion for the frame (t, n x t, n), w kept positive for a right-handed bitangent. */
function frame(n: V3, t: V3): [number, number, number, number] {
  const b = cross(n, t);
  const [m00, m10, m20] = t;
  const [m01, m11, m21] = b;
  const [m02, m12, m22] = n;
  const trace = m00 + m11 + m22;
  let q: [number, number, number, number];
  if (trace > 0) {
    const s = Math.sqrt(trace + 1) * 2;
    q = [(m21 - m12) / s, (m02 - m20) / s, (m10 - m01) / s, s / 4];
  } else if (m00 > m11 && m00 > m22) {
    const s = Math.sqrt(1 + m00 - m11 - m22) * 2;
    q = [s / 4, (m01 + m10) / s, (m02 + m20) / s, (m21 - m12) / s];
  } else if (m11 > m22) {
    const s = Math.sqrt(1 + m11 - m00 - m22) * 2;
    q = [(m01 + m10) / s, s / 4, (m12 + m21) / s, (m02 - m20) / s];
  } else {
    const s = Math.sqrt(1 + m22 - m00 - m11) * 2;
    q = [(m02 + m20) / s, (m12 + m21) / s, s / 4, (m10 - m01) / s];
  }
  if (q[3] < 0) q = [-q[0], -q[1], -q[2], -q[3]];
  if (q[3] < 1 / 32767) q[3] = 1 / 32767;
  return q;
}

export class MeshBuilder {
  p: number[] = [];
  q: number[] = [];
  uv0: number[] = [];
  uv1: number[] = [];
  indices: number[] = [];

  get vertexCount() {
    return this.p.length / 3;
  }

  vertex(p: V3, n: V3, t: V3, uv: V2, extra: V2 = [0, 0]) {
    const nn = norm(n);
    const d = nn[0] * t[0] + nn[1] * t[1] + nn[2] * t[2];
    const tt = norm([t[0] - nn[0] * d, t[1] - nn[1] * d, t[2] - nn[2] * d]);
    this.p.push(...p);
    this.q.push(...frame(nn, tt));
    this.uv0.push(...uv);
    this.uv1.push(...extra);
    return this.vertexCount - 1;
  }

  /** a-b-c-d counter-clockwise from the front. */
  quad(a: V3, b: V3, c: V3, d: V3, uv: [V2, V2, V2, V2] = [[0, 0], [1, 0], [1, 1], [0, 1]], extra: V2 = [0, 0]) {
    const n = cross(sub(b, a), sub(d, a));
    const t = norm(sub(b, a));
    const i = [a, b, c, d].map((p, k) => this.vertex(p, n, t, uv[k], extra));
    this.indices.push(i[0], i[1], i[2], i[0], i[2], i[3]);
    return this;
  }

  box([cx, cy, cz]: V3, [sx, sy, sz]: V3, extra: V2 = [0, 0], uvScale = 1) {
    const [x, y, z] = [sx / 2, sy / 2, sz / 2];
    const at = (dx: number, dy: number, dz: number): V3 => [cx + dx * x, cy + dy * y, cz + dz * z];
    const uv = (w: number, h: number): [V2, V2, V2, V2] => [[0, 0], [w * uvScale, 0], [w * uvScale, h * uvScale], [0, h * uvScale]];
    this.quad(at(-1, -1, 1), at(1, -1, 1), at(1, 1, 1), at(-1, 1, 1), uv(sx, sy), extra);
    this.quad(at(1, -1, -1), at(-1, -1, -1), at(-1, 1, -1), at(1, 1, -1), uv(sx, sy), extra);
    this.quad(at(1, -1, 1), at(1, -1, -1), at(1, 1, -1), at(1, 1, 1), uv(sz, sy), extra);
    this.quad(at(-1, -1, -1), at(-1, -1, 1), at(-1, 1, 1), at(-1, 1, -1), uv(sz, sy), extra);
    this.quad(at(-1, 1, 1), at(1, 1, 1), at(1, 1, -1), at(-1, 1, -1), uv(sx, sz), extra);
    this.quad(at(-1, -1, -1), at(1, -1, -1), at(1, -1, 1), at(-1, -1, 1), uv(sx, sz), extra);
    return this;
  }

  /** Open tube of rings [radius, offset] along `axis`, uv0.y runs 0..1 from first to last ring. */
  tube(rings: V2[], segments: number, axis: "y" | "z", centre: V3 = [0, 0, 0], extra: V2 = [0, 0]) {
    const base = this.vertexCount;
    rings.forEach(([r, o], k) => {
      const [ra, oa] = rings[Math.max(0, k - 1)];
      const [rb, ob] = rings[Math.min(rings.length - 1, k + 1)];
      const slope = -(rb - ra) / (ob - oa || 1);
      for (let s = 0; s <= segments; s++) {
        const a = (s / segments) * Math.PI * 2;
        const [c, d] = [Math.cos(a), Math.sin(a)];
        const p: V3 = axis === "y" ? [centre[0] + c * r, centre[1] + o, centre[2] + d * r] : [centre[0] + c * r, centre[1] + d * r, centre[2] + o];
        const n: V3 = axis === "y" ? [c, slope, d] : [c, d, slope];
        const t: V3 = axis === "y" ? [-d, 0, c] : [-d, c, 0];
        this.vertex(p, n, t, [s / segments, k / (rings.length - 1)], extra);
      }
    });
    const w = segments + 1;
    for (let k = 0; k < rings.length - 1; k++) {
      for (let s = 0; s < segments; s++) {
        const a = base + k * w + s;
        if (axis === "y") this.indices.push(a, a + w, a + 1, a + 1, a + w, a + w + 1);
        else this.indices.push(a, a + 1, a + w, a + 1, a + w + 1, a + w);
      }
    }
    return this;
  }

  /** Repeats the geometry, writing the copy number into uv1.x. Used where instancing is unavailable. */
  repeat(count: number) {
    const n = this.vertexCount;
    const src = { p: [...this.p], q: [...this.q], uv0: [...this.uv0], uv1: [...this.uv1], indices: [...this.indices] };
    for (let c = 1; c < count; c++) {
      this.p.push(...src.p);
      this.q.push(...src.q);
      this.uv0.push(...src.uv0);
      for (let i = 0; i < n; i++) this.uv1.push(src.uv1[i * 2] + c, src.uv1[i * 2 + 1]);
      for (const i of src.indices) this.indices.push(i + n * c);
    }
    return this;
  }

  interleaved(): Uint8Array {
    const n = this.vertexCount;
    const buffer = new ArrayBuffer(n * STRIDE);
    const view = new DataView(buffer);
    for (let i = 0; i < n; i++) {
      const o = i * STRIDE;
      for (let k = 0; k < 3; k++) view.setFloat32(o + k * 4, this.p[i * 3 + k], true);
      for (let k = 0; k < 4; k++) view.setInt16(o + 12 + k * 2, Math.round(this.q[i * 4 + k] * 32767), true);
      for (let k = 0; k < 2; k++) view.setFloat32(o + 20 + k * 4, this.uv0[i * 2 + k], true);
      for (let k = 0; k < 2; k++) view.setFloat32(o + 28 + k * 4, this.uv1[i * 2 + k], true);
    }
    return new Uint8Array(buffer);
  }
}
