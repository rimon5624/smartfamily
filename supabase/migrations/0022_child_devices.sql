-- SmartFamily 3.2 - children: a tablet without an email, what each child may see (enforced here), join status.
-- Run after 0015_app_0_15.sql (kid_profiles). Safe to run again.

grant select, insert, update on public.kid_profiles to authenticated;

-- ---------- a child's session can be ended by the parents: the access token stops working at once ----------
create or replace function public.sf_session_live() returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from auth.sessions s where s.id::text = auth.jwt()->>'session_id')
$$;

create or replace function public.sf_is_member(fid text) returns boolean
language sql stable security definer set search_path = public as $$
  select exists (
    select 1 from public.family_members m
    where m.family_id = fid and m.user_id = auth.uid()::text
      and m.status = 'ACTIVE' and m.deleted_at is null
      and (m.role <> 'CHILD' or public.sf_session_live())
  )
$$;

create or replace function public.sf_my_role(fid text) returns text
language sql stable security definer set search_path = public as $$
  select m.role from public.family_members m
  where m.family_id = fid and m.user_id = auth.uid()::text and m.status = 'ACTIVE' and m.deleted_at is null
    and (m.role <> 'CHILD' or public.sf_session_live())
$$;

-- ---------- what is open for a child ----------
create or replace function public.sf_child_ok(fid text, mod text) returns boolean
language sql stable security definer set search_path = public as $$
  select coalesce((
    select m.role <> 'CHILD' or mod = any (string_to_array(coalesce(k.modules, 'chat,chores,kids,calendar,shopping'), ','))
    from public.family_members m
    left join public.kid_profiles k on k.id = m.id and k.family_id = m.family_id and k.deleted_at is null
    where m.family_id = fid and m.user_id = auth.uid()::text and m.status = 'ACTIVE' and m.deleted_at is null
  ), true)
$$;

-- what another family shares with ours follows the same switches
create or replace function public.sf_shared(fid text, mod text, item text, w boolean) returns boolean
language sql stable security definer set search_path = public as $$
  select exists (
    select 1 from public.family_shares s
    where s.family_id = fid and s.status = 'ACCEPTED' and s.deleted_at is null
      and s.module = mod and (s.item_id = '' or s.item_id = item)
      and (not w or s.can_write)
      and public.sf_is_member(s.target_family_id)
      and public.sf_child_ok(s.target_family_id, mod)
  )
$$;

-- Restrictive policies are added on top of each table's own rules: a closed area is neither sent nor accepted.
do $$
declare r record; e text;
begin
  for r in select * from (values
    ('chores', 'chores'), ('chore_completions', 'chores'), ('points_entries', 'chores'), ('rewards', 'chores'),
    ('routine_steps', 'kids'), ('routine_checks', 'kids'), ('growth_entries', 'kids'),
    ('family_dates', 'calendar'), ('events', 'calendar'),
    ('recipes', 'recipes'), ('recipe_ratings', 'recipes'), ('meal_plan_entries', 'recipes'),
    ('meal_profiles', 'packed_meals'), ('packed_meals', 'packed_meals'),
    ('appliances', 'appliances'), ('laundry_presets', 'appliances'),
    ('chats', 'chat'), ('chat_keys', 'chat'), ('chat_messages', 'chat'), ('chat_reactions', 'chat'), ('chat_reads', 'chat'),
    ('trips', 'travel'), ('trip_items', 'travel'), ('kit_items', 'travel'),
    ('budget_entries', 'budget'), ('budget_limits', 'budget'), ('recurring_payments', 'budget'), ('pocket_entries', 'budget'),
    ('goals', 'budget'), ('split_expenses', 'budget'), ('planned_expenses', 'budget'), ('mortgage_tracks', 'budget'), ('income_sources', 'budget'),
    ('home_entries', '*'), ('repairs', 'home_book'), ('meter_readings', 'home_book'),
    ('polls', 'polls'), ('poll_votes', 'polls'), ('tree_people', 'family'), ('parcels', 'parcels'),
    ('shopping_lists', 'shopping'), ('list_items', 'shopping'), ('purchase_history', 'shopping'), ('inventory_items', 'inventory')
  ) as v(tn, mod) loop
    e := case when r.mod = '*' then 'public.sf_child_ok(family_id, case when section = ''KNOWLEDGE'' then ''knowledge'' else ''home_book'' end)'
              else format('public.sf_child_ok(family_id, %L)', r.mod) end;
    execute format('drop policy if exists %1$s_child on public.%1$s', r.tn);
    execute format('create policy %1$s_child on public.%1$s as restrictive for all to authenticated using (%2$s) with check (%2$s)', r.tn, e);
  end loop;
end $$;

drop policy if exists chat_media_child on storage.objects;
create policy chat_media_child on storage.objects as restrictive for all to authenticated
  using (bucket_id <> 'chat-media' or public.sf_child_ok((storage.foldername(name))[1], 'chat'))
  with check (bucket_id <> 'chat-media' or public.sf_child_ok((storage.foldername(name))[1], 'chat'));

-- a child does not switch features on or off
drop policy if exists module_settings_child_ins on public.module_settings;
create policy module_settings_child_ins on public.module_settings as restrictive for insert to authenticated
  with check (public.sf_my_role(family_id) is distinct from 'CHILD');
drop policy if exists module_settings_child_upd on public.module_settings;
create policy module_settings_child_upd on public.module_settings as restrictive for update to authenticated
  using (public.sf_my_role(family_id) is distinct from 'CHILD') with check (public.sf_my_role(family_id) is distinct from 'CHILD');

-- ---------- the child's own look: colour and picture only ----------
create or replace function public.sf_keep_look() returns trigger
language plpgsql set search_path = public as $$
begin
  if coalesce(current_setting('sf.look', true), '') <> '1' then new.color := old.color; new.avatar := old.avatar; end if;
  return new;
end $$;
drop trigger if exists sf_keep_look on public.kid_profiles;
create trigger sf_keep_look before update on public.kid_profiles for each row execute function public.sf_keep_look();

create or replace function public.set_my_look(p_color text, p_avatar text) returns boolean
language plpgsql security definer set search_path = public as $$
declare m public.family_members;
begin
  if p_color !~ '^[a-z]{1,16}$' or p_avatar !~ '^[a-z]{1,16}$' then return false; end if;
  perform set_config('sf.look', '1', true);
  for m in select * from public.family_members where user_id = auth.uid()::text and role = 'CHILD' and status = 'ACTIVE' and deleted_at is null loop
    if not public.sf_session_live() then return false; end if;
    insert into public.kid_profiles (id, family_id, color, avatar) values (m.id, m.family_id, p_color, p_avatar)
    on conflict (id) do update set color = excluded.color, avatar = excluded.avatar;
  end loop;
  perform set_config('sf.look', '', true);
  return true;
end $$;

-- ---------- a member's account id is changed only by the server ----------
create or replace function public.sf_keep_member_user() returns trigger
language plpgsql set search_path = public as $$
begin
  if new.user_id is distinct from old.user_id and coalesce(current_setting('sf.link', true), '') <> '1' then new.user_id := old.user_id; end if;
  return new;
end $$;
drop trigger if exists sf_keep_member_user on public.family_members;
create trigger sf_keep_member_user before update on public.family_members for each row execute function public.sf_keep_member_user();

-- ---------- connecting a child's device with a one-time code ----------
create table if not exists sf_private.device_codes (
  code_hash text primary key, member_id text not null, family_id text not null, created_by text not null,
  created_at timestamptz not null default now(), expires_at timestamptz not null, used_at timestamptz
);

create or replace function public.create_device_code(p_member text) returns json
language plpgsql security definer set search_path = public, extensions as $$
declare m public.family_members; abc text := 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'; c text := ''; b bytea;
begin
  select * into m from public.family_members where id = p_member and deleted_at is null;
  if not found or not public.sf_is_admin(m.family_id) then return json_build_object('error', 'not_allowed'); end if;
  if m.role <> 'CHILD' or m.status <> 'ACTIVE' then return json_build_object('error', 'not_child'); end if;
  if m.user_id not like 'child-%' and not exists (select 1 from auth.users u where u.id::text = m.user_id and u.email like '%@child.smartfamily.invalid') then
    return json_build_object('error', 'has_account');
  end if;
  delete from sf_private.device_codes where member_id = m.id or expires_at < now() - interval '1 day';
  b := gen_random_bytes(8);
  for i in 0..7 loop c := c || substr(abc, (get_byte(b, i) % 32) + 1, 1); end loop;
  insert into sf_private.device_codes (code_hash, member_id, family_id, created_by, expires_at)
  values (encode(digest(c, 'sha256'), 'hex'), m.id, m.family_id, auth.uid()::text, now() + interval '10 minutes');
  return json_build_object('code', c, 'expires_at', (extract(epoch from now() + interval '10 minutes') * 1000)::bigint);
end $$;

-- only the Edge Function "child-link" (service role) may exchange a code
create or replace function public.redeem_device_code(p_code text, p_ip text) returns json
language plpgsql security definer set search_path = public, extensions as $$
declare d sf_private.device_codes; m public.family_members; who text := 'ip:' || coalesce(p_ip, '');
begin
  if (select count(*) from sf_private.attempts where kind = 'device' and user_id = who and at > now() - interval '15 minutes') >= 10
     or (select count(*) from sf_private.attempts where kind = 'device' and at > now() - interval '15 minutes') >= 200 then
    return json_build_object('error', 'too_many');
  end if;
  update sf_private.device_codes set used_at = now()
   where code_hash = encode(digest(upper(regexp_replace(p_code, '[^A-Za-z0-9]', '', 'g')), 'sha256'), 'hex') and used_at is null and expires_at > now()
   returning * into d;
  if d.code_hash is null then
    insert into sf_private.attempts (user_id, kind) values (who, 'device');
    if exists (select 1 from sf_private.device_codes where code_hash = encode(digest(upper(regexp_replace(p_code, '[^A-Za-z0-9]', '', 'g')), 'sha256'), 'hex')) then
      return json_build_object('error', 'expired');
    end if;
    return json_build_object('error', 'not_found');
  end if;
  select * into m from public.family_members where id = d.member_id and deleted_at is null and role = 'CHILD' and status = 'ACTIVE';
  if not found then return json_build_object('error', 'not_child'); end if;
  return json_build_object('member_id', m.id, 'family_id', m.family_id, 'name', m.display_name,
    'uid', regexp_replace(m.user_id, '^child-', ''), 'linked', m.user_id not like 'child-%');
end $$;

-- moves everything of the child's profile (chores, points, routines, chats) to the new account id
create or replace function public.link_child_account(p_member text) returns boolean
language plpgsql security definer set search_path = public as $$
declare m public.family_members; r record; o text; n text;
begin
  select * into m from public.family_members where id = p_member and role = 'CHILD' and deleted_at is null for update;
  if not found then return false; end if;
  if m.user_id not like 'child-%' then return true; end if;
  o := m.user_id; n := substr(o, 7);
  perform set_config('sf.link', '1', true);
  for r in select c.table_name t, c.column_name c from information_schema.columns c
           where c.table_schema = 'public' and c.data_type = 'text' and c.column_name <> 'id' and c.table_name <> 'chat_messages'
             and exists (select 1 from information_schema.columns f where f.table_schema = 'public' and f.table_name = c.table_name and f.column_name = 'family_id')
             and exists (select 1 from information_schema.columns f where f.table_schema = 'public' and f.table_name = c.table_name and f.column_name = 'updated_at') loop
    execute format('update public.%I set %I = replace(%I, $1, $2) where family_id = $3 and position($1 in %I) > 0', r.t, r.c, r.c, r.c) using o, n, m.family_id;
  end loop;
  perform set_config('sf.link', '', true);
  insert into public.profiles (id, display_name) values (n, m.display_name) on conflict (id) do nothing;
  insert into public.kid_profiles (id, family_id) values (m.id, m.family_id) on conflict (id) do nothing;
  return true;
end $$;

-- the parents' list of children's devices
create or replace function public.child_devices(p_family text) returns json
language sql stable security definer set search_path = public as $$
  select case when not public.sf_is_admin(p_family) then '[]'::json else coalesce((
    select json_agg(json_build_object('member_id', m.id,
      'managed', m.user_id like 'child-%' or exists (select 1 from auth.users u where u.id::text = m.user_id and u.email like '%@child.smartfamily.invalid'),
      'devices', (select count(*) from auth.sessions s where s.user_id::text = m.user_id),
      'last_seen', (select (extract(epoch from max(greatest(s.updated_at, s.refreshed_at at time zone 'UTC', s.created_at))) * 1000)::bigint from auth.sessions s where s.user_id::text = m.user_id)))
    from public.family_members m where m.family_id = p_family and m.role = 'CHILD' and m.deleted_at is null), '[]'::json) end
$$;

create or replace function public.disconnect_child(p_member text) returns boolean
language plpgsql security definer set search_path = public as $$
declare m public.family_members;
begin
  select * into m from public.family_members where id = p_member and role = 'CHILD' and deleted_at is null;
  if not found or not public.sf_is_admin(m.family_id) then return false; end if;
  if not exists (select 1 from auth.users u where u.id::text = m.user_id and u.email like '%@child.smartfamily.invalid') then return false; end if;
  delete from auth.sessions where user_id::text = m.user_id;
  update public.push_tokens set deleted_at = public.sf_now_ms() where user_id = m.user_id;
  delete from sf_private.device_codes where member_id = m.id;
  return true;
end $$;

-- the phone asks where it stands: PENDING / ACTIVE / GONE (removed or declined) / NONE, and whether its session was ended
create or replace function public.my_access() returns json
language sql stable security definer set search_path = public as $$
  select json_build_object('live', public.sf_session_live(), 'families', coalesce((
    select json_agg(json_build_object('family_id', m.family_id, 'member_id', m.id, 'role', m.role,
      'state', case when m.deleted_at is not null then 'GONE' else m.status end, 'family', f.name))
    from public.family_members m join public.families f on f.id = m.family_id and f.deleted_at is null
    where m.user_id = auth.uid()::text), '[]'::json))
$$;

-- ---------- wake-ups: someone asks to join, a request was approved, a child's settings changed ----------
create or replace function public.sf_kids_blocked(fid text, mod text) returns setof text
language sql stable security definer set search_path = public as $$
  select m.user_id from public.family_members m left join public.kid_profiles k on k.id = m.id and k.family_id = m.family_id and k.deleted_at is null
  where m.family_id = fid and m.role = 'CHILD' and m.deleted_at is null
    and not (mod = any (string_to_array(coalesce(k.modules, 'chat,chores,kids,calendar,shopping'), ',')))
$$;

create or replace function public.sf_notify_member() returns trigger
language plpgsql security definer set search_path = public, extensions as $$
declare s text; b jsonb;
begin
  if tg_table_name = 'kid_profiles' then
    b := jsonb_build_object('kind', 'kid', 'user_id', (select user_id from public.family_members where id = new.id));
  elsif new.deleted_at is null and new.status = 'PENDING' and (tg_op = 'INSERT' or old.status is distinct from 'PENDING' or old.deleted_at is not null) then
    b := jsonb_build_object('kind', 'join', 'family_id', new.family_id, 'name', left(new.display_name, 40));
  elsif tg_op = 'UPDATE' and old.status = 'PENDING' and new.status = 'ACTIVE' and new.deleted_at is null then
    b := jsonb_build_object('kind', 'approved', 'user_id', new.user_id);
  else return new; end if;
  select value into s from sf_private.config where key = 'hook_secret';
  perform net.http_post(url := 'https://giqafbtcyimbifyjvpgo.supabase.co/functions/v1/notify', body := b,
    headers := jsonb_build_object('Content-Type', 'application/json', 'x-sf-hook', s));
  return new;
end $$;
drop trigger if exists sf_notify_member on public.family_members;
create trigger sf_notify_member after insert or update on public.family_members for each row execute function public.sf_notify_member();
drop trigger if exists sf_notify_kid on public.kid_profiles;
create trigger sf_notify_kid after insert or update on public.kid_profiles for each row execute function public.sf_notify_member();

do $$
declare t text;
begin
  foreach t in array array['family_members', 'kid_profiles', 'user_keys', 'routine_steps', 'routine_checks', 'points_entries'] loop
    if not exists (select 1 from pg_publication_tables where pubname = 'supabase_realtime' and schemaname = 'public' and tablename = t) then
      execute format('alter publication supabase_realtime add table public.%I', t);
    end if;
  end loop;
end $$;

-- ---------- who may call what ----------
do $$
declare f text;
begin
  foreach f in array array['sf_session_live()', 'sf_is_member(text)', 'sf_my_role(text)', 'sf_child_ok(text, text)', 'sf_shared(text, text, text, boolean)',
      'set_my_look(text, text)', 'create_device_code(text)', 'child_devices(text)', 'disconnect_child(text)', 'my_access()'] loop
    execute 'revoke all on function public.' || f || ' from public, anon';
    execute 'grant execute on function public.' || f || ' to authenticated';
  end loop;
  foreach f in array array['redeem_device_code(text, text)', 'link_child_account(text)', 'sf_kids_blocked(text, text)'] loop
    execute 'revoke all on function public.' || f || ' from public, anon, authenticated';
    execute 'grant execute on function public.' || f || ' to service_role';
  end loop;
  foreach f in array array['sf_notify_member()', 'sf_keep_look()', 'sf_keep_member_user()'] loop
    execute 'revoke all on function public.' || f || ' from public, anon, authenticated';
  end loop;
end $$;

-- ---------- a child marks a chore as done: only the "done" fields move, nothing else in the chore changes ----------
create or replace function public.sf_child_chore(cid text, fid text) returns boolean
language sql stable security definer set search_path = public as $$
  select public.sf_my_role(fid) = 'CHILD' and exists (select 1 from public.chores c where c.id = cid and c.family_id = fid and c.deleted_at is null
    and (c.assignee = '' or c.assignee = auth.uid()::text or c.last_done_by = auth.uid()::text or position(auth.uid()::text in c.rotation) > 0))
$$;
revoke all on function public.sf_child_chore(text, text) from public, anon;
grant execute on function public.sf_child_chore(text, text) to authenticated;
drop policy if exists chores_child_done_ins on public.chores;
create policy chores_child_done_ins on public.chores for insert to authenticated with check (public.sf_child_chore(id, family_id));
drop policy if exists chores_child_done_upd on public.chores;
create policy chores_child_done_upd on public.chores for update to authenticated using (public.sf_child_chore(id, family_id)) with check (public.sf_child_chore(id, family_id));
create or replace function public.sf_child_marks_done() returns trigger
language plpgsql set search_path = public as $$
declare r public.chores;
begin
  if auth.uid() is null or public.sf_my_role(old.family_id) is distinct from 'CHILD' then return new; end if;
  r := old;
  if new.last_done_by = auth.uid()::text and new.last_done_at is distinct from old.last_done_at then
    r.last_done_at := new.last_done_at; r.last_done_by := new.last_done_by; r.next_due := new.next_due; r.assignee := new.assignee; r.active := new.active;
  end if;
  return r;
end $$;
revoke all on function public.sf_child_marks_done() from public, anon, authenticated;
drop trigger if exists sf_child_marks_done on public.chores;
create trigger sf_child_marks_done before update on public.chores for each row execute function public.sf_child_marks_done();
