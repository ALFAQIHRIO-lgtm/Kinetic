# Kinetic Car — Wallet, Carrier Credit & SMS

## Approved product scope
- Wallet currency is LYD only.
- A user chooses the mobile carrier used for top-up: Libyana or Almadar.
- The app adds no commission, markup or profit to the amount charged to the user.
- Any carrier or payment-aggregator fee must be disclosed separately before confirmation.
- SMS reminders are optional. A user who enables them bears their own actual SMS delivery cost.
- Email notifications and email billing are out of scope and must not be implemented.
- No carrier-credit provider is active until merchant eligibility, API access, settlement, callbacks/webhooks and end-to-end tests are verified.

## Money model
- Store amounts as integer LYD dirhams, never floating-point values.
- 1 LYD = 1000 dirhams.
- No USD/EUR wallets and no currency conversion.
- Credit a wallet only after a verified server-side carrier-credit confirmation or approved reconciliation.
- Never store carrier credentials or provider secrets in the client.
- The app itself does not add a fee or profit margin.

## Wallet and SMS billing
- Wallets and ledgers are isolated per authenticated user.
- Ledger writes are server-only; client access is read-only.
- SMS charges are debited only from the wallet belonging to the user who enabled SMS.
- Reject charges that would make a wallet balance negative.
- Keep refunds and administrative adjustments explicit and auditable.
- OTP phone verification is a separate authentication flow; do not assume its SMS cost is deducted from the reminder-SMS wallet.

## Carrier-credit routing
- Supported carrier choices: `libyana` and `almadar`.
- Payment orders use the `carrier_credit` method and LYD only.
- Do not create a live charge or credit before the selected carrier/provider has confirmed the transaction server-side.
- Verify merchant eligibility, API documentation, fees, settlement, callback authenticity, idempotency and failure/refund behavior before activation.
- No card, international, bank-transfer or manual top-up methods are in the current scope.

## SMS and privacy
- Phone numbers use E.164 format and require server-side OTP verification.
- Authenticated users may manage only their own phone number, reminder offsets and LYD monthly spend limit; RLS enforces owner scope.
- The client cannot write `phone_verified_at`; only a trusted verification flow may mark a phone as verified.
- SMS cannot be enabled until the server has verified the phone. Changing a phone number resets verification and disables SMS until re-verified.
- SMS reminders are opt-in and provide an opt-out and delivery history.
- Show the actual per-message cost before enabling SMS; do not add application markup.
- Store only the minimum event data needed; never upload the encrypted garage vault or full vehicle profile.
- Jobs are scheduled server-side so reminders can run while the app is closed.
- Failed, cancelled or undelivered messages must not be charged as successful deliveries unless the provider's verified billing model explicitly says otherwise.

## Implemented database foundation
- Per-user LYD wallets and ledger.
- LYD carrier-credit orders with explicit Libyana/Almadar selection.
- SMS-only notification preferences and delivery jobs.
- Owner-scoped RLS and restricted client write privileges.
- Server-only wallet posting function with non-negative balance checks and idempotency.
- The approved scope migration is `20261228222535_restrict_wallet_to_lyd_carrier_credit_and_sms_only`.
- `20261229130000_grant_sms_preferences_self_service` grants authenticated users narrowly scoped access to their own non-sensitive SMS preferences without exposing verification timestamps or financial writes.

## Not live yet
- Carrier-credit API adapter and verified callbacks/webhooks.
- SMS provider adapter, pricing catalog and delivery receipts.
- OTP issue/verify endpoints.
- Scheduled worker and server-side per-user SMS charging.
- App screens for account sign-in, wallet, carrier selection, top-up, SMS preferences and history.
- Actual carrier settlement and production SMS end-to-end tests.

## Launch gates
1. Obtain written confirmation that the chosen provider supports commercial top-ups from Libyana and Almadar airtime balance for this use case.
2. Confirm merchant onboarding, API access, settlement, fees and cancellation/refund rules.
3. Store provider secrets only in server-side secret storage.
4. Verify callback signatures and make settlement idempotent.
5. Publish the actual SMS price and any third-party fee before opt-in/confirmation.
6. Test duplicate callbacks, failed top-ups, refunds, insufficient balance, phone re-verification, opt-out and delivery receipts.
7. Do not charge real users or send production reminders until end-to-end tests pass.
