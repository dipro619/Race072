import { strToU8, zipSync, type Zippable } from "fflate";

/**
 * Packs the Android project from the files in this repository, so the download always matches the
 * source. The browser preview itself is left out.
 */
const text = import.meta.glob<string>(
  [
    "/.github/workflows/*.yml",
    "/.gitignore",
    "/README.md",
    "/settings.gradle.kts",
    "/build.gradle.kts",
    "/gradle.properties",
    "/gradle/libs.versions.toml",
    "/gradle/wrapper/gradle-wrapper.properties",
    "/gradlew",
    "/gradlew.bat",
    "/app/build.gradle.kts",
    "/app/proguard-rules.pro",
    "/app/src/**/*.kt",
    "/app/src/**/*.xml",
    "/app/src/main/materials/*.mat",
    "/tools/compile-materials.sh",
    "/tools/generate-models.mjs",
    "/licenses/*.txt",
  ],
  { query: "?raw", import: "default", eager: true, exhaustive: true },
);

const binary = import.meta.glob<string>(
  ["/gradle/wrapper/gradle-wrapper.jar", "/app/src/main/assets/**/*", "/app/src/main/res/font/*.ttf"],
  { query: "?url", import: "default", eager: true },
);

async function read(url: string) {
  if (!url.startsWith("data:")) return new Uint8Array(await (await fetch(url)).arrayBuffer());
  const raw = atob(url.slice(url.indexOf(",") + 1));
  return Uint8Array.from(raw, (c) => c.charCodeAt(0));
}

export const fileCount = Object.keys(text).length + Object.keys(binary).length;

export async function buildProjectZip(): Promise<Blob> {
  const files: Zippable = {};
  const root = "rainline-07";
  for (const [path, content] of Object.entries(text)) {
    const executable = path === "/gradlew" || path.endsWith(".sh");
    // Unix mode in the high half of the external attributes keeps gradlew runnable after unzip.
    files[root + path] = [strToU8(content), { level: 9, os: 3, attrs: (executable ? 0o100755 : 0o100644) << 16 }];
  }
  for (const [path, url] of Object.entries(binary)) {
    files[root + path] = [await read(url), { level: 6, os: 3, attrs: 0o100644 << 16 }];
  }
  return new Blob([zipSync(files) as BlobPart], { type: "application/zip" });
}
