import { useCallback, useEffect, useRef, useState, type PointerEvent, type ReactNode } from "react";
import { GameAudio } from "../game/audio";
import { Game, type Snapshot } from "../game/game";
import type { Quality } from "../game/scene";
import { cn } from "../utils/cn";

const QUALITIES: [Quality, string][] = [["low", "Low"], ["medium", "Medium"], ["high", "High"]];

/** localStorage throws in some sandboxed frames; settings then last for the visit. */
const store = {
  get(key: string) {
    try {
      return localStorage.getItem(`rainline.${key}`);
    } catch {
      return null;
    }
  },
  set(key: string, value: string) {
    try {
      localStorage.setItem(`rainline.${key}`, value);
    } catch {
      /* not persisted */
    }
  },
};

const initialQuality = (): Quality => {
  const saved = store.get("quality") as Quality | null;
  if (saved && QUALITIES.some(([q]) => q === saved)) return saved;
  return matchMedia("(pointer: coarse)").matches ? "medium" : "high";
};

const number = new Intl.NumberFormat();
const EMPTY: Snapshot = { phase: "menu", kmh: 0, score: 0, coins: 0, nitro: 1, boosting: false, crashTime: 0 };

function Coin({ className }: { className?: string }) {
  return (
    <svg viewBox="0 0 20 20" className={className} aria-hidden="true">
      <circle cx="10" cy="10" r="10" fill="#ffc21a" />
      <circle cx="10" cy="10" r="6.2" fill="none" stroke="#07090c" strokeOpacity=".55" strokeWidth="2" />
    </svg>
  );
}

/** Reports press and release for its own pointer, so several controls work at once. */
function Hold({ label, onHold, className, children }: { label: string; onHold: (held: boolean) => void; className?: string; children?: ReactNode }) {
  const press = (e: PointerEvent<HTMLButtonElement>) => {
    e.currentTarget.setPointerCapture(e.pointerId);
    e.currentTarget.dataset.held = "true";
    onHold(true);
  };
  const release = (e: PointerEvent<HTMLButtonElement>) => {
    delete e.currentTarget.dataset.held;
    onHold(false);
  };
  return (
    <button
      type="button"
      tabIndex={-1}
      aria-label={label}
      className={cn("touch-none select-none", className)}
      onPointerDown={press}
      onPointerUp={release}
      onPointerCancel={release}
      onLostPointerCapture={release}
      onContextMenu={(e) => e.preventDefault()}
    >
      {children}
    </button>
  );
}

const primary = "slant display min-h-16 w-full bg-signal text-4xl text-ink transition-colors hover:bg-paper";
const secondary = "slant action min-h-14 w-full bg-paper/15 text-2xl text-paper transition-colors hover:bg-paper/30";

export function GamePane({ onShowProject }: { onShowProject: () => void }) {
  const canvas = useRef<HTMLCanvasElement>(null);
  const booted = useRef(false);
  const game = useRef<Game | null>(null);
  const audio = useRef(new GameAudio());
  const held = useRef({ left: false, right: false });
  const [state, setState] = useState<"loading" | "ready" | "failed">("loading");
  const [ui, setUi] = useState<Snapshot>(EMPTY);
  const [quality, setQuality] = useState<Quality>(initialQuality);
  const [sound, setSound] = useState(() => store.get("sound") !== "off");
  const [best, setBest] = useState(() => Number(store.get("best")) || 0);
  const [newBest, setNewBest] = useState(false);
  const [hint, setHint] = useState(false);
  const soundOn = useRef(sound);
  soundOn.current = sound;

  useEffect(() => {
    if (booted.current || !canvas.current) return;
    booted.current = true;
    Game.create(canvas.current, quality).then(
      (g) => {
        game.current = g;
        (window as unknown as { game: Game }).game = g;
        g.onFrame = (s) => {
          // Only re-render when a visible number changes.
          setUi((old) =>
            old.phase === s.phase && old.kmh === s.kmh && old.score === s.score && old.coins === s.coins &&
            old.nitro === s.nitro && old.boosting === s.boosting && old.crashTime > 1.1 === s.crashTime > 1.1
              ? old
              : s,
          );
          const sim = g.sim;
          audio.current.drive({
            speed: sim.speed,
            load: sim.brake > 0.3 ? 0 : 0.55 + 0.45 * sim.boost,
            boost: sim.boost,
            level: { running: 1, menu: 0.35, crashed: 0.25, paused: 0 }[sim.phase],
          });
        };
        g.onEvent = (e) => {
          audio.current.event(e);
          if (e !== "crash") return;
          const record = g.sim.score > (Number(store.get("best")) || 0);
          setNewBest(record);
          if (record) {
            store.set("best", String(g.sim.score));
            setBest(g.sim.score);
          }
        };
        g.start();
        setState("ready");
      },
      (e) => {
        console.error("BOOT", e?.stack ?? e);
        setState("failed");
      },
    );
  }, [quality]);

  const release = useCallback(() => {
    held.current = { left: false, right: false };
    const g = game.current;
    if (g) Object.assign(g.input, { steer: 0, brake: false, nitro: false });
  }, []);

  const steer = useCallback((side: "left" | "right", on: boolean) => {
    held.current[side] = on;
    if (on) setHint(false);
    if (game.current) game.current.input.steer = Number(held.current.right) - Number(held.current.left);
  }, []);

  const play = useCallback(() => {
    if (!game.current) return;
    release();
    if (soundOn.current) void audio.current.start();
    setNewBest(false);
    setHint(true);
    game.current.sim.start();
  }, [release]);

  const pause = useCallback(() => {
    const sim = game.current?.sim;
    if (sim?.phase !== "running") return;
    release();
    sim.phase = "paused";
  }, [release]);

  const resume = useCallback(() => {
    const sim = game.current?.sim;
    if (sim?.phase === "paused") sim.phase = "running";
  }, []);

  const menu = useCallback(() => {
    release();
    game.current?.sim.toMenu();
  }, [release]);

  useEffect(() => {
    if (!hint) return;
    const timer = setTimeout(() => setHint(false), 4500);
    return () => clearTimeout(timer);
  }, [hint]);

  useEffect(() => {
    const key = (on: boolean) => (e: KeyboardEvent) => {
      const g = game.current;
      if (!g || g.sim.phase === "menu" || e.ctrlKey || e.metaKey || e.altKey) return;
      const k = e.key.toLowerCase();
      if (g.sim.phase === "running") {
        if (k === "arrowleft" || k === "a") steer("left", on);
        else if (k === "arrowright" || k === "d") steer("right", on);
        else if (k === "arrowup" || k === "w") g.input.nitro = on;
        else if (k === "arrowdown" || k === "s") g.input.brake = on;
        else if (on && !e.repeat && (k === "p" || k === "escape")) pause();
        else return;
        e.preventDefault();
      } else if (on && !e.repeat && g.sim.phase === "paused" && (k === "p" || k === "escape")) resume();
    };
    const down = key(true);
    const up = key(false);
    const hide = () => document.hidden && pause();
    window.addEventListener("keydown", down);
    window.addEventListener("keyup", up);
    window.addEventListener("blur", pause);
    document.addEventListener("visibilitychange", hide);
    return () => {
      window.removeEventListener("keydown", down);
      window.removeEventListener("keyup", up);
      window.removeEventListener("blur", pause);
      document.removeEventListener("visibilitychange", hide);
    };
  }, [pause, resume, steer]);

  const chooseQuality = (q: Quality) => {
    setQuality(q);
    store.set("quality", q);
    game.current?.scene.setQuality(q);
  };
  const toggleSound = () => {
    const on = !sound;
    setSound(on);
    store.set("sound", on ? "on" : "off");
    if (on) void audio.current.start();
    else audio.current.stop();
  };

  const running = ui.phase === "running";
  const over = ui.phase === "crashed" && ui.crashTime > 1.1;

  return (
    <div className="relative h-full w-full overflow-hidden bg-ink">
      <canvas ref={canvas} className="absolute inset-0 block h-full w-full" aria-label="Rainline 07, a night street racing game" />

      {state !== "ready" && (
        <div className="absolute inset-0 flex flex-col justify-between bg-ink p-6">
          <Wordmark />
          <p className="max-w-xs text-lg text-mist" role="status">
            {state === "loading"
              ? "Building the city"
              : "This browser could not start WebGL 2, so the preview is unavailable. The Android project is not affected."}
          </p>
        </div>
      )}

      {state === "ready" && ui.phase === "menu" && (
        <div className="absolute inset-0 flex flex-col justify-between bg-[linear-gradient(#07090cd9,transparent_38%,transparent_55%,#07090cf0_92%)] p-6">
          <div>
            <Wordmark />
            {best > 0 && <p className="action mt-4 text-2xl">Best {number.format(best)}</p>}
          </div>
          <div className="space-y-4">
            <fieldset className="flex flex-wrap items-center gap-y-2">
              <legend className="contents">
                <span className="action w-20 text-xl font-medium text-mist">Graphics</span>
              </legend>
              <div className="flex gap-1.5">
                {QUALITIES.map(([q, label]) => (
                  <button
                    key={q}
                    type="button"
                    aria-pressed={q === quality}
                    onClick={() => chooseQuality(q)}
                    className={cn("slant action min-h-12 px-4 text-xl", q === quality ? "bg-paper text-ink" : "bg-paper/15 hover:bg-paper/30")}
                  >
                    {label}
                  </button>
                ))}
              </div>
            </fieldset>
            <div className="flex items-center">
              <span className="action w-20 text-xl font-medium text-mist">Sound</span>
              <button
                type="button"
                role="switch"
                aria-checked={sound}
                aria-label="Sound"
                onClick={toggleSound}
                className={cn("slant action min-h-12 px-5 text-xl", sound ? "bg-paper text-ink" : "bg-paper/15 hover:bg-paper/30")}
              >
                {sound ? "On" : "Off"}
              </button>
            </div>
            <button type="button" className={primary} onClick={play}>
              Play
            </button>
            <button type="button" className="action min-h-11 w-full text-xl text-paper underline underline-offset-4 lg:hidden" onClick={onShowProject}>
              Get the Android project
            </button>
          </div>
        </div>
      )}

      {running && (
        <div className="absolute inset-0 bg-[linear-gradient(#07090cb8,transparent_24%,transparent_68%,#07090cc7)]">
          <Hold label="Steer left" onHold={(on) => steer("left", on)} className="absolute inset-y-0 left-0 flex w-1/2 items-center pl-5">
            <Chevron className={cn("transition-opacity duration-700", hint ? "opacity-90" : "opacity-0")} />
          </Hold>
          <Hold label="Steer right" onHold={(on) => steer("right", on)} className="absolute inset-y-0 right-0 flex w-1/2 items-center justify-end pr-5">
            <Chevron className={cn("-scale-x-100 transition-opacity duration-700", hint ? "opacity-90" : "opacity-0")} />
          </Hold>
          <div className="pointer-events-none absolute top-4 left-5">
            <p className="display text-6xl">{number.format(ui.score)}</p>
            <p className="action mt-1.5 flex items-center gap-2 text-2xl text-signal">
              <Coin className="size-5" />
              {ui.coins}
            </p>
          </div>
          <button type="button" aria-label="Pause" onClick={pause} className="slant absolute top-4 right-4 grid size-13 place-items-center bg-ink/60 hover:bg-ink/85">
            <svg viewBox="0 0 18 18" className="size-4.5" aria-hidden="true">
              <path d="M0 0h5.500v18H0zM12.500 0H18v18h-5.500z" fill="#f3f5f4" />
            </svg>
          </button>
          <div className="pointer-events-none absolute inset-x-4 bottom-4 flex items-end justify-between">
            <Pedal label="Brake" accent="bg-danger" held="data-held:bg-danger" onHold={(on) => game.current && (game.current.input.brake = on)} />
            <div className="flex flex-col items-center">
              <p className="display text-7xl">{ui.kmh}</p>
              <p className="action text-lg font-medium text-mist">km/h</p>
              <div className="slant mt-2 h-2.5 w-24 bg-paper/20" role="meter" aria-label="Nitro" aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.round(ui.nitro * 100)}>
                <div className={cn("h-full", ui.boosting ? "bg-paper" : "bg-flame")} style={{ width: `${ui.nitro * 100}%` }} />
              </div>
            </div>
            <Pedal
              label="Nitro"
              accent="bg-flame"
              held="data-held:bg-flame"
              dim={ui.nitro <= 0.12 && !ui.boosting}
              onHold={(on) => game.current && (game.current.input.nitro = on)}
            />
          </div>
        </div>
      )}

      {ui.phase === "paused" && (
        <Overlay>
          <h2 className="display mb-6 text-6xl">Paused</h2>
          <button type="button" autoFocus className={primary} onClick={resume}>Resume</button>
          <button type="button" className={secondary} onClick={play}>Restart</button>
          <button type="button" className={secondary} onClick={menu}>Main menu</button>
        </Overlay>
      )}

      {over && (
        <Overlay>
          <h2 className={cn("action text-3xl", newBest ? "text-signal" : "text-mist")}>{newBest ? "New best" : "Wrecked"}</h2>
          <p className="display text-8xl">{number.format(ui.score)}</p>
          <p className="action mb-5 flex items-center gap-2 text-2xl">
            <Coin className="size-5" />
            {ui.coins}
            <span className="ml-6">Best {number.format(best)}</span>
          </p>
          <button type="button" autoFocus className={primary} onClick={play}>Restart</button>
          <button type="button" className={secondary} onClick={menu}>Main menu</button>
        </Overlay>
      )}
    </div>
  );
}

function Wordmark() {
  return (
    <div>
      <p className="display text-[min(6rem,27vw)] whitespace-nowrap">Rainline</p>
      <p className="slant display mt-1 inline-block bg-signal px-5 pt-1.5 pb-1 text-6xl text-ink">07</p>
    </div>
  );
}

function Overlay({ children }: { children: ReactNode }) {
  return (
    <div className="absolute inset-0 flex items-center justify-center bg-ink/75 p-7">
      <div className="w-full max-w-sm space-y-3">{children}</div>
    </div>
  );
}

function Chevron({ className }: { className?: string }) {
  return (
    <svg viewBox="0 0 26 52" className={cn("h-13 w-6.5", className)} aria-hidden="true">
      <path d="M23 3 4 26l19 23" fill="none" stroke="#f3f5f4" strokeWidth="5" />
    </svg>
  );
}

function Pedal({ label, accent, held, dim, onHold }: { label: string; accent: string; held: string; dim?: boolean; onHold: (on: boolean) => void }) {
  return (
    <Hold
      label={label}
      onHold={onHold}
      className={cn("slant action pointer-events-auto relative h-22 w-[min(6.25rem,27vw)] bg-ink/65 text-2xl text-paper data-held:text-ink", held, dim && "opacity-50")}
    >
      {label}
      <span className={cn("absolute inset-x-0 bottom-0 h-1.5", accent)} />
    </Hold>
  );
}
