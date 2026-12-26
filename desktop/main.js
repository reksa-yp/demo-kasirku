/*
 * PinaPos untuk Windows — Copyright (c) 2026 ASKER. All rights reserved. Powered by ASKER.
 *
 * Menjalankan aplikasi web PinaPos (kasirku/) dari dalam program, tanpa server.
 * Data toko tersimpan di file komputer (lihat store.js); sinkron Supabase sama seperti versi web/APK.
 */
'use strict';
const { app, BrowserWindow, Menu, dialog, ipcMain, protocol, session, shell } = require('electron');
const fs = require('fs');
const path = require('path');
const { createStore } = require('./store');
const serial = require('./serial');

const ORIGIN = 'app://pinapos';
const HOME = ORIGIN + '/kasirku/index.html';
const ROOT = path.join(__dirname, 'app');
const arg = name => { const a = process.argv.find(x => x.startsWith('--' + name + '=')); return a ? a.slice(name.length + 3) : ''; };
const SMOKE = arg('smoke-test');   // uji otomatis saat build; memakai folder data terpisah

if (SMOKE) { app.setPath('userData', path.join(SMOKE, 'profile')); }
app.setAppUserModelId('id.asker.pinapos.desktop');
protocol.registerSchemesAsPrivileged([{ scheme: 'app', privileges: { standard: true, secure: true, supportFetchAPI: true, stream: true } }]);

let win = null, store = null, printSeq = 0, printChain = Promise.resolve();
const printDocs = new Map();
// scanner barcode serial: hasil dikirim ke halaman lewat window.ksrScanner
const scanner = serial.createReader(ev => {
  if (win && !win.isDestroyed()) { win.webContents.executeJavaScript('window.ksrScanner && window.ksrScanner(' + JSON.stringify(ev) + ')').catch(() => {}); }
});

const TYPES = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.json': 'application/json', '.webmanifest': 'application/manifest+json',
  '.css': 'text/css', '.png': 'image/png', '.jpg': 'image/jpeg', '.svg': 'image/svg+xml', '.ico': 'image/x-icon', '.txt': 'text/plain; charset=utf-8', '.wasm': 'application/wasm' };

async function serve(request) {
  const u = new URL(request.url);
  if (u.host !== 'pinapos') { return new Response('', { status: 404 }); }
  if (u.pathname.startsWith('/__print/')) {
    const doc = printDocs.get(u.pathname.slice(9));
    return doc ? new Response(doc, { headers: { 'content-type': TYPES['.html'] } }) : new Response('', { status: 404 });
  }
  const file = path.join(ROOT, path.normalize(decodeURIComponent(u.pathname)));
  if (!file.startsWith(ROOT + path.sep)) { return new Response('', { status: 403 }); }
  try { return new Response(await fs.promises.readFile(file), { headers: { 'content-type': TYPES[path.extname(file).toLowerCase()] || 'application/octet-stream' } }); }
  catch (e) { return new Response('', { status: 404 }); }
}

const external = url => { if (/^(https?|mailto):/i.test(String(url)) || url === 'ms-settings:bluetooth') { shell.openExternal(String(url)); } };
const fromApp = e => !!e.senderFrame && e.senderFrame.url.startsWith(ORIGIN + '/kasirku/');

/* ---------- cetak: dokumen dimuat di jendela tersembunyi ---------- */
async function printJob(job) {
  const id = String(++printSeq);
  printDocs.set(id, String(job.html || ''));
  const width = job.width === 58 || job.width === 80 ? job.width : 0;
  const w = new BrowserWindow({ show: false, width: width ? 420 : 900, height: 800, webPreferences: { sandbox: true, contextIsolation: true } });
  try {
    await w.loadURL(ORIGIN + '/__print/' + id);
    const px = await w.webContents.executeJavaScript(
      'Promise.all(Array.from(document.images).filter(i => !i.complete).map(i => new Promise(r => { i.onload = i.onerror = r; })))' +
      '.then(() => document.fonts.ready).then(() => Math.ceil(document.body.getBoundingClientRect().height))');
    if (SMOKE) { const pdf = await w.webContents.printToPDF({}); return { ok: pdf.length > 500, height: px }; }
    const opts = { silent: !!job.silent, printBackground: true };
    if (job.silent) {
      opts.deviceName = String(job.device || '');
      opts.margins = { marginType: 'none' };
      if (width) { opts.pageSize = { width: width * 1000, height: Math.max(50000, Math.ceil(px * 25400 / 96) + 6000) }; }
    }
    return await new Promise(resolve => w.webContents.print(opts, (ok, reason) => {
      resolve(ok || /cancel/i.test(reason || '') ? { ok: true } : { ok: false, error: reason || 'printer tidak merespons' });
    }));
  } catch (e) {
    return { ok: false, error: e.message };
  } finally {
    printDocs.delete(id);
    if (!w.isDestroyed()) { w.destroy(); }
  }
}

function wireIpc() {
  ipcMain.on('store:read', e => {
    if (!fromApp(e)) { e.returnValue = { ok: false, error: 'ditolak' }; return; }
    try { e.returnValue = { ok: true, data: store.read() }; } catch (x) { e.returnValue = { ok: false, error: x.message }; }
  });
  ipcMain.on('store:write', (e, text) => { e.returnValue = fromApp(e) ? store.write(text) : { ok: false, error: 'ditolak' }; });
  ipcMain.on('smoke:key', e => { e.returnValue = SMOKE && fromApp(e) ? require('./smoke').testPub() : ''; });
  ipcMain.on('store:clear', e => { try { if (fromApp(e)) { store.clear(); } e.returnValue = true; } catch (x) { e.returnValue = false; } });
  ipcMain.handle('printers', async e => {
    if (!fromApp(e)) { return []; }
    return (await e.sender.getPrintersAsync()).map(p => ({ name: p.name, label: p.displayName || p.name }));
  });
  ipcMain.handle('print', (e, job) => {
    if (!fromApp(e) || !job) { return { ok: false, error: 'ditolak' }; }
    const run = printChain.then(() => printJob(job));
    printChain = run.catch(() => {});
    return run;
  });
  ipcMain.handle('btPorts', e => (fromApp(e) ? serial.list() : { ok: false, error: 'ditolak', list: [] }));
  // satu per satu: port COM tidak bisa dibuka dua kali sekaligus
  ipcMain.handle('btSend', (e, port, data) => {
    if (!fromApp(e)) { return { ok: false, error: 'ditolak' }; }
    const run = printChain.then(() => serial.send(port, data));
    printChain = run.catch(() => {});
    return run;
  });
  ipcMain.handle('scanStart', (e, port) => (fromApp(e) ? scanner.start(port) : false));
  ipcMain.handle('scanStop', e => { if (fromApp(e)) { scanner.stop(); } });
  ipcMain.handle('openExternal', (e, url) => { if (fromApp(e)) { external(url); } });
  ipcMain.handle('openDataFolder', e => (fromApp(e) ? shell.openPath(store.dir) : ''));
}

function wireSession() {
  const allowed = new Set(['media', 'clipboard-sanitized-write']);   // kamera untuk scan barcode, salin teks
  const s = session.defaultSession;
  s.setPermissionRequestHandler((wc, perm, cb, details) => cb(allowed.has(perm) && String(details.requestingUrl || '').startsWith(ORIGIN)));
  s.setPermissionCheckHandler((wc, perm, origin) => allowed.has(perm) && String(origin).startsWith(ORIGIN));
  // File unduhan (backup, CSV, gambar menu/rekap) disimpan ke Downloads\PinaPos tanpa dialog.
  s.on('will-download', (event, item) => {
    let target = '';
    try {
      const dir = path.join(SMOKE || app.getPath('downloads'), 'PinaPos');
      fs.mkdirSync(dir, { recursive: true });
      const parsed = path.parse(item.getFilename().replace(/[<>:"/\\|?*\x00-\x1f]/g, '_'));
      target = path.join(dir, parsed.name + parsed.ext);
      for (let i = 2; fs.existsSync(target) || taken.has(target); i++) { target = path.join(dir, parsed.name + ' (' + i + ')' + parsed.ext); }
      taken.add(target);
      item.setSavePath(target);
    } catch (e) { console.error(e); return; }
    item.once('done', (ev, state) => {
      taken.delete(target);
      if (win && !win.isDestroyed()) { win.webContents.executeJavaScript('window.ksrDownloaded && window.ksrDownloaded(' + (state === 'completed') + ',' + JSON.stringify(target) + ')').catch(() => {}); }
    });
  });
}
const taken = new Set();

function createWindow() {
  win = new BrowserWindow({
    width: 1280, height: 800, minWidth: 380, minHeight: 560, show: false, title: 'PinaPos', backgroundColor: '#ffffff',
    icon: path.join(ROOT, 'kasirku', 'icons', 'icon-512.png'), autoHideMenuBar: true,
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true, nodeIntegration: false, sandbox: true, backgroundThrottling: false }
  });
  win.on('page-title-updated', e => e.preventDefault());   // judul jendela tetap "PinaPos"
  win.once('ready-to-show', () => { win.maximize(); win.show(); });
  win.webContents.setWindowOpenHandler(({ url }) => { external(url); return { action: 'deny' }; });
  win.webContents.on('will-navigate', (e, url) => { if (!url.startsWith(ORIGIN + '/kasirku/')) { e.preventDefault(); external(url); } });
  // F11 layar penuh; Ctrl + / - / 0 memperbesar tampilan
  win.webContents.on('before-input-event', (e, k) => {
    if (k.type !== 'keyDown') { return; }
    const z = win.webContents.getZoomLevel();
    if (k.key === 'F11') { win.setFullScreen(!win.isFullScreen()); e.preventDefault(); }
    else if (k.control && (k.key === '=' || k.key === '+')) { win.webContents.setZoomLevel(Math.min(z + 0.5, 4)); e.preventDefault(); }
    else if (k.control && k.key === '-') { win.webContents.setZoomLevel(Math.max(z - 0.5, -3)); e.preventDefault(); }
    else if (k.control && k.key === '0') { win.webContents.setZoomLevel(0); e.preventDefault(); }
  });
  win.on('closed', () => { win = null; scanner.stop(); app.quit(); });
  win.loadURL(HOME);
  return win;
}

if (!app.requestSingleInstanceLock()) {
  app.quit();   // satu jendela saja, supaya file data tidak ditulis dua program sekaligus
} else {
  app.on('second-instance', () => { if (win) { if (win.isMinimized()) { win.restore(); } win.focus(); } });
  app.whenReady().then(() => {
    Menu.setApplicationMenu(null);
    store = createStore(path.join(app.getPath('userData'), 'data'));
    try {
      const r = store.open();
      if (r.recovered && !SMOKE) {
        dialog.showMessageBoxSync({ type: 'warning', title: 'PinaPos', message: r.recovered.from ? 'File data bermasalah. Data dipulihkan dari salinan harian.' : 'File data bermasalah dan belum ada salinan harian.',
          detail: (r.recovered.from ? 'Salinan: ' + r.recovered.from + '\n' : '') + (r.recovered.broken ? 'File bermasalah disimpan di: ' + r.recovered.broken : '') });
      }
    } catch (e) {
      dialog.showErrorBox('PinaPos tidak dapat membuka data', e.message + '\n\nLokasi: ' + store.file);
      app.exit(1); return;
    }
    protocol.handle('app', serve);
    wireIpc();
    wireSession();
    createWindow();
    if (SMOKE) { require('./smoke').run(win, store, SMOKE, arg('smoke-phase') || '1'); }
  });
  app.on('will-quit', () => scanner.stop());
  app.on('window-all-closed', () => {});   // keluar diatur oleh penutupan jendela utama
}
