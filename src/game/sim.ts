/**
 * Game rules. This is a line-for-line port of `world/GameWorld.kt` and `vehicle/PlayerVehicle.kt` in
 * the Android project, so the browser preview drives exactly like the APK.
 */
export const LANES = [-5.25, -1.75, 1.75, 5.25];
export const ROAD_LIMIT = 6.35;
export const TOP_SPEED_KMH = 220;
export const NITRO_BONUS_KMH = 45;
export const COIN_POINTS = 50;
export const TRAFFIC_POOL = 16;
export const COIN_POOL = 48;

const START_KMH = 90;
const BRAKE_FLOOR_KMH = 45;
const TRAFFIC_SPEED = 19;
const SPAWN_AHEAD = 330;
const KMH = 1 / 3.6;

export type VehicleType = 0 | 1 | 2 | 3;
/** Half extents in metres: saloon, taxi, van, bus. */
export const VEHICLE_SIZE: ReadonlyArray<readonly [number, number]> = [
  [0.92, 2.3],
  [0.93, 2.35],
  [1.01, 2.75],
  [1.21, 4.6],
];
const PLAYER_HALF: readonly [number, number] = [0.98, 2.2];

export type Phase = "menu" | "running" | "paused" | "crashed";

export interface Input {
  steer: number;
  brake: boolean;
  nitro: boolean;
}

export interface Vehicle {
  active: boolean;
  type: VehicleType;
  colour: number;
  lane: number;
  targetLane: number;
  x: number;
  distance: number;
  speed: number;
  openLane: number;
  yaw: number;
}

export interface Coin {
  active: boolean;
  x: number;
  distance: number;
}

const clamp = (v: number, lo: number, hi: number) => Math.min(hi, Math.max(lo, v));
const approach = (rate: number, dt: number) => 1 - Math.exp(-rate * dt);

/** xorshift32, so runs can be replayed in tests. */
export class Rng {
  private s: number;
  constructor(seed: number) {
    this.s = seed | 0 || 1;
  }
  next() {
    this.s ^= this.s << 13;
    this.s ^= this.s >>> 17;
    this.s ^= this.s << 5;
    return (this.s >>> 0) / 4294967296;
  }
}

export class GameSim {
  phase: Phase = "menu";

  // Player
  x = LANES[1];
  steer = 0;
  lateral = 0;
  speed = 14;
  distance = 0;
  yaw = 0;
  roll = 0;
  pitch = 0;
  nitro = 1;
  boosting = false;
  boost = 0;
  braking = false;
  brake = 0;
  wheelAngle = 0;

  // Run
  runTime = 0;
  crashTime = 0;
  coinCount = 0;
  score = 0;
  coinsThisFrame = 0;
  crashedThisFrame = false;

  readonly traffic: Vehicle[] = Array.from({ length: TRAFFIC_POOL }, () => ({
    active: false, type: 0, colour: 0, lane: 0, targetLane: 0, x: 0, distance: 0, speed: 0, openLane: 0, yaw: 0,
  }));
  readonly coins: Coin[] = Array.from({ length: COIN_POOL }, () => ({ active: false, x: 0, distance: 0 }));

  private frontier = 0;
  private openLane = 1;
  private rng: Rng;

  constructor(seed = 7) {
    this.rng = new Rng(seed);
  }

  start() {
    this.phase = "running";
    this.x = LANES[1];
    this.steer = this.lateral = this.yaw = this.roll = this.pitch = 0;
    this.speed = 14;
    this.nitro = 1;
    this.boosting = this.braking = false;
    this.boost = this.brake = 0;
    this.runTime = this.crashTime = 0;
    this.coinCount = this.score = 0;
    this.distance = 0;
    this.openLane = 1;
    this.frontier = 95;
    this.traffic.forEach((v) => (v.active = false));
    this.coins.forEach((c) => (c.active = false));
  }

  toMenu() {
    this.start();
    this.phase = "menu";
  }

  get kmh() {
    return this.speed * 3.6;
  }

  /** Cruise speed climbs from 90 towards the 220 km/h cap as the run goes on. */
  get cruise() {
    return (TOP_SPEED_KMH - (TOP_SPEED_KMH - START_KMH) * Math.exp(-this.runTime / 62)) * KMH;
  }

  update(frameDt: number, input: Input) {
    this.coinsThisFrame = 0;
    this.crashedThisFrame = false;
    if (this.phase === "paused") return;
    const dt = clamp(frameDt, 0, 1 / 15);
    const steps = Math.max(1, Math.ceil(dt * 90));
    for (let i = 0; i < steps; i++) this.step(dt / steps, input);
  }

  private step(dt: number, input: Input) {
    if (dt <= 0) return;
    if (this.phase === "menu") {
      this.speed += (12 - this.speed) * approach(1.5, dt);
      this.x += (LANES[1] - this.x) * approach(2, dt);
      this.advance(dt);
      return;
    }
    if (this.phase === "crashed") {
      this.crashTime += dt;
      this.speed *= Math.exp(-dt * 2.6);
      this.lateral *= Math.exp(-dt * 2.2);
      this.x = clamp(this.x + this.lateral * dt, -ROAD_LIMIT, ROAD_LIMIT);
      this.yaw += this.lateral * dt * 0.42 * Math.exp(-this.crashTime * 1.4);
      this.roll *= Math.exp(-dt * 4);
      this.pitch *= Math.exp(-dt * 5);
      this.boost *= Math.exp(-dt * 8);
      this.brake = 1;
      this.advance(dt);
      this.moveTraffic(dt);
      return;
    }

    this.drive(dt, input);
    this.advance(dt);
    this.moveTraffic(dt);
    this.spawn(dt);
    this.collect();
    this.score = Math.floor(this.distance) + this.coinCount * COIN_POINTS;
    this.collide();
  }

  private advance(dt: number) {
    this.distance += this.speed * dt;
    this.wheelAngle = (this.wheelAngle + (this.speed / 0.345) * dt) % (Math.PI * 2);
  }

  private drive(dt: number, input: Input) {
    this.braking = input.brake;
    if (!this.braking) this.runTime += dt;

    // Nitro needs a small reserve to light, then runs until released or empty.
    const wants = input.nitro && !this.braking;
    this.boosting = wants && (this.boosting ? this.nitro > 0 : this.nitro > 0.12);
    this.nitro = clamp(this.nitro + (this.boosting ? -0.34 : 0.085) * dt, 0, 1);
    this.boost += ((this.boosting ? 1 : 0) - this.boost) * approach(this.boosting ? 9 : 5, dt);
    this.brake += ((this.braking ? 1 : 0) - this.brake) * approach(12, dt);

    if (this.braking) {
      this.speed = Math.max(this.speed - 21 * dt, Math.min(this.speed, BRAKE_FLOOR_KMH * KMH));
    } else {
      const target = this.cruise + (this.boosting ? NITRO_BONUS_KMH * KMH : 0);
      if (this.speed < target) this.speed = Math.min(target, this.speed + (this.boosting ? 17 : 8.5) * dt);
      else this.speed = Math.max(target, this.speed - 6 * dt);
    }

    this.steer += (clamp(input.steer, -1, 1) - this.steer) * approach(8.5, dt);
    const reach = 5.6 + this.speed * 0.085;
    let wanted = this.steer * reach;
    if (Math.abs(input.steer) < 0.05) {
      // Lane assist: settle on the lane the car is already heading for.
      const heading = this.x + this.lateral * 0.16;
      const lane = LANES.reduce((best, l) => (Math.abs(l - heading) < Math.abs(best - heading) ? l : best));
      wanted += clamp((lane - this.x) * 3.0, -2.6, 2.6);
    }
    this.lateral += (wanted - this.lateral) * approach(11, dt);
    this.x += this.lateral * dt;
    if (Math.abs(this.x) > ROAD_LIMIT) {
      this.x = clamp(this.x, -ROAD_LIMIT, ROAD_LIMIT);
      this.lateral = 0;
    }

    const yaw = clamp(Math.atan2(this.lateral, this.speed + 8) * 1.15, -0.3, 0.3);
    this.yaw += (yaw - this.yaw) * approach(10, dt);
    this.roll += (this.lateral * 0.0068 - this.roll) * approach(7, dt);
    const pitch = this.brake * 0.036 - this.boost * 0.02;
    this.pitch += (pitch - this.pitch) * approach(7, dt);
  }

  private moveTraffic(dt: number) {
    this.frontier += TRAFFIC_SPEED * dt;
    for (const c of this.coins) {
      if (!c.active) continue;
      c.distance += TRAFFIC_SPEED * dt;
      if (c.distance < this.distance - 12) c.active = false;
    }
    for (const v of this.traffic) {
      if (!v.active) continue;
      v.distance += v.speed * dt;
      v.speed += (TRAFFIC_SPEED - v.speed) * approach(0.8, dt);
      const goal = LANES[v.targetLane];
      const delta = clamp(goal - v.x, -1.7 * dt, 1.7 * dt);
      v.x += delta;
      v.yaw += ((dt > 0 ? delta / dt : 0) * 0.045 - v.yaw) * approach(5, dt);
      if (Math.abs(goal - v.x) < 0.01) v.lane = v.targetLane;
      const gap = v.distance - this.distance;
      if (gap < -28 || gap > 460) v.active = false;
      else if (this.phase === "running" && v.lane === v.targetLane && gap > 70 && gap < 190 && v.type < 2) {
        if (this.rng.next() < dt * 0.05) this.tryLaneChange(v);
      }
    }
  }

  /** Lane changes never enter the lane that keeps a row passable, or a spot another car occupies. */
  private tryLaneChange(v: Vehicle) {
    const lane = v.lane + (this.rng.next() < 0.5 ? -1 : 1);
    if (lane < 0 || lane > 3 || lane === v.openLane) return;
    const blocked = this.traffic.some(
      (o) => o !== v && o.active && Math.abs(o.distance - v.distance) < 24 && (o.lane === lane || o.targetLane === lane || o.openLane === lane),
    );
    if (!blocked) v.targetLane = lane;
  }

  /**
   * Traffic arrives in rows. `openLane` takes a random walk of at most one lane per row and is never
   * blocked, so there is always a line through.
   */
  private spawn(_dt: number) {
    while (this.frontier - this.distance < SPAWN_AHEAD) {
      const heat = clamp(this.runTime / 110, 0, 1);
      const previous = this.openLane;
      this.openLane = clamp(previous + Math.floor(this.rng.next() * 3) - 1, 0, 3);
      const roll = this.rng.next();
      const wanted = roll < 0.14 + heat * 0.2 ? 3 : roll < 0.58 + heat * 0.2 ? 2 : 1;
      const order = [0, 1, 2, 3].filter((l) => l !== this.openLane);
      for (let i = order.length - 1; i > 0; i--) {
        const j = Math.floor(this.rng.next() * (i + 1));
        [order[i], order[j]] = [order[j], order[i]];
      }
      let longest = 0;
      for (let i = 0; i < wanted; i++) {
        const v = this.traffic.find((t) => !t.active);
        if (!v) break;
        const pick = this.rng.next();
        v.type = pick < 0.5 ? 0 : pick < 0.68 ? 1 : pick < 0.88 ? 2 : 3;
        v.active = true;
        v.colour = Math.floor(this.rng.next() * 8);
        v.lane = v.targetLane = order[i];
        v.x = LANES[v.lane];
        v.openLane = this.openLane;
        v.speed = TRAFFIC_SPEED;
        v.yaw = 0;
        v.distance = this.frontier + this.rng.next() * 5;
        longest = Math.max(longest, VEHICLE_SIZE[v.type][1]);
      }
      const gap = 62 - heat * 20 + this.rng.next() * 18;
      if (this.rng.next() < 0.62) this.layCoins(this.frontier + longest + 9, this.frontier + gap - 9);
      this.frontier += gap;
    }
  }

  private layCoins(from: number, to: number) {
    const x = LANES[this.openLane];
    for (let d = from, n = 0; d < to && n < 6; d += 5, n++) {
      const c = this.coins.find((o) => !o.active);
      if (!c) return;
      c.active = true;
      c.x = x;
      c.distance = d;
    }
  }

  private collect() {
    for (const c of this.coins) {
      if (c.active && Math.abs(c.x - this.x) < 1.45 && Math.abs(c.distance - this.distance) < 2.6) {
        c.active = false;
        this.coinCount++;
        this.coinsThisFrame++;
        this.nitro = Math.min(1, this.nitro + 0.03);
      }
    }
  }

  private collide() {
    for (const v of this.traffic) {
      if (!v.active) continue;
      const [hw, hl] = VEHICLE_SIZE[v.type];
      const dx = v.x - this.x;
      const dz = v.distance - this.distance;
      if (Math.abs(dx) < (hw + PLAYER_HALF[0]) * 0.9 && Math.abs(dz) < (hl + PLAYER_HALF[1]) * 0.96) {
        this.phase = "crashed";
        this.crashTime = 0;
        this.crashedThisFrame = true;
        this.boosting = false;
        v.speed = Math.min(this.speed * 0.75, v.speed + 14);
        this.speed = Math.min(this.speed * 0.45, TRAFFIC_SPEED * 0.8);
        this.lateral = dx > 0 ? -5.5 : 5.5;
        return;
      }
    }
  }
}
