# Rainline 07

An offline 3D endless racer for Android in portrait. You drive a yellow and black sports car, number 07,
down a wet four-lane city street at night.

- **Language and UI:** Kotlin, Jetpack Compose
- **3D:** [Filament](https://github.com/google/filament) 1.71.6 (`filament-android`, `gltfio-android`)
- **Network:** none. The manifest has no `INTERNET` permission, so Android itself blocks sockets.
- **Android:** 8.0 (API 26) or newer with OpenGL ES 3.0

## Get the APK from GitHub

1. Create an empty repository on GitHub, then push this folder:

   ```bash
   git init -b main
   git add .
   git commit -m "Rainline 07"
   git remote add origin https://github.com/YOU/rainline-07.git
   git push -u origin main
   ```

2. Open the **Actions** tab. The push has started **Build APK**. You can also start it by hand with
   **Run workflow**.
3. When the run is green, open it and scroll to **Artifacts**. Download **app-debug** (or **app-release**)
   and unzip it to get the `.apk`.

The workflow runs the gameplay tests, builds both APKs and fails if either one asks for a network
permission.

`app-release` is smaller and faster. It is signed with the debug key unless you provide your own through
`RELEASE_KEYSTORE_PATH`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS` and `RELEASE_KEY_PASSWORD`.
GitHub creates a new debug key on every run, so uninstall the old build before installing a newer one, or
set up your own key.

## Install it and check that it works offline

1. Install with USB debugging on:

   ```bash
   adb install -r app-debug.apk
   ```

   Or copy the APK to the phone, open it from the Files app and allow installs from that source.
2. Turn on **Airplane Mode**. From a computer: `adb shell cmd connectivity airplane-mode enable`
   (Android 11 or newer).
3. Open **Rainline 07** and play until you crash. The game over screen shows your score and best score.
4. Close the app completely: `adb shell am force-stop com.rainline.racer`.
5. Open it again, still in Airplane Mode. **Best** on the main menu shows the same score, and your
   graphics and sound choices are unchanged.

To confirm there is no network permission: `adb shell dumpsys package com.rainline.racer | grep INTERNET`
prints nothing.

## Build it locally

You need JDK 17 and the Android SDK (platform 35, build-tools 35.0.0). Android Studio works too: open this
folder and press Run.

```bash
./gradlew testDebugUnitTest   # gameplay rules, on the JVM
./gradlew assembleDebug       # app/build/outputs/apk/debug/app-debug.apk
```

The first build downloads Gradle and the libraries. The finished app never downloads anything.

## Controls

| Input | Action |
| --- | --- |
| Hold the left or right half of the screen | Steer. Let go and the car settles into the nearest lane. |
| Brake | Slow to 45 km/h |
| Nitro | Up to 45 km/h on top of cruise speed, while the meter lasts |
| Pause button or Back | Pause |

Cruise speed climbs from 90 to 220 km/h over the run. Score is one point per metre plus 50 per coin. Each
coin also refills a little nitro. Every row of traffic leaves at least one lane open.

## Project layout

```
app/src/main/java/com/rainline/racer/
  engine/    Filament lifecycle, render loop, camera, presets, reflection pass, generated textures and IBL
  world/     Game rules, traffic and coin pools, road and city, rain
  vehicle/   Car dynamics, model loading, rig (wheels, roll, dive), flames, spray, lights
  audio/     Synthesised sound through AudioTrack
  storage/   Best score and settings (SharedPreferences)
  ui/        Compose HUD, menus, overlays, controller
app/src/main/materials/          Filament shader sources (.mat)
app/src/main/assets/materials/   The same shaders, compiled (.filamat)
app/src/main/assets/models/      car.glb, traffic.glb
app/src/test/                    Gameplay tests
tools/                           Rebuild the shaders and models
```

`world/` rules and `vehicle/PlayerVehicle.kt` have no Android imports. Tune the game in
`world/WorldConfig.kt`.

## Graphics presets

| | Low | Medium | High |
| --- | --- | --- | --- |
| Resolution (dynamic) | 40 to 60 % | 50 to 80 % | 60 to 100 % |
| MSAA | off | off | 4x |
| Bloom | off | on | on |
| Road reflections | environment map and lamp streaks | mirror pass at 35 % | mirror pass at 50 % |
| Rain streaks | 500 | 900 | 1500 |
| Puddle ripples | off | off | on |
| Street lamps as real lights | 0 | 2 | 4 |

The values live in `engine/QualityPreset.kt`. Dynamic resolution lowers the scale when the GPU misses its
frame time.

A frame is roughly 80 instanced draws for the city plus one per traffic vehicle. The seven road chunks,
16 vehicles and 48 coins are allocated once and reused.

## Use your own car

Replace `app/src/main/assets/models/car.glb`. The rig expects:

- metres, +Y up, front of the car facing +Z, wheels resting on y = 0
- wheel nodes named `wheel_FL`, `wheel_FR`, `wheel_RL`, `wheel_RR`, each with its origin at the hub
- optional: a `body` node (for roll and dive), `nozzle_L` and `nozzle_R` nodes (nitro flames), and a
  material named `TailLight` (brake lights)

Materials named `Paint`, `PaintBlack` and `Carbon` are swapped for the clear-coat shader with raindrops. All
other materials stay as exported. Keep the model under 100k triangles and its textures at 2048 px or less.
The bundled car has about 37k triangles.

If the file is missing or broken, the game builds a simple car from code and logs a warning.

## Rebuild the shaders and models

Only needed after editing them:

```bash
tools/compile-materials.sh        # .mat to .filamat, downloads the matching matc once
node tools/generate-models.mjs    # car.glb and traffic.glb
```

Compiled shaders only load in the Filament version that made them. If you change `filament` in
`gradle/libs.versions.toml`, run `tools/compile-materials.sh` again.

## Browser preview

If your copy has `package.json`, `index.html` and `src/` at the top level, those belong to a browser preview
of the game. The Android build ignores them and nothing from them ends up in the APK. You can delete them.

## Licences

The car and traffic models, shaders and generated textures are original work released as CC0. Barlow
Condensed is under the SIL Open Font License (`licenses/BarlowCondensed-OFL.txt`). Filament is Apache 2.0.
