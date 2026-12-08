-- 2.5: crash reports (write-only from the app; read only by the project owner in the dashboard)
create table if not exists public.crash_reports (
  id bigint generated always as identity primary key,
  created_at timestamptz not null default now(),
  user_id uuid default auth.uid(),
  app_version text not null check (length(app_version) <= 20),
  android_sdk int,
  device text check (length(device) <= 80),
  report text not null check (length(report) <= 12000)
);
alter table public.crash_reports enable row level security;
drop policy if exists crash_insert on public.crash_reports;
create policy crash_insert on public.crash_reports for insert to authenticated with check (user_id = auth.uid());
revoke all on public.crash_reports from anon;
grant insert on public.crash_reports to authenticated;

-- 2.5: anonymised parcel-message samples the user chose to send, to improve recognition
create table if not exists public.parcel_samples (
  id bigint generated always as identity primary key,
  created_at timestamptz not null default now(),
  user_id uuid default auth.uid(),
  app_version text check (length(app_version) <= 20),
  sender text check (length(sender) <= 60),
  sample text not null check (length(sample) <= 1500),
  parsed text check (length(parsed) <= 2000)
);
alter table public.parcel_samples enable row level security;
drop policy if exists sample_insert on public.parcel_samples;
create policy sample_insert on public.parcel_samples for insert to authenticated with check (user_id = auth.uid());
revoke all on public.parcel_samples from anon;
grant insert on public.parcel_samples to authenticated;

-- 2.5: security self-check of this database, shown to family admins in the app (schema facts only, no data)
create or replace function public.sf_security_report()
returns jsonb language sql stable security definer set search_path = public as $$
  select coalesce(jsonb_agg(x), '[]'::jsonb) from (
    select jsonb_build_object('kind','no_rls','name',c.relname) x
      from pg_class c join pg_namespace n on n.oid=c.relnamespace
     where n.nspname='public' and c.relkind='r' and not c.relrowsecurity
    union all
    select jsonb_build_object('kind','no_policy','name',c.relname)
      from pg_class c join pg_namespace n on n.oid=c.relnamespace
     where n.nspname='public' and c.relkind='r' and c.relrowsecurity
       and not exists (select 1 from pg_policies p where p.schemaname='public' and p.tablename=c.relname)
    union all
    select jsonb_build_object('kind','anon_write','name',table_name)
      from information_schema.role_table_grants
     where table_schema='public' and grantee='anon' and privilege_type in ('INSERT','UPDATE','DELETE')
     group by table_name
    union all
    select jsonb_build_object('kind','definer_no_path','name',p.proname)
      from pg_proc p join pg_namespace n on n.oid=p.pronamespace
     where n.nspname='public' and p.prosecdef and (p.proconfig is null or not exists (select 1 from unnest(p.proconfig) s where s like 'search_path=%'))
  ) q;
$$;
revoke all on function public.sf_security_report() from public, anon;
grant execute on function public.sf_security_report() to authenticated;
