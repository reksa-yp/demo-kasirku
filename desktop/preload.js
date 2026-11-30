/* Jembatan aman antara halaman PinaPos dan aplikasi desktop (window.PinaDesktop). */
'use strict';
const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('PinaDesktop', {
  read: () => { const r = ipcRenderer.sendSync('store:read'); if (!r.ok) { throw new Error(r.error); } return r.data; },
  write: text => ipcRenderer.sendSync('store:write', text),
  clear: () => ipcRenderer.sendSync('store:clear'),
  printers: () => ipcRenderer.invoke('printers'),
  print: job => ipcRenderer.invoke('print', job),
  openExternal: url => ipcRenderer.invoke('openExternal', url),
  openDataFolder: () => ipcRenderer.invoke('openDataFolder')
});
