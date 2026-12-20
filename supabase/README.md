# PinaPos – Sinkron Supabase (opsional) & Update

## Mode kerja
- **Offline saja** (bawaan): semua data di perangkat, tanpa internet.
- **Terhubung Supabase**: tetap lokal-dulu (bisa jualan offline); perubahan dikirim otomatis saat online
  dan dibagikan ke 2–5 perangkat lain di toko yang sama. Stok digabung sebagai selisih (+/−),
  nomor invoice memakai huruf perangkat (mis. `26-200-A000012`) supaya tidak bentrok.

## Pasang sekali
1. Supabase → project baru → **SQL Editor** → tempel isi `pinapos_sync.sql` → Run.
2. Di PinaPos: **Pengaturan → Sinkron Supabase** → isi URL project + anon/publishable key →
   **Buat toko baru & unggah data ini**. (Jangan pakai service_role key.)
3. Perangkat lain: Pengaturan → tempel **kode sambung** (tombol "Salin kode sambung") → **Gabung toko**.
   Data di perangkat yang bergabung diganti dengan data toko.

Tabel Supabase terkunci (RLS, tanpa policy); aplikasi hanya memanggil 3 fungsi RPC dengan kode toko acak 32 karakter.

## Update aplikasi
- Otomatis: dicek saat dibuka, tiap 30 menit, dan saat kembali online/ke tab. Dimuat ulang sendiri
  hanya jika keranjang kosong dan tidak ada dialog/isian terbuka; selain itu muncul banner.
- Manual: **Pengaturan → Pembaruan aplikasi → Periksa update** (atau menu akun → Periksa update).
- Rilis versi baru: `tools/bump-version.sh 1.4.1 "Catatan singkat"` lalu commit & push.

## Pesan lewat link (versi 1.5)
1. **Jalankan ulang** `pinapos_sync.sql` di SQL Editor (aman diulang). Versi ini menambah tabel `pinapos_shops`,
   `pinapos_web_orders` dan fungsi `pinapos_shop_publish`, `pinapos_shop_get`, `pinapos_order_submit`,
   `pinapos_order_claim`, `pinapos_order_ack`.
2. Di PinaPos (akun Kasir Admin): **Pesanan → Link pesan** → pilih menu yang tampil, isi batas pesan / catatan / nomor WA → **Simpan**.
3. Salin atau bagikan link. Halaman pesan ada di `pesan/` (GitHub Pages). Link hanya berisi URL project, anon key, dan kode link —
   **kode toko tidak ikut**, jadi pelanggan tidak bisa membaca data toko.
4. Pesanan pelanggan diambil otomatis saat sinkron (±30 detik) oleh salah satu perangkat, masuk ke menu **Pesanan** dengan label
   *Lewat link*. Harga dihitung ulang dari data toko. Kasir menentukan **Tambah ongkir** atau **Tanpa ongkir** sebelum Proses & bayar.
5. Batas: maks. 60 pesanan per 10 menit per toko, 5 per nomor HP. Data pesanan di Supabase dihapus 30 hari setelah masuk ke aplikasi.
