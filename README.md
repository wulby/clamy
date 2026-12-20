# Clamy — Minecraft Launcher

> **Clamy 2.0 (Rust + Electron + HTML) lives in [`clamy-app/`](clamy-app/README.md).**
> The Rust core does installs/launches/Java management; the Electron UI is plain HTML/CSS/JS.
> It shares `~/.clamy/settings.json` and `~/.clamy/minecraft` with the Java version below.

## Clamy 1.x — Java 27 edition

A modern, simple Minecraft launcher built with **Java 27** (pure JDK, zero dependencies).
Your logo (`clamyLogo.png`) and background (`clamyBG.png`, bundled as `assets/background.png`) are the brand: default accent is its red `#FF2727`, and the Play hero uses your background by default (dimmed slightly for readable text).

![Clamy](clamy-screenshot.png)

## Run it
- **macOS app:** open `dist/Clamy.app` (if built — see below), or
- **Anywhere:** `./run.sh`  ·  **Rebuild:** `./build.sh` → `Clamy.jar` (needs a `java`/`javac` on PATH; Java 27 recommended)

## What it does
- **Play page** — your offline account (add/switch names, pixel-face avatar), version picker, one big PLAY button, and a plain-English live log (`What's happening`) with progress + Stop button.
- **Versions** — every Mojang release/snapshot/old version (live manifest, 935+ entries), with search + filters. Installs game jar, libraries, natives and assets with SHA-1 verification; re-installing only downloads missing files. Delete, select, add-Fabric actions per row.
- **OneClient** — two official routes, clearly labelled:
  1. *Inside Clamy:* installs Polyfrost's official **OneClient Modrinth modpack** (project `QhX1nx34`, Fabric) into `instances/OneClient` — mods, overrides and the right Fabric loader — then launches it from Play.
  2. *Official app:* downloads Polyfrost's own **OneLauncher/OneClient** installer for your OS/arch from GitHub releases (`Polyfrost/OneLauncher`) to `~/Downloads` and opens it.
- **Customise** — accent colour (presets incl. Clamy red, or your own), Dark/Light theme, Play-hero background (gradient / your wallpaper image / plain), text size, and **logo**: use *Use my logo file…* or drop `logo.png` in `assets/` next to `Clamy.jar`.
- **Settings** — RAM slider (1–16 GB, with a "recommended" button), window size/fullscreen, close-on-launch, Java picker (auto-detects Java 21/17/8 per Minecraft version; leave blank for auto), extra JVM args, and game-folder picker. Plain-language explanations everywhere; everything auto-saves.
- **About** — how offline accounts work, credits, and honest disclaimers (fan-made; not affiliated with Mojang/Microsoft/Fabric/Modrinth/Polyfrost).

## Accounts (important, honestly)
Clamy 1.0 uses **offline accounts** (any 3–16 character name). They work in single-player
and on offline-mode servers. Premium servers that verify Mojang accounts need a real
Microsoft sign-in, which requires an official Microsoft app registration — that's the
planned next step, so Clamy doesn't fake it. **Never type a Microsoft password into any
fan launcher.**

## Where things live
| Thing | Path |
|---|---|
| Project (this folder) | `~/Documents/clamyLauncher` |
| Your logo source | `clamyLogo.png` (also copied to `assets/logo.png`) |
| Settings + accounts | `~/.clamy/settings.json` |
| Game files (versions, assets, worlds) | `~/.clamy/minecraft` (changeable in Settings) |
| OneClient (in-Clamy) instance | `<game folder>/instances/OneClient` (+ its `mods/`) |
| Official OneClient download | `~/Downloads` |

## Developers
- Source: `src/` — `ClamyApp.java` (UI + self-test), `LauncherEngine.java` (Mojang/Fabric/Modrinth/GitHub engine), `ClamySettings.java`, `Json.java` (tiny built-in JSON parser).
- No Gradle/Maven/external jars: `javac` + `jar` only, so it builds anywhere Java 27 exists.
- Headless checks: `java -jar Clamy.jar --self-test`
- Scripting: `--install <versionId>`, `--install-fabric <mcVersion>`, `--print-command <versionId>`, `--launch-test <versionId>`

## Building the macOS app
```sh
./build.sh
# icon (one-time):
mkdir -p Clamy.iconset
for s in 16 32 64 128 256 512 1024; do sips -z $s $s assets/logo.png --out Clamy.iconset/icon_${s}x${s}.png >/dev/null; done
sips -z 32 32 assets/logo.png --out Clamy.iconset/icon_16x16@2x.png >/dev/null
sips -z 64 64 assets/logo.png --out Clamy.iconset/icon_32x32@2x.png >/dev/null
sips -z 256 256 assets/logo.png --out Clamy.iconset/icon_128x128@2x.png >/dev/null
sips -z 512 512 assets/logo.png --out Clamy.iconset/icon_256x256@2x.png >/dev/null
iconutil -c icns Clamy.iconset -o Clamy.icns
mkdir -p app-input && cp Clamy.jar app-input/ && mkdir -p app-input/assets && cp assets/logo.png app-input/assets/
jpackage --type app-image --name Clamy --input app-input --main-jar Clamy.jar --main-class ClamyApp \
  --dest dist --icon Clamy.icns --app-version 1.0.0 --mac-package-name Clamy --mac-package-identifier com.clamy.launcher
```

## Installer builds (`dist/`)
| File | For | Runtime |
|---|---|---|
| `Clamy.dmg` | macOS Apple Silicon — drag to Applications | Java 27 (arm64) |
| `Clamy.pkg` | macOS Apple Silicon — installer to `/Applications` | Java 27 (arm64) |
| `Clamy-Setup.exe` | Windows 10/11 x64 — NSIS installer (Start-menu + Desktop shortcuts, uninstaller) | Java 27 (bundled, no Java needed) |
| `Clamy.AppImage` | Linux x86_64 — `chmod +x Clamy.AppImage && ./Clamy.AppImage` | Java 27 (bundled) |

macOS targets **Apple Silicon (arm64) only** — Intel Mac support is ending in fall 2027, so no new
Intel/universal builds are made. (The old Java 25 universal installers are kept, unmaintained, in
`dist/legacy-universal/`.) Rebuild the macOS app/dmg/pkg with `./packaging/build-apple-silicon.zsh` —
it refuses to run on Intel and audits every Mach-O file in the app to confirm it is pure arm64.

How they were made (macOS host): `jpackage` app-image → `hdiutil` for `.dmg`, `pkgbuild` for `.pkg`;
Windows via a MinGW launcher (`packaging/launcher.c`, icon embedded) + Temurin JRE 27 + NSIS
(`clamy-installer.nsi`); AppImage via the AppImageKit runtime ELF + `mksquashfs` (AppRun →
bundled `runtime/bin/java -jar Clamy.jar`). Runtimes downloaded from Adoptium (Temurin).
