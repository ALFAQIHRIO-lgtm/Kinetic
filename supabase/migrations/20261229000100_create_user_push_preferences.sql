-- Per-account preferences for remote Android push notifications.
-- Kept separate from notification_preferences, which controls SMS reminders.
create table public.user_push_preferences (
  user_id uuid primary key references auth.users(id) on delete cascade,
  push_enabled boolean not null default true,
  maintenance_enabled boolean not null default true,
  oil_enabled boolean not null default true,
  documents_enabled boolean not null default true,
  account_enabled boolean not null default true,
  updated_at timestamptz not null default now()
);

alter table public.user_push_preferences enable row level security;

create policy "user_push_preferences_select_own"
  on public.user_push_preferences
  for select to authenticated
  using ((select auth.uid()) = user_id);

create policy "user_push_preferences_insert_own"
  on public.user_push_preferences
  for insert to authenticated
  with check ((select auth.uid()) = user_id);

create policy "user_push_preferences_update_own"
  on public.user_push_preferences
  for update to authenticated
  using ((select auth.uid()) = user_id)
  with check ((select auth.uid()) = user_id);

grant select, insert, update on public.user_push_preferences to authenticated;

comment on table public.user_push_preferences is
  'Per-user preferences for FCM push notifications; separate from SMS notification_preferences.';
