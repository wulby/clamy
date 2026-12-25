CLAMY — Figma pack  (updated for v2.1.0)
=========================================

What's in this folder
- clamy-landing.svg ......... full landing-page frame (1440x2160), editable text/shapes + embedded images.
                              Drag it straight into a Figma file (File > Place / drag onto canvas) —
                              everything lands as editable layers you can restyle.
- website-banner-1600x900.png  ready-made hero/banner image.
- square-1080x1080.png ....... square version (social posts / app icon style).
- logo.png / background.png / app-screenshot.png ... brand assets, drop in anywhere.
- clamy-download-page.html ... the finished HTML page (live at https://wulby.github.io/clamy/).

Using it in Figma
1. Open Figma (desktop app or figma.com), create a new design file.
2. Drag clamy-landing.svg onto the canvas — it imports as editable text and shapes.
3. Restyle freely — brand red is #FF2727 / gradient to #FF6A5E, dark bg #160409,
   font stack is system sans (SF Pro on Mac, Inter elsewhere).
4. Select each red button pill (or the whole card) and use the Link panel (right sidebar)
   to add these REAL v2.1.0 download URLs:
     macOS .dmg      https://github.com/wulby/clamy/releases/download/v2.1.0/Clamy-2.1.0-arm64.dmg
     Windows .exe    https://github.com/wulby/clamy/releases/download/v2.1.0/Clamy-Setup-2.1.0.exe
     Linux .AppImage https://github.com/wulby/clamy/releases/download/v2.1.0/Clamy-2.1.0.AppImage
   (There is no .pkg anymore — Apple Silicon ships as a .dmg only.)
5. Figma is a DESIGN tool: it cannot host 125 MB installers for download.
   The real, free, public download site is already live on GitHub Pages:
     https://wulby.github.io/clamy/
   Link your social/bio to that URL — do NOT try to distribute installers from Figma.

Tip: if an SVG image layer looks pixelated, swap it for the matching PNG in this folder
(logo.png / background.png / app-screenshot.png) — same pictures, full resolution.

To publish a change to the real site: edit website/index.html, then
  cp website/index.html index.html && cp website/index.html clamy-download-page.html
  git add . && git commit -m "Update download page" && git push
GitHub Pages rebuilds https://wulby.github.io/clamy/ automatically (usually < 1 min).
