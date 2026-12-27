/** Browser port of `audio/GameAudio.kt`: the same synthesiser, running in an AudioWorklet. */
const PROCESSOR = `
registerProcessor("rainline", class extends AudioWorkletProcessor {
  constructor() {
    super();
    this.t = { speed: 0, load: 0, boost: 0, level: 0 };
    this.s = { phase: 0, pitch: 40, level: 0, throttle: 0, nitro: 0, road: 0, noise: 0x1234567, low: 0, rain: 0, hiss: 0, coin: 10, crash: 10 };
    this.port.onmessage = (e) => {
      if (e.data === "coin") this.s.coin = 0;
      else if (e.data === "crash") this.s.crash = 0;
      else this.t = e.data;
    };
  }
  process(_, [[out]]) {
    const s = this.s, t = this.t, TAU = Math.PI * 2, dt = 1 / sampleRate, k = 44100 / sampleRate;
    const gears = [0, 16, 27, 38, 49, 60, 74];
    const v = Math.min(75, Math.max(0, t.speed));
    let gear = 0;
    while (gear < 5 && v > gears[gear + 1]) gear++;
    const inGear = Math.min(1, Math.max(0, (v - gears[gear]) / (gears[gear + 1] - gears[gear])));
    const revs = (gear ? 0.52 : 0.25) + inGear * (gear ? 0.48 : 0.75);
    const pitch = 34 + revs * 104 + t.boost * 12;
    for (let i = 0; i < out.length; i++) {
      s.pitch += (pitch - s.pitch) * 0.0006 * k;
      s.level += (t.level - s.level) * 0.0004 * k;
      s.throttle += (t.load - s.throttle) * 0.0008 * k;
      s.nitro += (t.boost - s.nitro) * 0.001 * k;
      s.road += (v / 61 - s.road) * 0.0005 * k;
      s.phase += s.pitch * dt;
      if (s.phase >= 2) s.phase -= 2;
      const p = s.phase * TAU;
      let engine = 0.55 * Math.sin(p * 0.5) + Math.sin(p) + 0.62 * Math.sin(2 * p + 0.4) + 0.48 * Math.sin(3 * p + 1.1)
        + (0.22 + 0.2 * s.throttle) * Math.sin(4.5 * p) + 0.16 * s.throttle * Math.sin(6 * p + 0.7);
      engine = Math.tanh(engine * (0.7 + 0.9 * s.throttle)) * (0.1 + 0.1 * s.throttle) * s.level;
      s.noise = (Math.imul(s.noise, 1664525) + 1013904223) | 0;
      const white = (s.noise >> 8) / 8388608;
      s.low += (white - s.low) * 0.045;
      s.rain += (white - s.rain) * 0.35;
      s.hiss += (white - s.hiss) * (0.12 + 0.25 * s.nitro);
      let mix = engine + (white - s.rain) * 0.035 + s.low * 0.34 * s.road * s.level + (s.hiss - s.low) * 0.55 * s.nitro * s.level;
      if (s.coin < 0.4) {
        const f = s.coin < 0.07 ? 988 : 1319;
        mix += Math.sin(s.coin * f * TAU) * 0.16 * Math.exp(-s.coin * 9) + Math.sin(s.coin * f * 2 * TAU) * 0.05 * Math.exp(-s.coin * 14);
        s.coin += dt;
      }
      if (s.crash < 1.6) {
        const c = s.crash;
        mix += Math.sin(TAU * (62 * c - 14 * c * c)) * Math.exp(-c * 6) * 0.7 + (s.hiss * 1.6 + white * 0.35) * Math.exp(-c * 5.5) * 0.75
          + (Math.sin(c * 523 * TAU) + Math.sin(c * 811 * TAU) + Math.sin(c * 1247 * TAU)) * Math.exp(-c * 9) * 0.09
          + white * Math.exp(-((c - 0.18) ** 2) * 90) * 0.18;
        s.crash += dt;
      }
      out[i] = Math.tanh(mix * 1.25) * 0.9;
    }
    return true;
  }
});`;

export interface Drive {
  speed: number;
  load: number;
  boost: number;
  level: number;
}

export class GameAudio {
  private context: AudioContext | null = null;
  private node: AudioWorkletNode | null = null;

  /** Must be called from a user gesture, otherwise browsers keep the context suspended. */
  async start() {
    if (this.context) return void this.context.resume();
    try {
      const context = (this.context = new AudioContext());
      const url = URL.createObjectURL(new Blob([PROCESSOR], { type: "text/javascript" }));
      await context.audioWorklet.addModule(url);
      URL.revokeObjectURL(url);
      this.node = new AudioWorkletNode(context, "rainline", { numberOfInputs: 0, outputChannelCount: [1] });
      this.node.connect(context.destination);
    } catch {
      // No AudioWorklet: the preview stays silent.
      this.node = null;
    }
  }

  stop() {
    void this.context?.suspend();
  }

  drive(d: Drive) {
    this.node?.port.postMessage(d);
  }

  event(name: "coin" | "crash") {
    this.node?.port.postMessage(name);
  }
}
