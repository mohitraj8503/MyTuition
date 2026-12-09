# feature/auth — Authentication & Session System

Complete sign-up / sign-in / OTP / password-reset / biometric-unlock /
session-management system for MyTuition, backed by PocketBase.

> **Status:** implemented on branch `feat/authentication-session-system`,
> for the TechTomorrow 24-hour internship sprint (PR due 10 Dec 2026, 22:00 IST).
> Tests: 113 unit tests, all written to run on the JVM / Robolectric with no
> server. **Not yet run in CI here** — the Gradle build was running in
> parallel while these files were written, so run
> `./gradlew testDebugUnitTest --tests "com.example.mytuition.feature.auth.*"`
> before merging.

## What it is

Before this module, MyTuition's login was the pre-existing
`LoginScreen`/`LoginViewModel` (Google, GitHub, demo modes, username login
through the legacy `PocketBaseAuthRepository`). This module adds the
missing account lifecycle around it:

- **Sign-up** with validated name / email / password / phone / role, a live
  password-strength meter, then email verification by OTP.
- **OTP verification** with a 6-digit code, 60-second resend cooldown, and
  SMS auto-read via the Play Services SMS Retriever API (no SMS permission).
- **Forgot / reset password** via PocketBase's emailed reset link
  (plus a manual-token field for when the deep link doesn't reach the app).
- **Token refresh** — sessions are refreshed automatically when they expire
  within 5 minutes; a 401 anywhere signs the user out.
- **Biometric unlock** (fingerprint / face / device credential) as a local
  gate in front of the stored session, using only the framework
  `android.hardware.biometrics` API — no new dependency.
- **Sessions & security screen** — locally remembered devices, per-device
  revoke, biometric toggle, and "log out everywhere".

## Architecture

```
┌─────────────────────────────── Screens (Compose) ──────────────────────────────┐
│ LoginScreen*  SignupScreen  OtpVerificationScreen  ForgotPasswordScreen       │
│ ResetPasswordScreen  BiometricUnlockScreen  SessionsAndSecurityScreen          │
└──────┬──────────────────────┬─────────────────────┬────────────────────────────┘
       │                      │                     │
┌──────▼──────────────────────▼─────────────────────▼────────────────────────────┐
│ ViewModels (StateFlow UI state, one per screen)                               │
│ LoginViewModel*  SignupViewModel  OtpVerificationViewModel  ForgotPasswordVM  │
│ ResetPasswordViewModel  BiometricUnlockViewModel  SessionsAndSecurityVM       │
└──────┬────────────────────────────────────────────────────────────────────────┘
       │  AuthSessionRepository (interface — UI codes against this, never the impl)
┌──────▼────────────────────────────────────────────────────────────────────────┐
│ PocketBaseAuthSessionRepository                                               │
│  · validates input client-side (SignupValidator) before any network call      │
│  · maps PocketBase responses → AuthSessionData (role mapping, JWT expiry)     │
│  · converts every failure to Result.failure with a user-friendly message      │
│  · never throws from a suspend function                                       │
└──────┬───────────────────────┬───────────────────────┬────────────────────────┘
       │                       │                       │
┌──────▼──────────────┐ ┌──────▼──────────────┐ ┌──────▼───────────────┐
│ PocketBaseApi       │ │ TokenManager        │ │ SessionStore         │
│ (Retrofit, shared)  │ │ (existing app-wide  │ │ (new, own DataStore  │
│ 7 new endpoints     │ │  encrypted store:   │ │  file: expiry,       │
│                     │ │  raw JWT +          │ │  biometric flag,     │
│                     │ │  identity)          │ │  device id, known    │
│                     │ │                     │ │  devices, revokedAt) │
└─────────────────────┘ └─────────────────────┘ └────────────────────────┘
       │
       ▼
  PocketBase v0.23+ (https://api.techtomorrow.in/api/ by default)
```

Supporting pieces (no Android dependency, pure Kotlin, unit-tested):

- `SignupValidator` — email / password-rules / strength / name / phone.
- `AuthValidators` (in `AuthUiCommon.kt`) — the UI-side copy of the same
  rules used for inline errors and the strength meter. The two validators
  agree on `+91` numbers (fixed — see Known limitations, item 6).
- `OtpManager` — 6-digit code validation/extraction, resend cooldown,
  SMS Retriever listener, and the OTP brute-force lockout policy
  (5 failures → 5-minute lockout; see the OTP flow section).
- `TokenRefresh` — pure expiry math (`isExpiringSoon` / `isExpired` /
  `millisUntilExpiry`).
- `SessionStore.extractExpiryMillis` — decodes the JWT `exp` claim.

### Two stores, one truth

Session persistence is deliberately split:

| Store | Lives in | Holds |
|---|---|---|
| `TokenManager` | EncryptedSharedPreferences (migrated from `mytuition_prefs` DataStore) | Raw JWT + user id / role / name / username / institute |
| `SessionStore` | `auth_session_prefs` (new) | Token expiry, issued-at, last-refresh, biometric opt-in, stable device id, known devices, `revokedAt` marker, OTP failure count + lockout deadline |

The raw token exists in exactly one place (`TokenManager`); `SessionStore`
never duplicates it. Both are written on every successful auth and both are
cleared on logout, so they can never disagree about "signed in or not".

**Token storage is encrypted.** `TokenManager` stores the JWT and user
fields in `EncryptedSharedPreferences`
(`androidx.security:security-crypto 1.1.0-alpha07`, AES-256-GCM, key in the
Android Keystore) — never in plain DataStore. On first run after the
upgrade it copies any existing values out of the old `mytuition_prefs`
DataStore, then clears the old store. If the Keystore is unavailable the
initialisation throws — there is deliberately no plaintext fallback.
The public API (names, signatures, `Flow` semantics) is unchanged; the
Keystore-backed encryption itself cannot be exercised in JVM unit tests,
so it must be verified on a real device (see Known limitations, item 11).

## File map

Every file in `app/src/main/java/com/example/mytuition/feature/auth/`:

| File | What it does |
|---|---|
| `AuthSessionModels.kt` | `AuthSessionData`, `SignupRequest`, `OtpRequest`, `KnownSession` data classes |
| `AuthSessionRepository.kt` | Interface: the contract every screen codes against (13 methods) |
| `PocketBaseAuthSessionRepository.kt` | The PocketBase implementation; validation, mapping, error messages, persistence |
| `SignupValidator.kt` | Pure input validation + password-strength scoring |
| `OtpManager.kt` | OTP code validation/extraction, 60 s resend cooldown, SMS Retriever |
| `SessionStore.kt` | DataStore persistence for session metadata + JWT `exp` decoding |
| `TokenRefresh.kt` | Pure expiry math (expiring-soon / expired / millis-until-expiry) |
| `BiometricManager.kt` | Framework `BiometricPrompt` wrapper (API 28+, no new dependency) |
| `AuthUiCommon.kt` | Shared UI: `AuthValidators`, scaffold, text fields, strength meter, buttons |
| `LoginScreen.kt` | **Pre-existing screen**, touched only to add Sign up / Forgot-password navigation |
| `LoginViewModel.kt` | **Pre-existing** (Google / GitHub / demo / username via legacy `AuthRepository`) |
| `SignupScreen.kt` | Sign-up form + live strength meter |
| `SignupViewModel.kt` | Sign-up flow: validate → `signUp` → `requestOtp` → OTP screen |
| `OtpVerificationScreen.kt` | 6-box OTP entry, countdown, resend, SMS auto-fill |
| `OtpVerificationViewModel.kt` | OTP flow: verify / resend / auto-read wiring |
| `ForgotPasswordScreen.kt` | "Email me a reset link" form |
| `ForgotPasswordViewModel.kt` | Forgot-password flow |
| `ResetPasswordScreen.kt` | New-password form (+ manual reset-token field) |
| `ResetPasswordViewModel.kt` | Reset-confirm flow |
| `BiometricUnlockScreen.kt` | Fingerprint / face unlock screen |
| `BiometricUnlockViewModel.kt` | Biometric availability check + prompt wiring |
| `SessionsAndSecurityScreen.kt` | Known devices, revoke, biometric toggle, logout-everywhere |
| `SessionsAndSecurityViewModel.kt` | Sessions screen state + revoke / toggle / logout-everywhere |
| `README.md` | This file |
| `WALKTHROUGH_FOR_AKHIL.md` | Plain-language, file-by-file walkthrough + interview Q&A |
| `PR_DESCRIPTION.md` | Draft PR description (summary, files, tests, honest LOC) |
| `DEMO_SCRIPT.md` | 60-second demo-video shot list |

## How each flow works

### Sign-up

1. `SignupScreen` collects name, email, password, confirm-password,
   optional phone, role (Student / Teacher / Parent).
   `SignupViewModel` validates inline with `AuthValidators` as you type;
   the strength meter reads `AuthValidators.passwordScore` (0–4).
2. On submit, `validateAll()` must pass, then `repository.signUp()` runs.
   The repository re-validates with `SignupValidator` (never trust the UI
   alone) and fails fast with a readable message — no network call on bad
   input.
3. `POST collections/users/records` creates the user. The body sends **only**
   `email`, `password`, `passwordConfirm`, `name` — the field set the
   `users` collection is known to accept. `role` and `phone` are collected
   and validated but **not sent** (see Known limitations).
4. Create returns a record but **no token**, so the repository immediately
   signs in with the same credentials (`POST .../auth-with-password`).
   If sign-in fails, the error says "Account created, but sign-in failed…"
   instead of a generic failure — the account exists, the user just needs
   to sign in.
5. On success the token + expiry are persisted in both stores, this device
   is recorded as a known session, and the ViewModel requests an OTP
   (`requestOtp`) so the new account verifies its email before use.
   The app navigates to the OTP screen with the returned `otpId`.

### OTP verification

1. `OtpVerificationScreen` shows 6 boxes. Typing filters to digits and
   auto-submits at 6 digits; `verify()` calls
   `repository.verifyOtp(otpId, code)`.
2. `POST collections/users/auth-with-otp` exchanges `{otpId, code}` for a
   full session (same `PbAuthResponse` shape as password login).
3. Resend is blocked by `OtpManager`'s 60-second cooldown
   (`secondsRemaining` StateFlow drives the countdown UI). PocketBase has
   no separate resend endpoint — `resendOtp` just requests a new OTP,
   which invalidates the previous one server-side.
4. **Brute-force lockout (client-side):** 5 failed verifications lock
   the OTP screen for 5 minutes. The failure count and the lockout
   deadline live in `SessionStore`, so a lockout survives an app
   restart; the ViewModel ticks a live countdown (`lockoutRemainingSeconds`)
   and the screen disables the code field, the Verify button and resend
   while locked, showing "try again in M:SS". The counter resets on a
   successful verification or on a fresh OTP request. Resend is also
   blocked during a lockout — otherwise a fresh code would reset the
   counter and bypass the lockout for free. This is client-side only:
   the server must enforce its own OTP rate limits (see Known
   limitations, item 12).
4. **SMS auto-read:** on screen entry the ViewModel starts the SMS
   Retriever (`OtpManager.startSmsRetriever()`). Play Services watches for
   an SMS containing this app's 11-character hash for ~5 minutes; when one
   arrives, the receiver extracts the first 6-digit code and the UI
   fills + verifies it automatically. No SMS permission is needed and the
   app never sees other apps' messages. If nothing arrives (timeout, wrong
   hash, no Play Services), manual entry still works — auto-read is a
   convenience, never a requirement.

### Forgot / reset password

1. `ForgotPasswordScreen` → `repository.requestPasswordReset(email)` →
   `POST collections/users/request-password-reset`. PocketBase answers the
   same way whether or not the email exists (anti-enumeration), so success
   only means "if an account exists, check your inbox". The endpoint
   returns 204 No Content, so Retrofit uses raw `ResponseBody`.
2. The reset email links back into the app with a token
   (`Routes.ResetPassword?token=…`); `ResetPasswordScreen` also has a
   manual-token field for when the link doesn't deep-link.
3. `confirmPasswordReset(token, password, passwordConfirm)` validates the
   new password with the same 5 rules, then
   `POST collections/users/confirm-password-reset`. Success → back to Login.

### Login (password)

`LoginScreen` / `LoginViewModel` are **pre-existing** and still use the
legacy `AuthRepository` (username/password, Google, GitHub, demo modes).
This branch only added two navigation callbacks to `LoginScreen` (Sign up,
Forgot password). The new module's `AuthSessionRepository.signIn()` exists
and is fully tested, but the login screen does **not** call it yet —
unifying password login onto `AuthSessionRepository` is follow-up work,
not part of this PR. (That is also why the login flow has no new tests.)

### Token refresh

- Every token's expiry is known: decoded from the JWT `exp` claim
  (`SessionStore.extractExpiryMillis`) at sign-in, stored in `SessionStore`.
- `ensureFreshSession()` returns the current session as-is when it expires
  in more than 5 minutes; otherwise it calls `refreshSession()`
  (`POST collections/users/auth-refresh`) and persists the new token.
- `TokenRefresh.isExpiringSoon` treats an unknown expiry (≤ 0) as
  expiring-soon — refreshing a token we can't prove is fresh is safer
  than trusting it.
- **401 handling:** the shared `AuthInterceptor` clears the local session
  and emits `SessionEvents.sessionExpired` on a 401 from any endpoint
  except `auth-with-password`. So a failed refresh already means "signed
  out" by the time the UI sees it — the UI should navigate to Login on
  refresh failure.

### Biometric unlock

1. `BiometricUnlockViewModel.checkAvailability()` calls
   `BiometricManager.isAvailable()`: false below API 28, false when no
   biometric is enrolled or hardware is unavailable. The UI hides the
   option in all those cases.
2. `authenticate()` shows the system `BiometricPrompt`. API 30+ uses
   `setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)` so a
   PIN/pattern can fall back in the same prompt; API 28–29 uses the
   no-arg `canAuthenticate()` plus a negative button.
3. **What success proves:** only that the device owner is present. It
   does **not** decrypt or release any credential — the repository simply
   re-uses the stored PocketBase token afterwards. Biometric auth is a
   local gate, not a second login. The opt-in itself is just a boolean in
   `SessionStore`, toggled from the Sessions & security screen.

### Logout / logout everywhere

- `logout()`: clears the token first (so no in-flight call can re-read
  it), then clears session metadata; OneSignal logout is best-effort.
- `logoutEverywhere()`: same, plus it forgets all known devices and
  records a `revokedAt` timestamp in `SessionStore` **after** clearing
  (otherwise `clear()` would wipe the marker). A fresh sign-in clears the
  marker again.
- **Honest limit:** PocketBase JWTs are stateless bearer tokens — there is
  no server endpoint that invalidates an issued token. "Logout everywhere"
  therefore only signs out *this* device and marks the moment locally; a
  token copied off another device stays valid until its `exp`. True
  server-side revocation needs a backend change (e.g. a `pb_hooks` hook
  keeping a per-user "tokens valid after" timestamp). The UI copy must not
  promise instant remote sign-out. Per-device "Revoke" on the Sessions
  screen is likewise local-only: it forgets the entry here; that device's
  token still expires naturally.

## Setup notes

- **PocketBase:** needs **v0.23+** — the OTP endpoints
  (`request-otp`, `auth-with-otp`) only exist from 0.23. The app's backend
  default is `PocketBaseClient.DEFAULT_BASE_URL`
  (`https://api.techtomorrow.in/api/`); override the `baseUrl` argument
  in `AppContainer` for a local instance (`http://10.0.2.2:8090` on the
  emulator).
- **SMS Retriever 11-char app hash:** the OTP SMS **must** contain the
  app's 11-character hash, computed from the signing key with the
  [AppSignatureHelper algorithm](https://developers.google.com/identity/sms-retriever/verify).
  Without that hash in the message the retriever never delivers it — the
  user just types the code manually. The hash differs between debug and
  release signing keys, so compute one per build type.
- **Biometric API 28+ gate:** `minSdk` is 24, so devices on API 24–27 hit
  the "not available" path by design; the UI hides biometric unlock there.
  `USE_BIOMETRIC` is declared in `AndroidManifest.xml` (normal permission,
  no runtime request).
- **No secrets in this module:** there are no API keys, passwords, or
  tokens in the code. `.env.example` only carries placeholders
  (`FIREBASE_APPCHECK_DEBUG_TOKEN=<redacted>`,
  `API_BASE_URL=https://api.mytuition.example.com`); note that the
  placeholder base URL does **not** match the app's real default
  (`api.techtomorrow.in`) — the `.env` file is not what configures the
  PocketBase URL today.
- **Dependencies added:** `play-services-auth-api-phone:18.0.0`
  (`gradle/libs.versions.toml` + `app/build.gradle.kts`) for the SMS
  Retriever. Nothing else new — biometric uses the framework API,
  DataStore / Retrofit / Moshi were already there.
- **Tests:** `./gradlew testDebugUnitTest --tests "com.example.mytuition.feature.auth.*"`
  — pure-JVM tests for the validators / `TokenRefresh`, Robolectric tests
  (pinned `@Config(sdk = [35])`) for `OtpManager`, `SessionStore`, and the
  repository. No server, no emulator, no Play Services needed.

## Shared-file touches

| File | Change | Why |
|---|---|---|
| `core/data/network/PocketBaseApi.kt` | +7 endpoints (`createUser`, `refreshAuth`, `requestOtp`, `authWithOtp`, `requestPasswordReset`, `confirmPasswordReset`, `requestVerification`) | Stock PocketBase auth endpoints the module needs. `requestVerification` is declared but not yet called — reserved for a future email-verification flow. |
| `core/navigation/Routes.kt` | +6 route constants (`Signup`, `OtpVerification`, `ForgotPassword`, `ResetPassword`, `BiometricUnlock`, `SessionsSecurity`) + 2 route builders | Navigation targets for the new screens |
| `core/navigation/AppNavGraph.kt` | +6 `composable(...)` destinations (+123 lines) | Wires the new screens into the nav graph |
| `core/di/AppContainer.kt` | +`authSessionRepository` wiring (6 lines) | Builds `PocketBaseAuthSessionRepository(api, tokenManager, SessionStore)` |
| `app/src/main/AndroidManifest.xml` | +`USE_BIOMETRIC` permission (1 line) | Required for the framework biometric prompt |
| `gradle/libs.versions.toml` + `app/build.gradle.kts` | +`play-services-auth-api-phone:18.0.0` | SMS Retriever for OTP auto-read |
| `feature/auth/LoginScreen.kt` | +2 navigation callbacks, "Forgot password?" link (+25/−3 lines) | Connects the pre-existing login screen to the new flows |

Nothing else in the app was modified. The legacy `PocketBaseAuthRepository`
and demo-login behaviour are untouched.

## Known limitations

1. **Logout-everywhere is local-only.** PocketBase JWTs are stateless; see
   the flow section above. True revocation needs a `pb_hooks` backend hook.
2. **Signup role/phone are collected but not sent to PocketBase.**
   `createUser` sends only `email`, `password`, `passwordConfirm`, `name`.
   If the `users` collection schema is confirmed to accept `role`/`phone`
   as writable fields, add them to the create body in
   `PocketBaseAuthSessionRepository.signUp` — do not silently start sending
   unaccepted fields.
3. **OTP needs PocketBase ≥ 0.23.** Older servers return 404 on
   `request-otp`; the repository surfaces that as a plain failure.
4. **SMS auto-read needs the app hash in the SMS.** No hash → no auto-read,
   manual entry only. Also needs Play Services; devices without it
   (some emulators, de-Googled phones) silently skip auto-read.
5. **Biometric unavailable below API 28** (and on devices with nothing
   enrolled). The stored token is the real session; biometric is only a
   local gate, not encryption.
6. **FIXED — `+91` phone numbers.** `AuthValidators.phoneError` used to
   reject `+91` numbers that `SignupValidator` accepts; it now strips an
   optional `91` country code first, matching `SignupValidator`
   (commit `852bd4b`, covered by `AuthValidatorsTest`).
7. **Password login still uses the legacy `AuthRepository`.**
   `AuthSessionRepository.signIn()` exists and is tested, but
   `LoginScreen` doesn't call it yet — unifying login is follow-up work.
8. **Known sessions are local-only.** PocketBase exposes no "list my
   sessions" endpoint, so the devices list is what this device remembers,
   not server truth.
9. **Reset success doesn't prove the email exists** — by PocketBase design,
   to avoid account enumeration. The UI says "if an account exists…".
10. **Default token TTL fallback is 14 days** (`SessionStore`
    `DEFAULT_TOKEN_TTL_MILLIS`) when neither an explicit expiry nor a JWT
    `exp` claim is available — it assumes PocketBase's default and should
    be revisited if the server TTL changes.
11. **Token encryption is not JVM-verified.** `TokenManager`'s migration
    logic (copy-if-absent + clear-old-store) is unit-tested with an
    injected in-memory `SharedPreferences`, but the real Keystore-backed
    encryption cannot run on the JVM — it must be verified on a real
    device: sign in on the old build, upgrade, and confirm the session
    survives and the old `mytuition_prefs` DataStore is empty.
12. **OTP lockout is client-side only.** The 5-failure / 5-minute lockout
    stops casual brute-forcing from this device, but an attacker can
    call the PocketBase OTP endpoints directly, bypassing the app
    entirely. Server-side OTP rate limiting is needed for real
    protection (PocketBase admin action, not app code).
13. **Auth screens are FLAG_SECURE, but only while composed.**
    `AuthScreenSecurity()` sets `FLAG_SECURE` + tapjacking protection on
    the six auth screens and clears them on dispose. Anything shown
    outside those screens (e.g. a token displayed in a debug screen)
    is not protected, and FLAG_SECURE does not stop a rooted device or
    a compromised keyboard.
14. **No auth-adjacent logging.** The module deliberately logs nothing
    around auth (no tokens, codes, or failure details in logcat) — a
    lost log line is the price of not leaking auth data.
15. **Deliberately NOT done (future work, needs more than app code):**
    - *Biometric CryptoObject binding* — would break the
      `AuthInterceptor`/background-refresh flow; needs an architecture
      change + real-device verification. Biometric stays a presence
      gate, not a decryption key.
    - *Server-side token revocation, server-side OTP rate limiting,
      shorter token TTL* — PocketBase backend/admin action, not app code.
    - *Certificate pinning* — pins are being fetched separately; do not
      invent pins. Without pinning, a compromised CA / hostile proxy
      could still MITM the API.
    - *Root detection, Play Integrity, certificate transparency* —
      need new dependencies and backend setup.
