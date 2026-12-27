/**
 * Procedural maps, ported from `engine/ProceduralTextures.kt` and `engine/EnvironmentGenerator.kt`.
 * Everything is synthesised at start-up; nothing is downloaded.
 */
export interface Pixels {
  size: number;
  height: number;
  data: Uint8Array;
}

/** Value noise that tiles exactly over `period` cells. */
class TileNoise {
  private table = new Float32Array(4096);
  constructor(seed: number) {
    let s = seed | 0;
    for (let i = 0; i < this.table.length; i++) {
      s = (Math.imul(s, 1664525) + 1013904223) | 0;
      this.table[i] = ((s >>> 8) & 0xffff) / 65535;
    }
  }
  private cell(x: number, y: number) {
    return this.table[(Math.imul(x, 73) + Math.imul(y, 1181)) & 4095];
  }
  at(u: number, v: number, period: number) {
    const x = u * period;
    const y = v * period;
    const x0 = Math.floor(x);
    const y0 = Math.floor(y);
    let fx = x - x0;
    let fy = y - y0;
    fx = fx * fx * (3 - 2 * fx);
    fy = fy * fy * (3 - 2 * fy);
    const xa = ((x0 % period) + period) % period;
    const ya = ((y0 % period) + period) % period;
    const xb = (xa + 1) % period;
    const yb = (ya + 1) % period;
    const a = this.cell(xa, ya) + (this.cell(xb, ya) - this.cell(xa, ya)) * fx;
    const b = this.cell(xa, yb) + (this.cell(xb, yb) - this.cell(xa, yb)) * fx;
    return a + (b - a) * fy;
  }
  fbm(u: number, v: number, period: number, octaves: number) {
    let sum = 0;
    let amp = 0.5;
    let total = 0;
    for (let i = 0; i < octaves; i++) {
      sum += this.at(u, v, period << i) * amp;
      total += amp;
      amp *= 0.55;
    }
    return sum / total;
  }
}

const byte = (v: number) => Math.max(0, Math.min(255, Math.round(v * 255)));
const smooth = (a: number, b: number, x: number) => {
  const t = Math.max(0, Math.min(1, (x - a) / (b - a)));
  return t * t * (3 - 2 * t);
};

function build(size: number, fn: (u: number, v: number, out: number[]) => void): Pixels {
  const data = new Uint8Array(size * size * 4);
  const out = [0, 0, 0, 1];
  for (let y = 0; y < size; y++) {
    for (let x = 0; x < size; x++) {
      out[3] = 1;
      fn((x + 0.5) / size, (y + 0.5) / size, out);
      const o = (y * size + x) * 4;
      for (let c = 0; c < 4; c++) data[o + c] = byte(out[c]);
    }
  }
  return { size, height: size, data };
}

/** Tangent-space normal map from a tiling height field. */
function normalFrom(height: Float32Array, size: number, strength: number, blue?: Float32Array): Pixels {
  const data = new Uint8Array(size * size * 4);
  const h = (x: number, y: number) => height[((y + size) % size) * size + ((x + size) % size)];
  for (let y = 0; y < size; y++) {
    for (let x = 0; x < size; x++) {
      const nx = (h(x - 1, y) - h(x + 1, y)) * strength;
      const ny = (h(x, y - 1) - h(x, y + 1)) * strength;
      const l = 1 / Math.sqrt(nx * nx + ny * ny + 1);
      const o = (y * size + x) * 4;
      data[o] = byte(nx * l * 0.5 + 0.5);
      data[o + 1] = byte(ny * l * 0.5 + 0.5);
      data[o + 2] = blue ? byte(blue[y * size + x]) : byte(l * 0.5 + 0.5);
      data[o + 3] = 255;
    }
  }
  return { size, height: size, data };
}

const field = (size: number, fn: (u: number, v: number) => number) => {
  const h = new Float32Array(size * size);
  for (let y = 0; y < size; y++) for (let x = 0; x < size; x++) h[y * size + x] = fn((x + 0.5) / size, (y + 0.5) / size);
  return h;
};

export function asphalt(size: number) {
  const n = new TileNoise(11);
  const height = field(size, (u, v) => n.at(u, v, 128) * 0.5 + n.at(u + 0.37, v + 0.11, 64) * 0.3 + n.fbm(u, v, 8, 3) * 0.2);
  let i = 0;
  const albedo = build(size, (u, v, out) => {
    const h = height[i++];
    const tar = n.fbm(u + 0.21, v + 0.43, 4, 4);
    const chip = smooth(0.7, 0.86, n.at(u + 0.13, v + 0.71, 128));
    const g = 0.2 + h * 0.1 + tar * 0.07 + chip * 0.12;
    out[0] = g * 0.99;
    out[1] = g;
    out[2] = g * 1.04;
    out[3] = h;
  });
  return { albedo, normal: normalFrom(height, size, 1.5) };
}

/** r = where water settles, gb = slow undulation used to bend reflections. */
export function puddles(size: number) {
  const n = new TileNoise(29);
  return build(size, (u, v, out) => {
    out[0] = smooth(0.24, 0.74, n.fbm(u, v, 5, 5));
    out[1] = n.fbm(u + 0.31, v, 12, 3);
    out[2] = n.fbm(u, v + 0.57, 12, 3);
  });
}

export function brick(size: number) {
  const n = new TileNoise(43);
  const rows = 16;
  const cols = 8;
  const locate = (u: number, v: number) => {
    const row = Math.floor(v * rows);
    const x = u * cols + (row % 2) * 0.5;
    const col = Math.floor(x) % cols;
    const fx = x - Math.floor(x);
    const fy = v * rows - row;
    const edge = Math.min(Math.min(fx, 1 - fx) * 2.0, Math.min(fy, 1 - fy));
    return { face: smooth(0.045, 0.12, edge), id: n.at((col + 0.5) / 32, (row + 0.5) / 32, 32) };
  };
  const height = field(size, (u, v) => locate(u, v).face * 0.8 + n.at(u, v, 64) * 0.2);
  const albedo = build(size, (u, v, out) => {
    const { face, id } = locate(u, v);
    const grime = n.fbm(u, v, 4, 4);
    const k = (0.62 + id * 0.55) * (0.65 + grime * 0.6);
    out[0] = face * 0.46 * k + (1 - face) * 0.3;
    out[1] = face * 0.27 * k + (1 - face) * 0.29;
    out[2] = face * 0.22 * k + (1 - face) * 0.28;
  });
  return { albedo, normal: normalFrom(height, size, 1.8) };
}

/** Alpha = rust coverage. */
export function rustyMetal(size: number) {
  const n = new TileNoise(71);
  const rust = field(size, (u, v) => smooth(0.5, 0.68, n.fbm(u, v, 6, 5)));
  const height = field(size, (u, v) => n.at(u, v, 64) * 0.3);
  for (let i = 0; i < height.length; i++) height[i] += rust[i] * 0.5;
  let i = 0;
  const albedo = build(size, (u, v, out) => {
    const r = rust[i++];
    const t = n.at(u, v, 48);
    out[0] = (1 - r) * 0.2 + r * (0.42 + t * 0.2);
    out[1] = (1 - r) * 0.23 + r * (0.22 + t * 0.1);
    out[2] = (1 - r) * 0.25 + r * (0.12 + t * 0.05);
    out[3] = r;
  });
  return { albedo, normal: normalFrom(height, size, 2) };
}

/** 2x2 twill. rg = fibre normal, b = brightness. */
export function carbonWeave(size: number) {
  const cells = 8;
  return build(size, (u, v, out) => {
    const cx = Math.floor(u * cells);
    const cy = Math.floor(v * cells);
    const fx = u * cells - cx;
    const fy = v * cells - cy;
    const warp = (cx + cy) % 4 < 2;
    const across = warp ? fx : fy;
    const bend = (across - 0.5) * 1.1;
    out[0] = 0.5 + (warp ? bend * 0.5 : 0);
    out[1] = 0.5 + (warp ? 0 : bend * 0.5);
    out[2] = (warp ? 0.72 : 0.3) * (1 - Math.abs(bend) * 0.5);
  });
}

/** Beads of water. rg = lens normal, b = coverage. */
export function droplets(size: number) {
  const height = new Float32Array(size * size);
  const cover = new Float32Array(size * size);
  let s = 1234567;
  const rnd = () => ((s = (Math.imul(s, 1664525) + 1013904223) | 0) >>> 8) / 16777216;
  const count = Math.round((size * size) / 420);
  for (let d = 0; d < count; d++) {
    const cx = rnd() * size;
    const cy = rnd() * size;
    const big = rnd();
    const r = (0.004 + 0.017 * big * big * big) * size;
    const stretch = 1 + rnd() * 0.5;
    for (let y = -Math.ceil(r * 1.6); y <= r * 1.6; y++) {
      for (let x = -Math.ceil(r); x <= r; x++) {
        const q = (x * x + (y * y) / (stretch * stretch)) / (r * r);
        if (q >= 1) continue;
        const o = ((Math.floor(cy + y) + size * 2) % size) * size + ((Math.floor(cx + x) + size * 2) % size);
        height[o] = Math.max(height[o], Math.sqrt(1 - q) * r);
        cover[o] = Math.max(cover[o], smooth(1, 0.7, q));
      }
    }
  }
  return normalFrom(height, size, 0.55, cover);
}

// ------------------------------------------------------------------------------ canvas-drawn maps ---
type SignStyle = [string, string, string];
const WIDE: SignStyle[] = [
  ["HOTEL", "#ff9a2e", "#ff4a1c"],
  ["NOODLES", "#ff3b30", "#ffb347"],
  ["ARCADE", "#22d6e8", "#ff3d6e"],
  ["GARAGE", "#ffd45c", "#ff8a1c"],
  ["24 HOURS", "#35e0c4", "#1f9dff"],
  ["CINEMA", "#ffe2b0", "#ff3b30"],
  ["KARAOKE", "#ff4f8b", "#31c9ff"],
  ["PARKING", "#4fb4ff", "#4fb4ff"],
];
const TALL: SignStyle[] = [
  ["BAR", "#ff3b30", "#ff9a2e"],
  ["RAMEN", "#ff9a2e", "#ff3b30"],
  ["CLUB", "#31c9ff", "#ff4f8b"],
  ["SUSHI", "#35e0c4", "#ffe2b0"],
  ["JAZZ", "#ffb347", "#22d6e8"],
  ["CAFE", "#ffe2b0", "#ff8a1c"],
  ["DELI", "#22d6e8", "#35e0c4"],
  ["PAWN", "#ffd45c", "#ff3b30"],
];

export function neonAtlas(size: number): Pixels {
  const canvas = document.createElement("canvas");
  canvas.width = canvas.height = size;
  const g = canvas.getContext("2d", { willReadFrequently: true })!;
  g.fillStyle = "#020304";
  g.fillRect(0, 0, size, size);
  const cell = size / 4;
  g.textAlign = "center";
  g.textBaseline = "middle";
  g.lineJoin = "round";
  const draw = (index: number, [text, colour, frame]: SignStyle, tall: boolean) => {
    g.save();
    g.beginPath();
    g.rect((index % 4) * cell, Math.floor(index / 4) * cell, cell, cell);
    g.clip();
    g.translate((index % 4) * cell, Math.floor(index / 4) * cell);
    // Signs are 2:1 or 1:2 but stored in square cells, so draw them pre-squashed.
    const w = tall ? 256 : 512;
    const h = tall ? 512 : 256;
    g.scale(cell / w, cell / h);
    g.lineWidth = 9;
    g.strokeStyle = g.shadowColor = frame;
    g.shadowBlur = 22;
    g.beginPath();
    g.roundRect(22, 22, w - 44, h - 44, 26);
    g.stroke();
    g.stroke();
    g.fillStyle = g.shadowColor = colour;
    g.shadowBlur = 26;
    const font = (px: number) => `700 ${px}px "Barlow Condensed", "Arial Narrow", "Roboto Condensed", sans-serif`;
    if (tall) {
      const step = 420 / text.length;
      g.font = font(Math.min(150, step * 1.12));
      for (let i = 0; i < text.length; i++) for (let k = 0; k < 2; k++) g.fillText(text[i], w / 2, 46 + step * (i + 0.54), 170);
    } else {
      g.font = font(150);
      for (let k = 0; k < 2; k++) g.fillText(text, w / 2, h / 2 + 8, w - 96);
    }
    g.restore();
  };
  WIDE.forEach((s, i) => draw(i, s, false));
  TALL.forEach((s, i) => draw(i + 8, s, true));
  return { size, height: size, data: new Uint8Array(g.getImageData(0, 0, size, size).data.buffer) };
}

export function skyline(width: number, height: number): Pixels {
  const canvas = document.createElement("canvas");
  canvas.width = width;
  canvas.height = height;
  const g = canvas.getContext("2d", { willReadFrequently: true })!;
  const sky = g.createLinearGradient(0, 0, 0, height);
  sky.addColorStop(0, "#060a10");
  sky.addColorStop(0.45, "#0d202a");
  sky.addColorStop(0.78, "#284a55");
  sky.addColorStop(0.93, "#4d5f62");
  sky.addColorStop(1, "#66706a");
  g.fillStyle = sky;
  g.fillRect(0, 0, width, height);
  let s = 99;
  const rnd = () => ((s = (Math.imul(s, 1664525) + 1013904223) | 0) >>> 8) / 16777216;
  const layers = [
    { colour: "#1a333d", low: 0.3, high: 0.66, step: 0.035, lit: 0.1 },
    { colour: "#10232c", low: 0.22, high: 0.55, step: 0.045, lit: 0.2 },
    { colour: "#0a161d", low: 0.12, high: 0.36, step: 0.055, lit: 0.3 },
  ];
  for (const layer of layers) {
    for (let x = -0.02; x < 1.02; ) {
      const w = layer.step * (0.6 + rnd());
      // Towers crowd towards the vanishing point.
      const centre = 1 - Math.min(1, Math.abs(x + w / 2 - 0.5) * 2.2);
      const h = (layer.low + (layer.high - layer.low) * rnd() * (0.45 + 0.55 * centre)) * height;
      const px = Math.round(x * width);
      const pw = Math.ceil(w * width) + 1;
      g.fillStyle = layer.colour;
      g.fillRect(px, height - h, pw, h);
      if (rnd() < 0.3) g.fillRect(px + pw * 0.45, height - h - height * 0.05, 2, height * 0.05);
      for (let wy = height - h + 5; wy < height - 6; wy += 6) {
        for (let wx = px + 3; wx < px + pw - 4; wx += 5) {
          if (rnd() > layer.lit) continue;
          const warm = rnd() < 0.72;
          g.fillStyle = `rgba(${warm ? "255,190,120" : "150,215,255"},${0.25 + rnd() * 0.65})`;
          g.fillRect(wx, wy, 2, 3);
        }
      }
      x += w * (0.75 + rnd() * 0.5);
    }
  }
  // Ground haze.
  const haze = g.createLinearGradient(0, height * 0.55, 0, height);
  haze.addColorStop(0, "rgba(40,66,74,0)");
  haze.addColorStop(1, "rgba(92,104,102,0.88)");
  g.fillStyle = haze;
  g.fillRect(0, 0, width, height);
  const data = new Uint8Array(g.getImageData(0, 0, width, height).data.buffer);
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      const top = smooth(0, 0.3, y / height);
      const sides = smooth(0, 0.12, Math.min(x, width - 1 - x) / width);
      data[(y * width + x) * 4 + 3] = byte(top * sides);
    }
  }
  return { size: width, height, data };
}

// -------------------------------------------------------------------------------- image-based light ---
interface Lobe {
  d: [number, number, number];
  c: [number, number, number];
  s: number;
}

function cityLobes(): Lobe[] {
  const lobes: Lobe[] = [];
  const push = (x: number, y: number, z: number, c: [number, number, number], s: number) => {
    const l = Math.hypot(x, y, z);
    lobes.push({ d: [x / l, y / l, z / l], c, s });
  };
  // Street lamps marching away in both directions.
  for (const side of [-1, 1]) for (const dir of [-1, 1]) for (let k = 0; k < 4; k++) push(side * 5.6, 6.4, dir * (8 + k * 30), [9, 5.8, 3.0], 0.036 / (1 + k * 0.5));
  // Shop fronts and neon at street level.
  const neon: [number, number, number][] = [[1.9, 0.6, 0.2], [0.14, 1.2, 1.45], [1.5, 0.16, 0.26], [1.6, 1.1, 0.66], [0.2, 0.7, 1.65], [1.8, 0.9, 0.3]];
  let k = 0;
  for (const side of [-1, 1]) for (let z = -46; z <= 46; z += 11.5) push(side * 12.6, 1.6 + ((k * 7) % 5) * 1.5, z + (k % 3) * 2, neon[k++ % neon.length], 0.06);
  // Lit windows higher up.
  for (const side of [-1, 1]) for (let i = 0; i < 16; i++) push(side * 13, 9 + ((i * 13) % 17), -40 + ((i * 29) % 80), i % 3 ? [1.0, 0.68, 0.42] : [0.46, 0.72, 0.95], 0.03);
  return lobes;
}

export interface Environment {
  faceSize: number;
  levels: Float32Array[];
  sh: Float32Array;
}

/**
 * Night-street environment evaluated analytically per mip: each light is a Gaussian lobe that widens
 * with roughness, which stands in for GGX prefiltering without a GPU pass.
 */
export function cityEnvironment(faceSize = 128): Environment {
  const lobes = cityLobes();
  const evaluate = (x: number, y: number, z: number, blur: number, out: number[]) => {
    const up = Math.max(0, y);
    const horizon = Math.exp(-(y * y) / (0.05 + blur));
    const down = smooth(0.05, -0.45, y);
    out[0] = 0.012 + horizon * 0.066 + up * 0.006;
    out[1] = 0.022 + horizon * 0.074 + up * 0.014;
    out[2] = 0.03 + horizon * 0.072 + up * 0.026;
    for (let c = 0; c < 3; c++) out[c] *= 1 - 0.7 * down;
    for (const l of lobes) {
      const dot = x * l.d[0] + y * l.d[1] + z * l.d[2];
      const v = l.s * l.s + blur;
      if (dot < 1 - 11.5 * v) continue;
      const w = Math.exp((dot - 1) / v) * ((l.s * l.s) / v);
      out[0] += l.c[0] * w;
      out[1] += l.c[1] * w;
      out[2] += l.c[2] * w;
    }
  };
  const direction = (face: number, u: number, v: number): [number, number, number] => {
    switch (face) {
      case 0: return [1, -v, -u];
      case 1: return [-1, -v, u];
      case 2: return [u, 1, v];
      case 3: return [u, -1, -v];
      case 4: return [u, -v, 1];
      default: return [-u, -v, -1];
    }
  };
  const count = Math.log2(faceSize) - 1; // down to 4x4
  const levels: Float32Array[] = [];
  const out = [0, 0, 0];
  for (let level = 0; level < count; level++) {
    const size = faceSize >> level;
    // Filament maps lod/(levels-1) = r(2-r) for perceptual roughness r.
    const r = 1 - Math.sqrt(1 - level / (count - 1));
    const blur = Math.pow(r, 4) * 0.55 + Math.pow(r, 2) * 0.012;
    const data = new Float32Array(size * size * 6 * 3);
    let o = 0;
    for (let face = 0; face < 6; face++) {
      for (let y = 0; y < size; y++) {
        for (let x = 0; x < size; x++) {
          const [dx, dy, dz] = direction(face, ((x + 0.5) / size) * 2 - 1, ((y + 0.5) / size) * 2 - 1);
          const l = 1 / Math.hypot(dx, dy, dz);
          evaluate(dx * l, dy * l, dz * l, blur, out);
          data[o++] = out[0];
          data[o++] = out[1];
          data[o++] = out[2];
        }
      }
    }
    levels.push(data);
  }

  // Third-order irradiance SH, already convolved with the cosine lobe and divided by pi.
  const k = [0.282095, 0.488603, 0.488603, 0.488603, 1.092548, 1.092548, 0.315392, 1.092548, 0.546274];
  const a = [1, 2 / 3, 2 / 3, 2 / 3, 0.25, 0.25, 0.25, 0.25, 0.25];
  const sh = new Float32Array(27);
  const size = 24;
  for (let face = 0; face < 6; face++) {
    for (let y = 0; y < size; y++) {
      for (let x = 0; x < size; x++) {
        const u = ((x + 0.5) / size) * 2 - 1;
        const v = ((y + 0.5) / size) * 2 - 1;
        const [dx, dy, dz] = direction(face, u, v);
        const l2 = dx * dx + dy * dy + dz * dz;
        const l = 1 / Math.sqrt(l2);
        const [nx, ny, nz] = [dx * l, dy * l, dz * l];
        const solid = 4 / (size * size) / (l2 * Math.sqrt(l2));
        evaluate(nx, ny, nz, 0.02, out);
        const basis = [1, ny, nz, nx, nx * ny, ny * nz, 3 * nz * nz - 1, nz * nx, nx * nx - ny * ny];
        for (let i = 0; i < 9; i++) for (let c = 0; c < 3; c++) sh[i * 3 + c] += out[c] * basis[i] * k[i] * k[i] * a[i] * solid;
      }
    }
  }
  return { faceSize, levels, sh };
}
