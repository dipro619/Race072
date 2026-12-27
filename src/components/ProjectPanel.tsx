import { useState, type ReactNode } from "react";
import { buildProjectZip, fileCount } from "../lib/projectZip";

const PUSH = `cd rainline-07
git init -b main
git add .
git commit -m "Rainline 07"
git remote add origin https://github.com/YOU/rainline-07.git
git push -u origin main`;

const INSTALL = "adb install -r app-debug.apk";

function Command({ children }: { children: string }) {
  const [state, setState] = useState<"idle" | "copied" | "blocked">("idle");
  const copy = async () => {
    try {
      await navigator.clipboard.writeText(children);
      setState("copied");
    } catch {
      setState("blocked");
    }
    setTimeout(() => setState("idle"), 1800);
  };
  return (
    <div className="mt-3 bg-paper/8">
      <pre className="overflow-x-auto px-4 pt-4 pb-2 font-mono text-sm leading-relaxed text-paper">{children}</pre>
      <button type="button" onClick={copy} className="action min-h-11 px-4 text-lg text-signal hover:text-paper">
        {state === "copied" ? "Copied" : state === "blocked" ? "Select the text to copy it" : "Copy"}
      </button>
    </div>
  );
}

function Step({ title, children }: { title: string; children: ReactNode }) {
  return (
    <li className="text-mist">
      <h3 className="action text-2xl text-paper">{title}</h3>
      <div className="mt-1 leading-relaxed">{children}</div>
    </li>
  );
}

export function ProjectPanel() {
  const [status, setStatus] = useState<"idle" | "packing" | "done" | "failed">("idle");

  const download = async () => {
    setStatus("packing");
    try {
      const url = URL.createObjectURL(await buildProjectZip());
      const link = document.createElement("a");
      link.href = url;
      link.download = "rainline-07.zip";
      link.click();
      setTimeout(() => URL.revokeObjectURL(url), 30_000);
      setStatus("done");
    } catch {
      setStatus("failed");
    }
  };

  return (
    <section id="project" className="mx-auto w-full max-w-2xl px-6 py-14 lg:px-12 lg:py-16">
      <h1 className="display text-5xl text-balance sm:text-6xl">Native Kotlin racer for Android</h1>
      <p className="mt-5 max-w-prose text-lg leading-relaxed text-mist">
        A complete Gradle project. Filament draws the city, Jetpack Compose draws the HUD, and the app has no network
        permission at all. Push it to GitHub and the included workflow builds the APK.
      </p>

      <button
        type="button"
        onClick={download}
        disabled={status === "packing"}
        className="slant display mt-8 min-h-16 bg-signal px-10 text-3xl text-ink transition-colors hover:bg-paper disabled:opacity-60"
      >
        {status === "packing" ? "Packing" : "Download project"}
      </button>
      <p className="mt-3 text-mist" role="status">
        {status === "done"
          ? "Saved as rainline-07.zip."
          : status === "failed"
            ? "The browser blocked the download. Open this page in its own tab and try again."
            : `${fileCount} files: Kotlin sources, shaders, models, Gradle wrapper and workflow.`}
      </p>

      <h2 className="display mt-14 text-4xl">Get the APK</h2>
      <ol className="mt-6 space-y-9">
        <Step title="Push it to GitHub">
          Unzip the project, create an empty repository, then run:
          <Command>{PUSH}</Command>
        </Step>
        <Step title="Download the build">
          Open the Actions tab and pick the Build APK run. When it finishes, the artifacts are at the bottom of the run
          page. Download app-debug and unzip it.
        </Step>
        <Step title="Install it">
          With USB debugging on, run the command below. Or copy the APK to the phone, open it and allow installs from
          that app.
          <Command>{INSTALL}</Command>
        </Step>
        <Step title="Check that it is offline">
          Turn on Airplane Mode, finish a run and note your best score. Force-stop the app and open it again: the score
          is still on the main menu.
        </Step>
      </ol>

      <h2 className="display mt-14 text-4xl">About the preview</h2>
      <p className="mt-4 max-w-prose leading-relaxed text-mist">
        The game on this page is a browser port for a quick look. It loads the same shaders, car and traffic models that
        ship in the APK, through Filament&rsquo;s web build. The Android app contains no web code.
      </p>
      <p className="mt-4 max-w-prose leading-relaxed text-mist">
        On a keyboard, steer with the left and right arrows, hold up for nitro and down to brake. P pauses.
      </p>
    </section>
  );
}
