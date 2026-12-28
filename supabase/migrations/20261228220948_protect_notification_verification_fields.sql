create or replace function private.reset_notification_verification_on_destination_change()
returns trigger language plpgsql security invoker set search_path=''
as $$
begin
 if new.phone_e164 is distinct from old.phone_e164 then new.phone_verified_at:=null; new.sms_enabled:=false; end if;
 if new.email is distinct from old.email then new.email_verified_at:=null; new.email_enabled:=false; end if;
 new.updated_at:=now(); return new;
end; $$;
drop trigger if exists notification_preferences_reset_verification on public.notification_preferences;
create trigger notification_preferences_reset_verification before update on public.notification_preferences
for each row execute function private.reset_notification_verification_on_destination_change();
revoke all on function private.reset_notification_verification_on_destination_change() from public,anon;
revoke all privileges on table public.notification_preferences from authenticated;
grant select on table public.notification_preferences to authenticated;
grant insert(user_id,phone_e164,email,sms_enabled,email_enabled,reminder_offsets_days,monthly_spend_limit_minor,spend_limit_currency)
on public.notification_preferences to authenticated;
grant update(phone_e164,email,sms_enabled,email_enabled,reminder_offsets_days,monthly_spend_limit_minor,spend_limit_currency)
on public.notification_preferences to authenticated;