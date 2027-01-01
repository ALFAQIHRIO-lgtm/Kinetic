-- Shared, atomic cooldown for per-user FCM test notifications.
-- Edge Function instances must not rely on process-local memory for rate limiting.

create table if not exists public.user_fcm_test_rate_limits (
  user_id uuid primary key references auth.users(id) on delete cascade,
  last_requested_at timestamptz not null
);

alter table public.user_fcm_test_rate_limits enable row level security;

revoke all on table public.user_fcm_test_rate_limits from public, anon, authenticated;
grant all on table public.user_fcm_test_rate_limits to service_role;

create or replace function public.claim_fcm_test_rate_limit(p_user_id uuid)
returns table (allowed boolean, retry_after_seconds integer)
language plpgsql
security invoker
set search_path = pg_catalog, public
as $$
declare
  v_now timestamptz := clock_timestamp();
  v_claimed boolean := false;
  v_last_requested_at timestamptz;
begin
  if p_user_id is null then
    raise exception 'p_user_id_required';
  end if;

  insert into public.user_fcm_test_rate_limits as limits (user_id, last_requested_at)
  values (p_user_id, v_now)
  on conflict (user_id) do update
    set last_requested_at = excluded.last_requested_at
    where limits.last_requested_at <= excluded.last_requested_at - interval '60 seconds'
  returning true into v_claimed;

  if coalesce(v_claimed, false) then
    return query select true, 0;
    return;
  end if;

  select limits.last_requested_at
    into v_last_requested_at
    from public.user_fcm_test_rate_limits as limits
    where limits.user_id = p_user_id;

  return query
    select false,
      greatest(1, ceil(extract(epoch from (
        v_last_requested_at + interval '60 seconds' - v_now
      )))::integer);
end;
$$;

revoke all on function public.claim_fcm_test_rate_limit(uuid) from public, anon, authenticated;
grant execute on function public.claim_fcm_test_rate_limit(uuid) to service_role;
