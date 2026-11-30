/* PinaPos desktop — printer thermal Bluetooth lewat port COM Windows.
 * Printer yang sudah di-pairing mendapat port "Standard Serial over Bluetooth link (COMx)";
 * perintah ESC/POS dikirim ke port itu memakai PowerShell (bawaan Windows, tanpa modul tambahan). */
'use strict';
const { execFile } = require('child_process');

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

function powershell(script, input) {
  return new Promise((resolve, reject) => {
    const enc = Buffer.from(script, 'utf16le').toString('base64');
    const child = execFile('powershell.exe', ['-NoProfile', '-NonInteractive', '-EncodedCommand', enc], { timeout: 40000, windowsHide: true, maxBuffer: 4e6 },
      (err, out, errOut) => { if (err) { reject(new Error(err.killed ? 'Printer tidak merespons (waktu habis).' : (String(errOut).trim() || err.message))); } else { resolve(out); } });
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
  catch (e) { return { ok: false, error: e.message.slice(0, 300) }; }
}
module.exports = { list, send, parsePorts };
