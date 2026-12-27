import { loadAssets, loadFilament } from "./filament";
import { SceneRenderer, type Quality, type Shot } from "./scene";
import { GameSim, type Input } from "./sim";

export interface Snapshot {
  phase: GameSim["phase"];
  kmh: number;
  score: number;
  coins: number;
  nitro: number;
  boosting: boolean;
  crashTime: number;
}

/** Owns the loop. Mirrors `GameController.kt`. */
export class Game {
  readonly sim = new GameSim((Math.random() * 1e9) | 0);
  readonly input: Input = { steer: 0, brake: false, nitro: false };
  onFrame: (s: Snapshot) => void = () => undefined;
  onEvent: (e: "coin" | "crash") => void = () => undefined;

  private frame = 0;
  private last = 0;
  private menuBlend = 1;
  private sweep = 0.43;
  private shake = 0;
  private cameraX = -1.75;
  private fov = 62;
  private average = 0.0166;
  private sinceStep = 0;

  private constructor(readonly scene: SceneRenderer) {}

  static async create(canvas: HTMLCanvasElement, quality: Quality) {
    const [filament, assets] = await Promise.all([loadFilament(), loadAssets()]);
    const game = new Game(new SceneRenderer(filament, canvas, assets));
    game.scene.setQuality(quality);
    return game;
  }

  start() {
    this.last = performance.now();
    const loop = (now: number) => {
      this.frame = requestAnimationFrame(loop);
      const elapsed = Math.max(0, (now - this.last) / 1000);
      this.last = now;
      this.adapt(elapsed);
      this.tick(Math.min(0.066, elapsed));
    };
    this.frame = requestAnimationFrame(loop);
  }

  stop() {
    cancelAnimationFrame(this.frame);
  }

  /** Dynamic resolution: step down when frames run long, step back up when there is headroom. */
  private adapt(elapsed: number) {
    if (elapsed > 0.5) return;
    this.average += (elapsed - this.average) * 0.05;
    this.sinceStep += elapsed;
    if (this.sinceStep < 1.6) return;
    const scale = this.scene.resolutionScale;
    if (this.average > 0.021 && scale > 0.5) this.scene.resolutionScale = Math.max(0.5, scale - 0.15);
    else if (this.average < 0.0125 && scale < 1) this.scene.resolutionScale = Math.min(1, scale + 0.15);
    else return;
    this.sinceStep = 0;
    this.average = 0.0166;
  }

  tick(dt: number) {
    const { sim, scene } = this;
    scene.resize();
    sim.update(dt, this.input);
    if (sim.coinsThisFrame) this.onEvent("coin");
    if (sim.crashedThisFrame) {
      this.shake = 1;
      this.onEvent("crash");
    }
    const visual = sim.phase === "paused" ? 0 : dt;
    scene.render(sim, this.shot(visual), visual);
    this.onFrame({
      phase: sim.phase, kmh: Math.round(sim.kmh), score: sim.score, coins: sim.coinCount,
      nitro: Math.round(sim.nitro * 100) / 100, boosting: sim.boosting, crashTime: sim.crashTime,
    });
  }

  /** Chase camera, blended with a slow sweep around the car while the menu is open. */
  private shot(dt: number): Shot {
    const { sim } = this;
    const ease = (rate: number) => 1 - Math.exp(-rate * dt);
    this.menuBlend += ((sim.phase === "menu" ? 1 : 0) - this.menuBlend) * ease(3.2);
    this.sweep += dt * 0.17;
    this.shake *= Math.exp(-dt * 4.5);
    this.cameraX += (sim.x * 0.86 - this.cameraX) * ease(7);
    const wide = 62 + Math.min(1, sim.speed / 61) * 7 + sim.boost * 11 - sim.brake * 2;
    this.fov += (wide - this.fov) * ease(5);

    const k = this.menuBlend * this.menuBlend * (3 - 2 * this.menuBlend);
    const mix = (a: number, b: number) => a + (b - a) * k;
    const t = this.scene.time;
    const jitter = this.shake * 0.24 + sim.boost * 0.012;
    const jx = Math.sin(t * 71) * jitter;
    const jy = Math.sin(t * 83 + 1) * jitter;
    const back = 6.7 + sim.boost * 0.7;
    const a = Math.sin(this.sweep) * 0.95;
    return {
      eye: [
        mix(this.cameraX + jx, sim.x + Math.sin(a) * 6.4),
        mix(3.05 + jy, 1.75 + Math.sin(this.sweep * 2) * 0.3),
        mix(back, Math.cos(a) * 6.4),
      ],
      target: [mix(this.cameraX + sim.lateral * 0.05 + jx * 0.5, sim.x), mix(0.75, 0.15), mix(-9, 0)],
      up: [mix(sim.roll * 0.35, 0), 1, 0],
      fov: mix(this.fov, 58),
    };
  }
}
