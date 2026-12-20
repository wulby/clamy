'use strict';

const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('clamy', {
  info: () => ipcRenderer.invoke('app:info'),
  getSettings: () => ipcRenderer.invoke('settings:get'),
  saveSettings: (patch) => ipcRenderer.invoke('settings:set', patch),

  versions: (gameDir) => ipcRenderer.invoke('core:versions', gameDir),
  status: (gameDir, version) => ipcRenderer.invoke('core:status', { gameDir, version }),
  java: (required) => ipcRenderer.invoke('core:java', required),
  install: (gameDir, version) => ipcRenderer.invoke('core:install', { gameDir, version }),
  fabric: (gameDir, version) => ipcRenderer.invoke('core:fabric', { gameDir, version }),
  oneclient: (gameDir, version) => ipcRenderer.invoke('core:oneclient', { gameDir, version }),
  launch: (opts) => ipcRenderer.invoke('core:launch', opts),
  stop: () => ipcRenderer.invoke('core:stop'),

  pickFolder: () => ipcRenderer.invoke('dialog:folder'),
  openExternal: (url) => ipcRenderer.invoke('shell:open', url),

  onEvent: (cb) => {
    const handler = (_e, msg) => cb(msg);
    ipcRenderer.on('core:event', handler);
    return () => ipcRenderer.removeListener('core:event', handler);
  }
});
