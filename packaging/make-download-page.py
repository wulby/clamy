#!/usr/bin/env python3
"""Generate Clamy's standalone download page (images embedded as data URIs).

Usage: python3 packaging/make-download-page.py [github-owner]
Writes website/index.html (download links: ../dist/...) and clamy-download-page.html (root copy).
SECURITY: never put a GitHub token/key in this HTML — public release downloads need no key,
and anything embedded in a public page can be stolen by anyone.
"""
import base64, pathlib, sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
owner = sys.argv[1] if len(sys.argv) > 1 else "YOUR_USERNAME"

def data_uri(rel):
    p = ROOT / rel
    return "data:image/png;base64," + base64.b64encode(p.read_bytes()).decode()

LOGO = data_uri("clamyLogo.png")
BG = data_uri("clamyBG.png")
SHOT = data_uri("clamy-screenshot.png")

TEMPLATE = r"""<!DOCTYPE html>
<!--
  CLAMY DOWNLOAD PAGE — single file, images embedded. Works anywhere (GitHub Pages, Netlify, Canva embed).
  BEFORE SHARING: set GITHUB_OWNER below to your GitHub username, create a release called v1.0.0
  on github.com/<you>/clamy, and attach Clamy.dmg, Clamy.pkg, Clamy-Setup.exe and Clamy.AppImage.
  NEVER paste a GitHub token/key into this file — anyone could steal it from the page source.
  Until then, the buttons point at the local ../dist files (fine for previewing on your own Mac).
-->
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Clamy — Minecraft Launcher</title>
<meta name="description" content="Clamy is a simple, modern Minecraft launcher (Java 27) with OneClient, customisation and offline accounts. Download for macOS, Windows and Linux.">
<style>
  :root{ --red:#ff2727; --red2:#ff6a5e; --ink:#fff5f5; --muted:#f3c9c9; --card:rgba(20,6,10,.72); --line:rgba(255,255,255,.14); }
  *{box-sizing:border-box} body{margin:0;font-family:-apple-system,"SF Pro","Segoe UI",Inter,Helvetica,Arial,sans-serif;color:var(--ink);background:#160409}
  .hero{position:relative;padding:64px 20px 72px;text-align:center;background:url("__BG__") center 18%/cover no-repeat}
  .hero::before{content:"";position:absolute;inset:0;background:linear-gradient(180deg,rgba(10,2,4,.55),rgba(30,3,8,.82))}
  .hero>*{position:relative}
  .logo{width:118px;height:118px;border-radius:26px;box-shadow:0 18px 50px rgba(0,0,0,.5)}
  h1{font-size:64px;margin:18px 0 4px;letter-spacing:-1px}
  .tag{font-size:20px;color:#ffe3e3;margin:0 auto 16px;max-width:640px;line-height:1.45}
  .badges span{display:inline-block;border:1px solid var(--line);background:rgba(0,0,0,.35);border-radius:999px;padding:6px 14px;margin:3px;font-size:13px;font-weight:600}
  .wrap{max-width:1040px;margin:0 auto;padding:0 20px}
  h2{font-size:30px;margin:44px 0 8px} .sub{color:var(--muted);margin-top:0}
  .grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(240px,1fr));gap:16px;margin:18px 0 8px}
  .card{background:var(--card);border:1px solid var(--line);border-radius:20px;padding:22px;backdrop-filter:blur(8px)}
  .os{width:52px;height:52px;border-radius:14px;display:flex;align-items:center;justify-content:center;font-weight:800;font-size:18px;color:#fff;background:linear-gradient(135deg,var(--red),var(--red2))}
  .card h3{margin:14px 0 4px;font-size:20px} .card p{color:var(--muted);margin:0 0 16px;line-height:1.45}
  .btn{display:inline-block;background:linear-gradient(135deg,var(--red),var(--red2));color:#fff;text-decoration:none;font-weight:700;
       padding:13px 22px;border-radius:999px;box-shadow:0 10px 24px rgba(255,39,39,.35)}
  .btn:hover{filter:brightness(1.12)} .rec{font-size:11px;font-weight:800;letter-spacing:.6px;color:#ffd7d7;text-transform:uppercase}
  .shot{width:100%;border-radius:18px;border:1px solid var(--line);box-shadow:0 24px 60px rgba(0,0,0,.5)}
  ul{line-height:1.7;color:#ffe9e9} footer{text-align:center;color:var(--muted);font-size:13px;padding:36px 20px 48px;line-height:1.6}
  code{background:rgba(255,255,255,.12);padding:2px 7px;border-radius:6px}
</style>
</head>
<body>
<header class="hero">
  <img class="logo" src="__LOGO__" alt="Clamy logo">
  <h1>clamy</h1>
  <p class="tag">A simple, modern Minecraft launcher — every version, offline accounts,
  the official <b>OneClient</b> built in, and colours/wallpapers you can make your own.</p>
  <div class="badges"><span>Java 27</span><span>Apple Silicon</span><span>Windows</span><span>Linux</span><span>Free &amp; open source</span></div>
</header>

<main class="wrap">
  <h2>Download Clamy</h2>
  <p class="sub">Pick your system. Each download includes everything needed — no Java install required.</p>
  <div class="grid">
    <div class="card">
      <div class="os">mac</div><span class="rec">Recommended</span>
      <h3>macOS — Apple Silicon</h3>
      <p>For M1, M2, M3, M4… Macs. Drag the app to Applications, or use the installer package.</p>
      <a class="btn" data-file="Clamy.dmg" href="__PREFIX__dist/Clamy.dmg">Download .dmg</a>
      <a class="btn" data-file="Clamy.pkg" href="__PREFIX__dist/Clamy.pkg" style="margin-left:8px">.pkg</a>
    </div>
    <div class="card">
      <div class="os">Win</div>
      <h3>Windows</h3>
      <p>Windows 10/11 (64-bit). Installer with Start-menu/desktop shortcuts and an uninstaller.</p>
      <a class="btn" data-file="Clamy-Setup.exe" href="__PREFIX__dist/Clamy-Setup.exe">Download .exe</a>
    </div>
    <div class="card">
      <div class="os">Linux</div>
      <h3>Linux</h3>
      <p>AppImage for x86_64 Linux. Run <code>chmod +x Clamy.AppImage</code>, then double-click / run it.</p>
      <a class="btn" data-file="Clamy.AppImage" href="__PREFIX__dist/Clamy.AppImage">Download .AppImage</a>
    </div>
    <div class="card">
      <div class="os">OC</div>
      <h3>OneClient inside</h3>
      <p>One click installs Polyfrost's official OneClient modpack (Fabric + performance/PvP mods) right inside Clamy.</p>
      <a class="btn" href="#top" onclick="document.querySelector('h2').scrollIntoView({behavior:'smooth'});return false">See downloads above</a>
    </div>
  </div>

  <h2>What you get</h2>
  <div class="grid">
    <div class="card"><h3>Every version</h3><p>All Mojang releases and snapshots, verified installs, Fabric loader in one click, mods folder per instance.</p></div>
    <div class="card"><h3>Make it yours</h3><p>Accent colours, dark/light themes, your own wallpaper and logo, RAM/window settings in plain English.</p></div>
    <div class="card"><h3>Simple accounts</h3><p>Add offline names instantly for single-player and offline-mode servers. No passwords, nothing to configure.</p></div>
  </div>

  <h2>See it</h2>
  <img class="shot" src="__SHOT__" alt="Clamy launcher — Play screen">

  <h2>Requirements</h2>
  <ul>
    <li><b>macOS:</b> Apple Silicon (M1 or later). Intel Macs are no longer a target — Intel support ends fall 2027.</li>
    <li><b>Windows:</b> 10/11 64-bit. <b>Linux:</b> any modern x86_64 distro with FUSE.</li>
    <li>An internet connection for the first install of a Minecraft version; afterwards it plays offline.</li>
  </ul>
</main>

<footer>
  Clamy is a fan-made launcher. Not affiliated with or endorsed by Mojang, Microsoft, Fabric, Modrinth or Polyfrost.<br>
  Minecraft is a trademark of Mojang/Microsoft. OneClient is by Polyfrost (GPL-3.0).
</footer>

<script>
  // === SET THIS ONCE: your GitHub username (buttons then point at your v1.0.0 release) ===
  var GITHUB_OWNER = "__OWNER__";
  var GITHUB_REPO = "clamy";
  var RELEASE_TAG = "v1.0.0";
  if (GITHUB_OWNER && GITHUB_OWNER !== "YOUR_USERNAME") {
    document.querySelectorAll("a[data-file]").forEach(function (a) {
      a.href = "https://github.com/" + GITHUB_OWNER + "/" + GITHUB_REPO + "/releases/download/" + RELEASE_TAG + "/" + a.getAttribute("data-file");
    });
  }
</script>
</body>
</html>
"""

def render(prefix):
    return (TEMPLATE.replace("__BG__", BG).replace("__LOGO__", LOGO).replace("__SHOT__", SHOT)
            .replace("__OWNER__", owner).replace("__PREFIX__", prefix))

(ROOT / "website").mkdir(exist_ok=True)
(ROOT / "website" / "index.html").write_text(render("../"), encoding="utf-8")
(ROOT / "clamy-download-page.html").write_text(render(""), encoding="utf-8")
print(f"wrote website/index.html + clamy-download-page.html (owner={owner})")
