/* Uji otomatis aplikasi desktop (dijalankan GitHub Actions pada hasil instalasi):
 * PinaPos.exe --smoke-test=<folder> --smoke-phase=1|2 */
'use strict';
const { app } = require('electron');
const fs = require('fs');
const http = require('http');
const path = require('path');

/* Kunci uji sekali pakai: hanya ada saat --smoke-test, supaya uji sinkron bisa memakai kode sambung resmi (PNP2). */
const nodeCrypto = require('crypto');
let TEST_KEY = null;
function testKey() {
  if (!TEST_KEY) {
    const { publicKey, privateKey } = nodeCrypto.generateKeyPairSync('ec', { namedCurve: 'P-256' });
    const j = publicKey.export({ format: 'jwk' });
    TEST_KEY = { pub: 'PNPK1.' + j.x + '.' + j.y, priv: privateKey };
  }
  return TEST_KEY;
}
exports.testPub = () => testKey().pub;
const b64u = buf => Buffer.from(buf).toString('base64').replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
function signCode(cfg) {
  const head = 'PNP2.' + b64u(JSON.stringify({ u: cfg.url, k: cfg.key, s: cfg.store, n: 'Uji EXE' }));
  return head + '.' + b64u(nodeCrypto.sign('sha256', Buffer.from(head), { key: testKey().priv, dsaEncoding: 'ieee-p1363' }));
}

/* tiruan kecil fungsi sinkron Supabase */
function mockSupabase() {
  const events = [];
  const srv = http.createServer((req, res) => {
    res.setHeader('Access-Control-Allow-Origin', '*');
    res.setHeader('Access-Control-Allow-Headers', '*');
    if (req.method === 'OPTIONS') { res.end(); return; }
    let body = '';
    req.on('data', c => { body += c; });
    req.on('end', () => {
      const a = JSON.parse(body || '{}'), name = req.url.split('/').pop();
      let out = null;
      if (name === 'pinapos_register') { out = 'A'; }
      if (name === 'pinapos_push') { a.p_events.forEach(e => events.push({ seq: events.length + 1, device_id: a.p_device, data: e })); out = a.p_events.length; }
      if (name === 'pinapos_pull') { out = events.filter(e => e.seq > a.p_after).slice(0, a.p_limit); }
      res.setHeader('Content-Type', 'application/json');
      res.end(JSON.stringify(out));
    });
  });
  return new Promise(r => srv.listen(0, '127.0.0.1', () => r({ url: 'http://127.0.0.1:' + srv.address().port, events })));
}

exports.run = function (win, store, dir, phase) {
  const result = { phase, checks: {}, console: [] };
  const finish = code => {
    fs.mkdirSync(dir, { recursive: true });
    fs.writeFileSync(path.join(dir, 'result-' + phase + '.json'), JSON.stringify(result, null, 2));
    app.exit(code);
  };
  const fail = e => { result.error = String((e && e.stack) || e); finish(1); };
  setTimeout(() => fail('waktu habis'), 60000);
  win.webContents.on('console-message', (e, level, message) => { result.console.push(String((e && e.message) || message).slice(0, 300)); });
  const js = code => win.webContents.executeJavaScript(code);
  const check = (name, ok) => { result.checks[name] = !!ok; if (!ok) { throw new Error('gagal: ' + name); } };
  const wait = async code => { for (let i = 0; i < 100; i++) { if (await js(code)) { return true; } await new Promise(r => setTimeout(r, 200)); } return false; };

  win.webContents.once('did-finish-load', async () => {
    try {
      check('jembatanDesktop', await js('!!window.PinaDesktop'));
      // pemasangan baru menampilkan pilihan bahasa dulu: pilih Bahasa Indonesia agar pengecekan teks tetap sama
      check('pilihanBahasa', await wait("!!document.querySelector('#langPick, #lgo, #app:not([hidden]) #view *')"));
      await js("(b => { if (b) { b.querySelector('[data-p=id]').click(); b.querySelector('.lp-go').click(); } })(document.querySelector('#langPick'))");
      check('layarTampil', await wait("!!document.querySelector('#lgo, #app:not([hidden]) #view *')"));
      check('tanpaTulisanDemo', await js("document.querySelector('#demoNote').hidden && !document.querySelector('.hint [data-u]')"));
      if (phase === '1') { check('tanpaDataContoh', await js('(s => s.products === 0 && s.transactions === 0 && s.customers === 0)(window.KASIRKU_DEMO.stats())')); }
      await js("if(document.querySelector('#lgo')){document.querySelector('#lu').value='admin';document.querySelector('#lp').value='admin123';document.querySelector('#lgo').click();}1");
      check('bisaMasuk', await wait("!!document.querySelector('#app:not([hidden]) #view *')"));
      if (phase === '1') {
        const mock = await mockSupabase();
        const code = signCode({ url: mock.url, key: 'k'.repeat(40), store: 'S' + nodeCrypto.randomBytes(16).toString('hex') });
        check('kodePalsuDitolak', await js("window.KASIRKU_DEMO.sync.verifyCode(" + JSON.stringify(code.slice(0, -3) + 'AAA') + ").then(v => v === null)"));
        const r = await js('window.KASIRKU_DEMO.sync.connect({code:' + JSON.stringify(code) + ",mode:'create'}).then(x => !!x.code)");
        check('sinkron', r && mock.events.length > 0);
        await js('window.KASIRKU_DEMO.sync.setPaused(true);window.KASIRKU_DEMO.flush();1');
      } else {
        check('dataMasihAda', await js('window.KASIRKU_DEMO.sync.status().connected'));
      }
      check('fileData', fs.existsSync(store.file) && fs.statSync(store.file).size > 100);
      check('daftarPrinter', await js('window.PinaDesktop.printers().then(l => Array.isArray(l))'));
      const p = await js("window.PinaDesktop.print({html:'<!DOCTYPE html><body><div style=\"width:58mm\">Tes struk PinaPos</div>',silent:true,device:'x',width:58})");
      check('dokumenCetak', p.ok && p.height > 0);
      check('judulJendela', win.getTitle() === 'PinaPos');
      const bt = await js('window.PinaDesktop.btPorts()');
      result.ports = bt;
      check('daftarPortBluetooth', bt.ok && Array.isArray(bt.list));
      const bad = await js("window.PinaDesktop.btSend('COM250', btoa('tes'))");
      result.kirimPortKosong = bad;
      check('portTidakAda', bad.ok === false && /COM250/.test(bad.error) && !/[<>]|CLIXML/.test(bad.error));
      await js("window.__scan=[];const f=window.ksrScanner;window.ksrScanner=e=>{__scan.push(e);f&&f(e)};window.PinaDesktop.scanStart('COM250')");
      check('scannerPortTidakAda', await wait("__scan.some(e => e.state === 'error' && e.error)"));
      result.scanner = await js('__scan');
      check('pesanScannerBersih', result.scanner.filter(e => e.state === 'error').every(e => /COM250/.test(e.error) && !/[<>]|CLIXML/.test(e.error)));
      await js('window.PinaDesktop.scanStop()');
      await new Promise(res => setTimeout(res, 800));
      fs.mkdirSync(dir, { recursive: true });
      fs.writeFileSync(path.join(dir, 'layar-' + phase + '.png'), (await win.webContents.capturePage()).toPNG());
      finish(0);
    } catch (e) { fail(e); }
  });
};
