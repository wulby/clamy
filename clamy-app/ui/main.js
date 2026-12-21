'use strict';

const { app, BrowserWindow, ipcMain, dialog, shell, nativeTheme, nativeImage } = require('electron');
const path = require('path');
const fs = require('fs');
const os = require('os');
const { spawn } = require('child_process');

const HOME = os.homedir();
const DATA_DIR = path.join(HOME, '.clamy');
const SETTINGS_FILE = path.join(DATA_DIR, 'settings.json');
const SKINS_DIR = path.join(DATA_DIR, 'skins');
const GALLERY_DIRS = [path.join(HOME, 'Pictures'), path.join(HOME, 'Downloads'), path.join(HOME, 'Desktop')];

const DEFAULT_SETTINGS = {
  accountName: 'Player',
  accounts: ['Player'],
  selectedVersion: '',
  ramMb: 4096,
  resolution: '854 x 480 (windowed)',
  fullscreen: false,
  closeOnLaunch: false,
  javaPath: '',
  jvmArgs: '',
  gameDir: path.join(DATA_DIR, 'minecraft'),
  accent: '#FF2727',
  backgroundStyle: 'Image',
  backgroundImage: '',
  uiScale: 1.0,
  skinPath: '',
  skinModel: '',
  skinAppliedModel: '',
  skinConverted: false,
  skinSourceName: ''
};

function readSettings() {
  try {
    const raw = JSON.parse(fs.readFileSync(SETTINGS_FILE, 'utf8'));
    return { ...DEFAULT_SETTINGS, ...raw };
  } catch {
    return { ...DEFAULT_SETTINGS };
  }
}

function writeSettings(patch) {
  const merged = { ...readSettings(), ...patch };
  fs.mkdirSync(DATA_DIR, { recursive: true });
  fs.writeFileSync(SETTINGS_FILE, JSON.stringify(merged, null, 2));
  return merged;
}

if (process.argv.includes('--screenshot')) app.disableHardwareAcceleration();

function corePath() {
  const exe = process.platform === 'win32' ? 'clamy-core.exe' : 'clamy-core';
  if (app.isPackaged) {
    return path.join(process.resourcesPath, 'core', `${process.platform}-${process.arch}`, exe);
  }
  // dev: platform-native cargo build, or the checked-in platform folder
  const cargo = path.join(__dirname, '..', 'core', 'target', 'release', exe);
  if (fs.existsSync(cargo)) return cargo;
  return path.join(__dirname, '..', 'core', 'bin', `${process.platform}-${process.arch}`, exe);
}

let win = null;
let gameProcess = null;
let coreRun = null;
let stopRequested = false;
const E2E = process.argv.includes('--e2e');
let e2eStarted = false;

function send(obj) {
  if (E2E) {
    if (obj.type === 'game-started') {
      e2eStarted = true;
      console.log('E2E game-started');
    } else if (obj.type === 'game-exit') {
      console.log('E2E game-exit', obj.code);
    } else if (obj.type === 'log' && /Setting user|Sound engine|Exception|Failed to locate|resource index/.test(obj.line)) {
      console.log('E2E log:', obj.line.slice(0, 220));
    } else if (obj.type === 'java') {
      console.log('E2E java:', obj.version, obj.path);
    }
  }
  if (win && !win.isDestroyed()) win.webContents.send('core:event', obj);
}

/**
 * Runs the Rust core and streams its JSON lines to the renderer.
 * Resolves with the final "done" payload, rejects on "error".
 */
function runCore(args, { onEvent } = {}) {
  return new Promise((resolve, reject) => {
    const bin = corePath();
    if (!fs.existsSync(bin)) {
      reject(new Error('Clamy core is missing. Reinstall Clamy.'));
      return;
    }
    const child = spawn(bin, args, { stdio: ['pipe', 'pipe', 'pipe'] });
    coreRun = child;
    stopRequested = false;
    let buffer = '';
    let final = null;
    let settled = false;

    const handle = (line) => {
      const text = line.trim();
      if (!text) return;
      let msg;
      try {
        msg = JSON.parse(text);
      } catch {
        msg = { type: 'log', line: text };
      }
      if (msg.type === 'done') {
        final = msg;
        return;
      }
      if (msg.type === 'error') {
        if (E2E) console.log('E2E error:', msg.message);
        if (!settled) {
          settled = true;
          reject(new Error(msg.message || 'Clamy core failed'));
        }
        return;
      }
      if (msg.type === 'game-started') gameProcess = child;
      if (msg.type === 'game-exit') gameProcess = null;
      send(msg);
      if (onEvent) onEvent(msg);
    };

    child.stdout.on('data', (d) => {
      buffer += d.toString();
      let idx;
      while ((idx = buffer.indexOf('\n')) >= 0) {
        const line = buffer.slice(0, idx);
        buffer = buffer.slice(idx + 1);
        handle(line);
      }
    });
    child.stderr.on('data', (d) => {
      const text = d.toString();
      for (const line of text.split('\n')) {
        if (line.trim()) {
          send({ type: 'log', line });
        }
      }
    });
    child.on('error', (e) => {
      if (!settled) {
        settled = true;
        reject(e);
      }
    });
    child.on('close', (code) => {
      if (coreRun === child) coreRun = null;
      if (settled) return;
      settled = true;
      if (final) resolve(final);
      else if (stopRequested) resolve({ ok: true, stopped: true });
      else if (code === 0) resolve({ ok: true });
      else reject(new Error('Clamy core stopped unexpectedly'));
    });
  });
}

/** One-shot core call that returns the message of a given type. */
function askCore(args, type) {
  return new Promise((resolve, reject) => {
    const bin = corePath();
    const child = spawn(bin, args, { stdio: ['ignore', 'pipe', 'pipe'] });
    let buffer = '';
    let answer = null;
    let error = null;
    child.stdout.on('data', (d) => {
      buffer += d.toString();
      let idx;
      while ((idx = buffer.indexOf('\n')) >= 0) {
        const line = buffer.slice(0, idx).trim();
        buffer = buffer.slice(idx + 1);
        if (!line) continue;
        try {
          const msg = JSON.parse(line);
          if (msg.type === type) answer = msg;
          if (msg.type === 'error') error = msg.message;
        } catch {}
      }
    });
    child.on('close', () => {
      if (error) reject(new Error(error));
      else if (answer) resolve(answer);
      else reject(new Error('No answer from Clamy core'));
    });
  });
}


// ------------------------------------------------------------------ skins
const PNG_SIG = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
const MAX_SKIN_BYTES = 4 * 1024 * 1024;

/** Reads a PNG header; returns null when the file isn't a usable PNG. */
function pngInfo(file) {
  try {
    const st = fs.statSync(file);
    if (!st.isFile() || st.size < 33 || st.size > MAX_SKIN_BYTES) return null;
    const fd = fs.openSync(file, 'r');
    const head = Buffer.alloc(24);
    try {
      fs.readSync(fd, head, 0, 24, 0);
    } finally {
      fs.closeSync(fd);
    }
    if (!head.subarray(0, 8).equals(PNG_SIG)) return null;
    if (head.toString('ascii', 12, 16) !== 'IHDR') return null;
    return {
      width: head.readUInt32BE(16),
      height: head.readUInt32BE(20),
      size: st.size,
      mtime: st.mtimeMs
    };
  } catch {
    return null;
  }
}

function isSkinPng(info) {
  return !!info && info.width === 64 && info.height === 64;
}

function fileToDataUrl(file) {
  return 'data:image/png;base64,' + fs.readFileSync(file).toString('base64');
}

/** Classic (4px arms) or slim (3px arms, "Alex" model). Slim skins leave the
 *  last two columns of each arm region transparent. */
function detectModel(file) {
  try {
    const img = nativeImage.createFromPath(file);
    if (img.isEmpty()) return 'classic';
    const { width, height } = img.getSize();
    if (width !== 64 || height !== 64) return 'classic';
    const buf = img.toBitmap();
    if (buf.length < width * height * 4) return 'classic';
    let clear = 0;
    let total = 0;
    const zones = [
      [54, 55, 16, 31], // right arm, unused columns of a slim texture
      [46, 47, 52, 63], // left arm
      [62, 63, 52, 63]  // left arm overlay
    ];
    for (const [x0, x1, y0, y1] of zones) {
      for (let x = x0; x <= x1; x++) {
        for (let y = y0; y <= y1; y++) {
          total++;
          if (buf[(y * width + x) * 4 + 3] < 16) clear++;
        }
      }
    }
    return total && clear / total > 0.75 ? 'slim' : 'classic';
  } catch {
    return 'classic';
  }
}

function slugName(name) {
  return (name || 'skin')
    .replace(/\.png$/i, '')
    .replace(/[^a-z0-9._-]+/gi, '-')
    .replace(/^[-.]+|[-.]+$/g, '')
    .slice(0, 48) || 'skin';
}

function listSavedSkins() {
  const out = [];
  let entries = [];
  try {
    entries = fs.readdirSync(SKINS_DIR, { withFileTypes: true });
  } catch {
    return out;
  }
  for (const e of entries) {
    if (!e.isFile() || !/\.png$/i.test(e.name)) continue;
    const full = path.join(SKINS_DIR, e.name);
    const info = pngInfo(full);
    if (!isSkinPng(info)) continue;
    out.push({
      path: full,
      name: e.name.replace(/\.png$/i, ''),
      dataUrl: fileToDataUrl(full),
      model: detectModel(full),
      mtime: info.mtime
    });
  }
  return out.sort((a, b) => b.mtime - a.mtime);
}

function currentSkin() {
  const s = readSettings();
  if (!s.skinPath) return null;
  const info = pngInfo(s.skinPath);
  if (!isSkinPng(info)) return null;
  const sourceModel = s.skinModel === 'slim' || s.skinModel === 'classic' ? s.skinModel : detectModel(s.skinPath);
  const model = s.skinAppliedModel === 'slim' || s.skinAppliedModel === 'classic' ? s.skinAppliedModel : sourceModel;
  return {
    path: s.skinPath,
    name: path.basename(s.skinPath).replace(/\.png$/i, ''),
    sourceName: s.skinSourceName || path.basename(s.skinPath),
    dataUrl: fileToDataUrl(s.skinPath),
    model,        // the model Minecraft will render (after adapting the texture)
    sourceModel,  // the UV layout the skin file itself was drawn for
    adapted: !!s.skinConverted && model !== sourceModel,
    width: 64,
    height: 64
  };
}

/** Collects 64x64 PNG skins from a folder tree, most recent first. */
function scanSkins(dirs, { depth = 2, limit = 48, budget = 6000 } = {}) {
  const found = [];
  let visited = 0;
  const skipDir = /^(node_modules|Library|Applications|\$RECYCLE\.BIN|System Volume Information)$|\.(app|photoslibrary|bundle|framework|plugin)$/i;
  const walk = (dir, level) => {
    if (found.length >= limit || visited >= budget) return;
    let entries;
    try {
      entries = fs.readdirSync(dir, { withFileTypes: true });
    } catch {
      return;
    }
    for (const e of entries) {
      if (found.length >= limit || visited >= budget) break;
      if (e.name.startsWith('.') || skipDir.test(e.name)) continue;
      const full = path.join(dir, e.name);
      if (e.isDirectory()) {
        if (level > 0) walk(full, level - 1);
      } else if (e.isFile() && /\.png$/i.test(e.name)) {
        visited++;
        const info = pngInfo(full);
        if (!isSkinPng(info)) continue;
        found.push({
          path: full,
          name: e.name.replace(/\.png$/i, ''),
          dir: path.dirname(full),
          dataUrl: fileToDataUrl(full),
          model: detectModel(full),
          mtime: info.mtime
        });
      }
    }
  };
  for (const d of dirs) walk(d, depth);
  return found.sort((a, b) => b.mtime - a.mtime).slice(0, limit);
}

/** Runs the Rust core to generate/refresh (or remove) the skin resource pack
 *  for the selected version. Never throws — failures are reported to the UI. */
async function syncSkin(settings) {
  const dir = settings.gameDir || DEFAULT_SETTINGS.gameDir;
  const version = settings.selectedVersion || '';
  if (!version) return { applied: false, reason: 'Pick a version first' };
  const name = (settings.accountName || 'Player').trim() || 'Player';
  const args = ['skin', '--dir', dir, '--version', version, '--name', name];
  if (settings.skinPath && fs.existsSync(settings.skinPath)) args.push('--skin', settings.skinPath);
  try {
    const doneMsg = await askCore(args, 'done');
    const applied = !!doneMsg.applied;
    if (applied) {
      writeSettings({
        skinAppliedModel: doneMsg.model === 'slim' || doneMsg.model === 'classic' ? doneMsg.model : '',
        skinConverted: !!doneMsg.converted
      });
    } else if (doneMsg.reason === 'removed') {
      writeSettings({ skinAppliedModel: '', skinConverted: false });
    }
    return {
      applied,
      format: doneMsg.format,
      minor: doneMsg.minor,
      model: doneMsg.model || '',
      sourceModel: doneMsg.sourceModel || '',
      converted: !!doneMsg.converted,
      pending: !!doneMsg.pending,
      era: doneMsg.era || '',
      reason: doneMsg.reason || ''
    };
  } catch (e) {
    return { applied: false, error: e.message || String(e) };
  }
}

function skinPayload() {
  // Drop a skin reference whose file disappeared.
  const s = readSettings();
  if (s.skinPath && !isSkinPng(pngInfo(s.skinPath))) {
    writeSettings({ skinPath: '', skinModel: '', skinAppliedModel: '', skinConverted: false, skinSourceName: '' });
  }
  return { skin: currentSkin(), saved: listSavedSkins() };
}

async function applySkinFromPath(sourcePath) {
  if (!sourcePath) throw new Error('No image selected');
  const info = pngInfo(sourcePath);
  if (!info) throw new Error('That file is not a PNG image.');
  if (!isSkinPng(info)) {
    throw new Error(`Minecraft skins must be 64 × 64 pixels — this image is ${info.width} × ${info.height}.`);
  }
  fs.mkdirSync(SKINS_DIR, { recursive: true });
  const sourceName = path.basename(sourcePath);
  const dest = path.join(SKINS_DIR, slugName(sourceName) + '.png');
  if (path.resolve(sourcePath) !== path.resolve(dest)) fs.copyFileSync(sourcePath, dest);
  const model = detectModel(dest);
  writeSettings({ skinPath: dest, skinModel: model, skinAppliedModel: '', skinConverted: false, skinSourceName: sourceName });
  const sync = await syncSkin(readSettings());
  return { ...skinPayload(), sync };
}

async function infoWithSync() {
  const sync = await syncSkin(readSettings());
  return { ...skinPayload(), sync };
}

function createWindow() {
  win = new BrowserWindow({
    width: 1180,
    height: 780,
    minWidth: 960,
    minHeight: 640,
    show: false,
    backgroundColor: '#0b0406',
    titleBarStyle: process.platform === 'darwin' ? 'hiddenInset' : 'default',
    trafficLightPosition: { x: 18, y: 20 },
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: false
    }
  });
  win.loadFile(path.join(__dirname, 'renderer', 'index.html'));
  win.once('ready-to-show', () => win.show());

  // Headless screenshot mode for visual checks: --screenshot <page> <out.png>
  const shotIdx = process.argv.indexOf('--screenshot');
  if (shotIdx > 0 && process.argv[shotIdx + 1] && process.argv[shotIdx + 2]) {
    const page = process.argv[shotIdx + 1];
    const out = process.argv[shotIdx + 2];
    win.webContents.once('did-finish-load', async () => {
      const deadline = Date.now() + 25000;
      while (Date.now() < deadline) {
        await new Promise((r) => setTimeout(r, 400));
        const ready = await win.webContents.executeJavaScript(
          `document.querySelector('#activityText').textContent.startsWith('Idle') && document.querySelector('#versionSelect').value !== ''`
        ).catch(() => false);
        if (ready) break;
      }
      await new Promise((r) => setTimeout(r, 300));
      if (page === 'skin' || page === 'skin-gallery' || page === 'skin-folder') {
        await win.webContents.executeJavaScript('openSkinDrawer(); true;');
        await new Promise((r) => setTimeout(r, 900));
        if (page === 'skin-gallery') {
          await win.webContents.executeJavaScript("openPicker('gallery'); true;");
          await new Promise((r) => setTimeout(r, 1500));
        } else if (page === 'skin-folder') {
          await win.webContents.executeJavaScript("openPicker('folder'); true;");
          await new Promise((r) => setTimeout(r, 500));
        }
      } else if (page !== 'play') {
        await win.webContents.executeJavaScript(`showPage(${JSON.stringify(page)}); true;`);
        await new Promise((r) => setTimeout(r, 900));
      }
      const image = await win.webContents.capturePage();
      fs.writeFileSync(out, image.toPNG());
      console.log('screenshot ->', out);
      const dbg = await win.webContents.executeJavaScript(`JSON.stringify({
        w: innerWidth, h: innerHeight, dpr: devicePixelRatio,
        zoom: document.body.style.zoom,
        title: document.title,
        text: document.querySelector('#pageTitle').textContent,
        playLabel: document.querySelector('#playLabel').textContent,
        font: getComputedStyle(document.querySelector('#playLabel')).fontFamily,
        fontStatus: document.fonts.status,
        fonts: [...document.fonts].map(f => f.family + ':' + f.status),
        sideText: document.querySelector('.brand-text strong').textContent,
        sideDisplay: getComputedStyle(document.querySelector('.brand-text')).display,
        color: getComputedStyle(document.querySelector('#playLabel')).color,
      })`);
      console.log('DEBUG', dbg);
      app.exit(0);
    });
  }
  win.on('closed', () => {
    win = null;
  });

  // End-to-end check: boot the UI, press Play, confirm the game starts, then stop.
  if (E2E) {
    win.webContents.once('did-finish-load', async () => {
      await new Promise((r) => setTimeout(r, 9000));
      const version = await win.webContents.executeJavaScript('currentVersion()');
      console.log('E2E launching', version);
      const started = Date.now();
      win.webContents.executeJavaScript('playVersion(currentVersion()); true;').catch(() => {});
      const timer = setInterval(async () => {
        if (e2eStarted || Date.now() - started > 120000) {
          clearInterval(timer);
          if (e2eStarted) await new Promise((r) => setTimeout(r, 12000));
          await win.webContents.executeJavaScript('window.clamy.stop(); true;').catch(() => {});
          console.log('E2E finished, started=' + e2eStarted);
          setTimeout(() => app.exit(e2eStarted ? 0 : 1), 2500);
        }
      }, 1000);
    });
  }
  win.webContents.setWindowOpenHandler(({ url }) => {
    shell.openExternal(url);
    return { action: 'deny' };
  });
}

// ------------------------------------------------------------------ IPC
ipcMain.handle('settings:get', () => readSettings());
ipcMain.handle('settings:set', (_e, patch) => writeSettings(patch));
ipcMain.handle('app:info', () => ({
  version: app.getVersion(),
  platform: process.platform,
  arch: process.arch,
  packaged: app.isPackaged,
  core: corePath()
}));

ipcMain.handle('core:versions', async (_e, gameDir) => {
  const dir = gameDir || readSettings().gameDir;
  const msg = await askCore(['versions', '--dir', dir], 'versions');
  return msg;
});

ipcMain.handle('core:status', async (_e, { gameDir, version }) => {
  const dir = gameDir || readSettings().gameDir;
  const msg = await askCore(['status', '--dir', dir, '--version', version], 'status');
  return msg.status;
});

ipcMain.handle('core:java', async (_e, required) => {
  const msg = await askCore(['java', '--required', String(required || 21)], 'java');
  return msg;
});

ipcMain.handle('core:install', async (_e, { gameDir, version }) => {
  const dir = gameDir || readSettings().gameDir;
  return runCore(['install', '--dir', dir, '--version', version]);
});

ipcMain.handle('core:fabric', async (_e, { gameDir, version }) => {
  const dir = gameDir || readSettings().gameDir;
  return runCore(['fabric', '--dir', dir, '--version', version]);
});

ipcMain.handle('core:oneclient', async (_e, { gameDir, version }) => {
  const dir = gameDir || readSettings().gameDir;
  return runCore(['oneclient', '--dir', dir, '--version', version || '']);
});

ipcMain.handle('core:launch', async (_e, opts) => {
  const settings = readSettings();
  const dir = opts.gameDir || settings.gameDir;
  const res = parseResolution(settings.resolution);
  // Make sure the skin resource pack matches this version and the current skin.
  await syncSkin({ ...settings, gameDir: dir, selectedVersion: opts.version });
  const args = [
    'launch',
    '--dir', dir,
    '--version', opts.version,
    '--name', (opts.name || settings.accountName || 'Player').trim() || 'Player',
    '--ram', String(opts.ram || settings.ramMb || 4096),
    '--width', String(res.width),
    '--height', String(res.height)
  ];
  return runCore(args);
});

ipcMain.handle('core:stop', () => {
  stopRequested = true;
  const run = coreRun;
  if (run && run.stdin) {
    try {
      run.stdin.write('stop\n');
    } catch {}
  }
  // Fallback: if the core hasn't exited shortly, end it.
  setTimeout(() => {
    if (coreRun) {
      try {
        coreRun.kill('SIGTERM');
      } catch {}
    }
  }, 5000);
  return true;
});

ipcMain.handle('dialog:folder', async () => {
  const result = await dialog.showOpenDialog(win, { properties: ['openDirectory', 'createDirectory'] });
  return result.canceled ? null : result.filePaths[0];
});

ipcMain.handle('shell:open', (_e, url) => {
  if (/^https?:\/\//.test(url)) shell.openExternal(url);
});

ipcMain.handle('skin:info', () => infoWithSync());
ipcMain.handle('skin:gallery', () => ({ items: scanSkins(GALLERY_DIRS, { depth: 2, limit: 48 }) }));
ipcMain.handle('skin:pickFolder', async () => {
  const result = await dialog.showOpenDialog(win, {
    title: 'Choose a folder with Minecraft skins',
    properties: ['openDirectory']
  });
  if (result.canceled || !result.filePaths[0]) return null;
  const dir = result.filePaths[0];
  return { dir, name: path.basename(dir), items: scanSkins([dir], { depth: 2, limit: 60 }) };
});
ipcMain.handle('skin:apply', (_e, sourcePath) => applySkinFromPath(sourcePath));
ipcMain.handle('skin:pickFile', async () => {
  const result = await dialog.showOpenDialog(win, {
    title: 'Choose a Minecraft skin',
    properties: ['openFile'],
    filters: [
      { name: 'Minecraft skin (64 × 64 PNG)', extensions: ['png'] },
      { name: 'All files', extensions: ['*'] }
    ]
  });
  if (result.canceled || !result.filePaths[0]) return null;
  return applySkinFromPath(result.filePaths[0]);
});
ipcMain.handle('skin:remove', async () => {
  writeSettings({ skinPath: '', skinModel: '', skinAppliedModel: '', skinConverted: false, skinSourceName: '' });
  const sync = await syncSkin(readSettings());
  return { ...skinPayload(), sync };
});

function parseResolution(text) {
  const m = /(\d+)\s*x\s*(\d+)/.exec(text || '');
  return { width: m ? Number(m[1]) : 854, height: m ? Number(m[2]) : 480 };
}

// ------------------------------------------------------------------ lifecycle
app.whenReady().then(() => {
  nativeTheme.themeSource = 'dark';
  createWindow();
  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) createWindow();
  });
});

app.on('window-all-closed', () => {
  if (process.platform !== 'darwin') app.quit();
});

app.on('before-quit', () => {
  if (gameProcess) {
    try {
      gameProcess.kill('SIGTERM');
    } catch {}
  }
});
