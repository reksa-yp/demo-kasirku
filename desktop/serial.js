/* PinaPos desktop — printer thermal Bluetooth lewat port COM Windows.
 * Printer yang sudah di-pairing mendapat port "Standard Serial over Bluetooth link (COMx)";
 * perintah ESC/POS dikirim ke port itu memakai PowerShell (bawaan Windows, tanpa modul tambahan). */
'use strict';
const { execFile, spawn } = require('child_process');

const LIST = [
  "$ErrorActionPreference = 'SilentlyContinue'",
  "[Console]::OutputEncoding = [System.Text.Encoding]::UTF8",
  "$dev = @(Get-CimInstance Win32_PnPEntity -Filter \"PNPClass='Ports' OR PNPClass='Bluetooth'\" | Select-Object Name, PNPDeviceID)",
  "$com = @([System.IO.Ports.SerialPort]::GetPortNames())",
  "ConvertTo-Json -Compress -Depth 3 -InputObject @{ dev = $dev; com = $com }"
].join('\n');

const SEND = port => [
  "$ErrorActionPreference = 'Stop'",
  "try {",
  "  $data = [Convert]::FromBase64String([Console]::In.ReadToEnd())",
  "  $p = New-Object System.IO.Ports.SerialPort '" + port + "', 9600",
  "  $p.WriteTimeout = 15000",
  "  $p.Open()",
  "  try {",
  "    for ($i = 0; $i -lt $data.Length; $i += 512) { $p.Write($data, $i, [Math]::Min(512, $data.Length - $i)); Start-Sleep -Milliseconds 30 }",
  "    Start-Sleep -Milliseconds 700",
  "  } finally { $p.Close() }",
  "} catch { [Console]::Error.Write($_.Exception.Message); exit 1 }"
].join('\n');

/* Gabungkan daftar perangkat Windows menjadi pilihan port. Port Bluetooth "incoming" (alamat 000000000000)
 * tidak bisa dipakai mencetak, jadi disembunyikan. */
function parsePorts(raw) {
  const dev = [].concat((raw && raw.dev) || []).filter(Boolean), names = {}, ports = new Map();
  dev.forEach(d => { const m = /^BTHENUM\\DEV_([0-9A-F]{12})\\/i.exec(d.PNPDeviceID || ''); if (m && d.Name) { names[m[1].toUpperCase()] = d.Name; } });
  const hidden = new Set();
  dev.forEach(d => {
    const m = /\((COM\d{1,3})\)/.exec(d.Name || ''); if (!m) { return; }
    const id = d.PNPDeviceID || '', bt = /^BTHENUM\\/i.test(id), a = /&([0-9A-F]{12})_C[0-9A-F]{8}$/i.exec(id), addr = a ? a[1].toUpperCase() : '';
    if (bt && addr === '000000000000') { hidden.add(m[1]); return; }
    ports.set(m[1], { port: m[1], bt, label: (bt ? (names[addr] || 'Perangkat Bluetooth') : d.Name.replace(/\s*\(COM\d+\)/, '')) + ' (' + m[1] + ')' });
  });
  [].concat((raw && raw.com) || []).forEach(c => { if (/^COM\d{1,3}$/.test(c) && !ports.has(c) && !hidden.has(c)) { ports.set(c, { port: c, bt: false, label: c }); } });
  return Array.from(ports.values()).sort((x, y) => (y.bt - x.bt) || (Number(x.port.slice(3)) - Number(y.port.slice(3))));
}

const ARGS = script => ['-NoProfile', '-NonInteractive', '-OutputFormat', 'Text', '-EncodedCommand', Buffer.from("$ProgressPreference = 'SilentlyContinue'\n" + script, 'utf16le').toString('base64')];
/* Pesan galat PowerShell bisa terbungkus CLIXML; ambil kalimatnya saja. */
function cleanError(text) {
  const t = String(text || '').replace(/#< CLIXML/g, '').replace(/<Objs[\s\S]*?(<\/Objs>|$)/g, '').replace(/<\/?(Obj|Objs|TN|MS|PR|AV|T|I64)\b[\s\S]*$/, '').replace(/^\s*Obj S=[\s\S]*$/, '').trim();
  const m = /Exception calling "\w+" with "\d+" argument\(s\): "([\s\S]*?)"\s*$/.exec(t);
  return (m ? m[1] : t).slice(0, 200);
}

function powershell(script, input) {
  return new Promise((resolve, reject) => {
    const child = execFile('powershell.exe', ARGS(script), { timeout: 40000, windowsHide: true, maxBuffer: 4e6 },
      (err, out, errOut) => { if (err) { reject(new Error(err.killed ? 'Printer tidak merespons (waktu habis).' : (cleanError(errOut) || err.message))); } else { resolve(out); } });
    child.stdin.on('error', () => {});
    child.stdin.end(input || '');
  });
}

async function list() {
  try { return { ok: true, list: parsePorts(JSON.parse((await powershell(LIST)).trim())) }; }
  catch (e) { return { ok: false, error: e.message, list: [] }; }
}
async function send(port, base64) {
  if (!/^COM\d{1,3}$/.test(String(port)) || typeof base64 !== 'string' || !/^[A-Za-z0-9+/=]+$/.test(base64) || base64.length > 4e6) { return { ok: false, error: 'Data cetak tidak valid.' }; }
  try { await powershell(SEND(port), base64); return { ok: true }; }
  catch (e) { return { ok: false, error: e.message.slice(0, 200) }; }
}
/* ---------- scanner barcode mode serial (SPP): baca port COM terus-menerus ---------- */
const READ = (port, parent) => [
  "$ErrorActionPreference = 'Stop'",
  "try {",
  "  $p = New-Object System.IO.Ports.SerialPort '" + port + "', 9600",
  "  $p.Encoding = [System.Text.Encoding]::UTF8",
  "  $p.Open()",
  "  [Console]::Out.WriteLine('#OPEN'); [Console]::Out.Flush()",
  "  $n = 0",
  "  while ($true) {",
  "    if ($p.BytesToRead -gt 0) { [Console]::Out.WriteLine([Convert]::ToBase64String([System.Text.Encoding]::UTF8.GetBytes($p.ReadExisting()))); [Console]::Out.Flush() }",
  "    Start-Sleep -Milliseconds 40",
  "    $n++; if ($n -ge 50) { $n = 0; if (-not (Get-Process -Id " + Number(parent) + " -ErrorAction SilentlyContinue)) { break } }",
  "  }",
  "  $p.Close()",
  "} catch { [Console]::Error.Write($_.Exception.Message); exit 1 }"
].join('\n');

/* potongan data menjadi kode: dipisah CR/LF/TAB; scanner tanpa akhiran dianggap selesai setelah jeda */
function codeSplitter(onCode, idle = 300) {
  let buf = '', timer = null;
  const emit = s => { const c = s.replace(/[\x00-\x1f\x7f]/g, '').trim(); if (c && c.length <= 128) { onCode(c); } };
  return {
    push(text) {
      clearTimeout(timer);
      const parts = (buf + text).split(/[\r\n\t]+/);
      buf = parts.pop().slice(-256);
      parts.forEach(emit);
      if (buf) { timer = setTimeout(() => { const b = buf; buf = ''; emit(b); }, idle); }
    },
    stop() { clearTimeout(timer); buf = ''; }
  };
}

/* Satu pembaca aktif. Bila sambungan putus, dicoba lagi tiap 5 detik sampai dihentikan. */
function createReader(onEvent) {
  let child = null, retry = null, split = null, gen = 0;
  function stop() {
    gen++; clearTimeout(retry);
    if (split) { split.stop(); split = null; }
    if (child) { child.kill(); child = null; }
  }
  function open(port, my) {
    onEvent({ type: 'status', state: 'connecting', port });
    split = codeSplitter(code => { if (my === gen) { onEvent({ type: 'code', code }); } });
    const c = spawn('powershell.exe', ARGS(READ(port, process.pid)), { windowsHide: true });
    child = c;
    let line = '', err = '', ended = false;
    c.stdout.on('data', d => {
      line += d.toString('ascii');
      const rows = line.split(/\r?\n/); line = rows.pop();
      rows.forEach(r => {
        if (my !== gen || !r) { return; }
        if (r === '#OPEN') { onEvent({ type: 'status', state: 'connected', port }); } else { split.push(Buffer.from(r, 'base64').toString('utf8')); }
      });
    });
    c.stderr.on('data', d => { err = (err + d).slice(-2000); });
    const end = msg => {
      if (ended || my !== gen) { return; }
      ended = true;
      onEvent({ type: 'status', state: 'error', port, error: msg || 'Sambungan terputus.' });
      retry = setTimeout(() => { if (my === gen) { open(port, my); } }, 5000);
    };
    c.on('error', e => end(e.message));
    c.on('close', () => end(cleanError(err)));
  }
  return {
    start(port) { stop(); if (!/^COM\d{1,3}$/.test(String(port))) { return false; } open(port, gen); return true; },
    stop
  };
}
module.exports = { list, send, parsePorts, codeSplitter, createReader, cleanError };
