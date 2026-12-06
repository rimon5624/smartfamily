-- 2.3 parcels: privileges, and a wake-up to the family's phones when a parcel arrives or is claimed / collected.
-- Only ids and the event travel: the details stay encrypted in payload and are read on the phones.
grant select, insert, update, delete on public.parcels to authenticated;
grant select on public.parcels to service_role;
grant select on public.family_members to service_role;

create or replace function public.sf_notify_parcel() returns trigger
language plpgsql security definer set search_path = public, extensions as $$
declare s text; ev text; actor text;
begin
  if tg_op = 'INSERT' then
    if new.deleted_at is not null or new.status = 'COLLECTED' then return new; end if;
    ev := 'new'; actor := new.created_by;
  elsif new.status is distinct from old.status and new.status in ('CLAIMED', 'COLLECTED') then
    ev := lower(new.status); actor := case when new.status = 'COLLECTED' then new.collected_by else new.claimed_by end;
  else
    return new;
  end if;
  select value into s from sf_private.config where key = 'hook_secret';
  perform net.http_post(
    url := 'https://giqafbtcyimbifyjvpgo.supabase.co/functions/v1/notify',
    body := jsonb_build_object('kind', 'parcel', 'parcel_id', new.id, 'family_id', new.family_id, 'event', ev, 'actor', actor),
    headers := jsonb_build_object('Content-Type', 'application/json', 'x-sf-hook', s)
  );
  return new;
end $$;
drop trigger if exists sf_notify_parcels on public.parcels;
create trigger sf_notify_parcels after insert or update on public.parcels for each row execute function public.sf_notify_parcel();
