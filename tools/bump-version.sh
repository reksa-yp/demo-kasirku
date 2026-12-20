#!/usr/bin/env bash
# Naikkan versi PinaPos di satu tempat: version.json + sw.js + APP_BUILD di index.html.
# Pakai:  tools/bump-version.sh 1.4.1 "Perbaikan struk; Laporan lebih cepat"   [folder, default: kasirku]
# Catatan dipisah titik koma = satu poin per baris di popup "Yang baru" setelah aplikasi diperbarui.
# Setelah itu commit & push; perangkat yang online akan memberi tahu / memperbarui otomatis.
set -euo pipefail
V="${1:?Versi baru, contoh: 1.4.1}"; NOTES="${2:-Perbaikan dan peningkatan.}"; DIR="${3:-kasirku}"
[[ "$V" =~ ^[0-9]+(\.[0-9]+){1,2}$ ]] || { echo "Format versi harus angka titik, mis. 1.4.1"; exit 1; }
python3 - "$V" "$NOTES" "$DIR" <<'PY'
import datetime, json, re, sys
v, notes, d = sys.argv[1:4]
# Catatan: pisahkan tiap poin dengan titik koma, mis. "Fitur Modal Produksi; Popup update lebih jelas"
items = [x.strip() for x in re.split(r"[;\n]", notes) if x.strip()] or ["Perbaikan dan peningkatan."]
json.dump({"version": v, "notes": " · ".join(items)}, open(f"{d}/version.json", "w", encoding="utf-8"), ensure_ascii=False, indent=2)
open(f"{d}/version.json", "a").write("\n")
for f, pat, rep in [(f"{d}/sw.js", r"const CACHE = '[^']*';", f"const CACHE = 'pinapos-demo-v{v}';"),
                    (f"{d}/index.html", r"const APP_BUILD = '[^']*';", f"const APP_BUILD = '{v}';")]:
    s = open(f, encoding="utf-8").read(); n, c = re.subn(pat, rep, s, count=1)
    assert c == 1, f"pola tidak ditemukan di {f}"
    open(f, "w", encoding="utf-8").write(n)
# catatan perubahan untuk popup "Yang baru" (terbaru di atas; menjalankan ulang versi yang sama menggantinya)
f = f"{d}/index.html"; s = open(f, encoding="utf-8").read()
assert "/*CL*/" in s, "penanda /*CL*/ tidak ditemukan di index.html"
tgl = (datetime.datetime.now(datetime.timezone.utc) + datetime.timedelta(hours=7)).strftime("%Y-%m-%d")
s = re.sub(r"\n  \{ v: '" + re.escape(v) + r"',[^\n]*\},", "", s)
entry = "  { v: '%s', d: '%s', items: %s }," % (v, tgl, json.dumps(items, ensure_ascii=False).replace("<", "\\u003c"))
s = s.replace("/*CL*/", "/*CL*/\n" + entry, 1)
# SQL Supabase ikut di aplikasi (tombol "Perbarui database"): salin ulang dari supabase/pinapos_sync.sql
import os
if os.path.exists("supabase/pinapos_sync.sql") and "<!--SQL-->" in s:
    sql = open("supabase/pinapos_sync.sql", encoding="utf-8").read()
    assert "</script" not in sql.lower()
    s = re.sub(r"<!--SQL--><script type=\"text/plain\" id=\"supaSql\">\n.*?</script><!--/SQL-->", lambda _: '<!--SQL--><script type="text/plain" id="supaSql">\n' + sql + '</script><!--/SQL-->', s, count=1, flags=re.S)
open(f, "w", encoding="utf-8").write(s)
print(f"Versi -> {v} ({len(items)} poin catatan)")
PY
