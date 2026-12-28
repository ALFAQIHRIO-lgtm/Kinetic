create schema if not exists private;
create table if not exists public.wallet_accounts (
 id uuid primary key default gen_random_uuid(), user_id uuid not null references auth.users(id) on delete cascade,
 currency char(3) not null check(currency in ('LYD','USD','EUR')), balance_minor bigint not null default 0 check(balance_minor>=0),
 created_at timestamptz not null default now(), updated_at timestamptz not null default now(), unique(user_id,currency));
create table if not exists public.wallet_transactions (
 id uuid primary key default gen_random_uuid(), user_id uuid not null references auth.users(id) on delete cascade,
 wallet_id uuid not null references public.wallet_accounts(id) on delete restrict,
 kind text not null check(kind in ('topup','sms_charge','email_charge','refund','adjustment')),
 amount_minor bigint not null check(amount_minor<>0), currency char(3) not null check(currency in ('LYD','USD','EUR')),
 status text not null default 'posted' check(status in ('pending','posted','reversed')), idempotency_key text not null,
 reference_type text, reference_id uuid, description text, created_at timestamptz not null default now(),
 unique(user_id,idempotency_key),
 check((kind in ('topup','refund','adjustment') and amount_minor>0) or (kind in ('sms_charge','email_charge') and amount_minor<0)));
create index if not exists wallet_transactions_user_created_idx on public.wallet_transactions(user_id,created_at desc);
create table if not exists public.payment_orders (
 id uuid primary key default gen_random_uuid(), user_id uuid not null references auth.users(id) on delete cascade,
 wallet_id uuid not null references public.wallet_accounts(id) on delete restrict,
 payment_method text not null check(payment_method in ('local','international','manual')), provider text not null,
 amount_minor bigint not null check(amount_minor>0), currency char(3) not null check(currency in ('LYD','USD','EUR')),
 status text not null default 'pending' check(status in ('pending','requires_action','paid','failed','cancelled','refunded','expired')),
 provider_reference text, idempotency_key text not null, checkout_url text, expires_at timestamptz, paid_at timestamptz,
 created_at timestamptz not null default now(), updated_at timestamptz not null default now(),
 unique(user_id,idempotency_key), unique(provider,provider_reference));
create index if not exists payment_orders_user_created_idx on public.payment_orders(user_id,created_at desc);
create table if not exists public.notification_preferences (
 user_id uuid primary key references auth.users(id) on delete cascade, phone_e164 text, phone_verified_at timestamptz,
 email text, email_verified_at timestamptz, sms_enabled boolean not null default false, email_enabled boolean not null default false,
 reminder_offsets_days integer[] not null default array[30,15,7,0], monthly_spend_limit_minor bigint,
 spend_limit_currency char(3) check(spend_limit_currency in ('LYD','USD','EUR')), updated_at timestamptz not null default now(),
 check(phone_e164 is null or phone_e164 ~ '^\\+[1-9][0-9]{7,14}$'), check(email is null or length(email)<=254),
 check(array_length(reminder_offsets_days,1) between 1 and 8),
 check(reminder_offsets_days <@ array[90,60,30,15,7,3,1,0]::integer[]),
 check(monthly_spend_limit_minor is null or monthly_spend_limit_minor>=0),
 check(not sms_enabled or (phone_e164 is not null and phone_verified_at is not null)),
 check(not email_enabled or (email is not null and email_verified_at is not null)));
create table if not exists public.notification_jobs (
 id uuid primary key default gen_random_uuid(), user_id uuid not null references auth.users(id) on delete cascade,
 channel text not null check(channel in ('sms','email')), event_type text not null check(event_type in ('maintenance','document_expiry','verification')),
 destination text not null, scheduled_at timestamptz not null,
 status text not null default 'queued' check(status in ('queued','processing','sent','delivered','failed','cancelled','insufficient_balance')),
 provider text, provider_message_id text, cost_minor bigint check(cost_minor is null or cost_minor>=0),
 currency char(3) check(currency is null or currency in ('LYD','USD','EUR')), idempotency_key text not null unique,
 attempt_count integer not null default 0 check(attempt_count>=0), last_error_code text,
 created_at timestamptz not null default now(), sent_at timestamptz, delivered_at timestamptz);
create index if not exists notification_jobs_due_idx on public.notification_jobs(scheduled_at) where status='queued';
alter table public.wallet_accounts enable row level security;
alter table public.wallet_transactions enable row level security;
alter table public.payment_orders enable row level security;
alter table public.notification_preferences enable row level security;
alter table public.notification_jobs enable row level security;
create policy wallet_accounts_read_own on public.wallet_accounts for select to authenticated using((select auth.uid())=user_id);
create policy wallet_transactions_read_own on public.wallet_transactions for select to authenticated using((select auth.uid())=user_id);
create policy payment_orders_read_own on public.payment_orders for select to authenticated using((select auth.uid())=user_id);
create policy notification_preferences_read_own on public.notification_preferences for select to authenticated using((select auth.uid())=user_id);
create policy notification_preferences_insert_own on public.notification_preferences for insert to authenticated with check((select auth.uid())=user_id);
create policy notification_preferences_update_own on public.notification_preferences for update to authenticated using((select auth.uid())=user_id) with check((select auth.uid())=user_id);
create policy notification_jobs_read_own on public.notification_jobs for select to authenticated using((select auth.uid())=user_id);
revoke insert,update,delete on public.wallet_accounts from anon,authenticated;
revoke insert,update,delete on public.wallet_transactions from anon,authenticated;
revoke insert,update,delete on public.payment_orders from anon,authenticated;
revoke all privileges on table public.notification_preferences from authenticated;
revoke insert,update,delete on public.notification_jobs from anon,authenticated;
grant select on public.wallet_accounts,public.wallet_transactions,public.payment_orders,public.notification_preferences,public.notification_jobs to authenticated;
create or replace function private.post_wallet_entry(
 p_user_id uuid,p_currency char(3),p_kind text,p_amount_minor bigint,p_idempotency_key text,
 p_reference_type text default null,p_reference_id uuid default null,p_description text default null)
returns uuid language plpgsql security definer set search_path=''
as $$
declare v_wallet_id uuid; v_entry_id uuid; v_existing_id uuid; v_balance bigint;
begin
 if p_user_id is null or p_currency not in ('LYD','USD','EUR') or p_amount_minor=0 then raise exception 'invalid_wallet_entry'; end if;
 if p_kind not in ('topup','sms_charge','email_charge','refund','adjustment') then raise exception 'invalid_wallet_entry_kind'; end if;
 if (p_kind in ('topup','refund','adjustment') and p_amount_minor<0) or (p_kind in ('sms_charge','email_charge') and p_amount_minor>0) then raise exception 'invalid_wallet_entry_sign'; end if;
 select id into v_existing_id from public.wallet_transactions where user_id=p_user_id and idempotency_key=p_idempotency_key;
 if v_existing_id is not null then return v_existing_id; end if;
 insert into public.wallet_accounts(user_id,currency) values(p_user_id,p_currency) on conflict(user_id,currency) do nothing;
 select id,balance_minor into v_wallet_id,v_balance from public.wallet_accounts where user_id=p_user_id and currency=p_currency for update;
 if v_balance+p_amount_minor<0 then raise exception 'insufficient_balance'; end if;
 insert into public.wallet_transactions(user_id,wallet_id,kind,amount_minor,currency,status,idempotency_key,reference_type,reference_id,description)
 values(p_user_id,v_wallet_id,p_kind,p_amount_minor,p_currency,'posted',p_idempotency_key,p_reference_type,p_reference_id,p_description) returning id into v_entry_id;
 update public.wallet_accounts set balance_minor=balance_minor+p_amount_minor,updated_at=now() where id=v_wallet_id;
 return v_entry_id;
end; $$;
revoke all on function private.post_wallet_entry(uuid,char(3),text,bigint,text,text,uuid,text) from public,anon,authenticated;
grant execute on function private.post_wallet_entry(uuid,char(3),text,bigint,text,text,uuid,text) to service_role;