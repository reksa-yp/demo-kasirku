-- =====================================================================
-- PinaPos - sinkron Supabase (jalankan SEKALI di Supabase -> SQL Editor)
--
-- Cara kerja: tiap perubahan data dari perangkat kasir disimpan sebagai
-- "event" berurutan (append-only). Perangkat lain menarik event yang
-- belum mereka punya. Aplikasi hanya memanggil 3 fungsi di bawah dengan
-- anon/publishable key; tabelnya sendiri TERKUNCI (tidak bisa dibaca
-- langsung lewat API). Kunci akses = "kode toko" acak (32 karakter) yang
-- dibuat aplikasi saat Anda menekan "Buat toko baru".
-- Aman dijalankan ulang.
-- =====================================================================

create table if not exists public.pinapos_changes (
  seq        bigint      primary key,
  store_id   text        not null,
  device_id  text        not null,
  ref        text        not null,
  tbl        text        not null,
  op         text        not null,
  row_id     bigint,
  data       jsonb       not null,
  created_at timestamptz not null default now(),
  unique (store_id, ref)                       -- kirim ulang tidak menggandakan
);
create index if not exists pinapos_changes_store_seq on public.pinapos_changes (store_id, seq);

create table if not exists public.pinapos_devices (
  store_id   text        not null,
  device_id  text        not null,
  tag        text        not null,             -- huruf perangkat (A, B, C...) di nomor invoice
  label      text,
  created_at timestamptz not null default now(),
  primary key (store_id, device_id),
  unique (store_id, tag)
);

create sequence if not exists public.pinapos_seq;

-- Kunci tabel: tanpa policy = anon/authenticated tidak bisa akses langsung.
alter table public.pinapos_changes enable row level security;
alter table public.pinapos_devices enable row level security;
revoke all on public.pinapos_changes from anon, authenticated;
revoke all on public.pinapos_devices from anon, authenticated;
revoke all on sequence public.pinapos_seq from anon, authenticated;

-- ---------------------------------------------------------------------
-- Daftarkan perangkat; mengembalikan huruf perangkat (A..Z).
-- p_create = true  -> boleh membuat toko baru
-- p_create = false -> hanya bergabung ke toko yang sudah ada
-- ---------------------------------------------------------------------
create or replace function public.pinapos_register(
  p_store text, p_device text, p_label text default null, p_create boolean default false
) returns text
language plpgsql security definer set search_path = public as $$
declare
  t text; i int; cnt int;
  letters constant text := 'ABCDEFGHIJKLMNOPQRSTUVWXYZ';
begin
  if p_store is null or length(p_store) < 24 then raise exception 'kode toko tidak valid'; end if;
  if p_device is null or length(p_device) < 4 then raise exception 'id perangkat tidak valid'; end if;
  perform pg_advisory_xact_lock(hashtextextended('pinapos:' || p_store, 0));

  select tag into t from pinapos_devices where store_id = p_store and device_id = p_device;
  if t is not null then return t; end if;

  select count(*) into cnt from pinapos_devices where store_id = p_store;
  if cnt = 0 and not p_create then raise exception 'KODE_TOKO_TIDAK_DITEMUKAN'; end if;
  if cnt >= 26 then raise exception 'jumlah perangkat maksimal 26 per toko'; end if;

  for i in 1..26 loop
    t := substr(letters, i, 1);
    exit when not exists (select 1 from pinapos_devices where store_id = p_store and tag = t);
  end loop;
  insert into pinapos_devices (store_id, device_id, tag, label)
  values (p_store, p_device, t, left(coalesce(p_label, ''), 80));
  return t;
end $$;

-- ---------------------------------------------------------------------
-- Kirim event. Penulisan per toko diserialkan (advisory lock) supaya urutan
-- "seq" sama dengan urutan commit -> perangkat lain tidak pernah kelewatan event.
-- ---------------------------------------------------------------------
create or replace function public.pinapos_push(p_store text, p_device text, p_events jsonb)
returns bigint
language plpgsql security definer set search_path = public as $$
declare e jsonb;
begin
  if p_store is null or length(p_store) < 24 then raise exception 'kode toko tidak valid'; end if;
  if not exists (select 1 from pinapos_devices where store_id = p_store and device_id = p_device) then
    raise exception 'KODE_TOKO_TIDAK_DITEMUKAN';
  end if;
  if jsonb_typeof(p_events) <> 'array' or jsonb_array_length(p_events) > 1000 then
    raise exception 'format event tidak valid';
  end if;
  perform pg_advisory_xact_lock(hashtextextended('pinapos:' || p_store, 0));
  for e in select * from jsonb_array_elements(p_events) loop
    insert into pinapos_changes (seq, store_id, device_id, ref, tbl, op, row_id, data)
    values (nextval('public.pinapos_seq'), p_store, p_device,
            e->>'ref', coalesce(e->>'t', ''), coalesce(e->>'o', ''), nullif(e->>'id', '')::bigint, e)
    on conflict (store_id, ref) do nothing;
  end loop;
  return coalesce((select max(seq) from pinapos_changes where store_id = p_store), 0);
end $$;

-- ---------------------------------------------------------------------
-- Tarik event yang belum dimiliki perangkat (seq > p_after), urut.
-- ---------------------------------------------------------------------
create or replace function public.pinapos_pull(p_store text, p_after bigint default 0, p_limit int default 500)
returns table (seq bigint, device_id text, data jsonb)
language plpgsql security definer set search_path = public stable as $$
begin
  if p_store is null or length(p_store) < 24 then raise exception 'kode toko tidak valid'; end if;
  return query
    select c.seq, c.device_id, c.data
    from pinapos_changes c
    where c.store_id = p_store and c.seq > coalesce(p_after, 0)
    order by c.seq
    limit least(greatest(coalesce(p_limit, 500), 1), 1000);
end $$;

-- Hanya 3 fungsi ini yang boleh dipanggil dari aplikasi.
revoke all on function public.pinapos_register(text, text, text, boolean) from public;
revoke all on function public.pinapos_push(text, text, jsonb) from public;
revoke all on function public.pinapos_pull(text, bigint, int) from public;
grant execute on function public.pinapos_register(text, text, text, boolean) to anon, authenticated;
grant execute on function public.pinapos_push(text, text, jsonb) to anon, authenticated;
grant execute on function public.pinapos_pull(text, bigint, int) to anon, authenticated;

notify pgrst, 'reload schema';

-- =====================================================================
-- PESAN LEWAT LINK (tambahan versi 1.5) - aman dijalankan ulang
-- Halaman pesan publik hanya tahu "kode link" (bukan kode toko).
-- Pelanggan hanya bisa: membaca menu yang diterbitkan toko, dan mengirim pesanan.
-- Perangkat kasir mengambil pesanan itu dengan kode toko, lalu menandai selesai.
-- =====================================================================
create table if not exists public.pinapos_shops (
  pub_id     text        primary key,
  store_id   text        not null,
  open       boolean     not null default true,
  data       jsonb       not null,
  updated_at timestamptz not null default now()
);
create index if not exists pinapos_shops_store on public.pinapos_shops (store_id);

create table if not exists public.pinapos_web_orders (
  id         bigserial   primary key,
  pub_id     text        not null,
  store_id   text        not null,
  ref        text        not null,
  phone      text        not null,
  data       jsonb       not null,
  created_at timestamptz not null default now(),
  claimed_by text,
  claimed_at timestamptz,
  done       boolean     not null default false,
  unique (pub_id, ref)
);
create index if not exists pinapos_web_orders_store on public.pinapos_web_orders (store_id, done, id);
create index if not exists pinapos_web_orders_pub_time on public.pinapos_web_orders (pub_id, created_at);

alter table public.pinapos_shops enable row level security;
alter table public.pinapos_web_orders enable row level security;
revoke all on public.pinapos_shops from anon, authenticated;
revoke all on public.pinapos_web_orders from anon, authenticated;
revoke all on sequence public.pinapos_web_orders_id_seq from anon, authenticated;

-- Perangkat toko menerbitkan / memperbarui menu untuk link.
create or replace function public.pinapos_shop_publish(p_store text, p_device text, p_pub text, p_open boolean, p_data jsonb)
returns void
language plpgsql security definer set search_path = public as $$
declare owner text;
begin
  if p_store is null or length(p_store) < 24 then raise exception 'kode toko tidak valid'; end if;
  if not exists (select 1 from pinapos_devices where store_id = p_store and device_id = p_device) then raise exception 'KODE_TOKO_TIDAK_DITEMUKAN'; end if;
  if p_pub is null or p_pub !~ '^[A-Za-z0-9]{12,32}$' then raise exception 'kode link tidak valid'; end if;
  if jsonb_typeof(p_data) <> 'object' or length(p_data::text) > 400000 then raise exception 'data menu terlalu besar'; end if;
  select store_id into owner from pinapos_shops where pub_id = p_pub;
  if owner is not null and owner <> p_store then raise exception 'kode link sudah dipakai toko lain'; end if;
  insert into pinapos_shops (pub_id, store_id, open, data, updated_at) values (p_pub, p_store, coalesce(p_open, false), p_data, now())
  on conflict (pub_id) do update set open = excluded.open, data = excluded.data, updated_at = now();
end $$;

-- Halaman pesan (publik): baca menu.
create or replace function public.pinapos_shop_get(p_pub text)
returns jsonb
language sql security definer set search_path = public stable as $$
  select s.data || jsonb_build_object('open', s.open, 'updated_at', s.updated_at) from pinapos_shops s where s.pub_id = p_pub;
$$;

-- Halaman pesan (publik): kirim pesanan. Dibatasi ukuran & jumlah supaya tidak disalahgunakan.
create or replace function public.pinapos_order_submit(p_pub text, p_ref text, p_data jsonb)
returns bigint
language plpgsql security definer set search_path = public as $$
declare st text; op boolean; ph text; nid bigint;
begin
  select store_id, open into st, op from pinapos_shops where pub_id = p_pub;
  if st is null then raise exception 'TOKO_TIDAK_DITEMUKAN'; end if;
  if not op then raise exception 'PEMESANAN_DITUTUP'; end if;
  if p_ref is null or p_ref !~ '^[A-Za-z0-9_-]{12,48}$' then raise exception 'ref tidak valid'; end if;
  if jsonb_typeof(p_data) <> 'object' or length(p_data::text) > 12000 then raise exception 'data pesanan tidak valid'; end if;
  if length(coalesce(p_data->>'name', '')) not between 1 and 60 then raise exception 'nama tidak valid'; end if;
  ph := regexp_replace(coalesce(p_data->>'phone', ''), '\D', '', 'g');
  if length(ph) not between 9 and 15 then raise exception 'nomor HP tidak valid'; end if;
  if jsonb_typeof(p_data->'items') <> 'array' or jsonb_array_length(p_data->'items') not between 1 and 50 then raise exception 'menu pesanan tidak valid'; end if;
  select id into nid from pinapos_web_orders where pub_id = p_pub and ref = p_ref;
  if nid is not null then return nid; end if;   -- kirim ulang: tidak dobel
  if (select count(*) from pinapos_web_orders where pub_id = p_pub and created_at > now() - interval '10 minutes') >= 60 then raise exception 'TERLALU_BANYAK'; end if;
  if (select count(*) from pinapos_web_orders where pub_id = p_pub and phone = ph and created_at > now() - interval '10 minutes') >= 5 then raise exception 'TERLALU_BANYAK'; end if;
  insert into pinapos_web_orders (pub_id, store_id, ref, phone, data) values (p_pub, st, p_ref, ph, p_data) returning id into nid;
  return nid;
end $$;

-- Perangkat toko: ambil pesanan baru (satu perangkat saja yang mendapatkannya).
create or replace function public.pinapos_order_claim(p_store text, p_device text, p_limit int default 50)
returns table (id bigint, ref text, data jsonb, created_at timestamptz)
language plpgsql security definer set search_path = public as $$
begin
  if not exists (select 1 from pinapos_devices d where d.store_id = p_store and d.device_id = p_device) then raise exception 'KODE_TOKO_TIDAK_DITEMUKAN'; end if;
  return query
    update pinapos_web_orders w set claimed_by = p_device, claimed_at = now()
    where w.id in (
      select x.id from pinapos_web_orders x
      where x.store_id = p_store and not x.done
        and (x.claimed_by is null or x.claimed_by = p_device or x.claimed_at < now() - interval '15 minutes')
      order by x.id limit least(greatest(coalesce(p_limit, 50), 1), 100)
      for update skip locked)
    returning w.id, w.ref, w.data, w.created_at;
end $$;

-- Perangkat toko: tandai pesanan sudah masuk ke aplikasi.
create or replace function public.pinapos_order_ack(p_store text, p_device text, p_ids bigint[])
returns int
language plpgsql security definer set search_path = public as $$
declare n int;
begin
  if not exists (select 1 from pinapos_devices where store_id = p_store and device_id = p_device) then raise exception 'KODE_TOKO_TIDAK_DITEMUKAN'; end if;
  update pinapos_web_orders set done = true where store_id = p_store and id = any(p_ids);
  get diagnostics n = row_count;
  -- data pelanggan tidak disimpan lama di Supabase: pesanan yang sudah masuk dihapus setelah 30 hari
  delete from pinapos_web_orders where store_id = p_store and done and created_at < now() - interval '30 days';
  return n;
end $$;

revoke all on function public.pinapos_shop_publish(text, text, text, boolean, jsonb) from public;
revoke all on function public.pinapos_shop_get(text) from public;
revoke all on function public.pinapos_order_submit(text, text, jsonb) from public;
revoke all on function public.pinapos_order_claim(text, text, int) from public;
revoke all on function public.pinapos_order_ack(text, text, bigint[]) from public;
grant execute on function public.pinapos_shop_publish(text, text, text, boolean, jsonb) to anon, authenticated;
grant execute on function public.pinapos_shop_get(text) to anon, authenticated;
grant execute on function public.pinapos_order_submit(text, text, jsonb) to anon, authenticated;
grant execute on function public.pinapos_order_claim(text, text, int) to anon, authenticated;
grant execute on function public.pinapos_order_ack(text, text, bigint[]) to anon, authenticated;

-- ---------------------------------------------------------------------
-- Versi database. Aplikasi membandingkannya dengan DB_VERSION di kasirku/index.html;
-- bila lebih kecil, muncul tombol "Perbarui database". Naikkan angkanya tiap file ini berubah.
-- ---------------------------------------------------------------------
create or replace function public.pinapos_schema_version()
returns int language sql immutable as $$ select 2 $$;
revoke all on function public.pinapos_schema_version() from public;
grant execute on function public.pinapos_schema_version() to anon, authenticated;

notify pgrst, 'reload schema';
