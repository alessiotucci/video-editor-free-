# AGENT.md — OpenFold (Android Video Editor)

## Project overview
OpenFold is an Android video editing app. Users import multiple video clips, arrange
them on a timeline, scrub/preview the composition, and export a merged output video.
Built on AndroidX Media3 (Transformer / ExoPlayer) for playback and composition.

## Tech stack
- Language: Kotlin
- Build system: Gradle (Kotlin DSL / Groovy? )
- Key libraries:
  - AndroidX Media3 (Transformer, ExoPlayer) — composition, playback, export

## Build & run
```
./gradlew assembleDebug
./gradlew installDebug
```

## Device debugging
Use the `android-adb-skill` (https://github.com/amit-nayar/android-adb-skill) for:
- installing the debug APK to a connected device/emulator
- pulling logcat output when debugging playback/export issues
- screenshotting the running app for visual bug verification
Prefer this skill over raw ad-hoc adb commands typed inline.

## Architecture notes
- Composition/export pipeline goes through Media3's `EditedMediaItemSequence` /
  `SequenceAssetLoader` / `TRACK_TYPE_VIDEO` APIs.
- There is at least one known deprecated-API TODO in this area
  (`b/445884217` — remove check when removing deprecated `EditedMediaItemSequence`
  methods). Don't "clean this up" opportunistically — it's tracked on purpose.
- <!-- FILL IN: any other architectural notes worth a fresh agent session knowing
     up front (module boundaries, where timeline state lives, threading model) -->

## Reference codebases — check before writing new code
Before implementing a feature from scratch, inspect these two existing projects for
useful patterns or code to adapt, the source code of this project are in "C:\Users\Administrator\open-fold\references":
- **librecuts** — Android native. Closest in platform/stack to OpenFold; look here
  first for anything directly reusable (architecture, Media3 usage, timeline/export
  handling).
- **yourec** — iOS. Not directly portable, but review it to get an overview of how
  the same kind of feature is approached, in case the logic/flow is worth adapting
  to this codebase.
Only write a feature from scratch once you've checked whether either of these
already solves it or gets close.

## Current priorities (in order)



## Android Device Automation (android-adb)

Use the `android-adb` command for Android device work:

```bash
android-adb ...
```

If `android-adb` is not on `PATH`, run `bin/android-adb` from the android-adb-skill checkout.

Run `android-adb guide contract` for the supported commands and output conventions. Run `android-adb guide <skill>` for a task-specific workflow, for example `android-adb guide android-test`.

## Default Behavior

- Prefer `android-adb ... --json` over raw `adb`.
- If multiple devices are connected, pass `--device <id>` or stop and ask the user to choose.
- Verify state after each interaction with `ui dump`, `wait element`, or `screenshot`.
- Use raw `adb` only when the command layer does not support the required operation.

## Skill Guides

- `android` — General orchestration
- `android-screenshot` — Screenshots
- `android-ui` — UI inspection
- `android-tap` — Element tapping
- `android-navigate` — Navigation
- `android-scroll` — Scrolling
- `android-gesture` — Gestures
- `android-test` — Test flows
- `android-debug` — Debugging
- `android-install` — APK installation and app reset
- `android-device` — Device management