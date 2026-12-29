create table if not exists public.user_fcm_tokens (
  token text primary key,
  user_id uuid not null references auth.users(id) on delete cascade,
  platform text not null default 'android' check (platform = 'android'),
  device_id uuid,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  last_seen_at timestamptz not null default now()
);

create index if not exists user_fcm_tokens_user_id_idx
  on public.user_fcm_tokens(user_id);

alter table public.user_fcm_tokens enable row level security;
revoke all on table public.user_fcm_tokens from anon, authenticated;
grant all on table public.user_fcm_tokens to service_role;
