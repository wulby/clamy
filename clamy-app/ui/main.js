'use strict';

const { app, BrowserWindow, ipcMain, dialog, shell, nativeTheme } = require('electron');
const path = require('path');
const fs = require('fs');
const os = require('os');
const { spawn } = require('child_process');

const HOME = os.homedir();
const DATA_DIR = path.join(HOME, '.clamy');
const SETTINGS_FILE = path.join(DATA_DIR, 'settings.json');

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
  uiScale: 1.0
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
      if (page !== 'play') {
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
