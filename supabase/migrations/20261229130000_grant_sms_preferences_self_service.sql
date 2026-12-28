-- Allow each authenticated user to manage only their own non-sensitive SMS preferences.
-- Phone verification timestamps remain server-controlled; wallet/payment/ledger writes stay server-only.

revoke all privileges on table public.notification_preferences from authenticated;

grant select on table public.notification_preferences to authenticated;

grant insert (
  user_id,
  phone_e164,
  reminder_offsets_days,
  monthly_spend_limit_minor
)
on public.notification_preferences to authenticated;

grant update (
  phone_e164,
  reminder_offsets_days,
  monthly_spend_limit_minor,
  sms_enabled
)
on public.notification_preferences to authenticated;

comment on column public.notification_preferences.sms_enabled is
  'User opt-in flag. It can only be enabled when phone_verified_at is set by a trusted server-side verification flow.';
