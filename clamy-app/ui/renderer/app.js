'use strict';

const $ = (sel) => document.querySelector(sel);
const $$ = (sel) => [...document.querySelectorAll(sel)];

const state = {
  info: null,
  settings: null,
  versions: [],
  custom: [],
  status: null,
  busy: false,
  playing: false,
  log: [],
  page: 'play'
};

const PAGE_TITLES = {
  play: 'Play',
  versions: 'Versions',
  oneclient: 'OneClient',
  look: 'Look',
  settings: 'Settings'
};

// ------------------------------------------------------------------ helpers
function lighten(hex, amount) {
  const m = /^#?([0-9a-f]{6})$/i.exec(hex || '');
  if (!m) return '#ff6a5e';
  const n = parseInt(m[1], 16);
  const r = Math.min(255, ((n >> 16) & 255) + amount);
  const g = Math.min(255, ((n >> 8) & 255) + amount);
  const b = Math.min(255, (n & 255) + amount);
  return `#${((r << 16) | (g << 8) | b).toString(16).padStart(6, '0')}`;
}

function toast(message, kind = 'info') {
  const el = document.createElement('div');
  el.className = `toast ${kind}`;
  el.textContent = message;
  document.body.appendChild(el);
  requestAnimationFrame(() => el.classList.add('show'));
  setTimeout(() => {
    el.classList.remove('show');
    setTimeout(() => el.remove(), 250);
  }, 3200);
}

function initials(name) {
  return (name || 'P').trim().charAt(0).toUpperCase() || 'P';
}

function save(patch) {
  state.settings = { ...state.settings, ...patch };
  return window.clamy.saveSettings(patch);
}

function parseResolution(text) {
  const m = /(\d+)\s*x\s*(\d+)/.exec(text || '');
  return { w: m ? Number(m[1]) : 854, h: m ? Number(m[2]) : 480 };
}

// ------------------------------------------------------------------ theme
function applyTheme() {
  const s = state.settings;
  const root = document.documentElement;
  root.style.setProperty('--accent', s.accent || '#FF2727');
  root.style.setProperty('--accent-2', lighten(s.accent || '#FF2727', 62));
  document.body.classList.toggle('has-artwork', (s.backgroundStyle || 'Image') === 'Image');
  document.body.style.zoom = String(s.uiScale || 1);
  $$('#bgStyle button').forEach((b) => b.classList.toggle('active', b.dataset.style === (s.backgroundStyle || 'Image')));
}

// ------------------------------------------------------------------ navigation
function showPage(name) {
  state.page = name;
  $$('.nav-item').forEach((b) => b.classList.toggle('active', b.dataset.page === name));
  $$('.page').forEach((p) => p.classList.toggle('active', p.id === `page-${name}`));
  $('#pageTitle').textContent = PAGE_TITLES[name] || name;
  if (name === 'versions') renderVersionList();
  if (name === 'settings') fillSettings();
  if (name === 'look') fillLook();
  if (name === 'play') refreshPlay();
}

$$('.nav-item').forEach((btn) => btn.addEventListener('click', () => showPage(btn.dataset.page)));
$$('[data-goto]').forEach((btn) => btn.addEventListener('click', () => showPage(btn.dataset.goto)));

// ------------------------------------------------------------------ activity
function setActivity(text, kind = 'idle') {
  const dot = $('#activityDot');
  dot.className = `dot ${kind === 'busy' ? 'busy' : kind === 'ok' ? 'ok' : ''}`;
  $('#activityText').textContent = text;
}

function setProgress(done, total) {
  const bar = $('.progress');
  const fill = $('#progressFill');
  if (!total || total <= 0) {
    bar.classList.add('indeterminate');
    fill.style.width = '35%';
    return;
  }
  bar.classList.remove('indeterminate');
  fill.style.width = `${Math.min(100, Math.round((done / total) * 100))}%`;
}

function resetProgress() {
  $('.progress').classList.remove('indeterminate');
  $('#progressFill').style.width = '0%';
}

function appendLog(line) {
  state.log.push(line);
  if (state.log.length > 500) state.log.splice(0, state.log.length - 500);
  const box = $('#logBox');
  if (box && !box.classList.contains('hidden')) {
    box.textContent = state.log.join('\n');
    box.scrollTop = box.scrollHeight;
  }
}

$('#detailsToggle').addEventListener('change', (e) => {
  const box = $('#logBox');
  box.classList.toggle('hidden', !e.target.checked);
  box.textContent = state.log.join('\n');
  box.scrollTop = box.scrollHeight;
});

// ------------------------------------------------------------------ core events
window.clamy.onEvent((msg) => {
  if (msg.type === 'progress') {
    const total = msg.total || 0;
    const text = total > 0 ? `${msg.phase} — ${msg.done} / ${total}` : msg.phase;
    setActivity(text, 'busy');
    setProgress(msg.done, total);
    $('#heroStatus').innerHTML = `<i class="dot"></i> ${text}`;
  } else if (msg.type === 'log') {
    appendLog(msg.line);
  } else if (msg.type === 'java') {
    setJavaPill(msg.version, true);
  } else if (msg.type === 'game-started') {
    state.playing = true;
    setActivity('Minecraft is running', 'ok');
    setActivityDotOk();
    $('#playBtn').classList.add('hidden');
    $('#stopBtn').classList.remove('hidden');
    if (state.settings && state.settings.closeOnLaunch) window.close();
  } else if (msg.type === 'game-exit') {
    state.playing = false;
    $('#stopBtn').classList.add('hidden');
    $('#playBtn').classList.remove('hidden');
    setActivity('Minecraft closed', 'ok');
    resetProgress();
    refreshPlay();
  }
});

function setActivityDotOk() {
  $('#activityDot').className = 'dot ok';
}

// ------------------------------------------------------------------ versions
async function loadVersions() {
  try {
    const msg = await window.clamy.versions(state.settings.gameDir);
    state.versions = msg.versions || [];
    state.custom = msg.custom || [];
    renderVersionSelect();
    renderVersionList();
  } catch (e) {
    toast(`Could not load versions: ${e.message}`, 'error');
  }
}

function allVersions() {
  const rank = (v) => (v.installed ? 0 : 2) + (v.type === 'release' ? 0 : v.type === 'snapshot' ? 1 : 0);
  return [...state.custom, ...state.versions].sort((x, y) => rank(x) - rank(y));
}

function renderVersionSelect() {
  const select = $('#versionSelect');
  const list = allVersions().filter((v) => v.installed || v.type === 'release').slice(0, 60);
  const current = state.settings.selectedVersion;
  select.innerHTML = '';
  if (!list.length) {
    const opt = document.createElement('option');
    opt.textContent = 'No versions yet';
    opt.value = '';
    select.appendChild(opt);
    return;
  }
  for (const v of list) {
    const opt = document.createElement('option');
    opt.value = v.id;
    opt.textContent = v.installed ? v.id : `${v.id} — not downloaded`;
    if (v.id === current) opt.selected = true;
    select.appendChild(opt);
  }
  if (!list.some((v) => v.id === current)) {
    select.value = list[0].id;
    save({ selectedVersion: list[0].id });
  }
}

$('#versionSelect').addEventListener('change', async (e) => {
  await save({ selectedVersion: e.target.value });
  await refreshStatus(e.target.value);
  refreshPlay();
});

function renderVersionList() {
  const query = ($('#versionSearch').value || '').trim().toLowerCase();
  const list = allVersions().filter((v) => !query || v.id.toLowerCase().includes(query)).slice(0, 240);
  const wrap = $('#versionList');
  wrap.innerHTML = '';
  if (!list.length) {
    wrap.innerHTML = '<div class="card">No versions match that search.</div>';
    return;
  }
  for (const v of list) {
    const row = document.createElement('div');
    row.className = 'version-row';
    const chipClass = v.type === 'release' ? 'release' : v.type === 'snapshot' ? 'snapshot' : 'custom';
    row.innerHTML = `
      <div class="version-id">
        <span>${v.id}</span>
        <span class="chip ${chipClass}">${(v.type || 'release').toUpperCase()}</span>
      </div>
      <div class="version-note">${v.installed ? 'Installed' : 'Not downloaded'}</div>
      <div class="version-actions"></div>`;
    const actions = row.querySelector('.version-actions');
    if (v.installed) {
      const play = document.createElement('button');
      play.className = 'btn primary';
      play.textContent = 'Play';
      play.addEventListener('click', () => {
        save({ selectedVersion: v.id });
        showPage('play');
        playVersion(v.id);
      });
      actions.appendChild(play);
    } else {
      const install = document.createElement('button');
      install.className = 'btn';
      install.textContent = 'Install';
      install.addEventListener('click', () => installVersion(v.id, install));
      actions.appendChild(install);
    }
    wrap.appendChild(row);
  }
}

$('#versionSearch').addEventListener('input', renderVersionList);

// ------------------------------------------------------------------ status
async function refreshStatus(version) {
  if (!version) {
    state.status = null;
    return null;
  }
  try {
    state.status = await window.clamy.status(state.settings.gameDir, version);
  } catch {
    state.status = null;
  }
  return state.status;
}

function currentVersion() {
  return $('#versionSelect').value || state.settings.selectedVersion;
}

async function refreshPlay() {
  const version = currentVersion();
  const btn = $('#playBtn');
  const status = await refreshStatus(version);
  if (!version) {
    btn.disabled = false;
    $('#playLabel').textContent = 'CHOOSE A VERSION';
    $('#heroStatus').innerHTML = '<i class="dot"></i> Open Versions and pick one';
    $('#versionFine').textContent = 'No version selected yet.';
    return;
  }
  if (state.busy || state.playing) return;
  btn.disabled = false;
  if (!status || !status.installed) {
    $('#playLabel').textContent = 'DOWNLOAD & PLAY';
    $('#heroStatus').innerHTML = '<i class="dot"></i> Not downloaded yet — Play installs it first';
    $('#heroStatus').className = 'hero-status warn';
    const missing = status ? status.assetsMissing + status.librariesMissing : 0;
    $('#versionFine').textContent = missing ? `${missing} files still needed.` : 'Not downloaded yet.';
  } else {
    $('#playLabel').textContent = 'PLAY';
    $('#heroStatus').innerHTML = '<i class="dot"></i> Installed — ready to play';
    $('#heroStatus').className = 'hero-status ok';
    $('#versionFine').textContent = `Minecraft ${version} • installed`;
  }
}

// ------------------------------------------------------------------ install / launch
async function installVersion(version, button) {
  if (state.busy) return;
  state.busy = true;
  if (button) button.disabled = true;
  $('#playBtn').disabled = true;
  setActivity(`Installing ${version}…`, 'busy');
  try {
    await window.clamy.install(state.settings.gameDir, version);
    setActivity(`${version} installed`, 'ok');
    setProgress(1, 1);
    await loadVersions();
    await refreshStatus(version);
    refreshPlay();
    toast(`${version} is ready to play`, 'success');
  } catch (e) {
    setActivity('Install failed', 'idle');
    toast(`Could not download ${version}: ${e.message}. Check your connection and press Play again — Clamy resumes where it stopped.`, 'error');
  } finally {
    state.busy = false;
    if (button) button.disabled = false;
    $('#playBtn').disabled = false;
    resetProgress();
  }
}

async function playVersion(version) {
  if (state.busy || state.playing) return;
  const status = await refreshStatus(version);
  if (!status || !status.installed) {
    await installVersion(version);
    const after = await refreshStatus(version);
    if (!after || !after.installed) return;
  }
  state.busy = true;
  $('#playBtn').disabled = true;
  setActivity(`Starting ${version}…`, 'busy');
  try {
    await window.clamy.launch({
      version,
      name: $('#nameInput').value,
      ram: state.settings.ramMb
    });
    // resolves when the game exits
  } catch (e) {
    setActivity('Could not start Minecraft', 'idle');
    toast(e.message, 'error');
    state.playing = false;
    $('#stopBtn').classList.add('hidden');
    $('#playBtn').classList.remove('hidden');
  } finally {
    state.busy = false;
    $('#playBtn').disabled = false;
    resetProgress();
    refreshPlay();
  }
}

$('#playBtn').addEventListener('click', () => {
  const version = currentVersion();
  if (!version) {
    showPage('versions');
    return;
  }
  playVersion(version);
});

$('#stopBtn').addEventListener('click', async () => {
  await window.clamy.stop();
  state.playing = false;
  $('#stopBtn').classList.add('hidden');
  $('#playBtn').classList.remove('hidden');
  setActivity('Minecraft stopped', 'ok');
  resetProgress();
  refreshPlay();
});

// ------------------------------------------------------------------ account
$('#nameInput').addEventListener('input', (e) => {
  const name = e.target.value.trim() || 'Player';
  $('#bigAvatar').textContent = initials(name);
  $('#sideAvatar').textContent = initials(name);
  $('#sideName').textContent = name;
  save({ accountName: name });
});

// ------------------------------------------------------------------ java pill
function setJavaPill(version, ok) {
  const pill = $('#javaPill');
  pill.className = `pill ${ok ? 'ok' : 'warn'}`;
  pill.innerHTML = `<i class="dot"></i> Java ${version || 'not found'}`;
}

async function checkJava() {
  try {
    const msg = await window.clamy.java(21);
    setJavaPill(msg.version, true);
    $('#javaInfo').textContent = msg.downloaded
      ? `Clamy downloaded a private Java ${msg.version} runtime for you.`
      : `Using Java ${msg.version} at ${msg.path}`;
  } catch (e) {
    $('#javaPill').className = 'pill warn';
    $('#javaPill').innerHTML = '<i class="dot"></i> Java missing';
    $('#javaInfo').textContent = 'Clamy could not find or install Java. Pick one manually below.';
  }
}

// ------------------------------------------------------------------ settings UI
function fillSettings() {
  const s = state.settings;
  const res = parseResolution(s.resolution);
  $('#javaPath').value = s.javaPath || '';
  $('#ramRange').value = s.ramMb || 4096;
  $('#ramValue').textContent = `${s.ramMb || 4096} MB`;
  $('#resWidth').value = res.w;
  $('#resHeight').value = res.h;
  $('#gameDir').value = s.gameDir || '';
  $('#jvmArgs').value = s.jvmArgs || '';
  $('#closeOnLaunch').checked = !!s.closeOnLaunch;
}

$('#ramRange').addEventListener('input', (e) => {
  const mb = Number(e.target.value);
  $('#ramValue').textContent = `${mb} MB`;
  save({ ramMb: mb });
});

function saveResolution() {
  const w = Number($('#resWidth').value) || 854;
  const h = Number($('#resHeight').value) || 480;
  save({ resolution: `${w} x ${h} (windowed)` });
}
$('#resWidth').addEventListener('change', saveResolution);
$('#resHeight').addEventListener('change', saveResolution);
$('#resPreset').addEventListener('click', () => {
  $('#resWidth').value = 854;
  $('#resHeight').value = 480;
  saveResolution();
});

$('#javaPath').addEventListener('change', (e) => save({ javaPath: e.target.value.trim() }));
$('#javaPick').addEventListener('click', async () => {
  const file = await window.clamy.pickFolder();
  if (file) {
    $('#javaPath').value = file;
    save({ javaPath: file });
  }
});
$('#javaReset').addEventListener('click', () => {
  $('#javaPath').value = '';
  save({ javaPath: '' });
  checkJava();
});

$('#gameDir').addEventListener('change', async (e) => {
  await save({ gameDir: e.target.value.trim() });
  await loadVersions();
  refreshPlay();
});
$('#gameDirPick').addEventListener('click', async () => {
  const dir = await window.clamy.pickFolder();
  if (dir) {
    $('#gameDir').value = dir;
    await save({ gameDir: dir });
    await loadVersions();
    refreshPlay();
  }
});

$('#jvmArgs').addEventListener('change', (e) => save({ jvmArgs: e.target.value.trim() }));
$('#closeOnLaunch').addEventListener('change', (e) => save({ closeOnLaunch: e.target.checked }));

// ------------------------------------------------------------------ look
const PRESETS = ['#FF2727', '#FF6A3D', '#FFB020', '#37D67A', '#12B5A5', '#3FA9F5', '#7C5CFF', '#FF4D9D'];

function fillLook() {
  const s = state.settings;
  const wrap = $('#swatches');
  wrap.innerHTML = '';
  for (const colour of PRESETS) {
    const b = document.createElement('button');
    b.className = 'swatch' + (colour.toLowerCase() === (s.accent || '').toLowerCase() ? ' active' : '');
    b.style.background = colour;
    b.title = colour;
    b.addEventListener('click', () => setAccent(colour));
    wrap.appendChild(b);
  }
  $('#accentPicker').value = s.accent || '#FF2727';
  $('#accentHex').value = s.accent || '#FF2727';
  $('#uiScale').value = s.uiScale || 1;
  $('#uiScaleValue').textContent = `${Math.round((s.uiScale || 1) * 100)}%`;
}

async function setAccent(colour) {
  if (!/^#[0-9a-f]{6}$/i.test(colour)) return;
  await save({ accent: colour });
  applyTheme();
  fillLook();
}

$('#accentPicker').addEventListener('input', (e) => setAccent(e.target.value));
$('#accentHex').addEventListener('change', (e) => setAccent(e.target.value.trim()));

$$('#bgStyle button').forEach((b) =>
  b.addEventListener('click', async () => {
    await save({ backgroundStyle: b.dataset.style });
    applyTheme();
  })
);

$('#uiScale').addEventListener('input', async (e) => {
  const scale = Number(e.target.value);
  $('#uiScaleValue').textContent = `${Math.round(scale * 100)}%`;
  await save({ uiScale: scale });
  applyTheme();
});

// ------------------------------------------------------------------ oneclient
$('#oneClientBtn').addEventListener('click', async (e) => {
  if (state.busy) return;
  state.busy = true;
  e.target.disabled = true;
  setActivity('Installing OneClient…', 'busy');
  try {
    const result = await window.clamy.oneclient(state.settings.gameDir, currentVersion() || '');
    setActivity('OneClient installed', 'ok');
    await loadVersions();
    const id = result.id || result.version;
    if (id) {
      await save({ selectedVersion: id });
      renderVersionSelect();
      $('#versionSelect').value = id;
      await refreshStatus(id);
      refreshPlay();
      $('#oneClientStatus').textContent = `Installed as ${id}. It is selected on the Play tab.`;
    }
    toast('OneClient is ready — press Play', 'success');
  } catch (err) {
    setActivity('OneClient install failed', 'idle');
    toast(err.message, 'error');
  } finally {
    state.busy = false;
    e.target.disabled = false;
    resetProgress();
  }
});
$('#oneClientSite').addEventListener('click', () => window.clamy.openExternal('https://onepolyfrost.com'));

// ------------------------------------------------------------------ about
$('#aboutLink').addEventListener('click', () => $('#aboutModal').classList.remove('hidden'));
$('#aboutClose').addEventListener('click', () => $('#aboutModal').classList.add('hidden'));
$('#aboutSite').addEventListener('click', () => window.clamy.openExternal('https://wulby.github.io/clamy/'));
$('#aboutModal').addEventListener('click', (e) => {
  if (e.target.id === 'aboutModal') $('#aboutModal').classList.add('hidden');
});

// ------------------------------------------------------------------ skin drawer
const DEFAULT_SKIN_URL = '../assets/default-skin.png';

const skin = {
  open: false,
  data: null,          // { skin, saved, sync }
  view: 'front',
  img: null,
  model: 'classic',
  busy: false,
  pickerOpen: false,
  pickerTab: 'gallery',
  pickerToken: 0,
  renderToken: 0,
  gallery: null,       // null = not scanned yet
  folder: null,        // { dir, name, items }
  imgCache: new Map(),
  dragDepth: 0
};

// --- tiny 3D renderer: maps the 64x64 skin texture onto the player's boxes ---
const SKIN_FACES = ['front', 'right', 'back', 'left', 'top', 'bottom'];
const SKIN_NORMALS = {
  front: [0, 0, 1], back: [0, 0, -1],
  right: [-1, 0, 0], left: [1, 0, 0],
  top: [0, 1, 0], bottom: [0, -1, 0]
};

// Texture rectangles [u, v, w, h] inside the 64x64 skin, per box face and layer.
const SKIN_UV = {
  head: {
    base:    { top: [8, 0, 8, 8],   bottom: [16, 0, 8, 8],  right: [0, 8, 8, 8],   front: [8, 8, 8, 8],   left: [16, 8, 8, 8],  back: [24, 8, 8, 8] },
    overlay: { top: [40, 0, 8, 8],  bottom: [48, 0, 8, 8],  right: [32, 8, 8, 8],  front: [40, 8, 8, 8],  left: [48, 8, 8, 8],  back: [56, 8, 8, 8] }
  },
  body: {
    base:    { top: [20, 16, 8, 4], bottom: [28, 16, 8, 4], right: [16, 20, 4, 12], front: [20, 20, 8, 12], left: [28, 20, 4, 12], back: [32, 20, 8, 12] },
    overlay: { top: [20, 32, 8, 4], bottom: [28, 32, 8, 4], right: [16, 36, 4, 12], front: [20, 36, 8, 12], left: [28, 36, 4, 12], back: [32, 36, 8, 12] }
  },
  armR: {
    base:    { top: [44, 16, 4, 4], bottom: [48, 16, 4, 4], right: [40, 20, 4, 12], front: [44, 20, 4, 12], left: [48, 20, 4, 12], back: [52, 20, 4, 12] },
    overlay: { top: [44, 32, 4, 4], bottom: [48, 32, 4, 4], right: [40, 36, 4, 12], front: [44, 36, 4, 12], left: [48, 36, 4, 12], back: [52, 36, 4, 12] },
    slim: {
      base:    { top: [44, 16, 3, 4], bottom: [47, 16, 3, 4], right: [40, 20, 4, 12], front: [44, 20, 3, 12], left: [47, 20, 4, 12], back: [51, 20, 3, 12] },
      overlay: { top: [44, 32, 3, 4], bottom: [47, 32, 3, 4], right: [40, 36, 4, 12], front: [44, 36, 3, 12], left: [47, 36, 4, 12], back: [51, 36, 3, 12] }
    }
  },
  armL: {
    base:    { top: [36, 48, 4, 4], bottom: [40, 48, 4, 4], right: [32, 52, 4, 12], front: [36, 52, 4, 12], left: [40, 52, 4, 12], back: [44, 52, 4, 12] },
    overlay: { top: [52, 48, 4, 4], bottom: [56, 48, 4, 4], right: [48, 52, 4, 12], front: [52, 52, 4, 12], left: [56, 52, 4, 12], back: [60, 52, 4, 12] },
    slim: {
      base:    { top: [36, 48, 3, 4], bottom: [39, 48, 3, 4], right: [32, 52, 4, 12], front: [36, 52, 3, 12], left: [39, 52, 4, 12], back: [43, 52, 3, 12] },
      overlay: { top: [52, 48, 3, 4], bottom: [55, 48, 3, 4], right: [48, 52, 4, 12], front: [52, 52, 3, 12], left: [55, 52, 4, 12], back: [59, 52, 3, 12] }
    }
  },
  legR: {
    base:    { top: [4, 16, 4, 4], bottom: [8, 16, 4, 4], right: [0, 20, 4, 12], front: [4, 20, 4, 12], left: [8, 20, 4, 12], back: [12, 20, 4, 12] },
    overlay: { top: [4, 32, 4, 4], bottom: [8, 32, 4, 4], right: [0, 36, 4, 12], front: [4, 36, 4, 12], left: [8, 36, 4, 12], back: [12, 36, 4, 12] }
  },
  legL: {
    base:    { top: [20, 48, 4, 4], bottom: [24, 48, 4, 4], right: [16, 52, 4, 12], front: [20, 52, 4, 12], left: [24, 52, 4, 12], back: [28, 52, 4, 12] },
    overlay: { top: [4, 48, 4, 4], bottom: [8, 48, 4, 4], right: [0, 52, 4, 12], front: [4, 52, 4, 12], left: [8, 52, 4, 12], back: [12, 52, 4, 12] }
  }
};

function skinParts(model) {
  const aw = model === 'slim' ? 3 : 4;
  return [
    { uv: 'head',  x0: -4, x1: 4,       y0: 24, y1: 32, z0: -4, z1: 4, inflate: 0.55 },
    { uv: 'body',  x0: -4, x1: 4,       y0: 12, y1: 24, z0: -2, z1: 2, inflate: 0.28 },
    { uv: 'armR',  x0: -4 - aw, x1: -4, y0: 12, y1: 24, z0: -2, z1: 2, inflate: 0.28 },
    { uv: 'armL',  x0: 4, x1: 4 + aw,   y0: 12, y1: 24, z0: -2, z1: 2, inflate: 0.28 },
    { uv: 'legR',  x0: -4, x1: 0,       y0: 0, y1: 12, z0: -2, z1: 2, inflate: 0.28 },
    { uv: 'legL',  x0: 0, x1: 4,        y0: 0, y1: 12, z0: -2, z1: 2, inflate: 0.28 }
  ];
}

// Corners in order [top-left, top-right, bottom-right, bottom-left] as seen
// from outside the box.
function faceCorners(b, face) {
  const { x0, x1, y0, y1, z0, z1 } = b;
  switch (face) {
    case 'front':  return [[x0, y1, z1], [x1, y1, z1], [x1, y0, z1], [x0, y0, z1]];
    case 'back':   return [[x1, y1, z0], [x0, y1, z0], [x0, y0, z0], [x1, y0, z0]];
    case 'right':  return [[x0, y1, z0], [x0, y1, z1], [x0, y0, z1], [x0, y0, z0]];
    case 'left':   return [[x1, y1, z1], [x1, y1, z0], [x1, y0, z0], [x1, y0, z1]];
    case 'top':    return [[x0, y1, z0], [x1, y1, z0], [x1, y1, z1], [x0, y1, z1]];
    default:       return [[x0, y0, z1], [x1, y0, z1], [x1, y0, z0], [x0, y0, z0]];
  }
}

function makeProjector({ width, height, yaw, pitch, f = 170 }) {
  const cy = Math.cos(yaw), sy = Math.sin(yaw);
  const cp = Math.cos(pitch), sp = Math.sin(pitch);
  const scale = Math.min((height * 0.9) / 33.5, (width * 0.96) / 19);
  const midX = width / 2, midY = height / 2;
  const rot = ([x, y, z]) => {
    const x1 = x * cy + z * sy;
    const z1 = -x * sy + z * cy;
    const y2 = y * cp - z1 * sp;
    const z2 = y * sp + z1 * cp;
    return [x1, y2, z2];
  };
  const project = (p) => {
    const [x, y, z] = rot([p[0], p[1] - 16.2, p[2]]);
    const persp = f / (f - z);
    return [midX + x * persp * scale, midY - y * persp * scale, z];
  };
  return { rot, project };
}

function drawTexturedQuad(ctx, img, corners, [u, v, uw, vh]) {
  const [tl, tr, , bl] = corners;
  // Grow the clip slightly so neighbouring faces don't leave hairline seams.
  const gx = (corners[0][0] + corners[1][0] + corners[2][0] + corners[3][0]) / 4;
  const gy = (corners[0][1] + corners[1][1] + corners[2][1] + corners[3][1]) / 4;
  const grow = (p) => {
    const dx = p[0] - gx, dy = p[1] - gy;
    const len = Math.hypot(dx, dy) || 1;
    return [p[0] + (dx / len) * 0.3, p[1] + (dy / len) * 0.3];
  };
  const q = corners.map(grow);
  ctx.save();
  ctx.beginPath();
  ctx.moveTo(q[0][0], q[0][1]);
  ctx.lineTo(q[1][0], q[1][1]);
  ctx.lineTo(q[2][0], q[2][1]);
  ctx.lineTo(q[3][0], q[3][1]);
  ctx.closePath();
  ctx.clip();
  // Affine map: texture pixel (u,v) -> tl, +u -> tr, +v -> bl.
  const a = (tr[0] - tl[0]) / uw, b = (tr[1] - tl[1]) / uw;
  const c = (bl[0] - tl[0]) / vh, d = (bl[1] - tl[1]) / vh;
  const e = tl[0] - a * u - c * v, f = tl[1] - b * u - d * v;
  ctx.transform(a, b, c, d, e, f);
  ctx.drawImage(img, 0, 0);
  ctx.restore();
}

function drawSkin3D(canvas, img, opts = {}) {
  const width = opts.width || 96;
  const height = opts.height || 96;
  const dpr = Math.min(opts.dpr || 2, 3);
  const model = opts.model === 'slim' ? 'slim' : 'classic';
  const yaw = opts.yaw === undefined ? -24 * Math.PI / 180 : opts.yaw;
  const pitch = opts.pitch === undefined ? 8 * Math.PI / 180 : opts.pitch;
  canvas.width = Math.round(width * dpr);
  canvas.height = Math.round(height * dpr);
  const ctx = canvas.getContext('2d');
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  ctx.clearRect(0, 0, width, height);
  ctx.imageSmoothingEnabled = false;
  const { rot, project } = makeProjector({ width, height, yaw, pitch });
  const polys = [];
  for (const part of skinParts(model)) {
    const set = SKIN_UV[part.uv];
    const uvSet = model === 'slim' && set.slim ? set.slim : set;
    for (const layer of ['base', 'overlay']) {
      const inf = layer === 'overlay' ? part.inflate : 0;
      const box = {
        x0: part.x0 - inf, x1: part.x1 + inf,
        y0: part.y0 - inf, y1: part.y1 + inf,
        z0: part.z0 - inf, z1: part.z1 + inf
      };
      const table = uvSet[layer];
      for (const face of SKIN_FACES) {
        if (rot(SKIN_NORMALS[face])[2] <= 0.002) continue; // back-facing
        const uv = table[face];
        if (uv[0] + uv[2] > 64 || uv[1] + uv[3] > 64) continue;
        const corners = faceCorners(box, face).map(project);
        const depth = (corners[0][2] + corners[1][2] + corners[2][2] + corners[3][2]) / 4;
        polys.push({ corners, depth, uv });
      }
    }
  }
  polys.sort((a, b) => a.depth - b.depth);
  for (const p of polys) drawTexturedQuad(ctx, img, p.corners, p.uv);
  ctx.setTransform(1, 0, 0, 1, 0, 0);
}

function loadImg(src) {
  let p = skin.imgCache.get(src);
  if (!p) {
    p = new Promise((resolve, reject) => {
      const im = new Image();
      im.onload = () => resolve(im);
      im.onerror = () => reject(new Error('That image could not be loaded.'));
      im.src = src;
    });
    p.catch(() => skin.imgCache.delete(src));
    skin.imgCache.set(src, p);
  }
  return p;
}

function errText(e) {
  return String((e && e.message) || e || 'Something went wrong')
    .replace(/^Error invoking remote method '[^']+':\s*(Error:\s*)?/, '');
}

function paintSkinPreview() {
  const cv = $('#skinCanvas');
  if (!cv || !skin.img) return;
  drawSkin3D(cv, skin.img, {
    width: 180, height: 340, dpr: 2, model: skin.model,
    yaw: (skin.view === 'back' ? 180 + 24 : -24) * Math.PI / 180,
    pitch: 8 * Math.PI / 180
  });
}

function setSkinStatus(text, kind = '') {
  const el = $('#skinStatus');
  el.textContent = text || '';
  el.className = `skin-status ${kind}`.trim();
}

function applyStatusText(data) {
  const sync = (data && data.sync) || {};
  const version = (state.settings && state.settings.selectedVersion) || '';
  if (sync.reason === 'removed') return 'Default skin restored.';
  if (sync.applied && sync.pending) return `Skin saved for ${version}. It will appear in game after that version finishes downloading.`;
  if (sync.applied) return `Applied to Minecraft ${version} — it loads the next time you press Play.`;
  if (!version) return 'Skin saved. Pick a Minecraft version, then press Play — Clamy applies it for you.';
  return `Skin saved. It will be applied to ${version} automatically when you press Play.`;
}

function makeSkinTile(item, { active = false, onPick } = {}) {
  const btn = document.createElement('button');
  btn.type = 'button';
  btn.className = 'skin-tile' + (active ? ' active' : '');
  btn.title = `${item.name || 'skin'}${active ? ' — in use' : ' — click to use'}`;
  const cv = document.createElement('canvas');
  cv.width = 192; cv.height = 192;
  const label = document.createElement('span');
  label.className = 'skin-tile-name';
  label.textContent = item.name || 'skin';
  btn.append(cv, label);
  loadImg(item.dataUrl)
    .then((img) => {
      if (!cv.isConnected) return;
      drawSkin3D(cv, img, { width: 96, height: 96, dpr: 2, model: item.model || 'classic' });
    })
    .catch(() => {});
  btn.addEventListener('click', () => { if (onPick) onPick(btn); });
  return btn;
}

function renderSaved(saved, current) {
  const grid = $('#skinSavedGrid');
  grid.innerHTML = '';
  $('#skinSavedCount').textContent = saved.length ? `${saved.length} saved` : '';
  $('#skinSavedEmpty').classList.toggle('hidden', saved.length > 0);
  for (const item of saved) {
    const active = !!current && current.path === item.path;
    grid.appendChild(makeSkinTile(item, {
      active,
      onPick: (btn) => { if (!active) pickSkin(item, btn); }
    }));
  }
}

async function renderSkin() {
  const data = skin.data || { skin: null, saved: [], sync: null };
  const cur = data.skin;
  const custom = !!cur;
  const model = custom && cur.model === 'slim' ? 'slim' : 'classic';
  const modelLabel = model === 'slim' ? 'Slim' : 'Classic';
  $('#skinName').textContent = custom ? cur.name : 'Default skin';
  const adaptedFrom = cur && cur.sourceModel === 'slim' ? 'Slim' : 'Classic';
  $('#skinSub').textContent = custom
    ? `${cur.sourceName || cur.name + '.png'} · ${modelLabel} model${cur.adapted ? ` · adapted from ${adaptedFrom}` : ''}`
    : 'Steve · no custom skin yet';
  $('#skinChip').textContent = custom ? `64 × 64 · ${modelLabel}` : '64 × 64';
  $('#skinModelBadge').textContent = custom ? `${modelLabel} · Custom` : 'Default · Steve';
  $('#skinRemoveBtn').classList.toggle('hidden', !custom);
  $('#skinGalleryBtn').textContent = custom ? 'Change from gallery' : 'Choose from gallery';
  renderSaved(data.saved || [], cur);

  const token = ++skin.renderToken;
  let img = null;
  let paintedModel = model;
  if (custom) {
    try { img = await loadImg(cur.dataUrl); } catch { img = null; }
    if (token !== skin.renderToken) return;
  }
  if (!img) {
    paintedModel = 'classic';
    try { img = await loadImg(DEFAULT_SKIN_URL); } catch { img = null; }
    if (token !== skin.renderToken) return;
  }
  skin.img = img;
  skin.model = paintedModel;
  paintSkinPreview();
}

function showSkinMain() {
  skin.pickerOpen = false;
  $('#skinPicker').classList.add('hidden');
  $('#skinMain').classList.remove('hidden');
  $('#drawerTitle').textContent = 'Skin';
}

async function pickSkin(item, btn) {
  if (skin.busy) return;
  skin.busy = true;
  if (btn) btn.classList.add('pending');
  setSkinStatus(`Importing “${item.name}”…`, '');
  try {
    const data = await window.clamy.skinApply(item.path);
    skin.data = data;
    showSkinMain();
    await renderSkin();
    setSkinStatus(applyStatusText(data), syncKind(data.sync));
    toast(`“${item.name}” is now your skin`, 'success');
  } catch (e) {
    const msg = errText(e);
    setSkinStatus(msg, 'err');
    toast(msg, 'error');
  } finally {
    skin.busy = false;
    if (btn) btn.classList.remove('pending');
  }
}

function syncKind(sync) {
  return sync && sync.applied ? 'ok' : 'warn';
}

async function loadGallery() {
  const token = ++skin.pickerToken;
  skin.gallery = null;
  if (skin.pickerOpen && skin.pickerTab === 'gallery') renderPicker();
  try {
    const result = await window.clamy.skinGallery();
    if (token !== skin.pickerToken) return;
    skin.gallery = { items: (result && result.items) || [] };
  } catch (e) {
    if (token !== skin.pickerToken) return;
    skin.gallery = { items: [], error: errText(e) };
  }
  if (skin.pickerOpen && skin.pickerTab === 'gallery') renderPicker();
}

async function openPicker(tab) {
  skin.pickerOpen = true;
  skin.pickerTab = tab === 'folder' ? 'folder' : 'gallery';
  $('#skinMain').classList.add('hidden');
  $('#skinPicker').classList.remove('hidden');
  $('#drawerTitle').textContent = 'Import a skin';
  renderPicker();
  if (skin.pickerTab === 'gallery' && !skin.gallery) loadGallery();
}

function renderPicker() {
  const tab = skin.pickerTab;
  $$('#skinPickerTabs button').forEach((b) => b.classList.toggle('active', b.dataset.skinTab === tab));
  $('#skinFolderRow').classList.toggle('hidden', tab !== 'folder');
  const grid = $('#skinPickGrid');
  const empty = $('#skinPickEmpty');
  const note = $('#skinPickerNote');
  let items = [];
  let loading = false;
  let emptyText = '';
  if (tab === 'gallery') {
    if (!skin.gallery) {
      loading = true;
      note.textContent = 'Looking through your Pictures, Downloads and Desktop folders…';
    } else {
      items = skin.gallery.items || [];
      note.textContent = items.length
        ? `${items.length} skin${items.length === 1 ? '' : 's'} found in Pictures, Downloads and Desktop. Click one to use it.`
        : 'Pictures, Downloads and Desktop are scanned two folders deep for 64 × 64 PNG skins.';
      emptyText = skin.gallery.error
        ? `Could not scan your folders: ${skin.gallery.error}`
        : 'No Minecraft skins found there yet. Choose Folders to browse anywhere — or pick a single PNG file instead.';
    }
  } else {
    const f = skin.folder;
    $('#skinFolderName').textContent = f ? (f.dir || f.name) : 'No folder chosen yet';
    if (!f) {
      note.textContent = 'Choose a folder — Clamy looks inside it and its subfolders for 64 × 64 PNG skins.';
      emptyText = 'No folder chosen yet.';
    } else {
      items = f.items || [];
      note.textContent = items.length
        ? `${items.length} skin${items.length === 1 ? '' : 's'} found in ${f.name}. Click one to use it.`
        : '';
      emptyText = `No Minecraft skin PNGs (64 × 64) found in ${f.name}.`;
    }
  }
  grid.innerHTML = '';
  for (const item of items) {
    grid.appendChild(makeSkinTile(item, { onPick: (btn) => pickSkin(item, btn) }));
  }
  empty.textContent = emptyText || 'Scanning…';
  empty.classList.toggle('hidden', loading || items.length > 0);
}

async function chooseSkinFolder() {
  const btn = $('#skinPickFolder');
  if (btn.disabled) return;
  btn.disabled = true;
  try {
    const result = await window.clamy.skinPickFolder();
    if (!result) return;
    skin.folder = result;
    if (skin.pickerOpen && skin.pickerTab === 'folder') renderPicker();
  } catch (e) {
    const msg = errText(e);
    toast(msg, 'error');
  } finally {
    btn.disabled = false;
  }
}

async function refreshSkinInfo() {
  try {
    const data = await window.clamy.skinInfo();
    skin.data = data;
    await renderSkin();
    if (data.skin) setSkinStatus(applyStatusText(data), syncKind(data.sync));
    else setSkinStatus('', '');
  } catch (e) {
    if (!skin.data) {
      skin.data = { skin: null, saved: [], sync: null };
      renderSkin();
    }
    setSkinStatus(errText(e), 'err');
  }
}

async function openSkinDrawer() {
  if (skin.open) return;
  skin.open = true;
  const drawer = $('#skinDrawer');
  const backdrop = $('#skinBackdrop');
  drawer.classList.add('open');
  drawer.setAttribute('aria-hidden', 'false');
  backdrop.classList.remove('hidden');
  requestAnimationFrame(() => backdrop.classList.add('open'));
  showSkinMain();
  setSkinStatus('', '');
  if (skin.data) renderSkin();
  await refreshSkinInfo();
}

function closeSkinDrawer() {
  if (!skin.open) return;
  skin.open = false;
  const drawer = $('#skinDrawer');
  const backdrop = $('#skinBackdrop');
  drawer.classList.remove('open');
  drawer.setAttribute('aria-hidden', 'true');
  backdrop.classList.remove('open');
  setTimeout(() => { if (!skin.open) backdrop.classList.add('hidden'); }, 300);
  if (skin.pickerOpen) showSkinMain();
  $('#skinDropVeil').classList.add('hidden');
  skin.dragDepth = 0;
}

$('#openSkinDrawer').addEventListener('click', openSkinDrawer);
$('#sideAvatar').addEventListener('click', openSkinDrawer);
$('#bigAvatar').addEventListener('click', openSkinDrawer);
$('#skinClose').addEventListener('click', closeSkinDrawer);
$('#skinBackdrop').addEventListener('click', closeSkinDrawer);
$('#skinGalleryBtn').addEventListener('click', () => openPicker('gallery'));
$('#skinFolderBtn').addEventListener('click', async () => {
  await openPicker('folder');
  await chooseSkinFolder();
});
$('#skinPickFolder').addEventListener('click', chooseSkinFolder);
$('#skinPickerBack').addEventListener('click', showSkinMain);
$$('#skinPickerTabs button').forEach((b) => b.addEventListener('click', () => {
  const tab = b.dataset.skinTab === 'folder' ? 'folder' : 'gallery';
  if (skin.pickerTab === tab) return;
  skin.pickerTab = tab;
  renderPicker();
  if (tab === 'gallery' && !skin.gallery) loadGallery();
}));
$$('#skinView button').forEach((b) => b.addEventListener('click', () => {
  skin.view = b.dataset.view === 'back' ? 'back' : 'front';
  $$('#skinView button').forEach((x) => x.classList.toggle('active', x === b));
  paintSkinPreview();
}));

$('#skinFileBtn').addEventListener('click', async () => {
  if (skin.busy) return;
  skin.busy = true;
  try {
    const data = await window.clamy.skinPickFile();
    if (!data) return;
    skin.data = data;
    showSkinMain();
    await renderSkin();
    setSkinStatus(applyStatusText(data), syncKind(data.sync));
    toast(`“${data.skin ? data.skin.name : 'Skin'}” is now your skin`, 'success');
  } catch (e) {
    const msg = errText(e);
    setSkinStatus(msg, 'err');
    toast(msg, 'error');
  } finally {
    skin.busy = false;
  }
});

$('#skinRemoveBtn').addEventListener('click', async () => {
  if (skin.busy) return;
  skin.busy = true;
  try {
    const data = await window.clamy.skinRemove();
    skin.data = data;
    await renderSkin();
    setSkinStatus(applyStatusText(data), 'ok');
    toast('Default skin restored', 'success');
  } catch (e) {
    setSkinStatus(errText(e), 'err');
  } finally {
    skin.busy = false;
  }
});

// Drag & drop a PNG (or several) straight onto the drawer.
const skinDrawerEl = $('#skinDrawer');
const hasFiles = (e) => !!e.dataTransfer && [...(e.dataTransfer.types || [])].includes('Files');
skinDrawerEl.addEventListener('dragenter', (e) => {
  if (!hasFiles(e)) return;
  e.preventDefault();
  skin.dragDepth++;
  $('#skinDropVeil').classList.remove('hidden');
});
skinDrawerEl.addEventListener('dragover', (e) => {
  if (!hasFiles(e)) return;
  e.preventDefault();
  e.dataTransfer.dropEffect = 'copy';
});
skinDrawerEl.addEventListener('dragleave', () => {
  skin.dragDepth = Math.max(0, skin.dragDepth - 1);
  if (skin.dragDepth === 0) $('#skinDropVeil').classList.add('hidden');
});
skinDrawerEl.addEventListener('drop', async (e) => {
  if (!hasFiles(e)) return;
  e.preventDefault();
  skin.dragDepth = 0;
  $('#skinDropVeil').classList.add('hidden');
  const file = e.dataTransfer.files && e.dataTransfer.files[0];
  if (!file) return;
  const filePath = window.clamy.pathForFile(file);
  if (!filePath) {
    setSkinStatus('Could not read that dropped file — use “Choose from gallery” or “Browse folders…” instead.', 'err');
    return;
  }
  const name = (file.name || 'dropped-skin.png').replace(/\.png$/i, '');
  await pickSkin({ path: filePath, name }, null);
});

document.addEventListener('keydown', (e) => {
  if (e.key !== 'Escape') return;
  if (!$('#aboutModal').classList.contains('hidden')) {
    $('#aboutModal').classList.add('hidden');
    return;
  }
  if (skin.open) closeSkinDrawer();
});

// ------------------------------------------------------------------ boot
async function boot() {
  state.info = await window.clamy.info();
  if (state.info.platform === 'darwin') document.body.classList.add('mac');
  $('#brandVersion').textContent = state.info.version;
  $('#aboutVersion').textContent = `Version ${state.info.version} on ${state.info.platform} (${state.info.arch})`;
  $('#platformPill').textContent = state.info.platform === 'darwin' ? 'macOS' : state.info.platform === 'win32' ? 'Windows' : 'Linux';
  $('#footerNote').textContent = `Clamy ${state.info.version} • Rust core • Electron`;

  state.settings = await window.clamy.getSettings();
  applyTheme();

  $('#nameInput').value = state.settings.accountName || 'Player';
  $('#sideName').textContent = state.settings.accountName || 'Player';
  $('#bigAvatar').textContent = initials(state.settings.accountName);
  $('#sideAvatar').textContent = initials(state.settings.accountName);

  fillSettings();
  fillLook();
  // Show the installed state and Java pill right away; the online version
  // catalogue can take a few seconds on a slow connection.
  refreshPlay();
  checkJava();
  setActivity('Idle — everything is ready');
  await loadVersions();
  if (!state.settings.selectedVersion && allVersions().length) {
    await save({ selectedVersion: allVersions()[0].id });
    renderVersionSelect();
  }
  await refreshPlay();
}

boot().catch((e) => toast(e.message, 'error'));
