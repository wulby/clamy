# Clamy 2.0 — Rust core + Electron/HTML UI

Clamy 2.0 is a full rebuild of the launcher:

- **UI:** Electron + plain HTML/CSS/JS (`ui/renderer`), bundled Inter font, the Clamy artwork, dark glass design. No frontend framework, no runtime dependencies.
- **Core:** a small Rust binary (`core/`) that talks JSON lines to the UI. It does all the real work:
  - resolves Mojang version manifests and version inheritance (vanilla + Fabric)
  - downloads client jars, libraries, natives and assets (with SHA-1 checks and a worker pool)
  - extracts native libraries
  - finds a suitable Java at or above the version Minecraft requires, and **downloads a private Temurin JRE automatically if none is installed**
  - builds the correct launch command (rules, features, substitute placeholders like `${assets_index_name}`) and runs Minecraft
  - installs Fabric and the official OneClient modpack from Modrinth
- **Settings:** the same `~/.clamy/settings.json` as before, pointing at the same `~/.clamy/minecraft` game folder — existing installs, worlds and accounts carry over untouched.

## Layout

```
clamy-app/
  core/                  Rust crate "clamy-core"
    src/main.rs          engine (versions, install, launch, java, fabric, oneclient)
  ui/                    Electron app
    main.js              window + IPC + spawns clamy-core
    preload.js           safe bridge (window.clamy)
    renderer/index.html  UI markup
    renderer/style.css   design system
    renderer/app.js      UI logic
    assets/              logo, background, Inter fonts, icons
```

## Develop / run

```sh
# 1. build the Rust core
cd core && cargo build --release

# 2. run the Electron UI against it
cd ../ui && npm install && npm start
```

## Test

```sh
# core only: versions / status / install / launch
./core/target/release/clamy-core versions
./core/target/release/clamy-core status --version 1.21.1
./core/target/release/clamy-core install --version 1.21.10
./core/target/release/clamy-core launch --version 1.21.1 --name Player --ram 4096
./core/target/release/clamy-core oneclient --version 1.21.1

# Electron end-to-end (boots UI, presses Play, says hello to Minecraft)
cd ui && npx electron . --e2e

# UI screenshots
npx electron . --screenshot play /tmp/play.png
```

## Package

```sh
# core binaries for every target live in core/bin/<platform>-<arch>/
# and are copied into the app by electron-builder (extraResources).

cd ui
npx electron-builder --mac --arm64     # .dmg + .zip (Apple Silicon)
npx electron-builder --win --x64       # NSIS installer (works from macOS)
npx electron-builder --linux --x64     # AppImage (works from macOS)
```

Building the tiny Rust core for other platforms:

```sh
cd core
cargo build --release                                                    # this machine
rustup target add x86_64-pc-windows-gnu
cargo build --release --target x86_64-pc-windows-gnu                     # needs mingw-w64 in PATH
rustup target add x86_64-unknown-linux-gnu
CC_x86_64_unknown_linux_gnu=<zig>cc AR_x86_64_unknown_linux_gnu=<zig>ar \
  cargo build --release --target x86_64-unknown-linux-gnu               # zig cc, glibc 2.17+
cp target/<triple>/release/clamy-core* bin/<platform>-<arch>/
```

`main.js` picks `core/<platform>-<arch>/clamy-core(.exe)` at runtime, so a single
build ships working cores for macOS, Windows and Linux.

Outputs land in `ui/dist/`.
