/* PinaPos desktop — penyimpanan data toko dalam satu file JSON.
 * Tulis aman (file sementara lalu ganti nama) dan salinan harian (14 hari terakhir).
 * Tidak bergantung pada Electron supaya bisa diuji dengan node biasa. */
'use strict';
const fs = require('fs');
const path = require('path');

const KEEP = 14;

function createStore(dir, now = () => new Date()) {
  const file = path.join(dir, 'pinapos.json');
  const backups = path.join(dir, 'backup');
  const pad = n => String(n).padStart(2, '0');
  const day = () => { const d = now(); return d.getFullYear() + '-' + pad(d.getMonth() + 1) + '-' + pad(d.getDate()); };
  const valid = s => { try { const j = JSON.parse(s); return !!j && j.v === 1 && !!j.tables; } catch (e) { return false; } };
  const listBackups = () => { try { return fs.readdirSync(backups).filter(f => /^pinapos-\d{4}-\d{2}-\d{2}\.json$/.test(f)).sort(); } catch (e) { return []; } };
  const pause = ms => Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms);

  function writeSafe(text) {
    fs.mkdirSync(dir, { recursive: true });
    const tmp = file + '.tmp';
    const fd = fs.openSync(tmp, 'w');
    try { fs.writeFileSync(fd, text, 'utf8'); fs.fsyncSync(fd); } finally { fs.closeSync(fd); }
    // Windows: antivirus bisa mengunci file sesaat, coba beberapa kali.
    for (let i = 0; ; i++) {
      try { fs.renameSync(tmp, file); return; } catch (e) { if (i >= 20) { throw e; } pause(50); }
    }
  }
  function dailyBackup() {
    if (!fs.existsSync(file)) { return; }
    const target = path.join(backups, 'pinapos-' + day() + '.json');
    if (fs.existsSync(target)) { return; }
    fs.mkdirSync(backups, { recursive: true });
    fs.copyFileSync(file, target);
    listBackups().slice(0, -KEEP).forEach(f => { try { fs.unlinkSync(path.join(backups, f)); } catch (e) {} });
  }

  return {
    dir, file,
    /* Dipanggil sekali saat aplikasi dibuka. Melempar error bila file ada tetapi tidak bisa dibaca
       (jangan sampai data lama tertimpa data kosong). */
    open() {
      let text;
      try { text = fs.readFileSync(file, 'utf8'); } catch (e) { if (e.code !== 'ENOENT') { throw e; } text = null; }
      if (text !== null && valid(text)) { return { recovered: null }; }
      const good = listBackups().reverse().map(f => path.join(backups, f)).find(f => { try { return valid(fs.readFileSync(f, 'utf8')); } catch (e) { return false; } });
      if (text === null && !good) { return { recovered: null }; }   // pemakaian pertama
      let broken = '';
      if (text !== null) { broken = path.join(dir, 'pinapos-rusak-' + now().getTime() + '.json'); fs.renameSync(file, broken); }
      if (good) { writeSafe(fs.readFileSync(good, 'utf8')); }
      return { recovered: { from: good || '', broken } };
    },
    read() { try { return fs.readFileSync(file, 'utf8'); } catch (e) { if (e.code === 'ENOENT') { return null; } throw e; } },
    write(text) {
      try {
        if (typeof text !== 'string' || !valid(text)) { throw new Error('Data tidak valid.'); }
        try { dailyBackup(); } catch (e) { console.error('Salinan harian gagal:', e.message); }
        writeSafe(text);
        return { ok: true };
      } catch (e) { return { ok: false, error: e.message }; }
    },
    clear() { try { dailyBackup(); fs.unlinkSync(file); } catch (e) { if (e.code !== 'ENOENT') { throw e; } } }
  };
}
module.exports = { createStore };
