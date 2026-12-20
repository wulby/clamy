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
    toast(e.message, 'error');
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
