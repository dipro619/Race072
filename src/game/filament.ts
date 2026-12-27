import type * as FilamentModule from "../vendor/filament/filament";
import runtime from "../vendor/filament/filament.js?raw";
import wasmUrl from "../vendor/filament/filament.wasm?url";
import carUrl from "../../app/src/main/assets/models/car.glb?url";
import trafficUrl from "../../app/src/main/assets/models/traffic.glb?url";

// These are the files that ship inside the APK, not copies.
const materialUrls = import.meta.glob<string>("../../app/src/main/assets/materials/*.filamat", {
  query: "?url",
  import: "default",
  eager: true,
});

export type Filament = typeof FilamentModule;

async function bytes(url: string): Promise<Uint8Array> {
  if (url.startsWith("data:")) {
    const text = atob(url.slice(url.indexOf(",") + 1));
    const out = new Uint8Array(text.length);
    for (let i = 0; i < text.length; i++) out[i] = text.charCodeAt(i);
    return out;
  }
  return new Uint8Array(await (await fetch(url)).arrayBuffer());
}

let pending: Promise<Filament> | null = null;

/** Boots Filament's official WebAssembly build once per page. */
export function loadFilament(): Promise<Filament> {
  pending ??= (async () => {
    const scope = window as unknown as { Filament: Filament & { init(a: string[], cb: () => void): void }; __filamentArgs?: object };
    scope.__filamentArgs = { wasmBinary: (await bytes(wasmUrl)).buffer };
    const script = document.createElement("script");
    script.textContent = runtime.replace("const moduleConfig = {};", "const moduleConfig = window.__filamentArgs;");
    document.head.appendChild(script);
    await new Promise<void>((done) => scope.Filament.init([], done));
    delete scope.__filamentArgs;
    return scope.Filament;
  })();
  return pending;
}

export async function loadAssets() {
  const materials: Record<string, Uint8Array> = {};
  for (const [path, url] of Object.entries(materialUrls)) {
    materials[path.split("/").pop()!.replace(".filamat", "")] = await bytes(url);
  }
  return { materials, car: await bytes(carUrl), traffic: await bytes(trafficUrl) };
}

export type Assets = Awaited<ReturnType<typeof loadAssets>>;
