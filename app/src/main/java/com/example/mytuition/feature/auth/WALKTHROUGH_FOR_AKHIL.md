# Walkthrough for Akhil — feature/auth (Authentication & Session System)

Plain-language tour of the module, file by file. Assumes you know Android
basics (Compose, ViewModel, StateFlow, Retrofit, DataStore) but not this
codebase. If a term is new, the sentence right after it explains it.

> **One-line summary:** this module is everything that happens between
> "I don't have an account" and "I'm signed in, stay signed in, and can
> sign out everywhere" — backed by PocketBase instead of Firebase.

## The big picture first

There are four layers, and data only flows one way — down:

1. **Screens** (the `@Composable` functions you see) — they only draw UI
   and forward taps. They never call the network.
2. **ViewModels** — one per screen. They hold the screen's state in a
   `StateFlow` (Idle / Loading / Success / Error) and call the repository.
3. **Repository** — `AuthSessionRepository` is an interface (a contract);
   `PocketBaseAuthSessionRepository` is the real implementation that talks
   to PocketBase. The screens only ever know the interface, so the backend
   could be swapped later without touching a single screen.
4. **Storage** — two DataStore files (see "TokenManager vs SessionStore"
   in the Q&A). The token lives in one place only.

A useful rule while reading: **if a function returns `Result<...>`, it
never throws** — failures come back as `Result.failure` with a message
that is safe to show the user. Network errors, wrong passwords, bad
server responses all become readable messages, never crashes.

## File by file

### `AuthSessionModels.kt` — the data shapes (67 lines)

Four small data classes, no logic:

- `AuthSessionData` — what a successful login hands the UI: user id, name,
  email, role, the raw token, and when the token expires. The token is
  "opaque": the UI should treat it like a sealed envelope — carry it,
  never open it, never log it.
- `SignupRequest` — everything the sign-up form collects. Note `role` and
  `phone` are in here even though they are **not sent** to PocketBase yet
  (see `PocketBaseAuthSessionRepository` below).
- `OtpRequest` — just an `otpId` + email. The `otpId` is PocketBase's
  handle for "the code we just sent"; it is **not** the code itself, and
  it lives in memory only — never saved to disk.
- `KnownSession` — one remembered device (id, label like "Pixel 8",
  last-active time, is-this-device). Local-only list, not server truth.

### `AuthSessionRepository.kt` — the contract (68 lines)

An interface with 13 methods: `signUp`, `signIn`, `requestOtp`,
`verifyOtp`, `resendOtp`, `requestPasswordReset`, `confirmPasswordReset`,
`refreshSession`, `getCurrentSession`, `logout`, `logoutEverywhere`,
`isBiometricEnabled` / `setBiometricEnabled`, `getKnownSessions`,
`revokeKnownSession`, `ensureFreshSession`.

Read the doc comment above each method — it states the rule for that
method (e.g. "never throw", "logout clears local state only"). This file
is the fastest way to learn what the module promises.

### `PocketBaseAuthSessionRepository.kt` — the real work (445 lines)

The only class that talks to the network. Read it method by method:

- **`signUp`** — validates first (name → email → phone → password rules
  → passwords match), *then* touches the network. If validation fails,
  no API call happens at all — the tests prove this by counting calls.
  Then: `createUser` (only 4 fields — see README), then `signIn` with the
  same credentials, because creating a user returns a record but **no
  token**. If the sign-in fails, the message says the account was created
  but sign-in failed — honest, because the account really does exist now.
- **`signIn`** — `POST auth-with-password`. A 400/401 becomes the friendly
  "Invalid email or password" instead of leaking server details.
- **`requestOtp` / `resendOtp`** — same internal path. PocketBase has no
  separate "resend" endpoint; asking for a new OTP invalidates the old
  one, which *is* the resend. It accepts both `otpId` and `otp_id` in the
  response, and fails with a clear message if the server returns neither.
- **`verifyOtp`** — checks the code is 6 digits *before* calling the
  server, then `POST auth-with-otp`.
- **`requestPasswordReset` / `confirmPasswordReset`** — these return
  204 No Content (empty body), so Retrofit uses raw `ResponseBody` — a
  JSON body type would crash parsing an empty body. That's a common
  gotcha; the comment in the code explains it.
- **`refreshSession`** — `POST auth-refresh`, then persists the new token.
- **`persistAuth`** (private) — the shared "we just got a valid session"
  step: maps the role, decodes the token expiry from the JWT, saves to
  **both** stores, clears any old logout-everywhere marker, records this
  device as a known session.
- **`mapRole`** (private) — `"TEACHER"` → `TEACHER`, `"ADMIN"` → `ADMIN`,
  `"PARENT"` → `PARENT`, **anything else (including null) → `STUDENT`**.
  Unknown roles never break login; they just fall back to Student. This
  matches the older `PocketBaseAuthRepository` on purpose.
- **`friendlyMessage`** (private) — the last step of every failure path:
  if the error already has a readable message, keep it; a bare
  `IOException` becomes "No internet connection…"; anything else becomes
  "Something went wrong…". Stack traces and URLs never reach the user.
- **`logout` / `logoutEverywhere`** — clear token first, then metadata.
  `logoutEverywhere` records the `revokedAt` marker **after** `clear()`,
  because `clear()` would wipe it. OneSignal logout is best-effort (a
  push failure must never block signing out).

### `SignupValidator.kt` — pure validation (96 lines)

An `object` (Kotlin singleton) with no Android imports — that's why it
can be unit-tested on the plain JVM. Five functions:

- `isValidEmail` — a pragmatic regex (`local@domain.tld`), trims first.
  It deliberately doesn't implement the full RFC: PocketBase re-validates
  server-side anyway.
- `validatePassword` — checks 5 rules (8+ chars, upper, lower, digit,
  special) and returns **every rule not met**, so the UI can show a
  checklist instead of one error at a time.
- `passwordStrength` — scores 0–4: one point each for length ≥ 8, mixed
  upper+lower, a digit, a special char. A long all-lowercase password
  scores only 1 ("Weak") — length alone never earns more than its point.
- `isValidName` — at least 2 non-blank characters.
- `isValidPhone` — optional (blank passes). Otherwise an Indian 10-digit
  mobile starting 6–9, with optional `+91`/`91` prefix and spaces/dashes.

### `AuthUiCommon.kt` — shared UI + the *other* validator (402 lines)

Two halves:

- **`AuthValidators`** — the UI-side validator. It mirrors
  `SignupValidator`, but it is *not* identical: its `passwordScore` counts
  upper and lower case separately (5 categories, capped at 4), and its
  `phoneError` strips to digits only, so it **rejects `+91` numbers**
  that `SignupValidator` accepts. That's a known bug (see README §6) —
  the signup screen uses this one, so `+91` is blocked on the form even
  though the repository would accept it. The test file documents it.
  The lesson: when two validators exist, they drift. The fix is to make
  the UI use `SignupValidator` directly.
- **UI building blocks** — `AuthScaffold` (pastel background + white clay
  card, matching the login look), `ClayTextField`, `PasswordStrengthMeter`,
  `AuthErrorText`, `AuthLoadingButton`. Every auth screen is built from
  these, so all six screens look consistent without copy-pasting layout.

### `OtpManager.kt` — OTP plumbing (151 lines)

Owns everything OTP-related *except* the network call:

- **Companion (pure) functions:** `isValidCode` (exactly 6 digits after
  trimming) and `extractCode` (finds the first 6-digit number in a
  message with the regex `\b\d{6}\b` — the `\b` word boundaries matter:
  a 7-digit number does *not* match).
- **Cooldown:** `startCooldown()` launches a coroutine that ticks
  `secondsRemaining` from 60 down to 0, one per second. The screen
  observes that `StateFlow` to show the countdown and disable Resend.
  `cancelCooldown()` resets it. Restarting mid-countdown resets it.
- **SMS Retriever:** `startSmsRetriever()` registers a broadcast
  receiver and asks Play Services to listen for an OTP SMS. When one
  arrives, the receiver extracts the code into `autoReadCode`; the
  ViewModel observes it, fills the boxes, and calls
  `consumeAutoReadCode()` so the same code isn't applied twice.
  `stopSmsRetriever()` unregisters. This class never reads the SMS inbox
  and never sees other apps' messages — the retriever only delivers
  messages containing this app's hash, for ~5 minutes.

### `SessionStore.kt` — session metadata (210 lines)

A class wrapping its **own** DataStore file (`auth_session_prefs`),
separate from the app's `mytuition_prefs`. Why separate: clearing auth
state on logout can never wipe unrelated app preferences, and vice versa.

- **`extractExpiryMillis` (companion):** splits a JWT on `.`, Base64-URL
  decodes the payload, reads the `exp` claim (seconds), returns millis.
  It **never throws** — a malformed token returns `null`. ("Never throw"
  is a theme in this module: bad data is a data problem, not a crash.)
- **`saveSession`:** stores the expiry. If the caller passes no usable
  expiry (≤ 0), it falls back to the JWT's `exp`, then to
  now + 14 days (`DEFAULT_TOKEN_TTL_MILLIS` — PocketBase's default TTL).
- **Biometric flag, device id, known sessions, revocation marker:**
  straightforward DataStore reads/writes. The device id is a random UUID
  generated once — not a hardware id, so no fingerprinting risk. Known
  sessions are stored as one plain-text line per device
  (`deviceId|label|lastActiveMillis|isCurrent`); labels are sanitised on
  write so `|` and newlines can't break the format.
- **`clear()`** wipes everything *except* the device id, which must
  survive logout so the next sign-in is still recognised as the same
  device. `clearDeviceId()` exists separately for the rare case the
  identity itself must be forgotten.

### `TokenRefresh.kt` — expiry math (34 lines)

The smallest file, and the easiest to understand. Three pure functions:

- `isExpiringSoon(expiry, thresholdMinutes = 5)` — true when the token
  expires within the threshold. Unknown expiry (≤ 0) counts as
  expiring-soon: refreshing a token we can't prove is fresh is safer
  than trusting it.
- `isExpired(expiry)` — true when past (or unknown).
- `millisUntilExpiry(expiry)` — negative when expired, 0 when unknown.

No Android, no coroutines — the repository is its only production caller.

### `BiometricManager.kt` — fingerprint / face unlock (126 lines)

Deliberately uses **only** the framework API
(`android.hardware.biometrics.BiometricPrompt`), API 28+. No new
dependency. Confusing bit: the class is itself called `BiometricManager`,
so every framework type is written fully-qualified
(`android.hardware.biometrics.BiometricManager`) to avoid resolving to
this class.

- `isAvailable(context)` (companion) — false below API 28; API 30+ checks
  `canAuthenticate(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)`; API 28–29
  uses the old no-arg `canAuthenticate()`. Any exception → false, never
  a crash.
- `authenticate(...)` — shows the system prompt. API 30+ lets a device
  PIN/pattern fall back inside the same prompt; API 28–29 gets a
  "Cancel" negative button instead. Three callbacks: `onSuccess`,
  `onError` (hard errors *including* user cancellation — the UI falls
  back to password, never retries in a loop), `onFailed` (a fingerprint
  was read but didn't match — the system lets the user try again).

Key idea: success only proves "the device owner is present". Nothing is
decrypted, no credential is released — the stored token is simply re-used
afterwards.

### The screens + ViewModels (6 pairs)

Each pair follows the same pattern: the Screen is dumb (draws state,
forwards events), the ViewModel owns a `StateFlow<...UiState>` sealed
interface (`Idle` / `Loading` / `Success` / `Error`) and calls the
repository inside `viewModelScope.launch`. Every ViewModel has a
`provideFactory(...)` companion so the nav graph can construct it with
its repository argument.

- **`SignupScreen` / `SignupViewModel`** — the form. Field errors update
  live as you type; the strength meter reads the password on every
  keystroke. Submit: `validateAll()` → `repository.signUp()` → on success
  `repository.requestOtp(email)` → navigate to OTP with the `otpId`.
  Note the two-step success: the account is created *and then* an OTP is
  requested for email verification.
- **`OtpVerificationScreen` / `OtpVerificationViewModel`** — 6 boxes,
  digits only, auto-submit at 6 digits. `init` starts the cooldown *and*
  the SMS Retriever, and collects `autoReadCode` so an incoming SMS fills
  and verifies itself. `resend()` is blocked while the countdown is > 0.
  `onCleared()` cancels the `OtpManager` (cooldown + receiver).
- **`ForgotPasswordScreen` / `ForgotPasswordViewModel`** — one email
  field; success state is `EmailSent` ("if an account exists, check your
  inbox").
- **`ResetPasswordScreen` / `ResetPasswordViewModel`** — new password +
  confirm, with the strength rules shown. The token comes from the nav
  arguments (email link) or a manual field; `hasNavToken` hides the
  manual field when the link supplied one.
- **`BiometricUnlockScreen` / `BiometricUnlockViewModel`** — checks
  availability on entry; on prompt success it reads the current session
  from the repository just to resolve the role for navigation.
- **`SessionsAndSecurityScreen` / `SessionsAndSecurityViewModel`** —
  loads known devices + biometric toggle; revoke removes one device and
  reloads; the toggle persists the opt-in; logout-everywhere sets
  `loggedOutEverywhere`, which navigates to Login. Revoking buttons
  disable while their request is in flight (`revokingDeviceIds`).

### `LoginScreen.kt` / `LoginViewModel.kt` — pre-existing, barely touched

These are **not** new: they existed before this sprint (Google / GitHub /
demo / username login via the legacy `AuthRepository`). This branch only
added two navigation callbacks (`onNavigateToSignup`,
`onNavigateToForgotPassword`) and the "Forgot password?" link — 25 lines
added, 3 removed. Password login still goes through the legacy repository;
unifying it onto `AuthSessionRepository.signIn()` is follow-up work.

### Shared files touched (outside this folder)

- `PocketBaseApi.kt` — 7 new endpoints (see README table). All stock
  PocketBase routes; `requestVerification` is declared but not called yet.
- `Routes.kt` — 6 new route constants + 2 builders.
- `AppNavGraph.kt` — 6 new destinations wiring screens to routes.
- `AppContainer.kt` — builds the repository once at startup.
- `AndroidManifest.xml` — `USE_BIOMETRIC` permission.
- `gradle/libs.versions.toml` + `app/build.gradle.kts` —
  `play-services-auth-api-phone:18.0.0` for SMS Retriever.

## Likely interview questions (with short answers)

**Q: How does sign-up work end-to-end?**
A: The form validates inline (name ≥ 2 chars, valid email, 5 password
rules, optional Indian mobile, role). On submit the repository
re-validates and fails fast with no network call on bad input. Then
`POST collections/users/records` with only email / password /
passwordConfirm / name — role and phone are collected but not sent, the
collection isn't confirmed to accept them. Create returns a record but no
token, so the repository immediately signs in with the same credentials
to get the session. The token and its expiry are saved in both stores,
the device is recorded as a known session, and an OTP is requested so
the new account verifies its email before use.

**Q: How does OTP verification work?**
A: `request-otp` returns an `otpId` (not the code). The user types the
6-digit code from the SMS (or it is auto-read — see below); the app sends
`{otpId, code}` to `auth-with-otp` and gets a full session back, exactly
like a password login. Resend is a fresh `request-otp` — PocketBase has
no resend endpoint, and requesting a new OTP invalidates the old one.
A 60-second cooldown in `OtpManager` blocks resend spam.

**Q: How does SMS auto-read work, and what is the app hash?**
A: The SMS Retriever API (Play Services): the app registers a receiver
and Play Services watches incoming SMS for ~5 minutes. It only delivers
a message if it contains the app's **11-character hash** — a short string
computed from the app's signing key (AppSignatureHelper algorithm). That
hash is how Android knows the SMS is meant for this app, which is why no
SMS permission is needed and the app never sees other messages. The
receiver extracts the first 6-digit code and the UI fills it in. No hash
in the SMS (or no Play Services) → manual entry. The hash differs between
debug and release keys, so compute one per build type.

**Q: How does token refresh work?**
A: At sign-in the JWT's `exp` claim is decoded to millis and stored.
`ensureFreshSession()` checks `TokenRefresh.isExpiringSoon` (default
5-minute window): fresh → return the session untouched; expiring soon →
call `auth-refresh` and persist the new token. Unknown expiry counts as
expiring-soon. If the refresh fails with a 401, the shared
`AuthInterceptor` has already cleared the local session, so the UI just
navigates to Login.

**Q: What happens on a 401?**
A: The app-wide `AuthInterceptor` clears the local session and emits
`SessionEvents.sessionExpired` for a 401 from any endpoint except
`auth-with-password`. So by the time a repository call returns a 401
failure, the user is already signed out locally — the UI's job is only to
navigate to the login screen, not to clean up.

**Q: Why can't logout-everywhere truly revoke PocketBase tokens?**
A: PocketBase JWTs are stateless bearer tokens: the server signs a token
and then never sees it again until it expires — there is no server-side
list of valid tokens and no endpoint to invalidate one. So "logout
everywhere" can only clear *this* device and record a `revokedAt`
timestamp locally (a later launch can distrust tokens issued before it).
A token copied off another device stays valid until its `exp`. Real
revocation needs a backend change — e.g. a `pb_hooks` hook storing a
per-user "tokens valid after" timestamp and rejecting older tokens, or a
much shorter token TTL.

**Q: How does biometric unlock work, and why the framework API?**
A: The framework `android.hardware.biometrics.BiometricPrompt` (API 28+)
shows the system fingerprint/face prompt — no new dependency, no
third-party code handling biometrics. Success only proves the device
owner is present; it does not decrypt or release anything. The app then
re-uses the already-stored PocketBase token. The opt-in is a single
boolean in `SessionStore`. Below API 28 (or with nothing enrolled) the
feature reports unavailable and the UI hides it.

**Q: How does session persistence work — TokenManager vs SessionStore?**
A: Two stores, split on purpose. `TokenManager` (the older,
app-wide store) holds the raw JWT and identity
(user id, role, name, username) — now in
`EncryptedSharedPreferences` (AES-256-GCM, Android Keystore-backed
key), after a one-time migration from the old plain `mytuition_prefs`
DataStore, which is cleared once the migration copies the values.
`SessionStore` (new, in `auth_session_prefs` DataStore) holds metadata
about that session: expiry,
issued-at, last-refresh, biometric opt-in, the stable device UUID,
remembered devices, and the logout-everywhere marker. The token exists
in exactly one place so logout can never leave a stale copy behind, and
clearing auth state can never wipe unrelated app preferences. Both are
written on every successful auth and both are cleared on logout.

**Q: What is `AuthSessionRepository` for — why an interface?**
A: So the UI depends on a contract, not on PocketBase. Every ViewModel
takes the interface; only `AppContainer` knows the implementation is
`PocketBaseAuthSessionRepository`. If the backend ever changes, the
screens don't. It also makes the ViewModels testable with a fake
repository, and it documents the module's promises (never throw, return
`Result`, persist before returning).

**Q: Why are there two validators (`SignupValidator` and `AuthValidators`)?**
A: History: `AuthValidators` in `AuthUiCommon.kt` is the UI-side set of
rules (inline errors, strength meter); `SignupValidator` is the
repository-side set (the final gate before the network). They agree on
what counts as valid, but their strength scores and their `+91` phone
handling differ. That's a real inconsistency (see README §6) — the
correct fix is one validator used by both layers.

**Q: How are the tests structured, and what can't be tested on the JVM?**
A: Pure logic (`SignupValidator`, `TokenRefresh`, `AuthValidators`) runs
on the plain JVM. Anything touching Android framework classes
(`SessionStore` uses `android.util.Base64`; `OtpManager` needs a
`Context`; the repository needs DataStore) runs under Robolectric, pinned
to SDK 35. The repository is tested with a fake `PocketBaseApi` — no
server, no network — while using the real `TokenManager` and
`SessionStore`, so persistence is genuinely exercised. Not testable on
the JVM: the SMS Retriever client (needs Play Services + a real SMS),
the system biometric prompt (needs hardware), and real OTP/reset emails
(need a live server) — those are manual-test items on a device.
