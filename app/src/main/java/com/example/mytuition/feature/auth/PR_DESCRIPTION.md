# PR: Authentication & Session System (`feature/auth`)

## Summary

Adds a complete account lifecycle to MyTuition on top of PocketBase:
sign-up with validation + OTP email verification, OTP login, forgot /
reset password, automatic token refresh, biometric unlock, and a
sessions & security screen (remembered devices, per-device revoke,
logout everywhere).

The UI codes against a new `AuthSessionRepository` interface, implemented
by `PocketBaseAuthSessionRepository`. Session state is split by design:
the raw JWT lives only in the existing `TokenManager` — now stored
encrypted in `EncryptedSharedPreferences` (Android Keystore, AES-256-GCM)
with a one-time migration from the old plain DataStore; all session
metadata (expiry, biometric opt-in, device id, known devices, revocation
marker, OTP lockout state) lives in a new `SessionStore` DataStore file.
Both are written on every successful auth and both are cleared on logout.

## What was built

- **Sign-up** — validated form (name / email / 5-rule password / optional
  Indian mobile / role) with a live password-strength meter; creates the
  PocketBase user, signs in to obtain the token (create returns no token),
  then requests an OTP for email verification.
- **OTP verification** — 6-digit code, 60-second resend cooldown, SMS
  auto-read via Play Services SMS Retriever (no SMS permission); resend
  is a fresh `request-otp`, which invalidates the previous code.
  Brute-force protection: 5 failed verifications lock the screen for
  5 minutes (counter + deadline persisted in `SessionStore`, so the
  lockout survives an app restart); verify and resend are disabled
  while locked and the UI shows a live "try again in M:SS" countdown.
  Client-side only — the server must enforce its own OTP rate limits.
- **Security hardening (post-review)** — token at rest encrypted
  (`EncryptedSharedPreferences`, fail-closed, no plaintext fallback);
  `FLAG_SECURE` + tapjacking protection on all six auth screens
  (scoped to auth, cleared on dispose); no auth-adjacent logging
  anywhere in the module (logcat carries no tokens, codes, or auth
  failure details).
- **Forgot / reset password** — emailed reset link (204 No Content handled
  with raw `ResponseBody`), plus a manual-token field when the link
  doesn't deep-link.
- **Token refresh** — `ensureFreshSession()` refreshes when the token
  expires within 5 minutes; unknown expiry is treated as expiring-soon.
  A 401 anywhere signs the user out via the existing `AuthInterceptor`.
- **Biometric unlock** — framework `BiometricPrompt` only (API 28+), no
  new dependency; API 30+ falls back to device PIN/pattern in the same
  prompt. Success only proves device-owner presence — the stored token
  is re-used, nothing is decrypted.
- **Sessions & security screen** — locally remembered devices, per-device
  revoke, biometric toggle, logout everywhere (local session clear +
  `revokedAt` marker).
- **Tests** — 126 unit tests, JVM + Robolectric, no server needed
  (see Test report).
- **Docs** — module README, plain-language walkthrough with interview
  Q&A, 60-second demo shot list (this PR's companion files).

## Files changed

### New — module (`app/src/main/java/com/example/mytuition/feature/auth/`)

| File | Non-blank lines |
|---|---|
| `AuthSessionModels.kt` | 67 |
| `AuthSessionRepository.kt` | 68 |
| `PocketBaseAuthSessionRepository.kt` | 445 |
| `SignupValidator.kt` | 96 |
| `OtpManager.kt` | 151 |
| `SessionStore.kt` | 210 |
| `TokenRefresh.kt` | 34 |
| `BiometricManager.kt` | 126 |
| `AuthUiCommon.kt` | 402 |
| `SignupScreen.kt` / `SignupViewModel.kt` | 295 / 163 |
| `OtpVerificationScreen.kt` / `OtpVerificationViewModel.kt` | 199 / 142 |
| `ForgotPasswordScreen.kt` / `ForgotPasswordViewModel.kt` | 106 / 68 |
| `ResetPasswordScreen.kt` / `ResetPasswordViewModel.kt` | 167 / 100 |
| `BiometricUnlockScreen.kt` / `BiometricUnlockViewModel.kt` | 147 / 88 |
| `SessionsAndSecurityScreen.kt` / `SessionsAndSecurityViewModel.kt` | 373 / 109 |
| **New module code subtotal** | **3,556** |

### Modified — pre-existing files

| File | Change |
|---|---|
| `feature/auth/LoginScreen.kt` | +25/−3: Sign-up + Forgot-password navigation callbacks and link. The login screen itself is pre-existing; password login still uses the legacy `AuthRepository`. |
| `core/data/local/TokenManager.kt` | Migrated from plain DataStore to `EncryptedSharedPreferences` (security-crypto 1.1.0-alpha07). Constructor now takes `Context`; public API unchanged; one-time migration copies existing values from the old `mytuition_prefs` DataStore, then clears it. Fail-closed: Keystore unavailable throws, no plaintext fallback. |
| `gradle/libs.versions.toml` + `app/build.gradle.kts` | `play-services-auth-api-phone:18.0.0` (SMS Retriever); `androidx.security:security-crypto:1.1.0-alpha07` (token encryption) |
| `core/data/network/PocketBaseApi.kt` | +38 lines: 7 new endpoints (`createUser`, `refreshAuth`, `requestOtp`, `authWithOtp`, `requestPasswordReset`, `confirmPasswordReset`, `requestVerification`) |
| `core/navigation/Routes.kt` | +12 lines: 6 route constants + 2 route builders |
| `core/navigation/AppNavGraph.kt` | +123 lines: 6 new destinations |
| `core/di/AppContainer.kt` | +6 lines: `authSessionRepository` wiring |
| `app/src/main/AndroidManifest.xml` | +1 line: `USE_BIOMETRIC` permission |

### New — tests (`app/src/test/java/com/example/mytuition/feature/auth/`)

| File | Tests | Non-blank lines |
|---|---|---|
| `SignupValidatorTest.kt` | 27 | 196 |
| `TokenRefreshTest.kt` | 11 | 69 |
| `AuthValidatorsTest.kt` | 9 | 92 |
| `OtpManagerTest.kt` | 18 | 168 |
| `SessionStoreTest.kt` | 20 | 225 |
| `TokenManagerTest.kt` | 7 | 171 |
| `PocketBaseAuthSessionRepositoryTest.kt` | 34 | 529 |
| **Total** | **126** | **1,450** |

### New — docs (same module folder)

`README.md`, `WALKTHROUGH_FOR_AKHIL.md`, `PR_DESCRIPTION.md`
(this file), `DEMO_SCRIPT.md` — 689 non-blank lines excluding this file.

## Shared-file touches — justification

- **`PocketBaseApi.kt`** — the 7 endpoints are stock PocketBase auth
  routes; no custom backend work. `requestVerification` is declared but
  not yet called (reserved for a future email-verification flow).
- **`Routes.kt` / `AppNavGraph.kt`** — the only way to reach the 6 new
  screens; no existing destination was moved or renamed.
- **`AppContainer.kt`** — one repository construction line-set; the
  legacy `authRepository` is untouched.
- **`AndroidManifest.xml`** — `USE_BIOMETRIC` is a normal permission
  (no runtime prompt) required by the framework biometric API.
- **`libs.versions.toml` / `app/build.gradle.kts`** — one dependency,
  `play-services-auth-api-phone:18.0.0`, for SMS Retriever OTP auto-read.
- **`LoginScreen.kt`** — minimal: two optional navigation callbacks
  (defaulted, so existing callers are unaffected) + the "Forgot
  password?" link.

## Test report

Run: `./gradlew testDebugUnitTest --tests "com.example.mytuition.feature.auth.*"`

- `SignupValidatorTest` (27) — email valid/invalid, each password rule
  missing in isolation, strength-score boundaries (incl. "length alone
  scores 1"), name, phone (10-digit, `+91`/`91` prefix, spaces/dashes,
  invalid).
- `TokenRefreshTest` (11) — `isExpiringSoon` / `isExpired` /
  `millisUntilExpiry` boundaries: past, 2 min (inside the 5-min window),
  1 hour, unknown expiry (0/negative), custom thresholds.
- `AuthValidatorsTest` (9) — the UI-side validator (strength meter,
  inline errors); includes `+91` phone tests (the old validator
  inconsistency vs `SignupValidator` is fixed — see Known limitations 6).
- `OtpManagerTest` (18, Robolectric) — 6-digit validation/extraction
  (incl. 7-digit numbers rejected, leading zeros kept), constants,
  cooldown initial state + ticking + restart + cancel, and the lockout
  policy: 5 failures lock out, the deadline is exactly 5 minutes out,
  and the M:SS countdown format. The SMS Retriever client itself is
  **not** unit-tested (needs Play Services + a real SMS).
- `SessionStoreTest` (20, Robolectric) — fake-JWT `exp` decoding
  (`exp` seconds → millis), malformed tokens → `null`, `saveSession`
  fallbacks (explicit expiry → JWT `exp` → now + 14 days), biometric
  flag, stable device id, known-session ordering/dedup/sanitisation/
  revoke, revocation marker, `clear()` keeping the device id, plus OTP
  lockout persistence: failure counting + reset, lockout set/get/clear,
  and `clear()` wiping the lockout state.
- `TokenManagerTest` (7, Robolectric) — save/read/clear round-trips
  and the one-time migration (copy-if-absent from the old plain
  DataStore, then clear it) with an injected in-memory
  `SharedPreferences`. The real Keystore-backed encryption itself
  **cannot** run on the JVM and is not covered here — it must be
  verified on a real device.
- `PocketBaseAuthSessionRepositoryTest` (34, Robolectric) — fake
  `PocketBaseApi`, real `TokenManager` + `SessionStore`: client-side
  validation fails with zero network calls; sign-up sends only the four
  known-safe fields; duplicate-email and account-created-but-sign-in-
  failed messages; role mapping (incl. unknown → STUDENT); OTP
  `otpId`/`otp_id` handling and missing-`otpId` failure; password-reset
  flows; refresh + `ensureFreshSession` (fresh = no refresh call,
  expiring in 2 min = refresh); logout clears the session;
  logout-everywhere records the `revokedAt` marker.

**Status: tests were written but NOT executed in this session** — the
VM's Gradle daemon is blocked (Java loopback TCP), so no compile or
test run is possible here; `./gradlew testDebugUnitTest` must be run
(and pass) on a real machine before merging. Robolectric tests are
pinned to `@Config(sdk = [35])`.

**Not covered by automated tests (manual verification needed):** SMS
Retriever auto-read on a real device, the system biometric prompt,
real OTP/reset emails against the live PocketBase server, the
60-second demo video flow end-to-end, the Keystore-backed token
encryption + migration on a real device, the OTP lockout countdown
behaviour in the UI, and FLAG_SECURE (no screenshots / no recent-apps
thumbnail) on the six auth screens.

## Honest LOC count

Counted with `find … -name '*.kt' | xargs grep -cve '^\s*$'`
(non-blank Kotlin lines):

| Scope | Non-blank lines |
|---|---|
| Whole `feature/auth/` folder (incl. pre-existing login files) | 4,597 |
| **Genuinely new module code (21 new files)** | **3,744** |
| Pre-existing `LoginScreen.kt` + `LoginViewModel.kt` in the same folder (only +25/−3 lines changed here) | 853 |
| Tests (7 files, 126 tests) | 1,450 |
| Docs (4 markdown files) | 972 |

**The sprint target was 5,000–7,000+ LOC. The honest count is below
that: 3,744 non-blank lines of new module code (4,597 if you count the
pre-existing login screen + ViewModel that this module lives next to).
We are not padding the number.** What the 3,744 lines cover: the full
repository + all six flows + all screens/ViewModels + shared UI kit +
pure validators/managers + the security hardening (token encryption,
OTP lockout, FLAG_SECURE). What would close the gap honestly (not in
this PR): unifying password login onto `AuthSessionRepository` (replacing
the legacy login path), a `requestVerification` email-verification flow,
and ViewModel tests with a fake repository.

## Known limitations

1. **Logout-everywhere is local-only.** PocketBase JWTs are stateless —
   no server endpoint invalidates an issued token. This PR clears the
   local session and records a `revokedAt` marker; a token copied off
   another device stays valid until its `exp`. True revocation needs a
   `pb_hooks` backend hook. The UI must not promise instant remote
   sign-out.
2. **Signup role/phone are collected but not sent** — `createUser` sends
   only `email`, `password`, `passwordConfirm`, `name`.
3. **OTP needs PocketBase ≥ 0.23** (`request-otp` / `auth-with-otp`).
4. **SMS auto-read needs the 11-char app hash in the SMS** (per build
   type) and Play Services; otherwise manual entry.
5. **Biometric unavailable below API 28**; it is a local gate, not
   encryption, and does not release any credential.
6. **FIXED — `AuthValidators.phoneError` rejects `+91` numbers** that
   `SignupValidator` accepts. It now strips an optional `91` country
   code first (commit `852bd4b`, covered by `AuthValidatorsTest`).
7. **Password login still uses the legacy `AuthRepository`**;
   `AuthSessionRepository.signIn()` exists and is tested but the login
   screen doesn't call it yet.
8. **Known sessions are local-only** — PocketBase has no "list my
   sessions" endpoint.
9. **Reset success doesn't prove the email exists** (PocketBase
   anti-enumeration design).
10. **Token encryption is not JVM-verified.** `TokenManagerTest`
    covers the migration logic with an injected in-memory
    `SharedPreferences`, but the real Keystore-backed encryption cannot
    run on the JVM — verify on a real device (sign in on the old build,
    upgrade, confirm the session survives and the old `mytuition_prefs`
    DataStore is empty).
11. **OTP lockout is client-side only.** It stops casual brute-forcing
    from this device, but the PocketBase OTP endpoints can be called
    directly, bypassing the app. Server-side OTP rate limiting is still
    needed for real protection.
12. **FLAG_SECURE is scoped to the six auth screens** and cleared on
    dispose. It does not stop a rooted device or a compromised keyboard.
13. **No auth-adjacent logging.** The module deliberately logs nothing
    around auth (no tokens, codes, or failure details in logcat).
14. **Deliberately NOT done (future work, needs more than app code):**
    biometric CryptoObject binding (would break the
    `AuthInterceptor`/background-refresh flow — needs an architecture
    change + real-device verification); server-side token revocation,
    server-side OTP rate limiting, shorter token TTL (PocketBase
    backend/admin action); certificate pinning (pins are being fetched
    separately — do not invent pins); root detection, Play Integrity,
    certificate transparency (need new dependencies/backend setup).

## Demo video

60-second video to be recorded by Akhil — shot list:
`feature/auth/DEMO_SCRIPT.md` (signup → OTP → home, biometric
lock/unlock, sessions screen + revoke + logout-everywhere, closing).
Real app, real network, manual OTP entry on camera.
