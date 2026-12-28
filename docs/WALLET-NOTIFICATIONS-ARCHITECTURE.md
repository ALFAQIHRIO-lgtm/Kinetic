# Kinetic Car — Wallet, Payments & Notifications

## Product decision
Each user pays only for their own SMS/email notifications. Wallets and ledgers are isolated per authenticated user. Top-ups support local Libyan and international payment rails. The system is provider-agnostic; no gateway is live until merchant onboarding, credentials, webhooks and settlement tests are complete.

## Money model
- Wallet currencies: LYD, USD and EUR; one wallet per user and currency.
- Store money as integer minor units, never floating-point values.
- No silent currency conversion. Show fees and exchange rates before confirmation.
- Credit only after a verified server-side webhook or approved manual reconciliation.
- Never store card PAN, CVV, bank credentials or provider secrets.

## Wallet and billing
- Ledger is append-only from the client perspective.
- All balance changes use a server-only atomic operation and idempotency key.
- SMS/email are debits; refunds and adjustments are explicit entries.
- Reject charges that would make a balance negative.
- Pending/failed payment orders never credit a wallet.
- Provider retries must not cause duplicate credits or debits.

## Payment routing
- Local: Libyan methods, provider selected after merchant onboarding and test settlement.
- International: select after confirming Libya merchant eligibility, supported countries, settlement currencies, fees and chargeback rules.
- Manual: controlled bank-transfer reconciliation with an audit trail.
- Adapters implement checkout creation, webhook signature verification, normalized statuses and idempotent wallet credit.
- Do not assume any provider is available to a Libyan merchant without written eligibility confirmation.

## Notifications and privacy
- Phone is stored in E.164 format and requires server-side OTP verification.
- Email requires server-side verification.
- Changing a destination resets verification and disables that channel.
- User chooses SMS, email or both; defaults are 30, 15, 7 and 0 days.
- Optional monthly spending cap must be enforced server-side.
- Store only the minimum event data needed; never upload the encrypted garage vault or full vehicle profile.
- Jobs are scheduled server-side so reminders work while the app is closed.
- Provide opt-out and delivery history.

## Implemented foundation
- Per-user, per-currency wallets.
- Wallet transaction ledger and payment-order records.
- Notification preferences, verification timestamps and delivery-job records.
- RLS owner policies and restricted client privileges.
- Server-only idempotent wallet posting function.
- Database migrations installed in the connected Supabase project.

## Not live yet
- Payment gateway adapters/webhooks.
- SMS/email provider adapters and credentials.
- OTP issue/verify endpoints.
- Scheduled worker and message pricing catalog.
- App screens for wallet, top-up, preferences and history.
- Actual payment settlement and real SMS/email delivery tests.

## Launch gates
1. Confirm local and international provider eligibility and merchant onboarding.
2. Store provider secrets only in server-side secret storage.
3. Implement signed webhook verification and idempotent settlement.
4. Implement OTP, scheduling, spend-cap enforcement and delivery callbacks.
5. Publish pricing and disclose per-message cost before opt-in.
6. Test local/international top-up, duplicate webhooks, failures, refunds, insufficient funds, re-verification and delivery receipts.
7. Do not charge real users or send production notifications until end-to-end tests pass.
