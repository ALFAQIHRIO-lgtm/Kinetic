-- Release a test-notification cooldown only when the failed request still owns it.
-- The timestamp comparison prevents an older failed dispatch from releasing a newer claim.

create or replace function public.release_fcm_test_rate_limit(
  p_user_id uuid,
  p_claimed_at timestamptz
)
returns boolean
language plpgsql
security invoker
set search_path = pg_catalog, public
as $$
declare
  v_released boolean := false;
begin
  if p_user_id is null or p_claimed_at is null then
    return false;
  end if;

  update public.user_fcm_test_rate_limits
    set last_requested_at = clock_timestamp() - interval '60 seconds'
    where user_id = p_user_id
      and last_requested_at = p_claimed_at
    returning true into v_released;

  return coalesce(v_released, false);
end;
$$;

revoke all on function public.release_fcm_test_rate_limit(uuid, timestamptz) from public, anon, authenticated;
grant execute on function public.release_fcm_test_rate_limit(uuid, timestamptz) to service_role;
