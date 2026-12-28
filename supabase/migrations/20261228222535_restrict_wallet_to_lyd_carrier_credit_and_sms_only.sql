-- Align the wallet foundation with the approved Libya-only product scope.
-- This migration mirrors the already-applied Supabase migration
-- 20261228222535_restrict_wallet_to_lyd_carrier_credit_and_sms_only.

alter table public.wallet_accounts
  drop constraint if exists wallet_accounts_currency_check,
  add constraint wallet_accounts_currency_lyd_check check (currency = 'LYD');

alter table public.wallet_transactions
  drop constraint if exists wallet_transactions_currency_check,
  drop constraint if exists wallet_transactions_kind_check,
  drop constraint if exists wallet_transactions_amount_sign_check,
  add constraint wallet_transactions_currency_lyd_check check (currency = 'LYD'),
  add constraint wallet_transactions_kind_sms_only_check
    check (kind in ('topup', 'sms_charge', 'refund', 'adjustment')),
  add constraint wallet_transactions_amount_sign_check
    check (
      (kind in ('topup', 'refund', 'adjustment') and amount_minor > 0)
      or (kind = 'sms_charge' and amount_minor < 0)
    );

alter table public.payment_orders
  drop constraint if exists payment_orders_payment_method_check,
  drop constraint if exists payment_orders_currency_check,
  add column if not exists carrier text;

alter table public.payment_orders
  alter column carrier set not null,
  add constraint payment_orders_carrier_check check (carrier in ('libyana', 'almadar')),
  add constraint payment_orders_carrier_credit_only_check check (payment_method = 'carrier_credit'),
  add constraint payment_orders_currency_lyd_check check (currency = 'LYD');

alter table public.notification_jobs
  drop constraint if exists notification_jobs_channel_check,
  drop constraint if exists notification_jobs_currency_check,
  add constraint notification_jobs_sms_only_check check (channel = 'sms'),
  add constraint notification_jobs_currency_lyd_check
    check (currency is null or currency = 'LYD');

alter table public.notification_preferences
  drop constraint if exists notification_preferences_check1,
  drop constraint if exists notification_preferences_spend_limit_currency_check,
  drop column if exists email,
  drop column if exists email_verified_at,
  drop column if exists email_enabled,
  drop column if exists spend_limit_currency;

drop trigger if exists notification_preferences_reset_verification
  on public.notification_preferences;
drop function if exists private.reset_notification_verification_on_destination_change();

create or replace function private.reset_notification_verification_on_destination_change()
returns trigger
language plpgsql
security invoker
set search_path = ''
as $$
begin
  if new.phone_e164 is distinct from old.phone_e164 then
    new.phone_verified_at := null;
    new.sms_enabled := false;
  end if;
  new.updated_at := now();
  return new;
end;
$$;

create trigger notification_preferences_reset_verification
before update on public.notification_preferences
for each row execute function private.reset_notification_verification_on_destination_change();

revoke all on function private.reset_notification_verification_on_destination_change()
  from public, anon;

create or replace function private.post_wallet_entry(
  p_user_id uuid,
  p_currency char(3),
  p_kind text,
  p_amount_minor bigint,
  p_idempotency_key text,
  p_reference_type text default null,
  p_reference_id uuid default null,
  p_description text default null
)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_wallet_id uuid;
  v_entry_id uuid;
  v_existing_id uuid;
  v_balance bigint;
begin
  if p_user_id is null
     or p_currency is distinct from 'LYD'
     or p_amount_minor is null
     or p_amount_minor = 0
     or p_idempotency_key is null
     or btrim(p_idempotency_key) = '' then
    raise exception 'invalid_wallet_entry';
  end if;

  if p_kind not in ('topup', 'sms_charge', 'refund', 'adjustment') then
    raise exception 'invalid_wallet_entry_kind';
  end if;

  if (p_kind in ('topup', 'refund', 'adjustment') and p_amount_minor < 0)
     or (p_kind = 'sms_charge' and p_amount_minor > 0) then
    raise exception 'invalid_wallet_entry_sign';
  end if;

  insert into public.wallet_accounts(user_id, currency)
  values (p_user_id, 'LYD')
  on conflict (user_id, currency) do nothing;

  select id, balance_minor
    into v_wallet_id, v_balance
    from public.wallet_accounts
   where user_id = p_user_id and currency = 'LYD'
   for update;

  select id
    into v_existing_id
    from public.wallet_transactions
   where user_id = p_user_id
     and idempotency_key = p_idempotency_key;

  if v_existing_id is not null then
    return v_existing_id;
  end if;

  if v_balance + p_amount_minor < 0 then
    raise exception 'insufficient_balance';
  end if;

  insert into public.wallet_transactions(
    user_id, wallet_id, kind, amount_minor, currency, status,
    idempotency_key, reference_type, reference_id, description
  )
  values (
    p_user_id, v_wallet_id, p_kind, p_amount_minor, 'LYD', 'posted',
    p_idempotency_key, p_reference_type, p_reference_id, p_description
  )
  returning id into v_entry_id;

  update public.wallet_accounts
     set balance_minor = balance_minor + p_amount_minor,
         updated_at = now()
   where id = v_wallet_id;

  return v_entry_id;
end;
$$;

revoke all on function private.post_wallet_entry(uuid, char(3), text, bigint, text, text, uuid, text)
  from public, anon, authenticated;
grant execute on function private.post_wallet_entry(uuid, char(3), text, bigint, text, text, uuid, text)
  to service_role;

comment on column public.wallet_accounts.balance_minor is
  'Wallet balance in LYD dirhams; 1000 dirhams = 1 LYD.';
comment on column public.wallet_transactions.amount_minor is
  'Ledger amount in LYD dirhams; 1000 dirhams = 1 LYD.';
comment on column public.payment_orders.amount_minor is
  'Carrier-credit order amount in LYD dirhams; 1000 dirhams = 1 LYD.';
