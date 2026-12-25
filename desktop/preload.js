'use strict';
const { contextBridge, ipcRenderer } = require('electron');
const on = (ch) => (fn) => { const h = (_e, ...a) => fn(...a); ipcRenderer.on(ch, h); return () => ipcRenderer.removeListener(ch, h); };
contextBridge.exposeInMainWorld('native', {
  onFlush: (fn) => { ipcRenderer.on('app:flush', async () => { try { await fn(); } catch {} ipcRenderer.send('app:flushed'); }); },
  secretGet: () => ipcRenderer.invoke('secret:get'),
  secretSet: (o) => ipcRenderer.invoke('secret:set', o),
  secretClear: () => ipcRenderer.invoke('secret:clear'),
  secretProtected: () => ipcRenderer.invoke('secret:protected'),
  listScreens: () => ipcRenderer.invoke('screens:list'),
  chooseScreen: (id, audio) => ipcRenderer.invoke('screens:choose', id, audio),
  notify: (o) => ipcRenderer.send('notify', o),
  popTop: (name, on_) => ipcRenderer.send('pop:top', name, !!on_),
  attention: (on_) => ipcRenderer.send('attention', on_),
  badge: (n, dataUrl) => ipcRenderer.send('badge', n, dataUrl),
  show: () => ipcRenderer.send('show'),
  prefsGet: () => ipcRenderer.invoke('prefs:get'),
  prefsSet: (p) => ipcRenderer.invoke('prefs:set', p),
  saveFile: (name, bytes) => ipcRenderer.invoke('file:save', name, bytes),
  openFile: (opts) => ipcRenderer.invoke('file:open', opts),
  openExternal: (u) => ipcRenderer.send('open-external', u),
  sttReset: () => ipcRenderer.invoke('stt:reset'),
  sttHas: () => ipcRenderer.invoke('stt:has'),
  sttModel: () => ipcRenderer.invoke('stt:model'),
  onSttProgress: on('stt:progress'),
  info: () => ipcRenderer.invoke('app:info'),
  checkUpdate: () => ipcRenderer.invoke('update:check'),
  onFocus: on('focus'), onOpenChat: on('open-chat'), onOpenCall: on('open-call'),
});
